import "server-only";
import { createHash } from "node:crypto";
import type { PoolConnection, RowDataPacket } from "mysql2/promise";
import { tx } from "./db";
import { TRASH_DAYS, type Folder, type Note, type SyncReply, type SyncRequest } from "./model";

const PAGE = 400;
const ID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;

/** In-process: the page holding /api/wait is served by this same server. */
const g = globalThis as typeof globalThis & { _notesWaiters?: Set<() => void> };
const waiters = (g._notesWaiters ??= new Set());

export class BadRequest extends Error {}

const toNote = (r: RowDataPacket): Note => ({
  id: r.id, rev: Number(r.rev), title: r.title, doc: JSON.parse(r.doc), folderId: r.folder_id,
  favorite: !!r.favorite, color: r.color, tags: JSON.parse(r.tags), createdAt: Number(r.created_at),
  modifiedAt: Number(r.modified_at), deletedAt: r.deleted_at === null ? null : Number(r.deleted_at), purged: !!r.purged, pack: !!r.pack,
});
const toFolder = (r: RowDataPacket): Folder => ({
  id: r.id, rev: Number(r.rev), name: r.name, color: r.color, deleted: !!r.deleted,
});

function checkNote(n: Note) {
  if (!ID.test(n.id)) throw new BadRequest(`bad note id ${n.id}`);
  if (!Array.isArray(n.doc) || n.doc.some((l) => typeof l?.t !== "string")) throw new BadRequest(`note ${n.id}: bad doc`);
  if (!Array.isArray(n.tags)) throw new BadRequest(`note ${n.id}: bad tags`);
  if (![n.createdAt, n.modifiedAt].every(Number.isFinite)) throw new BadRequest(`note ${n.id}: bad dates`);
  if (typeof n.title !== "string" || n.title.length > 500) throw new BadRequest(`note ${n.id}: bad title`);
}

const content = (n: Note) => JSON.stringify([n.title, n.doc]);

/** Same id every time the same edit is refused, so a retried push makes one copy, not two. */
function copyId(n: Note): string {
  const h = createHash("sha256").update(`${n.id}\n${n.rev}\n${content(n)}`).digest("hex");
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20, 32)}`;
}

async function write(c: PoolConnection, n: Note, rev: number) {
  // A purged note keeps only its id, so every device learns to drop it.
  const gone = !!n.purged;
  await c.query(
    `REPLACE INTO notes (id, rev, title, doc, folder_id, favorite, color, tags, created_at, modified_at, deleted_at, purged, pack)
     VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)`,
    [n.id, rev, gone ? "" : n.title, gone ? "[]" : JSON.stringify(n.doc), n.folderId ?? null, n.favorite ? 1 : 0,
      n.color ?? "", JSON.stringify(gone ? [] : n.tags), n.createdAt, n.modifiedAt, n.deletedAt ?? null, gone ? 1 : 0, n.pack && !gone ? 1 : 0],
  );
}

/**
 * Take the client's edits, then answer with everything newer than `since`.
 *
 * An edit is accepted when it was made from the revision the server holds. When
 * it was not — the note changed elsewhere meanwhile — the text on the server
 * stays and the client's text is kept beside it as a second note. Nothing typed
 * is ever overwritten. If only the flags differ (favourite, folder, trash…) there
 * is no text to lose, so the newest flags simply win.
 */
export async function sync(req: SyncRequest): Promise<SyncReply> {
  const since = Number(req.since) || 0;
  const pushed = req.notes ?? [];
  const folders = req.folders ?? [];
  pushed.forEach(checkNote);
  for (const f of folders) if (!ID.test(f.id) || !f.name?.trim()) throw new BadRequest("bad folder");

  let changed = false;
  const reply = await tx(async (c) => {
    // Locking the counter serialises writers, so revisions become visible in order
    // and a reader can never skip one that commits late.
    const [[m]] = await c.query<RowDataPacket[]>("SELECT rev FROM meta WHERE id = 1 FOR UPDATE");
    const before = Number(m.rev);
    let rev = before;

    const cutoff = Date.now() - TRASH_DAYS * 86_400_000;
    const [old] = await c.query<RowDataPacket[]>(
      "SELECT * FROM notes WHERE purged = 0 AND deleted_at IS NOT NULL AND deleted_at < ?", [cutoff]);
    for (const r of old) await write(c, { ...toNote(r), purged: true }, ++rev);

    for (const f of folders)
      await c.query("REPLACE INTO folders (id, rev, name, color, deleted) VALUES (?,?,?,?,?)",
        [f.id, ++rev, f.name.trim().slice(0, 200), f.color ?? "", f.deleted ? 1 : 0]);

    for (const sent of pushed) {
      const [rows] = await c.query<RowDataPacket[]>("SELECT * FROM notes WHERE id = ?", [sent.id]);
      const mine = rows[0] ? toNote(rows[0]) : null;
      // A client from before packing lists doesn't send the flag, and must not clear it.
      const n = { ...sent, pack: sent.pack ?? mine?.pack ?? false };
      if (!mine || mine.rev === n.rev || (content(mine) === content(n) && !mine.purged)) {
        await write(c, n, ++rev);
        continue;
      }
      if (n.purged) {
        // Emptied from the trash there, edited here since: the edit survives.
        await write(c, mine, ++rev);
        continue;
      }
      const id = copyId(n);
      const [had] = await c.query<RowDataPacket[]>("SELECT id FROM notes WHERE id = ?", [id]);
      if (!had.length)
        await write(c, { ...n, id, title: `${n.title || "Note"} (other version)`.slice(0, 500) }, ++rev);
      // Re-stamped so the client that lost gets the surviving text in this reply.
      await write(c, mine, ++rev);
    }
    if (rev !== before) {
      await c.query("UPDATE meta SET rev = ? WHERE id = 1", [rev]);
      changed = true;
    }

    const [ns] = await c.query<RowDataPacket[]>("SELECT * FROM notes WHERE rev > ? ORDER BY rev LIMIT ?", [since, PAGE + 1]);
    const [fs] = await c.query<RowDataPacket[]>("SELECT * FROM folders WHERE rev > ? ORDER BY rev", [since]);
    const more = ns.length > PAGE;
    const notes = ns.slice(0, PAGE).map(toNote);
    // Mid-way, `rev` stops at the last note sent. Folders beyond it are sent again; that is harmless.
    return { ok: true as const, rev: more ? notes[notes.length - 1].rev : rev, more, notes, folders: fs.map(toFolder) };
  });
  if (changed) for (const w of [...waiters]) w();
  return reply;
}

export async function currentRev(): Promise<number> {
  return tx(async (c) => {
    const [[m]] = await c.query<RowDataPacket[]>("SELECT rev FROM meta WHERE id = 1");
    return Number(m.rev);
  });
}

/** Resolves when anything newer than `since` exists, or after `ms`. */
export async function waitForChange(since: number, ms: number, signal: AbortSignal): Promise<number> {
  let wake = () => {};
  const woken = new Promise<void>((r) => (wake = r));
  // Listening starts before the check, so a change landing between the two is not missed.
  waiters.add(wake);
  const timer = setTimeout(wake, ms);
  signal.addEventListener("abort", wake);
  try {
    const now = await currentRev();
    if (now > since) return now;
    await woken;
    return signal.aborted ? since : await currentRev();
  } finally {
    clearTimeout(timer);
    signal.removeEventListener("abort", wake);
    waiters.delete(wake);
  }
}

