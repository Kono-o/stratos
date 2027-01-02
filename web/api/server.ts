import { app } from "../server/app.ts";
import { pages } from "../server/pages.ts";

export default { fetch: (request: Request) => (new URL(request.url).pathname.startsWith("/api/") ? app : pages).fetch(request) };
