import "server-only";
import { authorize } from "./auth";
import { BadRequest } from "./sync";

type Ctx = { params: Promise<Record<string, string>> };

/** Every data route goes through here: 401 without the key, and an error in words. */
export const guarded = (handler: (request: Request, ctx: Ctx) => Promise<Response>) =>
  async (request: Request, ctx: Ctx) => {
    const denied = authorize(request);
    if (denied) return Response.json({ ok: false, error: denied }, { status: 401 });
    try {
      return await handler(request, ctx);
    } catch (e) {
      const status = e instanceof BadRequest ? 400 : 500;
      if (status === 500) console.error(e);
      return Response.json({ ok: false, error: e instanceof Error ? e.message : String(e) }, { status });
    }
  };
