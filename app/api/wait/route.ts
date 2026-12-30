import { guarded } from "@/lib/route";
import { waitForChange } from "@/lib/sync";

/** Held open until something changes, so an open app shows the other device's edit at once. */
export const GET = guarded(async (request) => {
  const since = Number(new URL(request.url).searchParams.get("since")) || 0;
  return Response.json({ ok: true, rev: await waitForChange(since, 25_000, request.signal) });
});
