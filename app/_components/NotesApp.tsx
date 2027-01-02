"use client";
import { useEffect, useMemo, useRef, useState } from "react";
import type { Folder, Note } from "@/lib/model";
import { isBlank, newNote, noteText, putFolder, putNotes, start, useNotes } from "@/lib/store";
import { arrange, DEFAULT_PREFS, SORTS, SUMMARY, stamp, titleOf, VIEWS, type Prefs } from "@/lib/view";
import Editor from "./Editor";
import Icon from "./icons";
import { Ask, Dialog, IconButton, Menu } from "./ui";

/** all · fav · packing · summary (תמצית in the title) · trash · none (no folder) · or a folder id */
type Place = string;
const PREFS = "notes.prefs.v1";
const RECENT = "notes.recent.v1";
const STEP = 80;

function load<T>(key: string, or: T): T {
  if (typeof window === "undefined") return or;
  const raw = localStorage.getItem(key);
  return raw ? (JSON.parse(raw) as T) : or;
}

const SIGNS: Record<string, string> = { todo: "☐ ", done: "☑ ", buy: "🛒 ", ul: "• " };

/** The words found, marked, with a little of what comes before them. */
function Found({ text, q }: { text: string; q: string }) {
  const at = text.toLowerCase().indexOf(q.toLowerCase());
  if (at < 0) return <>{text.slice(0, 400)}</>;
  const from = Math.max(0, at - 60);
  return <>{from > 0 && "…"}{text.slice(from, at)}<mark>{text.slice(at, at + q.length)}</mark>{text.slice(at + q.length, at + 340)}</>;
}

function Card({ n, q, selected, selecting, onOpen, onPick }: {
  n: Note; q: string; selected: boolean; selecting: boolean; onOpen: () => void; onPick: (range: boolean) => void;
}) {
  const text = q ? noteText(n) : n.doc.slice(0, 14).map((l) => (SIGNS[l.k ?? ""] ?? "") + l.t).join("\n");
  const pic = n.doc.find((l) => l.k === "img");
  return (
    <article className={`card${selected ? " picked" : ""}`}>
      <button type="button" data-id="note-card" className="card-main" aria-pressed={selecting ? selected : undefined}
        onClick={(e) => (selecting || e.ctrlKey || e.shiftKey ? onPick(e.shiftKey) : onOpen())}
        onContextMenu={(e) => { e.preventDefault(); onPick(false); }}>
        <span className={`face page-${n.color || "plain"}`}>
          {/* eslint-disable-next-line @next/next/no-img-element -- private, authenticated bytes */}
          {pic && <img src={`/api/images/${pic.src}`} alt="" loading="lazy" />}
          <span className="snip" dir="auto"><Found text={text.trim()} q={q} /></span>
        </span>
        <span className="name" dir="auto">{n.favorite && <Icon name="star" size={14} fill />}<Found text={titleOf(n)} q={q} /></span>
        <span className="when">{stamp(n.modifiedAt)}</span>
      </button>
      {selecting && <span className={`tick${selected ? " on" : ""}`}>{selected && <Icon name="check" size={16} />}</span>}
    </article>
  );
}

export default function NotesApp() {
  const { notes, folders, ready, error } = useNotes();
  const [place, setPlace] = useState<Place>("all");
  const [prefs, setPrefs] = useState<Prefs>(DEFAULT_PREFS);
  const [open, setOpen] = useState<Note | null>(null);
  const [searching, setSearching] = useState(false);
  const [q, setQ] = useState("");
  const [recent, setRecent] = useState<string[]>([]);
  const [picked, setPicked] = useState<Set<string>>(new Set());
  const [selecting, setSelecting] = useState(false);
  const [limit, setLimit] = useState(STEP);
  const [moving, setMoving] = useState<Note[] | null>(null);
  const [naming, setNaming] = useState<Folder | "new" | null>(null);
  const [sorting, setSorting] = useState(false);
  const [emptying, setEmptying] = useState(false);
  const lastPick = useRef("");
  const scroller = useRef<HTMLDivElement>(null);
  const tail = useRef<HTMLDivElement>(null);

  useEffect(() => {
    // Saved choices are read after the first paint: the server has no way to know them.
    // eslint-disable-next-line react-hooks/set-state-in-effect
    setPrefs({ ...DEFAULT_PREFS, ...load(PREFS, {}) });
    setRecent(load(RECENT, []));
    void start();
  }, []);
  const change = (p: Partial<Prefs>) => setPrefs((old) => {
    const next = { ...old, ...p };
    localStorage.setItem(PREFS, JSON.stringify(next));
    return next;
  });

  const all = useMemo(() => [...notes.values()], [notes]);
  const count = useMemo(() => {
    const c: Record<string, number> = { all: 0, fav: 0, packing: 0, summary: 0, trash: 0, none: 0 };
    for (const n of all) {
      if (n.purged) continue;
      if (n.deletedAt) { c.trash++; continue; }
      c.all++;
      if (n.favorite) c.fav++;
      if (n.pack) c.packing++;
      if (n.title.includes(SUMMARY)) c.summary++;
      const f = n.folderId && folders.has(n.folderId) ? n.folderId : "none";
      c[f] = (c[f] ?? 0) + 1;
    }
    return c;
  }, [all, folders]);

  const words = q.trim();
  const shown = useMemo(() => {
    const low = words.toLowerCase();
    return arrange(all.filter((n) => {
      if (n.purged || !!n.deletedAt !== (place === "trash")) return false;
      if (searching && low) return [titleOf(n), noteText(n), ...n.tags.map((t) => `#${t}`)].some((t) => t.toLowerCase().includes(low));
      if (place === "all" || place === "trash") return true;
      if (place === "fav") return n.favorite;
      if (place === "packing") return n.pack;
      if (place === "summary") return n.title.includes(SUMMARY);
      if (place === "none") return !n.folderId || !folders.has(n.folderId);
      return n.folderId === place;
    }), prefs);
  }, [all, folders, place, prefs, searching, words]);
  const total = shown.reduce((s, g) => s + g.notes.length, 0);
  const flat = useMemo(() => shown.flatMap((g) => g.notes), [shown]);

  // 4,000+ notes: draw a screenful, and more as the end comes into view.
  useEffect(() => {
    const el = tail.current;
    if (!el) return;
    const io = new IntersectionObserver((e) => e[0].isIntersecting && setLimit((l) => l + STEP), { root: scroller.current, rootMargin: "800px" });
    io.observe(el);
    return () => io.disconnect();
  }, [limit, total, open]);
  const reset = () => { setLimit(STEP); scroller.current?.scrollTo(0, 0); };

  const go = (p: Place) => { setPlace(p); setOpen(null); setSearching(false); setQ(""); stopPicking(); reset(); };
  const stopPicking = () => { setSelecting(false); setPicked(new Set()); };
  const create = () => setOpen({ ...newNote(folders.has(place) ? place : null), pack: place === "packing" });
  const remember = () => {
    if (!words) return;
    const next = [words, ...recent.filter((r) => r !== words)].slice(0, 10);
    setRecent(next);
    localStorage.setItem(RECENT, JSON.stringify(next));
  };
  const pick = (n: Note, range: boolean) => {
    setSelecting(true);
    setPicked((old) => {
      const next = new Set(old);
      const a = flat.findIndex((x) => x.id === lastPick.current);
      const b = flat.findIndex((x) => x.id === n.id);
      if (range && a >= 0) for (const x of flat.slice(Math.min(a, b), Math.max(a, b) + 1)) next.add(x.id);
      else if (!next.delete(n.id)) next.add(n.id);
      return next;
    });
    lastPick.current = n.id;
  };
  const chosen = () => [...picked].map((id) => notes.get(id)).filter((n): n is Note => !!n);
  const apply = (p: Partial<Note>) => { putNotes(chosen().map((n) => ({ ...n, ...p }))); stopPicking(); };
  const move = (folderId: string | null) => { putNotes(moving!.map((n) => ({ ...n, folderId }))); setMoving(null); stopPicking(); };
  const dropFolder = (f: Folder) => {
    // Its notes stay, without a folder: deleting a folder never deletes a note.
    putNotes(all.filter((n) => n.folderId === f.id).map((n) => ({ ...n, folderId: null })));
    putFolder({ ...f, deleted: true });
    if (place === f.id) go("all");
  };

  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      const typing = (e.target as HTMLElement).closest?.("input, [contenteditable=true]");
      if (e.altKey && e.code === "KeyN") { e.preventDefault(); create(); }
      else if ((e.ctrlKey && e.code === "KeyF" && !open) || (e.key === "/" && !typing && !open)) { e.preventDefault(); setSearching(true); }
      else if (e.key === "Escape" && !document.querySelector("dialog[open]")) {
        if (open) document.querySelector<HTMLElement>("[data-id=close-note]")?.click();
        else if (selecting) stopPicking();
        else if (searching) { setSearching(false); setQ(""); }
      } else if (selecting && !typing && e.key === "Delete" && place !== "trash") apply({ deletedAt: Date.now() });
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  });

  const live = [...folders.values()].filter((f) => !f.deleted).sort((a, b) => a.name.localeCompare(b.name));
  const names: Record<string, string> = { all: "All notes", fav: "Favorites", packing: "Packing lists", summary: SUMMARY, trash: "Trash", none: "Uncategorized" };
  const heading = names[place] ?? folders.get(place)?.name ?? "All notes";
  const row = (id: Place, icon: string, label: string, sub = false) => (
    <button key={id} type="button" data-id={sub ? "open-folder" : `open-${id}`} className={`place${sub ? " sub" : ""}`} aria-current={place === id && !searching}
      {...(place === id ? { "data-active-tab": label } : {})} onClick={() => go(id)}>
      <Icon name={icon} size={21} /><span><bdi>{label}</bdi></span><small>{count[id] || ""}</small>
    </button>);

  // How many of each group fit under the current limit.
  const cut: typeof shown = [];
  for (let left = limit, i = 0; i < shown.length && left > 0; i++) {
    cut.push({ head: shown[i].head, notes: shown[i].notes.slice(0, left) });
    left -= shown[i].notes.length;
  }

  return (
    <div className="app">
      <nav className="side" data-id="drawer">
        <button type="button" data-id="create-note" className="create" onClick={create} title="New note (Alt+N)"><Icon name="plus" size={20} />New note</button>
        {row("all", "notes", "All notes")}{row("fav", "star", "Favorites")}{row("packing", "bag", "Packing lists")}{row("summary", "filter", SUMMARY)}{row("trash", "trash", "Trash")}
        <hr />
        {row("none", "folder", "Uncategorized")}
        {live.map((f) => (
          <div className="folder" key={f.id}>{row(f.id, "folder", f.name, true)}
            <Menu id="folder-more" label={`Options for ${f.name}`} trigger={<Icon name="more" size={18} />} items={[
              { id: "rename-folder", label: "Rename", run: () => setNaming(f) },
              { id: "delete-folder", label: "Delete folder, keep notes", run: () => dropFolder(f) }]} />
          </div>))}
        <button type="button" data-id="create-folder" className="pill" onClick={() => setNaming("new")}>Create folder</button>
        {error && <p className="offline" role="status">Not synced: {error}. Your changes are kept here and will be sent.</p>}
      </nav>
      <main className="main" hidden={!!open}>
        <header className="bar">
          {selecting ? (
            <>
              <button type="button" data-id="select-all" className="tbtn" onClick={() => setPicked(picked.size === total ? new Set() : new Set(flat.map((n) => n.id)))}>All</button>
              <h1>{picked.size} selected</h1>
              {place === "trash" ? (
                <>
                  <IconButton id="restore-selected" icon="restore" label="Restore" disabled={!picked.size} onClick={() => apply({ deletedAt: null })} />
                  <IconButton id="purge-selected" icon="trash" label="Delete permanently" disabled={!picked.size} onClick={() => setEmptying(true)} />
                </>
              ) : (
                <>
                  <IconButton id="move-selected" icon="move" label="Move" disabled={!picked.size} onClick={() => setMoving(chosen())} />
                  <IconButton id="favorite-selected" icon="star" label="Add to favorites" disabled={!picked.size} onClick={() => apply({ favorite: true })} />
                  <IconButton id="delete-selected" icon="trash" label="Delete" disabled={!picked.size} onClick={() => apply({ deletedAt: Date.now() })} />
                </>)}
              <button type="button" data-id="cancel-selection" className="tbtn" onClick={stopPicking}>Cancel</button>
            </>
          ) : searching ? (
            <>
              <IconButton id="close-search" icon="back" label="Close search" onClick={() => { setSearching(false); setQ(""); }} />
              <input data-id="search-notes" className="title" dir="auto" autoFocus placeholder="Search" value={q}
                onChange={(e) => { setQ(e.target.value); reset(); }} onKeyDown={(e) => e.key === "Enter" && remember()} onBlur={remember} />
              {words && <small className="found">{total} found</small>}
            </>
          ) : (
            <>
              <h1><bdi>{heading}</bdi><small>{ready ? `${total} ${total === 1 ? "note" : "notes"}` : "Loading…"}</small></h1>
              <IconButton id="search" icon="search" label="Search (Ctrl+F)" onClick={() => setSearching(true)} />
              <Menu id="list-more" label="More options" trigger={<Icon name="more" />} items={[
                { id: "select-notes", label: "Select", run: () => setSelecting(true) },
                { id: "sort-notes", label: "Sort", run: () => setSorting(true) },
                { id: "pin-favorites", label: "Pin favorites to top", on: prefs.pin, run: () => change({ pin: !prefs.pin }) },
                ...(place === "trash" ? [{ id: "empty-trash", label: "Empty trash", run: () => { setPicked(new Set(flat.map((n) => n.id))); setEmptying(true); } }] : []),
                "-",
                ...VIEWS.map(([v, l]) => ({ id: `view-${v}`, label: l, on: prefs.view === v, run: () => change({ view: v }) }))]} />
            </>)}
        </header>
        <div className="scroll" ref={scroller}>
          {searching && !words ? (
            recent.length > 0 && (
              <section className="recent"><header><h2>Recent searches</h2>
                <button type="button" data-id="clear-searches" className="tbtn" onClick={() => { setRecent([]); localStorage.removeItem(RECENT); }}>Clear all</button></header>
                {recent.map((r) => <button key={r} type="button" data-id="recent-search" className="chip" dir="auto" onClick={() => setQ(r)}>{r}</button>)}
              </section>)
          ) : (
            <>
              {cut.map((g, i) => (
                <section key={`${g.head}${i}`}>{g.head && <h2>{g.head}</h2>}
                  <div className={`notes v-${prefs.view}`}>
                    {g.notes.map((n) => <Card key={n.id} n={n} q={searching ? words : ""} selecting={selecting} selected={picked.has(n.id)}
                      onOpen={() => { remember(); setOpen(n); }} onPick={(r) => pick(n, r)} />)}
                  </div>
                </section>))}
              {ready && !total && <p className="empty">{words ? "No notes found" : place === "trash" ? "Trash is empty" : "No notes"}</p>}
              {total > limit && <div ref={tail} className="tail" />}
            </>)}
        </div>
      </main>
      {open && <Editor key={open.id} start={open} folder={folders.get(notes.get(open.id)?.folderId ?? open.folderId ?? "")} onClose={() => setOpen(null)} onMove={(n) => { if (!isBlank(n)) setMoving([n]); }} />}
      {moving && (
        <Dialog title={`Move ${moving.length === 1 ? "note" : `${moving.length} notes`} to`} onClose={() => setMoving(null)}
          actions={<button type="button" data-id="move-new-folder" className="tbtn strong" onClick={() => setNaming("new")}>Create folder</button>}>
          <div className="choices">
            <button type="button" data-id="move-to-none" onClick={() => move(null)}><Icon name="folder" size={20} />Uncategorized</button>
            {live.map((f) => <button key={f.id} type="button" data-id="move-to-folder" onClick={() => move(f.id)}><Icon name="folder" size={20} /><span dir="auto">{f.name}</span></button>)}
          </div>
        </Dialog>)}
      {naming && <Ask title={naming === "new" ? "Create folder" : "Rename folder"} ok={naming === "new" ? "Create" : "Rename"} value={naming === "new" ? "" : naming.name}
        onClose={() => setNaming(null)} onOk={(name) => putFolder(naming === "new" ? { id: crypto.randomUUID(), rev: 0, name, color: "", deleted: false } : { ...naming, name })} />}
      {sorting && (
        <Dialog title="Sort by" onClose={() => setSorting(false)} actions={<button type="button" data-id="sort-done" className="tbtn strong" onClick={() => setSorting(false)}>Done</button>}>
          <div className="choices">
            {SORTS.map(([s, l]) => <label key={s}><input type="radio" name="sort" data-id={`sort-${s}`} checked={prefs.sort === s} onChange={() => change({ sort: s })} />{l}</label>)}
            <hr /><label><input type="checkbox" data-id="group-by-date" checked={prefs.group} onChange={() => change({ group: !prefs.group })} />Group by date</label>
          </div>
        </Dialog>)}
      {emptying && (
        <Dialog title={`Delete ${picked.size} ${picked.size === 1 ? "note" : "notes"} permanently?`} onClose={() => { setEmptying(false); if (!selecting) stopPicking(); }}
          actions={<button type="button" data-id="purge-confirm" className="tbtn danger" onClick={() => { apply({ purged: true }); setEmptying(false); }}>Delete</button>}>
          <p>They are removed from the phone and the desktop, and can&apos;t be restored.</p>
        </Dialog>)}
    </div>
  );
}
