// The site and API with an in-memory Postgres, so nothing needs to be installed or signed in to.
import { serve } from "@hono/node-server";
import { readFile } from "node:fs/promises";
import { extname, join, normalize } from "node:path";
import { startLocal } from "../test/local.ts";

const TYPES: Record<string, string> = {
  ".json": "application/json", ".html": "text/html; charset=utf-8", ".css": "text/css", ".js": "text/javascript", ".svg": "image/svg+xml", ".webp": "image/webp", ".png": "image/png", ".woff2": "font/woff2",
};
const site = join(import.meta.dirname, "../public");

async function page(path: string, status = 200): Promise<Response> {
  const name = path === "/" ? "/index.html" : extname(path) ? path : `${path}.html`;
  const file = await readFile(join(site, normalize(name))).catch(() => null);
  if (file) return new Response(new Uint8Array(file), { status, headers: { "content-type": TYPES[extname(name)] ?? "application/octet-stream" } });
  return status === 404 ? new Response("Not found", { status }) : page("/404", 404);
}

const app = await startLocal();
const { pages } = await import("./pages.ts");
serve({
  fetch: (request: Request) => {
    const { pathname } = new URL(request.url);
    if (pathname.startsWith("/api/")) return app.fetch(request);
    return /^\/(?:(?:s|song|playlist|embed)(?:\/|$)|@)/.test(pathname) ? pages.fetch(request) : page(pathname);
  },
  port: 3000, hostname: "0.0.0.0",
}, () => console.log("Stratos on http://localhost:3000"));
