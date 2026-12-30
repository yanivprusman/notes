"use client";
import { useEffect, useRef, useState, type ReactNode } from "react";
import Icon from "./icons";

export function IconButton({ id, icon, label, onClick, on, disabled, fill }: {
  id: string; icon: string; label: string; onClick: () => void; on?: boolean; disabled?: boolean; fill?: boolean;
}) {
  return (
    <button type="button" data-id={id} className={`ibtn${on ? " on" : ""}`} aria-label={label} title={label}
      aria-pressed={on} disabled={disabled} onMouseDown={(e) => e.preventDefault()} onClick={onClick}>
      <Icon name={icon} fill={fill} />
    </button>
  );
}

export type Item = { id: string; label: string; icon?: string; on?: boolean; run: () => void; keepOpen?: boolean } | "-";

/** A button with the rounded popup Samsung uses everywhere: menus, sizes, colours. */
export function Menu({ id, label, trigger, items, children, up }: {
  id: string; label: string; trigger: ReactNode; items?: Item[]; children?: (close: () => void) => ReactNode; up?: boolean;
}) {
  const [open, setOpen] = useState(false);
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!open) return;
    const away = (e: MouseEvent) => !box.current?.contains(e.target as Node) && setOpen(false);
    const esc = (e: KeyboardEvent) => {
      if (e.key !== "Escape") return;
      e.stopPropagation();
      setOpen(false);
    };
    document.addEventListener("mousedown", away);
    document.addEventListener("keydown", esc, true);
    return () => {
      document.removeEventListener("mousedown", away);
      document.removeEventListener("keydown", esc, true);
    };
  }, [open]);
  return (
    <div className="menu" ref={box}>
      <button type="button" data-id={id} className="ibtn" aria-label={label} title={label} aria-expanded={open}
        onMouseDown={(e) => e.preventDefault()} onClick={() => setOpen(!open)}>{trigger}</button>
      {open && (
        <div className={`pop${up ? " up" : ""}`} role="menu" onMouseDown={(e) => e.preventDefault()}>
          {items?.map((it, i) => it === "-" ? <hr key={i} /> : (
            <button key={it.id} type="button" role="menuitem" data-id={it.id} className={it.on ? "on" : ""}
              onClick={() => { if (!it.keepOpen) setOpen(false); it.run(); }}>
              {it.icon && <Icon name={it.icon} size={21} />}<span>{it.label}</span>{it.on && <Icon name="check" size={20} />}
            </button>
          ))}
          {children?.(() => setOpen(false))}
        </div>
      )}
    </div>
  );
}

export function Dialog({ title, children, onClose, actions }: {
  title: string; children: ReactNode; onClose: () => void; actions?: ReactNode;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => { ref.current?.showModal(); }, []);
  return (
    <dialog ref={ref} className="dialog" onCancel={(e) => { e.preventDefault(); onClose(); }} onKeyDown={(e) => e.stopPropagation()}
      onMouseDown={(e) => e.target === ref.current && onClose()}>
      <div className="dialog-in"><h2>{title}</h2>{children}<div className="dialog-actions">
        <button type="button" data-id="dialog-cancel" className="tbtn" onClick={onClose}>Cancel</button>{actions}
      </div></div>
    </dialog>
  );
}

/** One line of text asked for: a folder's name, a tag. */
export function Ask({ title, value = "", ok, onOk, onClose }: {
  title: string; value?: string; ok: string; onOk: (v: string) => void; onClose: () => void;
}) {
  const [v, setV] = useState(value);
  const go = () => { if (v.trim()) { onOk(v.trim()); onClose(); } };
  return (
    <Dialog title={title} onClose={onClose}
      actions={<button type="button" data-id="dialog-ok" className="tbtn strong" disabled={!v.trim()} onClick={go}>{ok}</button>}>
      <input data-id="dialog-text" className="field" dir="auto" autoFocus value={v} maxLength={200}
        onChange={(e) => setV(e.target.value)} onKeyDown={(e) => e.key === "Enter" && go()} />
    </Dialog>
  );
}
