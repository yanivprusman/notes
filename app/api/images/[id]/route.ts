import { mkdir, readFile, rename, writeFile } from "node:fs/promises";
import path from "node:path";
import { guarded } from "@/lib/route";
import { BadRequest } from "@/lib/sync";

const DIR = "/opt/automateLinux/data/notes/images";
const MAX = 25 * 1024 * 1024;

const TYPES: [string, (b: Buffer) => boolean][] = [
  ["image/jpeg", (b) => b.subarray(0, 3).toString("hex") === "ffd8ff"],
  ["image/png", (b) => b.subarray(0, 4).toString("hex") === "89504e47"],
  ["image/gif", (b) => b.subarray(0, 4).toString("latin1") === "GIF8"],
  ["image/webp", (b) => b.subarray(8, 12).toString("latin1") === "WEBP"],
];
const typeOf = (b: Buffer) => TYPES.find(([, is]) => is(b))?.[0];

async function file(params: Promise<Record<string, string>>) {
  const { id } = await params;
  if (!/^[0-9a-f-]{36}$/.test(id)) throw new BadRequest("bad image id");
  return path.join(DIR, id);
}

export const GET = guarded(async (_request, { params }) => {
  let bytes: Buffer;
  try {
    bytes = await readFile(await file(params));
  } catch (e) {
    if ((e as NodeJS.ErrnoException).code !== "ENOENT") throw e;
    return Response.json({ ok: false, error: "no such image" }, { status: 404 });
  }
  return new Response(new Uint8Array(bytes), {
    headers: { "Content-Type": typeOf(bytes) ?? "application/octet-stream", "Cache-Control": "private, max-age=31536000, immutable" },
  });
});

/** The device picks the id, so a picture added offline can be uploaded — and re-uploaded — later. */
export const PUT = guarded(async (request, { params }) => {
  const target = await file(params);
  const bytes = Buffer.from(await request.arrayBuffer());
  if (bytes.length > MAX) throw new BadRequest("image is over 25 MB");
  if (!typeOf(bytes)) throw new BadRequest("not a JPEG, PNG, GIF or WebP image");
  await mkdir(DIR, { recursive: true });
  await writeFile(`${target}.new`, bytes);
  await rename(`${target}.new`, target);
  return Response.json({ ok: true });
});
