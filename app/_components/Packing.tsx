"use client";
import { useMemo, useRef, useState } from "react";
import type { Doc, Note } from "@/lib/model";
import { add, addJob, fits, next, put, remove, rename, sections, setStar, tally, unpackAll, usual, type Filter, type Item } from "@/lib/packing";
import Icon from "./icons";
import { Ask, Menu, type Item as MenuItem } from "./ui";

const FILTERS: [Filter, string][] = [["all", "All"], ["pack", "To pack"], ["in", "In the car"], ["buy", "To buy"], ["star", "Don't forget"]];

/** The note as a packing list (lib/packing.ts). Every change goes through the editor, so undo and sync are its own. */
export default function Packing({ note, notes, change, undo }: {
  note: Note; notes: Map<string, Note>; change: (f: (d: Doc) => Doc) => void; undo: () => void;
}) {
  const list = useMemo(() => sections(note.doc), [note.doc]);
  const n = useMemo(() => tally(list), [list]);
  const [now] = useState(() => Date.now());
  const offers = useMemo(() => usual(note, notes.values(), now), [note, notes, now]);
  const [filter, setFilter] = useState<Filter>("all");
  const [job, setJob] = useState("");
  const [target, setTarget] = useState("");
  const [text, setText] = useState("");
  const [did, setDid] = useState("");
  const [asking, setAsking] = useState<"job" | Item | null>(null);
  const input = useRef<HTMLInputElement>(null);

  const jobs = [...new Set(list.filter((s) => s.name).map((s) => s.name))];
  const only = jobs.includes(job) ? job : "";
  const into = list.find((s) => s.name && s.name === (only || target)) ?? list.findLast((s) => !s.buy) ?? list.at(-1);
  const act = (f: (d: Doc) => Doc, said = "") => { change(f); setDid(said); };
  const insert = (name: string) => act((d) => add(d, into?.head ?? -1, name));
  const submit = () => { if (text.trim()) { insert(text.trim()); setText(""); } input.current?.focus(); };
  const all = n.total > 0 && n.in === n.total;
  const shown = list.filter((s) => !only || s.name === only)
    .map((s) => ({ ...s, rows: [...s.items.filter((x) => x.where !== "in"), ...s.items.filter((x) => x.where === "in")].filter((x) => fits(x, filter)) }))
    .filter((s) => s.rows.length || (filter === "all" && s.head >= 0));

  const options = (it: Item): MenuItem[] => [
    { id: "pack-set-pack", label: "To pack", icon: "box", on: it.where === "pack", run: () => act((d) => put(d, it.i, "pack")) },
    { id: "pack-set-in", label: "In the car", icon: "van", on: it.where === "in", run: () => act((d) => put(d, it.i, "in")) },
    { id: "pack-set-buy", label: "To buy", icon: "cart", on: it.where === "buy", run: () => act((d) => put(d, it.i, "buy")) },
    "-",
    { id: "pack-star", label: "Don't forget", icon: "star", on: it.star, run: () => act((d) => setStar(d, it.i, !it.star)) },
    { id: "pack-edit", label: "Edit", icon: "pen", run: () => setAsking(it) },
    { id: "pack-remove", label: "Remove", icon: "trash", run: () => act((d) => remove(d, it.i), `Removed ${it.name}`) },
  ];

  return (
    <div className="packing" data-id="packing">
      <div className="pk-top">
        <p data-id="pack-sum" className={`pk-sum${all ? " done" : ""}`} role="status">
          {!n.total ? <b>Nothing on the list yet</b> : all ? <b>Everything is in the car</b> : <><b>{n.in} of {n.total}</b> in the car{n.buy > 0 && <> · {n.buy} to buy</>}</>}
        </p>
        <div className={`pk-road${all ? " done" : ""}`} style={{ "--at": n.total ? n.in / n.total : 0 } as React.CSSProperties} aria-hidden><i /><span><Icon name="van" size={26} /></span></div>
        <div className="pk-filters" role="group" aria-label="Filter">
          {FILTERS.filter(([f]) => f === filter || (f !== "buy" && f !== "star") || n[f] > 0).map(([f, l]) => (
            <button key={f} type="button" data-id={`pack-filter-${f}`} aria-pressed={filter === f} onClick={() => setFilter(f)}>{l}<small>{f === "all" ? n.total : n[f]}</small></button>))}
          {jobs.length > 1 && <hr />}
          {jobs.length > 1 && jobs.map((j) => (
            <button key={j} type="button" data-id="pack-filter-job" aria-pressed={only === j} onClick={() => setJob(only === j ? "" : j)}><bdi>{j}</bdi></button>))}
        </div>
      </div>
      <div className="pk-list">
        {shown.map((s) => (
          <section key={s.head}>
            {s.name && <h2 dir="auto"><span>{s.name}</span>
              <button type="button" data-id="pack-job-add" className="ibtn" aria-label={`Add to ${s.name}`} title={`Add to ${s.name}`} onClick={() => { setTarget(s.name); if (only) setJob(s.name); input.current?.focus(); }}><Icon name="plus" size={19} /></button></h2>}
            {s.rows.map((it) => (
              <div key={it.i} className={`pk-row ${it.where}`} dir="auto">
                <button type="button" data-id="pack-item" aria-pressed={it.where === "in"} title={it.where === "buy" ? "Bought" : it.where === "in" ? "Take out" : "Put in the car"} onClick={() => act((d) => put(d, it.i, next(it.where)))}>
                  <span className="pk-tick"><Icon name={it.where === "buy" ? "cart" : "check"} size={it.where === "buy" ? 15 : 18} /></span>
                  <span className="pk-name">{it.name}{it.also.length > 0 && <small>{it.also.join(" · ")}</small>}</span>
                  {it.star && <span className="pk-star" title="Don't forget"><Icon name="star" size={18} fill /></span>}
                </button>
                {/* The menu is in English whichever way the row reads. */}
                <div dir="ltr"><Menu id="pack-item-more" label={`Options for ${it.name}`} trigger={<Icon name="more" size={19} />} items={options(it)} /></div>
              </div>))}
          </section>))}
        {!shown.length && n.total > 0 && <p className="pk-none">Nothing here with this filter</p>}
        <div className="pk-more">
          <button type="button" data-id="add-job" className="tbtn strong" onClick={() => setAsking("job")}>Add a job</button>
          {n.in > 0 && <button type="button" data-id="pack-unpack-all" className="tbtn strong" onClick={() => { act(unpackAll, "Everything is unticked"); setFilter("all"); }}>Going home: untick all</button>}
        </div>
      </div>
      <footer className="pk-add">
        {did && <p className="pk-did" role="status"><span dir="auto">{did}</span><button type="button" data-id="pack-undo" className="tbtn strong" onClick={() => { undo(); setDid(""); }}>Undo</button></p>}
        {offers.length > 0 && <div className="pk-usual"><small>You usually take</small>
          {offers.map((o) => <button key={o.name} type="button" data-id="pack-usual" dir="auto" title={`On ${o.lists} of your lists`} onClick={() => insert(o.name)}><Icon name="plus" size={14} />{o.name}</button>)}</div>}
        <form onSubmit={(e) => { e.preventDefault(); submit(); }}>
          <input ref={input} data-id="pack-add-text" dir="auto" value={text} maxLength={200} placeholder={into?.name ? `Add to ${into.name}` : "Add an item"} aria-label="Add an item" onChange={(e) => setText(e.target.value)} />
          <button type="submit" data-id="pack-add" className="ibtn" aria-label="Add" title="Add" disabled={!text.trim()}><Icon name="plus" /></button>
        </form>
      </footer>
      {asking === "job" && <Ask title="Add a job" ok="Add" onClose={() => setAsking(null)} onOk={(name) => { act((d) => addJob(d, name)); setTarget(name.replace(/[\s:]+$/, "")); setJob(""); setFilter("all"); }} />}
      {asking && asking !== "job" && <Ask title="Edit item" ok="Save" value={asking.name} onClose={() => setAsking(null)} onOk={(name) => act((d) => rename(d, asking.i, name))} />}
    </div>
  );
}
