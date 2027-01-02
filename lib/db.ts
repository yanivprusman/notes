import "server-only";
import mysql from "mysql2/promise";

// Shared MySQL (3308): the NUC's own instance, reached through mysql-router on
// every other peer. The notes therefore live on the always-on machine whichever
// peer serves the app.
const SCHEMA = [
  `CREATE TABLE IF NOT EXISTS meta (id TINYINT PRIMARY KEY, rev BIGINT NOT NULL) ENGINE=InnoDB`,
  `INSERT IGNORE INTO meta (id, rev) VALUES (1, 0)`,
  `CREATE TABLE IF NOT EXISTS notes (
     id CHAR(36) PRIMARY KEY, rev BIGINT NOT NULL,
     title VARCHAR(500) NOT NULL DEFAULT '', doc LONGTEXT NOT NULL,
     folder_id CHAR(36) NULL, favorite TINYINT NOT NULL DEFAULT 0, color VARCHAR(16) NOT NULL DEFAULT '',
     tags TEXT NOT NULL, created_at BIGINT NOT NULL, modified_at BIGINT NOT NULL,
     deleted_at BIGINT NULL, purged TINYINT NOT NULL DEFAULT 0, KEY k_rev (rev)
   ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4`,
  `CREATE TABLE IF NOT EXISTS folders (
     id CHAR(36) PRIMARY KEY, rev BIGINT NOT NULL, name VARCHAR(200) NOT NULL,
     color VARCHAR(16) NOT NULL DEFAULT '', deleted TINYINT NOT NULL DEFAULT 0, KEY k_rev (rev)
   ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4`,
];
/** Columns added since the tables were first made. */
const ADDED = [["notes", "pack", "TINYINT NOT NULL DEFAULT 0"]];

function required(name: string): string {
  const v = process.env[name];
  if (!v) throw new Error(`${name} is not set (see .env.local)`);
  return v;
}

const g = globalThis as typeof globalThis & { _notesPool?: mysql.Pool; _notesSchema?: Promise<void> };

async function pool(): Promise<mysql.Pool> {
  g._notesPool ??= mysql.createPool({
    host: required("DB_HOST"),
    port: Number(required("DB_PORT")),
    user: required("DB_USER"),
    password: required("DB_PASSWORD"),
    database: required("DB_NAME"),
    connectionLimit: 6,
    charset: "utf8mb4",
  });
  const p = g._notesPool;
  g._notesSchema ??= (async () => {
    for (const s of SCHEMA) await p.query(s);
    for (const [table, column, type] of ADDED) {
      const [had] = await p.query<mysql.RowDataPacket[]>(
        "SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = ? AND column_name = ?", [table, column]);
      if (!had.length) await p.query(`ALTER TABLE ${table} ADD COLUMN ${column} ${type}`);
    }
  })().catch((e) => {
    g._notesSchema = undefined;
    throw e;
  });
  await g._notesSchema;
  return p;
}

export async function tx<T>(fn: (c: mysql.PoolConnection) => Promise<T>): Promise<T> {
  const c = await (await pool()).getConnection();
  try {
    await c.beginTransaction();
    const out = await fn(c);
    await c.commit();
    return out;
  } catch (e) {
    await c.rollback();
    throw e;
  } finally {
    c.release();
  }
}
