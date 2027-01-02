import { HTTPException } from "hono/http-exception";
import { query } from "./db.ts";

/** Counts one try and refuses it once there were more than `most` in the window. */
export async function limit(key: string, most: number, seconds: number, message = "Too many tries. Wait a while and try again.") {
  const [row] = await query<{ tries: number }>(
    `insert into limits (key) values ($1) on conflict (key) do update set
       tries = case when limits.since < now() - make_interval(secs => $2) then 1 else limits.tries + 1 end,
       since = case when limits.since < now() - make_interval(secs => $2) then now() else limits.since end
     returning tries`, [key, seconds]);
  if (row.tries > most) throw new HTTPException(429, { message });
  if (Math.random() < .01) await query("delete from limits where since < now() - interval '2 days'");
}

export const address = (headers: Headers) =>
  (headers.get("x-vercel-forwarded-for") ?? headers.get("x-forwarded-for") ?? "unknown").split(",")[0].trim();
