import type { Doc, Line, Mark, Note } from "./model";

/**
 * A note seen as a packing list. Nothing is converted: every line that isn't a heading is a
 * thing to take, and its line kind says where it is. The phone has the same rules in
 * Packing.kt, because it packs with no network; test/packing-cases.json holds both to them.
 *
 *   done = in the car · buy = to buy · anything else = still to pack
 *   A heading, or a line ending in ":", starts a job. Under "לקנות:" a line is to buy until it's bought.
 *   A leading * keeps its place in the text and shows as "don't forget".
 */
export type Where = "pack" | "in" | "buy";
export type Item = { i: number; name: string; where: Where; star: boolean; same: string; also: string[] };
export type Section = { head: number; name: string; buy: boolean; end: number; items: Item[] };
export type Filter = "all" | Where | "star";

const LEAD = /^[\s*!?\-•]+/;
const FINALS: Record<string, string> = { "ם": "מ", "ן": "נ", "ץ": "צ", "ף": "פ", "ך": "כ" };
const clean = (t: string) => t.replace(LEAD, "").replace(/[\s.,;:]+$/, "").replace(/\s+/g, " ").toLowerCase();
const starred = (t: string) => (t.match(LEAD)?.[0] ?? "").includes("*");
const isHead = (l: Line) => l.k === "h1" || l.k === "h2" || l.k === "h3" || l.t.trim().endsWith(":");
const BUY = /^(לקנות|קניות|לרכוש|to buy|buy)/;

/** One thing however it was written: "2 חבלים" and "חבל" are both a rope. */
export const stem = (t: string) =>
  clean(t).replace(/^\d+\s+/, "").split(" ").map((w) => {
    const s = w.replace(/[םןץףך]/g, (c) => FINALS[c]);
    return s.length > 4 && /(ות|ימ)$/.test(s) ? s.slice(0, -2) : s.length > 3 && s.endsWith("ה") ? s.slice(0, -1) : s;
  }).join(" ");

export function sections(doc: Doc): Section[] {
  const out: Section[] = [{ head: -1, name: "", buy: false, end: 0, items: [] }];
  let buying = false;
  doc.forEach((l, i) => {
    if (l.k === "img" || !l.t.trim()) return;
    if (isHead(l)) {
      const name = l.t.trim().replace(/\s*:$/, "");
      buying = BUY.test(clean(l.t));
      out.push({ head: i, name, buy: buying, end: i + 1, items: [] });
      return;
    }
    const s = out[out.length - 1];
    s.end = i + 1;
    if (!clean(l.t)) return;
    const where: Where = l.k === "done" ? "in" : l.k === "buy" ? "buy" : l.k === "todo" || !buying ? "pack" : "buy";
    s.items.push({ i, name: l.t.replace(LEAD, "").trim(), where, star: starred(l.t), same: clean(l.t), also: [] });
  });
  // A thing needed at two jobs is one thing: each row names the other jobs.
  for (const s of out) for (const it of s.items)
    it.also = [...new Set(out.filter((o) => o !== s && o.name && o.items.some((x) => x.same === it.same)).map((o) => o.name))];
  return out.filter((s) => s.head >= 0 || s.items.length > 0);
}

/** How many different things there are, and where. */
export function tally(list: Section[]) {
  const at = new Map<string, Where>();
  for (const s of list) for (const it of s.items) if (!at.has(it.same) || at.get(it.same) === "in") at.set(it.same, it.where);
  const n = { total: at.size, pack: 0, in: 0, buy: 0, star: new Set(list.flatMap((s) => s.items.filter((x) => x.star).map((x) => x.same))).size };
  for (const w of at.values()) n[w]++;
  return n;
}

export const fits = (it: Item, f: Filter) => f === "all" || (f === "star" ? it.star : it.where === f);

const KIND: Record<Where, string> = { pack: "todo", in: "done", buy: "buy" };
/** Everywhere the same thing is listed, it is in the same place. */
export function put(doc: Doc, i: number, where: Where): Doc {
  const same = clean(doc[i].t);
  return doc.map((l) => (l.k !== "img" && !isHead(l) && clean(l.t) === same ? { ...l, k: KIND[where] } : l));
}
/** What a tap does: bought, then packed, then out again. */
export const next = (w: Where): Where => (w === "pack" ? "in" : "pack");

/** Going home, or the next trip: everything is out of the car again. */
export const unpackAll = (doc: Doc): Doc => doc.map((l) => (l.k === "done" ? { ...l, k: "todo" } : l));

export function setStar(doc: Doc, i: number, on: boolean): Doc {
  return doc.map((l, at) => {
    if (at !== i || starred(l.t) === on) return l;
    const lead = l.t.match(LEAD)?.[0] ?? "";
    const head = on ? `*${lead}` : lead.replace(/\*/g, "");
    const by = head.length - lead.length;
    const t = head + l.t.slice(lead.length);
    const m = l.m?.map(([a, b, ...r]) => [Math.max(0, a + by), Math.max(0, b + by), ...r] as Mark).filter((x) => x[0] < x[1]);
    return { ...l, t, ...(m ? { m } : {}) };
  });
}

export const rename = (doc: Doc, i: number, name: string): Doc =>
  doc.map((l, at) => {
    if (at !== i) return l;
    const line = { ...l, t: (l.t.match(LEAD)?.[0] ?? "") + name };
    delete line.m; // its styles were on the old letters
    return line;
  });

export function remove(doc: Doc, i: number): Doc {
  const left = doc.filter((_, at) => at !== i);
  return left.length ? left : [{ t: "" }];
}

/** At the end of the job whose heading is line `head` (-1: before any heading). */
export function add(doc: Doc, head: number, name: string): Doc {
  const at = sections(doc).find((s) => s.head === head)?.end ?? 0;
  const rest = doc.every((l) => !l.t.trim() && l.k !== "img") ? [] : doc;
  return [...rest.slice(0, at), { t: name }, ...rest.slice(at)];
}
export function addJob(doc: Doc, name: string): Doc {
  const line = { t: `${name.replace(/[\s:]+$/, "")}:`, k: "h3" };
  return doc.every((l) => !l.t.trim() && l.k !== "img") ? [line] : [...doc, line];
}

// ---- what he usually takes

/** A past note's things, if it reads like a list: mostly short lines, no phone numbers or links. */
const cache = new WeakMap<Doc, Map<string, string> | null>();
function things(doc: Doc): Map<string, string> | null {
  const had = cache.get(doc);
  if (had !== undefined) return had;
  const lines = doc.filter((l) => l.k !== "img" && l.t.trim() && !isHead(l)).map((l) => l.t.replace(LEAD, "").trim()).filter(Boolean);
  const short = lines.filter((t) => t.length <= 26 && t.split(/\s+/).length <= 4 && !/\d{6}|https?:|www\./.test(t));
  const found = lines.length < 4 || short.length < lines.length * 0.75 ? null : new Map(short.map((t) => [stem(t), t.replace(/^\d+\s+/, "")]));
  cache.set(doc, found);
  return found;
}

const DAY = 86_400_000;
const within = (a: string, b: string) => { const w = b.split(" "); return a.split(" ").every((x) => w.includes(x)); };

/** Things on two or more of his other packing lists that this one lacks, most usual first. */
export function usual(note: Note, notes: Iterable<Note>, now: number, limit = 12): { name: string; lists: number }[] {
  const here = [...new Set(sections(note.doc).flatMap((s) => s.items.map((it) => stem(it.name))))];
  const others = [...notes].filter((n) => n.id !== note.id && !n.purged && !n.deletedAt)
    .flatMap((n) => { const t = things(n.doc); return t ? [{ n, t }] : []; });
  // A packing list is one that shares things with this one, or with a note marked as one.
  const known = new Set([...here, ...others.filter((o) => o.n.pack).flatMap((o) => [...o.t.keys()])]);
  const seen = new Map<string, { name: string; lists: number; score: number; at: number }>();
  for (const { n, t } of others) {
    let shared = 0;
    for (const k of t.keys()) if (known.has(k)) shared++;
    if (!n.pack && shared < 2) continue;
    const weight = 0.5 ** (Math.max(0, now - n.modifiedAt) / (365 * DAY));
    for (const [k, name] of t) {
      const was = seen.get(k);
      if (!was) seen.set(k, { name, lists: 1, score: weight, at: n.modifiedAt });
      else {
        was.lists++;
        was.score += weight;
        if (n.modifiedAt > was.at) { was.name = name; was.at = n.modifiedAt; }
      }
    }
  }
  const taken = [...here];
  const out: { name: string; lists: number }[] = [];
  const ranked = [...seen].filter(([, v]) => v.lists >= 2).sort(([a, x], [b, y]) => y.score - x.score || (a < b ? -1 : 1));
  for (const [k, v] of ranked) {
    if (out.length === limit) break;
    if (taken.some((x) => within(k, x) || within(x, k))) continue;
    taken.push(k);
    out.push({ name: v.name, lists: v.lists });
  }
  return out;
}
