// Runs against the real server with throwaway notes, and purges them afterwards.
//   node --env-file=.env.local --test test/
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { after, test } from "node:test";

const base = process.env.NOTES_URL ?? "http://localhost:3205";
const headers = { Authorization: `Bearer ${process.env.NOTES_API_TOKEN}`, "Content-Type": "application/json" };
const made = new Set();
const post = async (body) => (await fetch(`${base}/api/sync`, { method: "POST", headers, body: JSON.stringify(body) })).json();
const head = async () => { let since = 0, r; do { r = await post({ since }); since = r.rev; } while (r.more); return since; };
const note = (o = {}) => {
  const n = { id: randomUUID(), rev: 0, title: "zz-test", doc: [{ t: "one" }], folderId: null, favorite: false, color: "", tags: [], createdAt: 1, modifiedAt: 1, deletedAt: null, purged: false, ...o };
  made.add(n.id);
  return n;
};
after(async () => {
  let since = 0, r;
  const all = [];
  do { r = await post({ since }); since = r.rev; all.push(...r.notes); } while (r.more);
  const notes = all.filter((n) => made.has(n.id) || n.title.startsWith("zz-test")).map((n) => ({ ...n, purged: true }));
  if (notes.length) await post({ since, notes });
});

test("a new note comes back with a revision, and only once", async () => {
  const since = await head();
  const n = note();
  const r = await post({ since, notes: [n] });
  assert.equal(r.notes.length, 1);
  assert.ok(r.notes[0].rev > since);
  assert.deepEqual((await post({ since: r.rev })).notes, []);
});

test("two devices editing from the same revision: both texts survive", async () => {
  const since = await head();
  const n = note();
  const v1 = (await post({ since, notes: [n] })).notes[0];
  const a = await post({ since, notes: [{ ...v1, doc: [{ t: "from the phone" }] }] });
  const late = { ...v1, doc: [{ t: "from the desktop" }] };
  const b = await post({ since: a.rev, notes: [late] });
  assert.deepEqual(b.notes.map((x) => x.doc[0].t).sort(), ["from the desktop", "from the phone"]);
  assert.equal(b.notes.find((x) => x.id === n.id).doc[0].t, "from the phone");
  // The reply was lost and the push is retried: still one copy.
  const again = await post({ since: b.rev, notes: [late] });
  assert.deepEqual(again.notes.map((x) => x.id), [n.id]);
});

test("a retried push of the same text is not a conflict", async () => {
  const since = await head();
  const n = note();
  await post({ since, notes: [n] });
  const r = await post({ since, notes: [n] });
  assert.equal(r.notes.length, 1);
});

test("a purged note leaves only its id", async () => {
  const since = await head();
  const v1 = (await post({ since, notes: [note()] })).notes[0];
  const r = await post({ since: v1.rev, notes: [{ ...v1, purged: true }] });
  assert.equal(r.notes[0].purged, true);
  assert.deepEqual(r.notes[0].doc, []);
});

test("a waiting client is woken by the other one's edit", async () => {
  const since = await head();
  const t = Date.now();
  const waiting = fetch(`${base}/api/wait?since=${since}`, { headers }).then((r) => r.json());
  await new Promise((r) => setTimeout(r, 400));
  await post({ since, notes: [note()] });
  assert.ok((await waiting).rev > since);
  assert.ok(Date.now() - t < 5000);
});

test("no key, no notes", async () => {
  assert.equal((await fetch(`${base}/api/sync`, { method: "POST", body: "{}" })).status, 401);
  assert.equal((await fetch(`${base}/api/wait`)).status, 401);
});
