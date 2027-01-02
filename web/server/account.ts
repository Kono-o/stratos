// Ways to get back into an account, and to change what it's called and how it looks.
import { createHash, randomBytes } from "node:crypto";
import { HTTPException } from "hono/http-exception";
import { auth, HANDLE, RESERVED } from "./auth.ts";
import { pool, query } from "./db.ts";
import { address, limit } from "./limits.ts";

export const PASSWORD = "Use 8 to 128 characters";

const hash = (code: string) => createHash("sha256").update(code.toUpperCase().replace(/[^A-Z0-9]/g, "")).digest("hex");

/** Makes a code that is shown once. Any earlier one stops working. */
export async function newRecoveryCode(uid: string) {
  await limit(`code:${uid}`, 10, 3600);
  // A letter first, so nobody takes it for a number. 124 random bits follow.
  const raw = "S" + randomBytes(16).toString("hex").slice(0, 31).toUpperCase();
  await query(`insert into recovery_codes (user_id, hash) values ($1, $2)
    on conflict (user_id) do update set hash = excluded.hash, created_at = now()`, [uid, hash(raw)]);
  return raw.match(/.{4}/g)!.join("-");
}

/** Sets a new password with a recovery code. Ends every session and uses the code up. */
export async function recover(request: Request, username: string, code: string, password: string) {
  await limit(`recover:${address(request.headers)}`, 20, 3600);
  await limit(`recover:@${username}`, 10, 3600);
  const wrong = () => new HTTPException(403, { message: "That username and code don't match" });
  const [user] = await query<{ id: string }>('select id from "user" where username = $1', [username]);
  const context = await auth.$context;
  // Hash either way, so the time taken doesn't tell whether the username exists.
  const hashed = await context.password.hash(password);
  if (!user) throw wrong();
  // One statement: two uses of the same code can't both delete the row.
  const done = await query(
    `with proof as (delete from recovery_codes where user_id = $1 and hash = $2 returning user_id),
      gone as (delete from "session" where "userId" in (select user_id from proof))
     update "account" set password = $3, "updatedAt" = now()
     where "userId" in (select user_id from proof) and "providerId" = 'credential' returning id`, [user.id, hash(code), hashed]);
  if (!done.length) throw wrong();
}

export const held = `select 1 from old_handles where handle = $1 and at > now() - interval '30 days'`;

export async function rename(uid: string, before: string, next: string) {
  if (!HANDLE.test(next)) throw new HTTPException(400, { message: "Use 3–24 letters, digits or underscores" });
  if (RESERVED.has(next)) throw new HTTPException(400, { message: "Choose another username" });
  if (next === before) throw new HTTPException(400, { message: "That is already your username" });
  await limit(`rename:${uid}`, 5, 86400, "You've changed your username a lot today. Try again tomorrow.");
  const taken = () => new HTTPException(409, { message: "That username is taken" });
  const db = await pool.connect();
  try {
    await db.query("begin");
    if ((await db.query(`${held} and user_id <> $2`, [next, uid])).rowCount) throw taken();
    await db.query("delete from old_handles where handle = $1", [next]);
    await db.query(
      `update "user" set username = $2, "displayUsername" = $2, "updatedAt" = now(),
         name = case when name = username then $2 else name end,
         email = case when email like '%@users.invalid' then $2 || '@users.invalid' else email end
       where id = $1`, [uid, next]);
    await db.query(`insert into old_handles (handle, user_id) values ($1, $2)
      on conflict (handle) do update set user_id = excluded.user_id, at = now()`, [before, uid]);
    // Rooms keep a copy of the name next to each member.
    await db.query(`update listening_rooms set revision = revision + 1,
      state = jsonb_set(state, array['members', $1::text, 'handle'], to_jsonb($2::text)) where state->'members' ? $1`, [uid, next]);
    await db.query("commit");
  } catch (error) {
    await db.query("rollback").catch(() => {});
    if ((error as { code?: string }).code === "23505") throw taken();
    throw error;
  } finally {
    db.release();
  }
}

export type Reach = "messages" | "invites";
/** Whether someone accepts messages or invitations from this person. */
export async function reachable(from: string, to: string, what: Reach) {
  const [rule] = await query<{ who: string; follows: boolean }>(
    `select p.${what} as who, exists(select 1 from follows where follower = $2 and followee = $1) as follows
     from privacy p where p.user_id = $2`, [from, to]);
  if (!rule || rule.who === "everyone" || (rule.who === "following" && rule.follows)) return;
  const noun = what === "messages" ? "messages" : "invitations";
  throw new HTTPException(403, { message: rule.who === "nobody" ? `This person doesn't take ${noun}` : `This person only takes ${noun} from people they follow` });
}

/** Everything kept about an account, sent in parts because it can be larger than one response may be. */
export function everything(uid: string) {
  const parts: [string, string][] = [
    ["profile", `select username, name, coalesce(bio, '') as bio, "createdAt" from "user" where id = $1`],
    ["playlists", "select id, name, description, is_public, tracks, rules, children, hidden_tracks, updated_at from playlists where user_id = $1 and not deleted"],
    ["saved", "select kind, item_id, data, at from saved_items where user_id = $1 and not removed"],
    ["history", "select data from music_plays where user_id = $1 order by revision"],
    ["messages", `select a.username as "from", b.username as "to", m.body, m.attachment, m.created_at from direct_messages m
      join "user" a on a.id = m.sender join "user" b on b.id = m.recipient where $1 in (m.sender, m.recipient) order by m.seq`],
    ["following", `select u.username from follows f join "user" u on u.id = f.followee where f.follower = $1`],
    ["followers", `select u.username from follows f join "user" u on u.id = f.follower where f.followee = $1`],
    ["blocked", `select u.username from blocks b join "user" u on u.id = b.blocked where b.blocker = $1`],
    ["links", "select slug, kind, target, data, note, created_at, expires_at, views, plays from share_links where user_id = $1"],
    ["playback", "select data from playback_backups where user_id = $1"],
    ["devices", `select "userAgent", "createdAt" from "session" where "userId" = $1 and "expiresAt" > now()`],
  ];
  const encoder = new TextEncoder();
  let at = 0;
  return new ReadableStream<Uint8Array>({
    async pull(stream) {
      if (at === parts.length) { stream.enqueue(encoder.encode("\n}\n")); return stream.close(); }
      const [name, sql] = parts[at];
      const rows = await query(sql, [uid]);
      stream.enqueue(encoder.encode(`${at++ ? "," : "{"}\n${JSON.stringify(name)}: ${JSON.stringify(rows)}`));
    },
  });
}
