import type { Note } from "./model";

export type View = "large" | "small" | "list" | "simple";
export type Sort = "created-asc" | "created-desc" | "modified-asc" | "modified-desc" | "name-asc" | "name-desc";
export type Prefs = { view: View; sort: Sort; group: boolean; pin: boolean };
export const DEFAULT_PREFS: Prefs = { view: "large", sort: "modified-desc", group: true, pin: false };

export const VIEWS: [View, string][] = [["large", "Grid (large)"], ["small", "Grid (small)"], ["list", "List"], ["simple", "Simple list"]];
export const SORTS: [Sort, string][] = [
  ["created-asc", "Date created (ascending)"], ["created-desc", "Date created (descending)"],
  ["modified-asc", "Date modified (ascending)"], ["modified-desc", "Date modified (descending)"],
  ["name-asc", "Name (A to Z)"], ["name-desc", "Name (Z to A)"],
];
/** The drawer entry that gathers the notes with this word in their title. */
export const SUMMARY = "תמצית";

/** Page colours a note can have; the value is a name, so each device draws it for its own theme. */
export const COLORS = ["", "red", "orange", "yellow", "green", "blue", "purple", "gray"];

/** An untitled note is called what Samsung Notes calls it: "Text note 12/30". */
export function titleOf(n: Note): string {
  if (n.title.trim()) return n.title;
  const d = new Date(n.createdAt);
  return `Text note ${d.getMonth() + 1}/${d.getDate()}`;
}

const day = (t: number) => new Date(t).setHours(0, 0, 0, 0);
const pad = (n: number) => String(n).padStart(2, "0");

export function stamp(t: number, now = Date.now()): string {
  const d = new Date(t);
  if (day(t) === day(now)) return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
  const md = d.toLocaleDateString("en-US", { month: "short", day: "numeric" });
  return d.getFullYear() === new Date(now).getFullYear() ? md : `${md}, ${d.getFullYear()}`;
}

/** Today · This week (from Sunday) · This month · then a heading per month. */
export function groupOf(t: number, now = Date.now()): string {
  const today = new Date(day(now));
  if (day(t) === today.getTime()) return "Today";
  const sunday = new Date(today);
  sunday.setDate(today.getDate() - today.getDay());
  if (t >= sunday.getTime() && t < now) return "This week";
  const d = new Date(t);
  if (d.getFullYear() === today.getFullYear() && d.getMonth() === today.getMonth()) return "This month";
  return d.toLocaleDateString("en-US", { month: "long", year: "numeric" });
}

export function arrange(notes: Note[], p: Prefs): { head: string; notes: Note[] }[] {
  const [key, dir] = p.sort.split("-");
  const sign = dir === "asc" ? 1 : -1;
  const names = new Intl.Collator(["he", "en"], { numeric: true });
  const at = (n: Note) => (key === "created" ? n.createdAt : n.modifiedAt);
  const sorted = [...notes].sort((a, b) =>
    sign * (key === "name" ? names.compare(titleOf(a), titleOf(b)) : at(a) - at(b)) || (a.id < b.id ? -1 : 1));
  const out: { head: string; notes: Note[] }[] = [];
  const pinned = p.pin ? sorted.filter((n) => n.favorite) : [];
  if (pinned.length) out.push({ head: "Favorites", notes: pinned });
  for (const n of p.pin ? sorted.filter((x) => !x.favorite) : sorted) {
    const head = p.group && key !== "name" ? groupOf(at(n)) : "";
    if (out.at(-1)?.head !== head || (pinned.length && out.length === 1)) out.push({ head, notes: [] });
    out.at(-1)!.notes.push(n);
  }
  return out;
}
