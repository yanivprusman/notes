"use client";
import { EditorView } from "prosemirror-view";
import { useCallback, useEffect, useRef, useState } from "react";
import { active, closeHistory, fromPM, LineView, makeState, pasteText, redo, schema, setLine, setStyle, setValueMark, TextSelection, toggle, toPM, undo } from "@/lib/editor";
import type { Folder, Note } from "@/lib/model";
import { isBlank, noteText, putNotes, useNotes } from "@/lib/store";
import { COLORS, titleOf } from "@/lib/view";
import type { Command, EditorState } from "prosemirror-state";
import Icon from "./icons";
import Packing from "./Packing";
import { Ask, IconButton, Menu, type Item } from "./ui";

const INKS = ["#252525", "#e53935", "#f57c00", "#f9a825", "#2e7d32", "#1565c0", "#6a1b9a", "#8d6e63"];
const HIGHLIGHTS = ["#fff59d", "#ffccbc", "#c8e6c9", "#bbdefb", "#e1bee7", "#cfd8dc"];
const SIZES = [10, 12, 13, 15, 17, 20, 24, 28, 32];
/** A note as this editor would write it: other writers may order or omit fields differently. */
const canon = (n: { title: string; doc: Note["doc"] }) => [n.title, fromPM(toPM(n.doc))];
const same = (a: unknown, b: unknown) => JSON.stringify(a) === JSON.stringify(b);

function Swatches({ id, colors, onPick, none }: { id: string; colors: string[]; onPick: (c: string | null) => void; none: string }) {
  return (
    <div className="swatches">
      <button type="button" data-id={`${id}-none`} className="swatch none" title={none} aria-label={none} onClick={() => onPick(null)} />
      {colors.map((c) => <button key={c} type="button" data-id={`${id}-${c.slice(1)}`} className="swatch" aria-label={c} style={{ background: c }} onClick={() => onPick(c)} />)}
    </div>
  );
}

export default function Editor({ start, onClose, onMove, folder }: {
  start: Note; onClose: () => void; onMove: (n: Note) => void; folder?: Folder;
}) {
  const { notes } = useNotes();
  const live = notes.get(start.id) ?? start;
  const liveRef = useRef(live);
  useEffect(() => { liveRef.current = live; }, [live]);
  const host = useRef<HTMLDivElement>(null);
  const view = useRef<EditorView | null>(null);
  const title = useRef<HTMLInputElement>(null);
  const picker = useRef<HTMLInputElement>(null);
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);
  const [pm, setPm] = useState<EditorState | null>(null);
  const [reading, setReading] = useState(!!start.deletedAt);
  const readingRef = useRef(reading);
  const [ask, setAsk] = useState(false);
  const [problem, setProblem] = useState("");

  /** Store what is on screen, if it differs from what is stored. */
  const save = useCallback(() => {
    clearTimeout(timer.current);
    if (!view.current || !title.current) return;
    const base = liveRef.current;
    const next = { ...base, title: title.current.value, doc: fromPM(view.current.state.doc) };
    if (same([next.title, next.doc], canon(base))) return;
    next.modifiedAt = Date.now();
    liveRef.current = next;
    putNotes([next]);
  }, []);
  const later = useCallback(() => {
    clearTimeout(timer.current);
    timer.current = setTimeout(save, 500);
  }, [save]);

  const addImages = useCallback(async (files: File[]) => {
    for (const f of files) {
      const src = crypto.randomUUID();
      const res = await fetch(`/api/images/${src}`, { method: "PUT", body: f }).catch(() => null);
      if (!res?.ok) {
        setProblem(`Couldn't add ${f.name || "the picture"}: ${(await res?.json().catch(() => null))?.error ?? "the server didn't answer"}`);
        continue;
      }
      const v = view.current;
      if (!v) return;
      const at = v.state.selection.$to.after(1);
      v.dispatch(v.state.tr.insert(at, [schema.node("img", { src }), schema.node("line")]).scrollIntoView());
    }
  }, []);

  useEffect(() => {
    const v = new EditorView(host.current!, {
      state: makeState(start.doc),
      editable: () => !readingRef.current,
      attributes: { "data-id": "note-body", spellcheck: "false", "aria-label": "Note text" },
      nodeViews: {
        line: (node, ed, pos) => new LineView(node, () => {
          const at = pos()!;
          const n = ed.state.doc.nodeAt(at)!;
          if (!readingRef.current) ed.dispatch(ed.state.tr.setNodeMarkup(at, null, { ...n.attrs, k: n.attrs.k === "done" ? "todo" : "done" }));
        }),
      },
      clipboardTextParser: pasteText,
      clipboardTextSerializer: (s) => s.content.textBetween(0, s.content.size, "\n"),
      handlePaste: (_v, e) => {
        const files = [...(e.clipboardData?.files ?? [])].filter((f) => f.type.startsWith("image/"));
        if (files.length) void addImages(files);
        return files.length > 0;
      },
      handleDrop: (_v, e) => {
        const files = [...(e.dataTransfer?.files ?? [])].filter((f) => f.type.startsWith("image/"));
        if (!files.length) return false;
        e.preventDefault();
        void addImages(files);
        return true;
      },
      dispatchTransaction(tr) {
        v.updateState(v.state.apply(tr));
        if (tr.docChanged) later();
        setPm(v.state);
      },
    });
    view.current = v;
    if (isBlank(start)) v.focus();
    window.addEventListener("pagehide", save);
    return () => {
      window.removeEventListener("pagehide", save);
      save();
      v.destroy();
      view.current = null;
    };
    // The editor is made once per open note; the parent keys it by note id.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // The other device changed this note: show it, unless something here is still unsaved.
  const shown = useRef(start);
  useEffect(() => {
    const v = view.current;
    const was = shown.current;
    shown.current = live;
    if (!v || !title.current || same([was.title, was.doc], [live.title, live.doc])) return;
    const here = [title.current.value, fromPM(v.state.doc)];
    if (same(here, canon(live)) || !same(here, canon(was))) return;
    title.current.value = live.title;
    const at = v.state.selection.from;
    const doc = toPM(live.doc);
    const tr = v.state.tr.replaceWith(0, v.state.doc.content.size, doc.content).setMeta("addToHistory", false);
    v.dispatch(tr.setSelection(TextSelection.near(tr.doc.resolve(Math.min(at, tr.doc.content.size)))));
    clearTimeout(timer.current);
  }, [live]);

  const run = useCallback((c: Command) => { const v = view.current; if (v) { c(v.state, v.dispatch); v.focus(); } }, []);
  const patch = (p: Partial<Note>) => { save(); const n = { ...liveRef.current, ...p }; liveRef.current = n; putNotes([n]); };
  const close = () => {
    save();
    // A packing list opened and left empty is not worth keeping.
    if (liveRef.current.pack && notes.has(start.id) && isBlank(liveRef.current)) patch({ purged: true });
    onClose();
  };
  /** The packing list edits the same document the text editor holds. */
  const change = (f: (d: Note["doc"]) => Note["doc"]) => {
    const v = view.current!;
    const doc = toPM(f(fromPM(v.state.doc)));
    v.dispatch(closeHistory(v.state.tr).replaceWith(0, v.state.doc.content.size, doc.content));
    save();
  };
  const stepBack = () => { const v = view.current!; undo(v.state, v.dispatch); save(); };
  const st = pm && active(pm);
  const setRead = (r: boolean) => { readingRef.current = r; setReading(r); view.current?.setProps({}); };

  const saveText = () => {
    save();
    const n = liveRef.current;
    const a = document.createElement("a");
    a.href = URL.createObjectURL(new Blob([noteText(n)], { type: "text/plain;charset=utf-8" }));
    a.download = `${titleOf(n).replace(/[/\\:]/g, "-")}.txt`;
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 5000);
  };
  const duplicate = () => {
    save();
    const n = liveRef.current;
    putNotes([{ ...n, id: crypto.randomUUID(), rev: 0, title: `${titleOf(n)} (copy)`, createdAt: Date.now(), modifiedAt: Date.now() }]);
    onClose();
  };
  const trashed = !!live.deletedAt;
  const packing = live.pack && !trashed;
  const more: Item[] = [
    { id: "add-tag", label: "Add tags", icon: "tag", run: () => setAsk(true) },
    { id: "move-note", label: "Move", icon: "move", run: () => { save(); onMove(liveRef.current); } },
    { id: "duplicate-note", label: "Duplicate note", icon: "copy", run: duplicate },
    "-",
    { id: "copy-note", label: "Copy all text", icon: "copy", run: () => { save(); void navigator.clipboard.writeText(noteText(liveRef.current)); } },
    { id: "save-as-text", label: "Save as text file", icon: "save", run: saveText },
    { id: "print-note", label: "Print", icon: "print", run: () => window.print() },
    "-",
    { id: "delete-note", label: "Delete", icon: "trash", run: () => { patch({ deletedAt: Date.now() }); onClose(); } },
  ];

  return (
    <section className={`editor page-${live.color || "plain"}`} data-id="note-editor">
      <header className="bar">
        <IconButton id="close-note" icon="back" label="Back" onClick={close} />
        <input ref={title} data-id="note-title" className="title" dir="auto" placeholder="Title" defaultValue={start.title}
          maxLength={500} readOnly={reading} onChange={later}
          onKeyDown={(e) => { if (e.key === "Enter") { e.preventDefault(); view.current?.focus(); } }} />
        {trashed ? (
          <>
            <IconButton id="restore-note" icon="restore" label="Restore" onClick={() => { patch({ deletedAt: null }); onClose(); }} />
            <IconButton id="purge-note" icon="trash" label="Delete permanently" onClick={() => { patch({ purged: true }); onClose(); }} />
          </>
        ) : (
          <>
            <IconButton id="packing-list" icon="bag" label={packing ? "Show as text" : "Packing list"} on={packing} onClick={() => patch({ pack: !packing })} />
            {!packing && <IconButton id="reading-mode" icon="read" label="Reading mode" on={reading} onClick={() => setRead(!reading)} />}
            {!packing && <IconButton id="insert-image" icon="image" label="Insert image" disabled={reading} onClick={() => picker.current?.click()} />}
            <IconButton id="favorite-note" icon="star" label="Favorite" on={live.favorite} fill={live.favorite} onClick={() => patch({ favorite: !live.favorite })} />
            <Menu id="note-color" label="Background color" trigger={<Icon name="palette" />}>
              {(shut) => <div className="swatches">{COLORS.map((c) => (
                <button key={c} type="button" data-id={`note-color-${c || "none"}`} aria-label={c || "no color"} className={`swatch page-${c || "plain"}${live.color === c ? " on" : ""}`}
                  onClick={() => { patch({ color: c }); shut(); }} />))}</div>}
            </Menu>
            <Menu id="note-more" label="More options" trigger={<Icon name="more" />} items={more} />
          </>
        )}
        <input ref={picker} type="file" accept="image/*" multiple hidden data-id="image-file"
          onChange={(e) => { void addImages([...(e.target.files ?? [])]); e.target.value = ""; }} />
      </header>
      {problem && <p className="problem" role="alert">{problem}<button type="button" data-id="dismiss-problem" className="tbtn" onClick={() => setProblem("")}>OK</button></p>}
      {packing && <Packing note={live} notes={notes} change={change} undo={stepBack} />}
      <div className="paper" hidden={packing} onMouseDown={(e) => { if (e.target === e.currentTarget && !reading) { e.preventDefault(); view.current?.focus(); } }}>
        {(live.tags.length > 0 || folder) && (
          <div className="tags">
            {folder && <span className="chip plain"><Icon name="folder" size={15} />{folder.name}</span>}
            {live.tags.map((t) => (
              <span key={t} className="chip" dir="auto">#{t}<button type="button" data-id="remove-tag" aria-label={`Remove tag ${t}`} onClick={() => patch({ tags: live.tags.filter((x) => x !== t) })}><Icon name="close" size={13} /></button></span>))}
          </div>)}
        <div ref={host} className="body" />
      </div>
      {!reading && !packing && (
        <footer className="tools" data-id="format-bar">
          <IconButton id="format-checklist" icon="todo" label="Checklist" on={st?.k === "todo" || st?.k === "done"} onClick={() => run(setLine("k", "todo"))} />
          <Menu up id="format-color" label="Font color" trigger={<b className="glyph under">T</b>}>
            {(shut) => <Swatches id="ink" none="Default color" colors={INKS} onPick={(c) => { run(setValueMark("c", c)); shut(); }} />}
          </Menu>
          <Menu up id="format-highlight" label="Font background" trigger={<b className="glyph boxed">T</b>}>
            {(shut) => <Swatches id="highlight" none="No background" colors={HIGHLIGHTS} onPick={(c) => { run(setValueMark("h", c)); shut(); }} />}
          </Menu>
          <Menu up id="format-style" label="Text format" trigger={<span className="glyph wide">Aa<Icon name="down" size={13} /></span>}
            items={([["h1", "Heading 1"], ["h2", "Heading 2"], ["h3", "Heading 3"], ["", "Body"]] as const).map(([k, l]) => (
              // eslint-disable-next-line react-hooks/refs -- `run` reads the ref on click, not while rendering
              { id: `style-${k || "body"}`, label: l, on: st?.k === k, run: () => run(setStyle(k)) }))} />
          <Menu up id="format-size" label="Font size" trigger={<span className="glyph wide">{st?.size || 15}<Icon name="down" size={13} /></span>}
            items={SIZES.map((n) => ({ id: `size-${n}`, label: String(n), on: (st?.size || "15") === String(n), run: () => run(setValueMark("z", n === 15 ? null : String(n))) }))} />
          <IconButton id="undo" icon="undo" label="Undo" disabled={!pm || !undo(pm)} onClick={() => run(undo)} />
          <IconButton id="redo" icon="redo" label="Redo" disabled={!pm || !redo(pm)} onClick={() => run(redo)} />
          {(["b", "i", "u", "s"] as const).map((m) => (
            <button key={m} type="button" data-id={`format-${{ b: "bold", i: "italic", u: "underline", s: "strike" }[m]}`} className={`ibtn${st?.[m] ? " on" : ""}`} aria-pressed={st?.[m]}
              aria-label={{ b: "Bold", i: "Italic", u: "Underline", s: "Strikethrough" }[m]} title={{ b: "Bold", i: "Italic", u: "Underline", s: "Strikethrough" }[m]} onMouseDown={(e) => e.preventDefault()} onClick={() => run(toggle(m))}><span className={`glyph m-${m}`}>{m.toUpperCase()}</span></button>))}
          <IconButton id="format-bullets" icon="ul" label="Bullets" on={st?.k === "ul"} onClick={() => run(setLine("k", "ul"))} />
          <IconButton id="format-numbers" icon="ol" label="Numbering" on={st?.k === "ol"} onClick={() => run(setLine("k", "ol"))} />
          {(["left", "center", "right"] as const).map((a) => (
            <IconButton key={a} id={`align-${a}`} icon={a} label={`Align ${a}`} on={st?.a === a} onClick={() => run(setLine("a", a))} />))}
        </footer>)}
      {ask && <Ask title="Add tag" ok="Add" onClose={() => setAsk(false)} onOk={(t) => patch({ tags: [...new Set([...liveRef.current.tags, t.replace(/^#/, "")])] })} />}
    </section>
  );
}
