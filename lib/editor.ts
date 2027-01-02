import { baseKeymap, splitBlock, toggleMark } from "prosemirror-commands";
import { closeHistory, history, redo, undo } from "prosemirror-history";
import { keymap } from "prosemirror-keymap";
import { Fragment, Schema, Slice, type Mark as PMark, type Node as PNode } from "prosemirror-model";
import { EditorState, Plugin, TextSelection, type Command } from "prosemirror-state";
import { Decoration, DecorationSet, type NodeView } from "prosemirror-view";
import type { Doc, Line, Mark } from "./model";

/** One block type, a line, matching the stored format one for one. */
export const schema = new Schema({
  nodes: {
    doc: { content: "block+" },
    line: {
      group: "block", content: "text*", attrs: { k: { default: "" }, a: { default: "" } },
      parseDOM: [
        { tag: "h1", attrs: { k: "h1" } }, { tag: "h2", attrs: { k: "h2" } }, { tag: "h3,h4,h5,h6", attrs: { k: "h3" } },
        { tag: "ol > li", attrs: { k: "ol" } }, { tag: "li", attrs: { k: "ul" } },
        { tag: "div[data-k]", getAttrs: (d) => ({ k: d.getAttribute("data-k"), a: d.getAttribute("data-a") ?? "" }) },
        { tag: "p" }, { tag: "div" },
      ],
      toDOM: (n) => ["div", { "data-k": n.attrs.k, "data-a": n.attrs.a, dir: "auto" }, 0],
    },
    img: {
      group: "block", atom: true, attrs: { src: {} },
      parseDOM: [{ tag: "img[data-src]", getAttrs: (d) => ({ src: d.getAttribute("data-src") }) }],
      toDOM: (n) => ["img", { "data-src": n.attrs.src, src: `/api/images/${n.attrs.src}`, class: "pic" }],
    },
    text: {},
  },
  marks: {
    b: { parseDOM: [{ tag: "b" }, { tag: "strong" }], toDOM: () => ["b", 0] },
    i: { parseDOM: [{ tag: "i" }, { tag: "em" }], toDOM: () => ["i", 0] },
    u: { parseDOM: [{ tag: "u" }], toDOM: () => ["u", 0] },
    s: { parseDOM: [{ tag: "s" }, { tag: "del" }], toDOM: () => ["s", 0] },
    c: { attrs: { v: {} }, toDOM: (m) => ["span", { style: `color:${m.attrs.v}` }, 0] },
    h: { attrs: { v: {} }, toDOM: (m) => ["span", { style: `background-color:${m.attrs.v}` }, 0] },
    z: { attrs: { v: {} }, toDOM: (m) => ["span", { style: `font-size:${Number(m.attrs.v) / 15}em` }, 0] },
  },
});

const HEX = /^#[0-9a-f]{6}$/i;
const validMark = ([, , t, v]: Mark) =>
  "bius".includes(t) || ((t === "c" || t === "h") && HEX.test(v ?? "")) || (t === "z" && Number(v) >= 6 && Number(v) <= 96);

export function toPM(doc: Doc): PNode {
  const blocks = doc.map((l) => {
    if (l.k === "img" && l.src) return schema.node("img", { src: l.src });
    const marks = (l.m ?? []).filter(validMark);
    const cuts = [...new Set([0, l.t.length, ...marks.flatMap((m) => [m[0], m[1]])])]
      .filter((x) => x >= 0 && x <= l.t.length).sort((a, b) => a - b);
    const parts: PNode[] = [];
    for (let i = 0; i + 1 < cuts.length; i++) {
      let set: readonly PMark[] = [];
      for (const [s, e, t, v] of marks)
        if (s <= cuts[i] && e >= cuts[i + 1]) set = schema.mark(t, v ? { v } : undefined).addToSet(set);
      parts.push(schema.text(l.t.slice(cuts[i], cuts[i + 1]), set));
    }
    return schema.node("line", { k: l.k ?? "", a: l.a ?? "" }, parts);
  });
  return schema.node("doc", null, blocks.length ? blocks : [schema.node("line")]);
}

export function fromPM(doc: PNode): Doc {
  const out: Doc = [];
  doc.forEach((n) => {
    if (n.type.name === "img") return void out.push({ t: "", k: "img", src: n.attrs.src });
    const line: Line = { t: n.textContent };
    if (n.attrs.k) line.k = n.attrs.k;
    if (n.attrs.a) line.a = n.attrs.a;
    const m: Mark[] = [];
    let at = 0;
    n.forEach((t) => {
      const end = at + t.nodeSize;
      for (const k of t.marks) {
        const v = k.attrs.v as string | undefined;
        const last = m.find((x) => x[1] === at && x[2] === k.type.name && x[3] === v);
        if (last) last[1] = end;
        else m.push(v ? [at, end, k.type.name, v] : [at, end, k.type.name]);
      }
      at = end;
    });
    if (m.length) line.m = m;
    out.push(line);
  });
  return out;
}

const LISTS = ["todo", "done", "buy", "ul", "ol"];

const enter: Command = (state, dispatch) => {
  const { $from } = state.selection;
  const line = $from.parent;
  if (line.type.name !== "line") return false;
  const k = line.attrs.k as string;
  if (LISTS.includes(k) && !line.content.size) {
    dispatch?.(state.tr.setNodeMarkup($from.before(), null, { ...line.attrs, k: "" }));
    return true;
  }
  return splitBlock(state, dispatch && ((tr) => {
    const at = tr.selection.$from;
    const next = k === "done" ? "todo" : LISTS.includes(k) ? k : "";
    dispatch(tr.setNodeMarkup(at.before(), null, { k: next, a: line.attrs.a }).scrollIntoView());
  }));
};

const backspace: Command = (state, dispatch) => {
  const { $from, empty } = state.selection;
  if (!empty || $from.parentOffset || $from.parent.type.name !== "line" || !$from.parent.attrs.k) return false;
  dispatch?.(state.tr.setNodeMarkup($from.before(), null, { ...$from.parent.attrs, k: "" }));
  return true;
};

/** Apply to every selected line; the same kind again turns it back to body. */
export const setLine = (attr: "k" | "a", value: string): Command => (state, dispatch) => {
  const lines: [number, PNode][] = [];
  state.doc.nodesBetween(state.selection.from, state.selection.to, (n, pos) => void (n.type.name === "line" && lines.push([pos, n])));
  if (!lines.length) return false;
  const same = (n: PNode) => n.attrs[attr] === value || (value === "todo" && n.attrs.k === "done");
  const to = lines.every(([, n]) => same(n)) ? "" : value;
  const tr = state.tr;
  for (const [pos, n] of lines) tr.setNodeMarkup(pos, null, { ...n.attrs, [attr]: to });
  dispatch?.(tr);
  return true;
};

/** The Aa menu: choosing the style a line already has leaves it alone. */
export const setStyle = (k: string): Command => (state, dispatch) =>
  state.selection.$from.parent.attrs.k === k || setLine("k", k)(state, dispatch);

export const setValueMark = (type: "c" | "h" | "z", v: string | null): Command => (state, dispatch) => {
  const { from, to, empty } = state.selection;
  const mark = schema.marks[type];
  const tr = state.tr;
  if (empty) dispatch?.(v ? tr.addStoredMark(mark.create({ v })) : tr.removeStoredMark(mark));
  else dispatch?.(v ? tr.addMark(from, to, mark.create({ v })) : tr.removeMark(from, to, mark));
  return true;
};
export const toggle = (m: "b" | "i" | "u" | "s") => toggleMark(schema.marks[m]);

/** What the toolbar lights up. */
export function active(state: EditorState) {
  const { $from, from, to, empty } = state.selection;
  const marks = empty ? (state.storedMarks ?? $from.marks()) : [];
  const has = (m: string) => empty ? marks.some((x) => x.type.name === m) : state.doc.rangeHasMark(from, to, schema.marks[m]);
  let size = "";
  if (empty) size = marks.find((x) => x.type.name === "z")?.attrs.v ?? "";
  else state.doc.nodesBetween(from, to, (n) => { size ||= n.marks.find((x) => x.type.name === "z")?.attrs.v ?? ""; });
  const line = $from.parent.type.name === "line" ? $from.parent.attrs : { k: "", a: "" };
  return { b: has("b"), i: has("i"), u: has("u"), s: has("s"), size, k: line.k as string, a: line.a as string };
}

const URLS = /\b(?:https?:\/\/|www\.)[^\s<>"']+[^\s<>"'.,;:!?)\]}]/g;
const links = new Plugin({
  state: {
    init: (_c, s) => findLinks(s.doc),
    apply: (tr, old) => (tr.docChanged ? findLinks(tr.doc) : old),
  },
  props: {
    decorations(s) { return this.getState(s); },
    handleClick(_v, _p, e) {
      const a = (e.target as HTMLElement).closest<HTMLElement>("[data-url]");
      if (!a) return false;
      window.open(a.dataset.url, "_blank", "noopener");
      return true;
    },
  },
});
function findLinks(doc: PNode) {
  const found: Decoration[] = [];
  doc.descendants((n, pos) => {
    if (n.type.name !== "line") return false;
    for (const m of n.textContent.matchAll(URLS)) {
      const url = m[0].startsWith("www.") ? `https://${m[0]}` : m[0];
      found.push(Decoration.inline(pos + 1 + m.index, pos + 1 + m.index + m[0].length, { class: "link", "data-url": url }));
    }
    return false;
  });
  return DecorationSet.create(doc, found);
}

export const makeState = (doc: Doc) => EditorState.create({
  doc: toPM(doc),
  plugins: [
    history(), links,
    keymap({ Enter: enter, Backspace: backspace, "Mod-z": undo, "Mod-y": redo, "Mod-Shift-z": redo, "Mod-b": toggle("b"), "Mod-i": toggle("i"), "Mod-u": toggle("u") }),
    keymap(baseKeymap),
  ],
});

/** Pasted plain text becomes one line per line. */
export const pasteText = (t: string) =>
  new Slice(Fragment.from(t.replace(/\r\n?/g, "\n").split("\n").map((x) => schema.node("line", null, x ? [schema.text(x)] : []))), 1, 1);

/** A line on screen: its checkbox, bullet or number, then the text. */
export class LineView implements NodeView {
  dom = document.createElement("div");
  contentDOM = document.createElement("div");
  private box = document.createElement("span");
  constructor(private node: PNode, toggleDone: () => void) {
    this.dom.dir = "auto";
    this.box.contentEditable = "false";
    this.box.className = "box";
    this.box.addEventListener("mousedown", (e) => {
      if (!["todo", "done"].includes(this.node.attrs.k)) return;
      e.preventDefault();
      toggleDone();
    });
    this.contentDOM.className = "txt";
    this.dom.append(this.box, this.contentDOM);
    this.paint();
  }
  private paint() {
    this.dom.className = "line";
    this.dom.dataset.k = this.node.attrs.k;
    this.dom.dataset.a = this.node.attrs.a;
    // An empty line between numbered lines does not restart the count.
    this.dom.toggleAttribute("data-empty", !this.node.content.size);
  }
  update(node: PNode) {
    if (node.type !== this.node.type) return false;
    this.node = node;
    this.paint();
    return true;
  }
  ignoreMutation(m: { type: string; target: Node }) {
    return m.type !== "selection" && !this.contentDOM.contains(m.target);
  }
}
export { closeHistory, redo, undo, TextSelection };
