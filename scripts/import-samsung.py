#!/usr/bin/env python3
"""Bring Samsung Notes exports (.sdocx, "Save as > Samsung Notes file") into Notes.

    scripts/import-samsung.py DIR [--folder NAME] [--dry-run]

A .sdocx is a zip: note.note holds the text with its formatting tables and the
note's own dates; media/ holds pictures. The format is Samsung's and undocumented;
what is read here was worked out from real exports. Anything not understood is
counted and printed, never skipped quietly.

Safe to run again: a note's id is derived from the file, and one already on the
server is left as it is there. --folder also files the notes found in DIR into
that folder, which is how a folder's membership is brought over (the file does
not say which folder it came from).
"""
import argparse, collections, json, pathlib, re, struct, sys, urllib.request, uuid, zipfile

APP = pathlib.Path(__file__).resolve().parent.parent
SPACE = uuid.UUID("6f0b1f4e-5b0c-4c39-9f0a-0c1d5a3f7e11")
odd = collections.Counter()


def rows(d, p, text_len):
    """One formatting table: u32 count, then records of u16 length, u32 type, start, end, kind, value…"""
    if p + 4 > len(d): return None
    count, = struct.unpack_from("<I", d, p)
    p += 4
    if count > 200_000: return None
    out = []
    for _ in range(count):
        if p + 18 > len(d): return None
        length, t, a, b, f = struct.unpack_from("<HIIII", d, p)
        if not 16 <= length <= 4000 or t > 60 or a > b or b > text_len + 2 or p + 2 + length > len(d): return None
        out.append((t, a, b, f, d[p + 18:p + 2 + length]))
        p += 2 + length
    return out, p


def texts(d):
    """Every text in the file: a UTF-16 string that its two formatting tables follow."""
    out, i = [], 0x80
    while i < len(d) - 8:
        n, = struct.unpack_from("<I", d, i)
        p = i + 4 + 2 * n
        if 0 < n < 4_000_000 and p + 8 <= len(d):
            spans = rows(d, p, n)
            paras = spans and rows(d, spans[1], n)
            if paras and (spans[0] or paras[0]):
                try:
                    t = d[i + 4:p].decode("utf-16-le")
                except UnicodeDecodeError:
                    t = "\0"
                # For some lengths the header just before a text also reads as a text that ends where the
                # real one does. A note never holds a zero character; that header always does.
                if "\0" not in t:
                    out.append((i, t, spans[0], paras[0]))
                    i = paras[1]
                    continue
        i += 1
    return out


def lines(text, spans, paras):
    # Both ends count in UTF-16 units, as JavaScript and Kotlin do, so marks are kept in those units.
    starts, at = [], 0
    parts = text.split("\n")
    for part in parts:
        starts.append(at)
        at += len(part.encode("utf-16-le")) // 2 + 1
    doc = [{"t": p.replace("\r", "")} for p in parts]
    marks = []
    for t, a, b, _f, v in spans:
        if a == b: continue
        if t == 1:
            c = struct.unpack_from("<BBBB", v)
            if c[:3] != (0x25, 0x25, 0x25) and c[:3] != (0, 0, 0): marks.append((a, b, "c", "#%02x%02x%02x" % (c[2], c[1], c[0])))
        elif t == 3:
            z = struct.unpack_from("<f", v)[0]
            if round(z) != 15 and 6 <= z <= 96: marks.append((a, b, "z", str(round(z))))
        elif t in (5, 6, 7):
            if v[0]: marks.append((a, b, {5: "b", 6: "i", 7: "u"}[t], None))
        elif t in HIGHLIGHT:
            c = struct.unpack_from("<BBBB", v)
            if c[3]: marks.append((a, b, "h", "#%02x%02x%02x" % (c[2], c[1], c[0])))
        elif t not in (4, 9): odd[f"text style {t}"] += 1  # 4 font name, 9 link (links are found from the text)
    for i, line in enumerate(doc):
        s, e = starts[i], starts[i] + len(line["t"].encode("utf-16-le")) // 2
        m = [[max(a, s) - s, min(b, e) - s, k] + ([v] if v else []) for a, b, k, v in marks if max(a, s) < min(b, e)]
        if m: line["m"] = m
    for t, a, b, f, v in paras:
        for line in doc[a:max(b, a + 1)]:
            if t == 5:
                k = LISTS.get(f)
                if k is None and f: odd[f"list kind {f}"] += 1
                if k == "todo" and any(v[:4]): k = "done"
                if k: line["k"] = k
            elif t == 3 and v[0] in (1, 2): line["a"] = {1: "right", 2: "center"}[v[0]]
    while len(doc) > 1 and not doc[-1]["t"] and not doc[-1].get("k"): doc.pop()
    return doc


LISTS = {4: "ol"}
HIGHLIGHT = ()


def read(path):
    z = zipfile.ZipFile(path)
    d = z.read("note.note")
    created, modified = struct.unpack_from("<QQ", d, 0x18)
    own = re.search(rb"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", d)
    found = texts(d)
    title = found[0][1].strip() if found and found[0][0] < 0x200 else ""
    bodies = found[1:] if title or (found and found[0][0] < 0x200) else found
    doc = []
    for _i, t, spans, paras in bodies: doc += lines(t, spans, paras)
    media = [n for n in z.namelist() if n.startswith("media/") and re.search(r"\.(jpe?g|png|gif|webp)$", n, re.I)]
    other = [n for n in z.namelist() if n.startswith("media/") and n not in media and not n.endswith(".dat")]
    for n in other: odd[f"attachment {n.rsplit('.', 1)[-1]}"] += 1
    note = {
        "id": str(uuid.uuid5(SPACE, f"{created}:{own.group().decode() if own else ''}")), "rev": 0,
        "title": re.sub(r"\s+", " ", title)[:500], "doc": doc or [{"t": ""}], "folderId": None, "favorite": False, "color": "", "tags": [],
        "createdAt": created // 1000, "modifiedAt": modified // 1000, "deletedAt": None, "purged": False,
    }
    pictures = [(str(uuid.uuid5(SPACE, note["id"] + n)), z.read(n)) for n in media]
    note["doc"] += [{"t": "", "k": "img", "src": i} for i, _ in pictures]
    return note, pictures


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("dir", type=pathlib.Path)
    ap.add_argument("--folder")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--url", default="http://localhost:3205")
    o = ap.parse_args()
    token = re.search(r"^NOTES_API_TOKEN=(\S+)", (APP / ".env.local").read_text(), re.M).group(1)

    def call(method, path, body):
        r = urllib.request.Request(f"{o.url}/{path}", body, {"Authorization": f"Bearer {token}"}, method=method)
        return json.load(urllib.request.urlopen(r, timeout=120))

    notes, pictures, bad = {}, [], []
    files = sorted(o.dir.glob("*.sdocx"))
    for f in files:
        try:
            n, pics = read(f)
        except Exception as e:  # reported below, by name; one broken file must not hide the rest
            bad.append(f"{f.name}: {type(e).__name__} {e}")
            continue
        if n["id"] in notes and notes[n["id"]]["modifiedAt"] >= n["modifiedAt"]: continue
        notes[n["id"]] = n
        pictures += pics
    blank = [n for n in notes.values() if not n["title"] and not any(l["t"].strip() or l.get("k") == "img" for l in n["doc"])]
    print(f"{len(files)} files, {len(notes)} different notes, {len(pictures)} pictures, {len(blank)} with no text")
    for what, n in odd.most_common(): print(f"  not carried over: {what} × {n}")
    for b in bad: print("  UNREADABLE", b)
    if o.dry_run: return

    there, folders, since = {}, {}, 0
    while True:
        r = call("POST", "api/sync", json.dumps({"since": since}).encode())
        there.update({n["id"]: n for n in r["notes"]})
        folders.update({f["id"]: f for f in r["folders"] if not f["deleted"]})
        since = r["rev"]
        if not r["more"]: break
    folder = None
    send = [n for i, n in notes.items() if i not in there]
    if o.folder:
        folder = next((f["id"] for f in folders.values() if f["name"] == o.folder), None)
        if not folder:
            folder = str(uuid.uuid5(SPACE, "folder:" + o.folder))
            call("POST", "api/sync", json.dumps({"since": since, "folders": [{"id": folder, "rev": 0, "name": o.folder, "color": "", "deleted": False}]}).encode())
        send += [there[i] for i in notes if i in there and not there[i]["purged"] and there[i]["folderId"] is None]
        for n in send: n["folderId"] = folder
    for i, b in pictures: call("PUT", f"api/images/{i}", b)
    for i in range(0, len(send), 200):
        since = call("POST", "api/sync", json.dumps({"since": 1 << 50, "notes": send[i:i + 200]}).encode())["rev"]
    print(f"{len(send)} sent, {len(notes) - len(send)} already there")
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
