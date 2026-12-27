// Local API with an in-memory Postgres, so nothing needs to be installed or signed in to.
import { serve } from "@hono/node-server";
import { startLocal } from "../test/local.ts";

const app = await startLocal();
serve({ fetch: app.fetch, port: 3000, hostname: "0.0.0.0" }, () => console.log("Stratos API on http://localhost:3000/api"));
