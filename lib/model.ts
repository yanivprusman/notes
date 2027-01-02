/**
 * The note format, shared by the server, the desktop page and (as the same JSON)
 * the phone: a list of lines. A line has a kind and marks over [start, end).
 *   k: "" body · h1 h2 h3 · todo / done · buy · ul · ol · img (src = image id)
 *   m: [start, end, type, value?] with type b i u s c(text colour) h(highlight) z(size)
 */
export type Mark = [number, number, string, string?];
export type Line = { t: string; k?: string; a?: string; m?: Mark[]; src?: string };
export type Doc = Line[];

export type Note = {
  id: string;
  rev: number;
  title: string;
  doc: Doc;
  folderId: string | null;
  favorite: boolean;
  color: string;
  tags: string[];
  createdAt: number;
  modifiedAt: number;
  deletedAt: number | null;
  purged: boolean;
  /** Opens as a packing list (lib/packing.ts). */
  pack: boolean;
};
export type Folder = { id: string; rev: number; name: string; color: string; deleted: boolean };

/** `since` is the last revision the client has; rev on a pushed note is the revision it was edited from. */
export type SyncRequest = { since: number; notes?: Note[]; folders?: Folder[] };
export type SyncReply = {
  ok: true;
  rev: number;
  more: boolean;
  notes: Note[];
  folders: Folder[];
};

/** A note in the trash is emptied after this long, as in Samsung Notes. */
export const TRASH_DAYS = 30;

export const plain = (doc: Doc) => doc.map((l) => l.t).join("\n");
