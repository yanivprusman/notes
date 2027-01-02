"use client";
import { useSyncExternalStore } from "react";
import { plain, type Folder, type Note, type SyncReply } from "./model";

/**
 * Every note, in memory, kept level with the server.
 *
 * An edit shows at once, is written to this browser's own storage, and is pushed
 * straight away; it leaves that storage only when the server has it. So closing
 * the window, or the server being down, never loses what was typed.
 */
const UNSENT = "notes.unsent.v1";

export type State = { notes: Map<string, Note>; folders: Map<string, Folder>; ready: boolean; error: string };

let state: State = { notes: new Map(), folders: new Map(), ready: false, error: "" };
let rev = 0;
const dirty = new Set<string>();
const dirtyFolders = new Set<string>();
const text = new WeakMap<Note, string>();
const listeners = new Set<() => void>();

function emit(patch: Partial<State> = {}) {
  state = { ...state, ...patch };
  for (const l of listeners) l();
}

export const useNotes = () =>
  useSyncExternalStore((l) => (listeners.add(l), () => listeners.delete(l)), () => state, () => state);

export const noteText = (n: Note) => {
  let t = text.get(n);
  if (t === undefined) text.set(n, (t = plain(n.doc)));
  return t;
};

function keepUnsent() {
  const notes = [...dirty].map((id) => state.notes.get(id)).filter(Boolean);
  const folders = [...dirtyFolders].map((id) => state.folders.get(id)).filter(Boolean);
  if (notes.length || folders.length) localStorage.setItem(UNSENT, JSON.stringify({ notes, folders }));
  else localStorage.removeItem(UNSENT);
}

export function putNotes(list: Note[]) {
  const notes = new Map(state.notes);
  for (const n of list) {
    // Always from the revision held now: the caller's copy may predate a sync.
    notes.set(n.id, { ...n, rev: state.notes.get(n.id)?.rev ?? 0 });
    dirty.add(n.id);
  }
  emit({ notes });
  keepUnsent();
  void sync();
}

export function putFolder(f: Folder) {
  const folders = new Map(state.folders);
  folders.set(f.id, f);
  dirtyFolders.add(f.id);
  emit({ folders });
  keepUnsent();
  void sync();
}

let running = false;
let again = false;

async function post(body: unknown): Promise<SyncReply> {
  const res = await fetch("/api/sync", {
    method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  });
  if (res.status === 401) window.location.replace("/signin");
  const reply = await res.json().catch(() => null);
  if (!res.ok || !reply?.ok) throw new Error(reply?.error ?? `HTTP ${res.status}`);
  return reply;
}

export async function sync(): Promise<void> {
  if (running) {
    again = true;
    return;
  }
  running = true;
  try {
    do {
      again = false;
      let more = true;
      while (more) {
        const sent = [...dirty].slice(0, 100).map((id) => state.notes.get(id)!);
        const sentFolders = [...dirtyFolders].map((id) => state.folders.get(id)!);
        const reply = await post({ since: rev, notes: sent, folders: sentFolders });
        const notes = new Map(state.notes);
        const folders = new Map(state.folders);
        const pushed = new Map(sent.map((n) => [n.id, n]));
        for (const n of sent) if (notes.get(n.id) === n) dirty.delete(n.id);
        for (const f of sentFolders) if (folders.get(f.id) === f) dirtyFolders.delete(f.id);
        for (const n of reply.notes) {
          const mine = notes.get(n.id);
          if (mine && dirty.has(n.id)) {
            // Typed on while this was in flight. If the server took what was sent, carry on from there;
            // otherwise the old revision stays and the server keeps both texts on the next push.
            const was = pushed.get(n.id);
            if (was && JSON.stringify([was.title, was.doc]) === JSON.stringify([n.title, n.doc]))
              notes.set(n.id, { ...mine, rev: n.rev });
          } else if (n.purged) notes.delete(n.id);
          else notes.set(n.id, n);
        }
        for (const f of reply.folders) {
          if (dirtyFolders.has(f.id)) continue;
          if (f.deleted) folders.delete(f.id);
          else folders.set(f.id, f);
        }
        rev = reply.rev;
        more = reply.more || dirty.size > 0 || dirtyFolders.size > 0;
        emit({ notes, folders, error: "", ready: state.ready || !reply.more });
        keepUnsent();
      }
    } while (again);
  } catch (e) {
    emit({ error: e instanceof Error ? e.message : String(e) });
  } finally {
    running = false;
  }
}

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));
let started = false;

export async function start() {
  if (started) return;
  started = true;
  const kept = JSON.parse(localStorage.getItem(UNSENT) ?? "null") as { notes: Note[]; folders: Folder[] } | null;
  if (kept) {
    for (const n of kept.notes) dirty.add(n.id);
    for (const f of kept.folders) dirtyFolders.add(f.id);
    emit({ notes: new Map(kept.notes.map((n) => [n.id, n])), folders: new Map(kept.folders.map((f) => [f.id, f])) });
  }
  for (;;) {
    await sync();
    if (state.error) {
      await sleep(4000);
      continue;
    }
    try {
      const res = await fetch(`/api/wait?since=${rev}`);
      if (!res.ok) await sleep(4000);
    } catch {
      await sleep(4000);
    }
  }
}

export function newNote(folderId: string | null): Note {
  const now = Date.now();
  return { id: crypto.randomUUID(), rev: 0, title: "", doc: [{ t: "" }], folderId, favorite: false, color: "", tags: [], createdAt: now, modifiedAt: now, deletedAt: null, purged: false, pack: false };
}
export const isBlank = (n: Note) => !n.title.trim() && n.doc.every((l) => !l.t.trim() && l.k !== "img");
