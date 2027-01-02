// The packing rules. packing-cases.json is also read by the phone's PackingTest.kt, so the two can't drift.
//   node --test test/packing.test.mjs
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import * as P from "../lib/packing.ts";

const cases = JSON.parse(readFileSync(new URL("./packing-cases.json", import.meta.url), "utf8"));
const run = { put: P.put, unpackAll: P.unpackAll, setStar: P.setStar, rename: P.rename, remove: P.remove, add: P.add, addJob: P.addJob };

for (const c of cases.lists) test(c.name, () => {
  const s = P.sections(c.doc);
  assert.deepEqual(s.map((x) => [x.name, ...x.items.map((i) => [i.name, i.where, i.star, i.also.join("|")])]), c.sections);
  assert.deepEqual(P.tally(s), c.tally);
});
for (const c of cases.edits) test(c.name, () => assert.deepEqual(run[c.do](c.doc, ...c.args), c.gives));
test("the same thing however it is written", () => {
  for (const [a, b] of cases.same) assert.equal(P.stem(a), P.stem(b), `${a} / ${b}`);
  for (const [a, b] of cases.different) assert.notEqual(P.stem(a), P.stem(b), `${a} / ${b}`);
});
test("what he usually takes", () => {
  const now = 1_800_000_000_000;
  const note = (n, i) => ({ id: String(i), pack: false, purged: false, deletedAt: null, ...n, modifiedAt: now - n.daysAgo * 86_400_000, doc: n.things.map((t) => ({ t })) });
  const [mine, ...rest] = cases.usual.notes.map(note);
  assert.deepEqual(P.usual(mine, [mine, ...rest], now), cases.usual.gives);
});
