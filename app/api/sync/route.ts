import { guarded } from "@/lib/route";
import { sync } from "@/lib/sync";

export const POST = guarded(async (request) => Response.json(await sync(await request.json())));
