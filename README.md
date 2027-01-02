# Notes

The owner's notes, the same on the phone and the desktop. Laid out like Samsung Notes, which it replaces.

- **Server** (Next.js, dev port 3205 on the desktop): `POST /api/sync` takes edits and answers with everything newer than the client's revision; `GET /api/wait` is held open until something changes; `/api/images/<id>` holds pictures (files in `/opt/automateLinux/data/notes/images`). Notes live in the `notes` database on the shared MySQL, so on the NUC.
- **Desktop**: the same server's page, opened in its own window by the **Notes** launcher (`scripts/open-desktop.sh`). Alt+N new note, Ctrl+F or `/` search, Esc back, Ctrl/Shift-click to select.
- **Phone** (`mobile/`, `com.automatelinux.notes.dev`): keeps every note in its own database, so it reads and writes with no connection. `PushWorker` sends offline edits when a network returns, even with the app closed. Sharing text from any app makes a note.

## Rules worth knowing

- **An edit is never overwritten.** A push made from an old revision keeps the server's text and files the pushed text beside it as "… (other version)" (`lib/sync.ts`). Conflicts are decided there only.
- **A note is a list of lines** (`lib/model.ts`): text, a kind (heading, checklist, bullet, number, picture) and marks. One ProseMirror block, or one span on the phone, per line. No HTML is stored.
- **A packing list is a note with `pack` set**, shown by `lib/packing.ts` (desktop) and `Packing.kt` (phone, so it works offline). Its text stays ordinary lines: a line is in the car (`done`), to buy (`buy`), or still to pack; a heading or a line ending in ":" is a job; a leading `*` shows as "don't forget". "You usually take" comes from his other lists. Change a rule in both files and in `test/packing-cases.json`, which both test suites read.
- A new column goes in `ADDED` in `lib/db.ts`, and the server must be restarted: the check runs once per process, and until then every save fails.
- Trash empties itself after 30 days. Deleting a folder keeps its notes.
- One secret, `NOTES_API_TOKEN` in `.env.local`, also in `mobile/.env`; the browser holds a cookie derived from it.

## Commands

    node --env-file=.env.local --test test/sync.test.mjs    # sync rules, on the running server; cleans up after itself
    node --test test/packing.test.mjs                       # packing rules; the phone's: gradlew :app:testDevDebugUnitTest
    cd mobile && ./gradlew :app:assembleDevDebug            # on the desktop only
    scripts/import-samsung.py DIR [--folder NAME]           # .sdocx exports; safe to run again
