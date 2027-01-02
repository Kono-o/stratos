import {rule} from "./rules.ts";
import {historyRequest,historyPage,startHistory} from "./history.ts";
import {watchedRules,roomList,roomFor,roomView,createRoom,editRoom,openRoom,updateRoom} from "./rooms.ts";
import { Hono } from "hono";
import { HTTPException } from "hono/http-exception";
import { z } from "zod";
import { auth, HANDLE, RESERVED } from "./auth.ts";
import { everything, held, newRecoveryCode, PASSWORD, reachable, recover, rename } from "./account.ts";
import { pool, query } from "./db.ts";
import { address, limit } from "./limits.ts";
import { card, SHAPES, type Shape } from "./card.ts";
import { byLink, changeLink, counted, draft as draftLink, dropLink, editLink, join as joinRoom, makeLink, myLinks, newLink, resolve } from "./links.ts";
import { oembed } from "./pages.ts";

type User = { id: string; name: string; username?: string | null; bio?: string | null };
type Env = { Variables: { me: User | null; sessionId: string } };

const id = z.string().min(1).max(600);
const text = (max: number) => z.string().max(max);
const albumSlot=z.object({release:id,position:z.int().min(1).max(2000),size:z.int().min(2).max(2000),edition:z.string().max(36)})
  .refine(slot=>slot.position<=slot.size);
// Song details come from other services. Shorten what is too long, so one odd song can't block the whole library.
const clip = (max: number) => z.string().transform(value => value.length > max ? value.slice(0, max).toWellFormed() : value);
const optionalId = id.nullish().catch(null), link = text(1000).nullish().catch(null);
const track = z.object({
  id, title: clip(400), artist: clip(400), artistId: optionalId, album: clip(400).nullish(), albumId: optionalId,
  art: link, durationMs: z.number().nonnegative().default(0), genre: clip(100).nullish(),
  albumSlot:albumSlot.nullish().catch(null),
  otherAlbums:z.array(z.object({slot:albumSlot,title:text(400)})).max(8).optional().catch([]),
  albumArtist: text(400).nullish().catch(null), genres: z.array(text(100)).max(100).optional().catch([]),
  releaseDate: text(50).nullish().catch(null), releaseType: text(60).nullish().catch(null), explicit: z.boolean().nullish().catch(null),
  bpm: z.int().min(1).max(500).nullish().catch(null), mood: text(400).nullish().catch(null),
  tags: z.array(text(100)).max(100).optional().catch([]),
  licence: clip(300).nullish(), canSave: z.boolean().default(false), page: link,
});
const stamps = z.record(z.string().max(700), z.int());
const sync = z.object({
  // What the device already holds and when each item changed. With it, only differences are sent back.
  known: z.object({ playlists: stamps, saved: stamps }).optional(),
  watchedRooms:z.array(z.uuid()).max(20).default([]),
  supportsConditions:z.boolean().default(false),
  playlists: z.array(z.object({
    id: z.uuid(), name: z.string().transform(name => name.trim().slice(0, 100).toWellFormed().trim() || "Untitled playlist"), description: clip(500).default(""), isPublic: z.boolean().default(false),
    children: z.array(z.uuid()).max(100).optional(),
    draft:z.strictObject({room:z.uuid(),base:z.array(z.string().regex(/^yt:[\w-]{11}$/)).max(200)
      .refine(ids=>new Set(ids).size===ids.length)}).optional(),
    // Omitted by older clients. An explicit empty array clears the rule.
    rules: z.array(rule).max(1).optional(),
    sections: z.array(rule).max(12).optional(),
    excluded: z.array(id.refine(value => !value.startsWith("local:"))).max(500).optional(),
    updatedAt: z.number().int(), deleted: z.boolean().default(false),
    // Version 0.2.1 leaves this out when a playlist is empty or deleted.
    tracks: z.array(track).max(2000).default([]),
  })).max(500).default([]),
  saved: z.array(z.object({
    kind: z.enum(["track", "album", "artist"]), itemId: id, data: z.record(z.string(), z.unknown()), at: z.number().int(), removed: z.boolean().default(false),
  })).max(5000).default([]),
});

const PERSON = `u.id, u.username as handle, u.name, coalesce(u.bio, '') as bio, coalesce(u.face, '') as face,
  (select count(*)::int from follows where followee = u.id) as followers,
  (select count(*)::int from follows where follower = u.id) as following,
  exists(select 1 from follows where follower = $1 and followee = u.id) as "isFollowed"`;
// Someone who blocked you, or whom you blocked, is simply not there.
const VISIBLE = `u.username is not null and not exists (
  select 1 from blocks b where (b.blocker = u.id and b.blocked = $1) or (b.blocker = $1 and b.blocked = u.id))`;
const LIST = `p.id, p.name, p.description, p.is_public as "isPublic", p.updated_at::float8 as "updatedAt",
  jsonb_array_length(p.tracks) as count, u.username as "ownerHandle", u.name as "ownerName",
  (select coalesce(jsonb_agg(distinct t->>'art') filter (where t->>'art' is not null), '[]')
     from (select t from jsonb_array_elements(p.tracks) with ordinality x(t, n) where n <= 12) s) as covers`;

/** Postgres stores neither NUL nor half of an emoji, and both turn up in song titles and pasted text. */
function storable(value: unknown): unknown {
  if (typeof value === "string") return value.replaceAll("\0", "").toWellFormed();
  if (Array.isArray(value)) return value.map(storable);
  if (value && typeof value === "object") return Object.fromEntries(Object.entries(value).map(([key, v]) => [storable(key), storable(v)]));
  return value;
}
async function json(request: Request) {
  try {
    const raw = await request.text(), value = JSON.parse(raw);
    return /\\u(?:0000|d[89a-f])/i.test(raw) ? storable(value) : value;
  } catch { return null; }
}

async function read<T extends z.ZodType>(request: Request, schema: T): Promise<z.infer<T>> {
  const result = schema.safeParse(await json(request));
  if (!result.success) throw new HTTPException(400, { message: result.error.issues[0]?.message ?? "Invalid request" });
  return result.data;
}

export const app = new Hono<Env>().basePath("/api");

app.onError((error, c) => {
  if (error instanceof HTTPException) return c.json({ message: error.message }, error.status);
  console.error(error);
  return c.json({ message: "Something went wrong on our side. Try again in a moment." }, 500);
});
app.notFound((c) => c.json({ message: "Not found" }, 404));

const credentials = z.strictObject({
  username: z.string().trim().toLowerCase().regex(HANDLE, "Use 3–24 letters, digits or underscores"),
  password: z.string().min(1).max(128),
});

app.get("/account-version", async c => {
  c.header("Cache-Control", "no-store");
  const rows = await query("select name from stratos_migrations where name='username-v1'");
  return c.json({ version: rows.length });
});

app.get("/auth/available/:handle", async c => {
  const handle = c.req.param("handle").toLowerCase();
  const available = HANDLE.test(handle) && !RESERVED.has(handle) &&
    !(await query(`select 1 from "user" where username = $1 union all ${held}`, [handle])).length;
  c.header("Cache-Control", "no-store");
  return c.json({ available });
});

// Keep Better Auth's validation, password hashing and request throttling. Its required
// address is an internal non-deliverable identifier, never accepted from a client.
for (const action of ["sign-up", "sign-in"]) {
  app.post("/auth/" + action + "/username", async c => {
    const { username, password } = await read(c.req.raw, credentials);
    const creating = action === "sign-up";
    if (creating && (RESERVED.has(username) || password.length < 8))
      throw new HTTPException(400, { message: RESERVED.has(username) ? "Choose another username" : "Use at least 8 characters" });
    if (creating && (await query(held, [username])).length) throw new HTTPException(409, { message: "That username is taken" });
    const url = new URL(c.req.url);
    if (creating) url.pathname = "/api/auth/sign-up/email";
    const headers = new Headers(c.req.raw.headers);
    headers.delete("content-length");
    headers.set("content-type", "application/json");
    const data = creating ? { username, password, name: username, email: username + "@users.invalid" } : { username, password };
    const response = await auth.handler(new Request(url, { method: "POST", headers, body: JSON.stringify(data) }));
    if (!response.ok) return response;
    const result = await response.json() as { token?: string; user?: User };
    if (creating && result.token) await query("delete from old_handles where handle = $1", [username]);
    if (!result.token || !result.user) throw new HTTPException(409, { message: "Username unavailable. Try signing in." });
    c.header("Cache-Control", "no-store");
    return c.json({ token: result.token, user: { name: result.user.name, username: result.user.username } });
  });
}
app.post("/auth/recover", async c => {
  const body = await read(c.req.raw, credentials.extend({ code: z.string().trim().min(8, "Enter your whole recovery code").max(80), password: z.string().min(8, PASSWORD).max(128, PASSWORD) }));
  await recover(c.req.raw, body.username, body.code, body.password);
  c.header("Cache-Control", "no-store");
  return c.json({ ok: true });
});
app.post("/auth/sign-out", c => auth.handler(c.req.raw));
app.all("/auth/*", c => c.json({ message: "Update Stratos to use username sign-in" }, 410));

app.use("*", async (c, next) => {
  const session = c.req.header("authorization") ? await auth.api.getSession({ headers: c.req.raw.headers }) : null;
  c.set("sessionId",session?.session.id ?? "");
  c.set("me", (session?.user as User | undefined) ?? null);
  await next();
});

// Public pages. A signed-in viewer also gets their follow state and blocks applied.
const viewer = (me: User | null) => me?.id ?? "";
async function person(me: User | null, handle: string) {
  const [found] = await query(`select ${PERSON} from "user" u
    where (u.username = $2 or u.id = (select user_id from old_handles where handle = $2)) and ${VISIBLE}
    order by u.username = $2 desc limit 1`, [viewer(me), handle.toLowerCase()]);
  if (!found) throw new HTTPException(404, { message: "That profile isn't available" });
  return found;
}

app.get("/people/:handle", async (c) => {
  const me = c.get("me");
  const found = await person(me, c.req.param("handle"));
  const playlists = await query(
    `select ${LIST} from playlists p join "user" u on u.id = p.user_id
     where p.user_id = $1 and p.is_public and not p.deleted order by p.updated_at desc limit 100`, [found.id]);
  const { id: _, ...profile } = found;
  return c.json({ ...profile, isMe: found.id === me?.id, playlists });
});

app.get("/playlists/:id", async (c) => {
  const key = z.uuid().safeParse(c.req.param("id"));
  const [found] = key.success ? await query(
    `select ${LIST}, p.tracks from playlists p join "user" u on u.id = p.user_id
     where p.id = $2 and not p.deleted and (p.user_id = $1 or (p.is_public and ${VISIBLE}))`, [viewer(c.get("me")), key.data]) : [];
  if (!found) throw new HTTPException(404, { message: "This playlist is private or no longer exists" });
  return c.json(found);
});

const shapeOf = (value: unknown): Shape => typeof value === "string" && Object.hasOwn(SHAPES, value) ? value as Shape : "wide";
app.get("/og/*", async (c) => {
  const path = new URL(c.req.url).pathname.replace(/^\/api\/og/, "").replace(/\.png$/, "");
  const shown = await resolve(path);
  if (!shown) throw new HTTPException(404, { message: "Nothing to show" });
  const { png, whole } = await card(shown, shapeOf(c.req.query("shape")));
  // A card whose cover didn't load is only kept for a moment. Its address changes when the link does.
  return c.body(png, 200, { "Content-Type": "image/png", "Cache-Control": whole ? "public, max-age=3600, s-maxage=86400" : "public, max-age=60, s-maxage=60" });
});
app.get("/oembed", oembed);

app.get("/links/:slug", async (c) => {
  const found = await byLink(c.req.param("slug"));
  const me = c.get("me");
  if (!found || me && (await query("select 1 from blocks where (blocker = $1 and blocked = $2) or (blocker = $2 and blocked = $1)", [me.id, found.row.user_id])).length)
    throw new HTTPException(404, { message: "This link has ended or never existed" });
  if (me?.id !== found.row.user_id) await counted(found.row.slug, "views");
  c.header("Cache-Control", "no-store");
  return c.json({ ...found.shown, lists: undefined });
});
app.post("/links/:slug/played", async (c) => {
  const slug = c.req.param("slug").toLowerCase();
  await limit(`played:${slug}:${address(c.req.raw.headers)}`, 5, 3600);
  await counted(slug, "plays");
  return c.json({ ok: true });
});

const signedIn = new Hono<{ Variables: { me: User; sessionId:string } }>();
signedIn.use("*", async (c, next) => {
  if (!c.get("me")) throw new HTTPException(401, { message: "Sign in to continue" });
  await next();
});

const handoff=z.strictObject({
  tracks:z.array(z.strictObject({
    id:z.string().regex(/^yt:[\w-]{11}$/),title:text(400),artist:text(400),
    durationMs:z.int().min(0).max(604800000),episode:z.boolean().optional()
  })).min(1).max(2000),
  index:z.int().nonnegative(),positionMs:z.int().min(0).max(604800000),
  pins:z.array(z.int().nonnegative()).max(2000),playing:z.boolean(),
  repeat:z.int().min(0).max(2).optional(),ranks:z.array(z.int().nonnegative()).max(2000).optional()
}).refine(q=>q.index<q.tracks.length && q.pins.every(n=>n<q.tracks.length)
    && (!q.ranks || q.ranks.length===q.tracks.length && new Set(q.ranks).size===q.tracks.length && q.ranks.every(n=>n<q.tracks.length)));
signedIn.put("/handoff",async c=>{
  const data=JSON.stringify(await read(c.req.raw,handoff));
  if(data.length>750000) throw new HTTPException(413,{message:"Queue too large to transfer"});
  const revision=crypto.randomUUID();
  await query(`insert into queue_handoffs(user_id,revision,data) values($1,$2,$3)
    on conflict(user_id) do update set revision=$2,data=$3,created_at=now()`,[c.get("me").id,revision,data]);
  return c.json({revision});
});
signedIn.get("/handoff",async c=>{
  c.header("Cache-Control","no-store");
  const [row]=await query("select revision,data from queue_handoffs where user_id=$1",[c.get("me").id]);
  if(!row) throw new HTTPException(404,{message:"No queue waiting for this account"});
  return c.json(row);
});
signedIn.delete("/handoff/:revision",async c=>{
  const revision=z.uuid().safeParse(c.req.param("revision"));
  if(!revision.success) throw new HTTPException(400);
  const rows=await query("delete from queue_handoffs where user_id=$1 and revision=$2 returning revision",[c.get("me").id,revision.data]);
  if(!rows.length) throw new HTTPException(409,{message:"The queue changed or was already picked up"});
  return c.json({ok:true});
});

signedIn.post("/history/start",async c=>c.json(await startHistory(c.get("me").id)));
signedIn.post("/history",async c=>c.json(await historyPage(c.get("me").id,await read(c.req.raw,historyRequest))));
signedIn.delete("/history",async c=>{
  await query("delete from history_generations where user_id=$1",[c.get("me").id]);
  return c.json({ok:true});
});

signedIn.get("/devices", async c=>{
  c.header("Cache-Control","no-store");
  const rows=await query(`select id, id=$2 as current, left(coalesce("userAgent",''),100) as agent,
    floor(extract(epoch from "createdAt")*1000)::float8 as started
    from "session" where "userId"=$1 and "expiresAt">now()
    order by "createdAt" desc limit 100`,[c.get("me").id,c.get("sessionId")]);
  return c.json(rows);
});
signedIn.delete("/devices/:id",async c=>{
  if(c.req.param("id")==="others") {
    const ended=await query(`delete from "session" where "userId"=$1 and id<>$2 returning id`,[c.get("me").id,c.get("sessionId")]);
    return c.json({ended:ended.length});
  }
  const rows=await query(`delete from "session" where "userId"=$1 and id=$2 and id<>$3 returning id`,
    [c.get("me").id,c.req.param("id"),c.get("sessionId")]);
  if(!rows.length) throw new HTTPException(404,{message:"Other session unavailable"});
  return c.json({ok:true});
});

const playbackBackup=z.strictObject({
  version:z.literal(1),
  groups:z.array(z.array(z.string().regex(/^yt:[\w-]{11}$/)).min(2).max(100)).max(500).default([]),
  collections:z.record(text(256),z.strictObject({
    order:z.enum(["IN_ORDER","RANDOM","BALANCED"]).optional(), offline:z.boolean().optional(),
    linked:z.boolean().nullable().optional(), skipExplicit:z.boolean().optional(), crossfade:z.int().min(0).max(10).nullable().optional()
  })).default({}),
  episodes:z.array(z.strictObject({
    trackId:z.string().regex(/^yt:[\w-]{11}$/), positionMs:z.int().nonnegative(), durationMs:z.int().nonnegative(),
    updatedAt:z.int().nonnegative(),finished:z.boolean(), title:text(400),artist:text(400),
    marks:z.array(z.int().nonnegative()).max(30).default([])
  })).max(500).default([])
});
signedIn.get("/playback-backup",async c=>{
  const [row]=await query("select data from playback_backups where user_id=$1",[c.get("me").id]);
  if(!row) throw new HTTPException(404,{message:"No backup saved yet"});
  return c.json(row.data);
});
signedIn.put("/playback-backup",async c=>{
  const data=JSON.stringify({...await read(c.req.raw,playbackBackup),revision:crypto.randomUUID()});
  if(data.length>750000) throw new HTTPException(413,{message:"Playback backup too large"});
  await query("insert into playback_backups(user_id,data) values($1,$2) on conflict (user_id) do update set data=excluded.data",[c.get("me").id,data]);
  return c.json({ok:true});
});
// A conditional update cannot recreate a deleted backup or overwrite a concurrent edit.
signedIn.post("/playback-backup",async c=>{
  const input=await read(c.req.raw,z.strictObject({
    expected:z.union([z.uuid(),z.literal("legacy"),z.literal("create")]),data:playbackBackup
  }));
  const revision=crypto.randomUUID();
  const body=JSON.stringify({...input.data,revision});
  if(body.length>750000) throw new HTTPException(413,{message:"Playback backup too large"});
  const uid=c.get("me").id;
  const rows=input.expected==="create"
    ? await query("insert into playback_backups(user_id,data) values($1,$2) on conflict do nothing returning user_id",[uid,body])
    : await query("update playback_backups set data=$2 where user_id=$1 and coalesce(data->>'revision','legacy')=$3 returning user_id",[uid,body,input.expected]);
  if(!rows.length) throw new HTTPException(409,{message:"Playback backup changed. Sync again."});
  return c.json({revision});
});
signedIn.delete("/playback-backup",async c=>{
  await query("delete from playback_backups where user_id=$1",[c.get("me").id]);
  return c.json({ok:true});
});

signedIn.get("/rooms",async c=>c.json(await roomList(c.get("me").id)));
signedIn.get("/rooms/:id",async c=>c.json(roomView(await roomFor(c.get("me").id,c.req.param("id")))));
signedIn.post("/rooms",async c=>{
  const me=c.get("me"), input=await read(c.req.raw,createRoom);
  const guest=input.guest ? await person(me,input.guest) : null;
  if(guest) await reachable(me.id,guest.id,"invites");
  return c.json(await openRoom(me.id,guest?.id??null,input));
});
signedIn.post("/rooms/:id",async c=>c.json(await updateRoom(c.get("me").id,c.req.param("id"),await read(c.req.raw,editRoom))));

const attachment = z.discriminatedUnion("kind", [
  z.object({ kind: z.literal("track"), id: z.string().regex(/^yt:[\w-]{11}$/), title: text(400).min(1), artist: text(400) }),
  z.object({ kind: z.literal("album"), id: z.string().regex(/^yt:(MPREb_|VL)[\w-]{4,80}$/), title: text(400).min(1) }),
  z.object({ kind: z.literal("playlist"), id: z.uuid() }),
]);
const draft = z.strictObject({
  clientId: z.uuid(), body: text(2000).trim().default(""), attachment: attachment.optional(),
}).refine(m => m.body || m.attachment, "Write something or attach music");
const messageFields = `m.seq::text as id, m.sender = $1 as mine, m.body,
  (extract(epoch from m.created_at) * 1000)::bigint::float8 as at, m.seen_at is not null as seen,
  case when m.attachment->>'kind' = 'playlist' then
    (select jsonb_build_object('kind','playlist','id',p.id,'title',p.name)
       from playlists p where p.id = (m.attachment->>'id')::uuid and p.is_public and not p.deleted and p.user_id = m.sender)
    else m.attachment end as attachment, m.attachment is not null as attached`;

signedIn.get("/messages", async c => {
  const rows = await query(`with latest as (
    select distinct on (peer) peer, seq from (
      select recipient as peer, seq from direct_messages where sender = $1
      union all select sender, seq from direct_messages where recipient = $1
    ) pairs order by peer, seq desc
  )
  select u.username as handle, u.name, m.body, m.attachment is not null as attached,
    (select count(*)::int from direct_messages d where d.recipient = $1 and d.sender = u.id and d.seen_at is null) as unread
  from latest l join "user" u on u.id = l.peer join direct_messages m on m.seq = l.seq
  where ${VISIBLE} order by l.seq desc limit 100`, [c.get("me").id]);
  return c.json(rows);
});

const cursor = z.string().regex(/^[1-9][0-9]{0,18}$/).refine(s => BigInt(s) <= 9223372036854775807n);
signedIn.get("/messages/:handle", async c => {
  const me = c.get("me");
  const peer = await person(me, c.req.param("handle"));
  const before = cursor.optional().safeParse(c.req.query("before"));
  if (!before.success) throw new HTTPException(400, { message: "Invalid page" });
  return c.json(await query(`select ${messageFields} from direct_messages m
    where ((sender=$1 and recipient=$2) or (recipient=$1 and sender=$2))
    and ($3::bigint is null or seq < $3) order by seq desc limit 50`, [me.id, peer.id, before.data ?? null]));
});

signedIn.post("/messages/:handle/seen", async c => {
  const me = c.get("me");
  const peer = await person(me, c.req.param("handle"));
  const { through } = await read(c.req.raw, z.object({ through: cursor }));
  await query(`update direct_messages set seen_at=now()
    where sender=$1 and recipient=$2 and seq <= $3 and seen_at is null`, [peer.id, me.id, through]);
  return c.json({ ok: true });
});

signedIn.post("/messages/:handle", async c => {
  const me = c.get("me");
  const peer = await person(me, c.req.param("handle"));
  if (peer.id === me.id) throw new HTTPException(400, { message: "Choose another person" });
  await reachable(me.id, peer.id, "messages");
  const item = await read(c.req.raw, draft);
  const ref = item.attachment;
  if (ref?.kind === "playlist" && !(await query(
    "select id from playlists where id=$1 and user_id=$2 and is_public and not deleted", [ref.id, me.id])).length)
    throw new HTTPException(403, { message: "Only your public playlists can be sent" });
  const values = [me.id, peer.id, item.clientId, item.body, ref ? JSON.stringify(ref) : null];
  const [saved] = await query(`insert into direct_messages(sender,recipient,client_id,body,attachment)
    select $1,$2,$3,$4,$5 where
      (select count(*) from direct_messages where sender=$1 and created_at > now()-interval '1 minute') < 30
      and not exists (select 1 from blocks where (blocker=$1 and blocked=$2) or (blocker=$2 and blocked=$1))
    on conflict (sender,client_id) do nothing returning seq::text as id`, values);
  if (saved) return c.json(saved);
  const [prior] = await query(`select seq::text as id, recipient=$2 and body=$4 and attachment is not distinct from $5::jsonb as same
    from direct_messages where sender=$1 and client_id=$3`, values);
  if (prior?.same) return c.json({ id: prior.id });
  if (prior) throw new HTTPException(409, { message: "This message identifier was already used" });
  throw new HTTPException(429, { message: "Please wait before sending more messages" });
});

signedIn.get("/me", async (c) => {
  const me = c.get("me");
  const [profile] = await query(`select ${PERSON}, exists(select 1 from recovery_codes where user_id = u.id) as "hasRecoveryCode"
    from "user" u where u.id = $1`, [me.id]);
  return c.json(profile);
});

signedIn.post("/me/recovery-code", async (c) => {
  c.header("Cache-Control", "no-store");
  return c.json({ code: await newRecoveryCode(c.get("me").id) });
});

signedIn.put("/me/face", async (c) => {
  const { face } = await read(c.req.raw, z.strictObject({ face: z.string().regex(/^[a-z0-9]{0,16}$/) }));
  await query(`update "user" set face = $2, "updatedAt" = now() where id = $1`, [c.get("me").id, face]);
  return c.json({ ok: true });
});

signedIn.post("/me/username", async (c) => {
  const me = c.get("me");
  const { username } = await read(c.req.raw, z.strictObject({ username: z.string().trim().toLowerCase() }));
  await rename(me.id, me.username!, username);
  return c.json({ username });
});

signedIn.post("/me/password", async (c) => {
  const me = c.get("me");
  const body = await read(c.req.raw, z.strictObject({ current: z.string().min(1).max(128), next: z.string().min(8, PASSWORD).max(128, PASSWORD) }));
  if (body.current === body.next) throw new HTTPException(400, { message: "That is already your password" });
  await limit(`password:${me.id}`, 10, 3600);
  const changed = await auth.api.changePassword({
    body: { currentPassword: body.current, newPassword: body.next, revokeOtherSessions: true }, headers: c.req.raw.headers,
  }).catch(() => null);
  if (!changed?.token) throw new HTTPException(403, { message: "Your current password isn't right" });
  c.header("Cache-Control", "no-store");
  return c.json({ token: changed.token });
});

signedIn.get("/links", async (c) => c.json(await myLinks(c.get("me").id)));
signedIn.post("/links", async (c) => c.json(await makeLink(c.get("me").id, await read(c.req.raw, newLink))));
/** The picture a link would have, while it's still being put together. */
signedIn.post("/links/preview", async (c) => {
  const me = c.get("me");
  await limit(`preview:${me.id}`, 600, 3600);
  const { png } = await card(await draftLink(me.id, { handle: me.username!, name: me.name }, await read(c.req.raw, newLink)), shapeOf(c.req.query("shape")));
  return c.body(png, 200, { "Content-Type": "image/png", "Cache-Control": "no-store" });
});
signedIn.post("/links/:slug/join", async (c) => c.json(await joinRoom(c.get("me").id, c.get("me").username!, c.req.param("slug"))));
signedIn.patch("/links/:slug", async (c) => c.json(await changeLink(c.get("me").id, c.req.param("slug").toLowerCase(), await read(c.req.raw, editLink))));
signedIn.delete("/links/:slug", async (c) => {
  await dropLink(c.get("me").id, c.req.param("slug").toLowerCase());
  return c.json({ ok: true });
});

const reach = z.enum(["everyone", "following", "nobody"]);
signedIn.get("/me/privacy", async (c) => {
  const [row] = await query("select messages, invites, listed from privacy where user_id = $1", [c.get("me").id]);
  return c.json(row ?? { messages: "everyone", invites: "everyone", listed: true });
});
signedIn.put("/me/privacy", async (c) => {
  const body = await read(c.req.raw, z.strictObject({ messages: reach, invites: reach, listed: z.boolean() }));
  await query(`insert into privacy (user_id, messages, invites, listed) values ($1, $2, $3, $4)
    on conflict (user_id) do update set messages = $2, invites = $3, listed = $4`, [c.get("me").id, body.messages, body.invites, body.listed]);
  return c.json({ ok: true });
});

signedIn.get("/me/export", async (c) => {
  await limit(`export:${c.get("me").id}`, 10, 3600);
  return new Response(everything(c.get("me").id), { headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } });
});

signedIn.patch("/me", async (c) => {
  const body = await read(c.req.raw, z.object({ name: z.string().trim().min(1, "Enter a name").max(50), bio: z.string().trim().max(200, "Keep your bio under 200 characters") }));
  await query(`update "user" set name = $2, bio = $3, "updatedAt" = now() where id = $1`, [c.get("me").id, body.name, body.bio]);
  return c.json({ ok: true });
});

signedIn.post("/me/delete", async (c) => {
  const { password } = await read(c.req.raw, z.object({ password: z.string() }));
  const me = c.get("me");
  const ok = await auth.api.verifyPassword({ body: { password }, headers: c.req.raw.headers }).then((r) => r.status, () => false);
  if (!ok) throw new HTTPException(403, { message: "That password isn't right" });
  await query(`with removed as (update listening_rooms set state=state #- array['members',$1::text],revision=revision+1
    where state->'members' ? $1) delete from "user" where id = $1`, [me.id]);
  return c.json({ ok: true });
});

signedIn.get("/people", async (c) => {
  const q = (c.req.query("q") ?? "").trim().replace(/[\\%_]/g, "\\$&");
  if (q.length < 2) return c.json([]);
  return c.json((await query(
    `select ${PERSON} from "user" u where ${VISIBLE} and u.id <> $1 and (u.username = lower($2) or not exists (select 1 from privacy where user_id = u.id and not listed)) and (u.username ilike $2 || '%' or u.name ilike '%' || $2 || '%')
     order by (u.username = lower($2)) desc, followers desc limit 20`, [c.get("me").id, q])).map(({ id: _, ...p }) => p));
});

for (const [path, join, match] of [["followers", "follower", "followee"], ["following", "followee", "follower"]] as const) {
  signedIn.get(`/people/:handle/${path}`, async (c) => {
    const found = await person(c.get("me"), c.req.param("handle")!);
    return c.json((await query(
      `select ${PERSON} from follows f join "user" u on u.id = f.${join} where f.${match} = $2 and ${VISIBLE} order by f.created_at desc limit 200`,
      [c.get("me").id, found.id])).map(({ id: _, ...p }) => p));
  });
}

signedIn.on(["PUT", "DELETE"], "/people/:handle/follow", async (c) => {
  const me = c.get("me");
  const found = await person(me, c.req.param("handle")!);
  if (found.id === me.id) throw new HTTPException(400, { message: "You can't follow yourself" });
  await query(c.req.method === "PUT"
    ? "insert into follows (follower, followee) values ($1, $2) on conflict do nothing"
    : "delete from follows where follower = $1 and followee = $2", [me.id, found.id]);
  return c.json({ ok: true });
});

signedIn.get("/blocks", async (c) => c.json(await query(
  `select u.username as handle, u.name from blocks b join "user" u on u.id = b.blocked where b.blocker = $1 order by b.created_at desc`, [c.get("me").id])));

signedIn.on(["PUT", "DELETE"], "/people/:handle/block", async (c) => {
  const me = c.get("me");
  const [found] = await query<{ id: string }>(`select id from "user" where username = $1`, [c.req.param("handle")!.toLowerCase()]);
  if (!found || found.id === me.id) throw new HTTPException(404, { message: "That profile isn't available" });
  if (c.req.method === "PUT") {
    await query(`with gone as (delete from follows where (follower = $1 and followee = $2) or (follower = $2 and followee = $1))
      insert into blocks (blocker, blocked) values ($1, $2) on conflict do nothing`, [me.id, found.id]);
  } else {
    await query("delete from blocks where blocker = $1 and blocked = $2", [me.id, found.id]);
  }
  return c.json({ ok: true });
});

signedIn.post("/people/:handle/report", async (c) => {
  const { reason } = await read(c.req.raw, z.object({ reason: z.string().trim().min(1).max(1000) }));
  const found = await person(c.get("me"), c.req.param("handle")!);
  await query("insert into reports (reporter, subject, reason) values ($1, $2, $3)", [c.get("me").id, found.id, reason]);
  return c.json({ ok: true });
});

signedIn.get("/feed", async (c) => c.json(await query(
  `select ${LIST} from follows f join "user" u on u.id = f.followee join playlists p on p.user_id = u.id
   where f.follower = $1 and p.is_public and not p.deleted and jsonb_array_length(p.tracks) > 0 and ${VISIBLE}
   order by p.updated_at desc limit 30`, [c.get("me").id])));

// Functions can return 4.5 MB at most, so a large library is handed over in parts.
const PLAYLIST_BYTES = 2_500_000, SAVED_ROWS = 1500;
/** Items the device lacks or holds another version of. Items it just sent come first, as their confirmation. */
async function differences(me: string, known: { playlists: Record<string, number>; saved: Record<string, number> }, lists: string[], items: string[]) {
  const [changed, saved] = await Promise.all([
    query<{ id: string; size: number }>(
      `select p.id, octet_length(p.tracks::text) as size from playlists p left join jsonb_each_text($2::jsonb) k on k.key = p.id::text
       where p.user_id = $1 and (p.id = any($3::uuid[]) or case when k.key is null then not p.deleted else k.value::bigint <> p.updated_at end)
       order by p.id = any($3::uuid[]) desc, p.updated_at desc, p.id`, [me, JSON.stringify(known.playlists), lists]),
    query(
      `select s.kind, s.item_id as "itemId", case when s.removed then '{}'::jsonb else s.data end as data, s.at::float8 as at, s.removed
       from saved_items s left join jsonb_each_text($2::jsonb) k on k.key = s.kind || ':' || s.item_id
       where s.user_id = $1 and (s.kind || ':' || s.item_id = any($3::text[]) or case when k.key is null then not s.removed else k.value::bigint <> s.at end)
       order by s.kind || ':' || s.item_id = any($3::text[]) desc, s.at desc, s.kind, s.item_id limit ${SAVED_ROWS + 1}`,
      [me, JSON.stringify(known.saved), items]),
  ]);
  let size = 0;
  const playlists: string[] = [];
  for (const row of changed) {
    size += row.size + 1000;
    if (playlists.length && size > PLAYLIST_BYTES) break;
    playlists.push(row.id);
  }
  return { playlists, saved: saved.slice(0, SAVED_ROWS), more: playlists.length < changed.length || saved.length > SAVED_ROWS };
}

/** Takes the device's unsent changes, keeps the newest version of each item, and returns the whole library. */
signedIn.post("/sync", async (c) => {
  const me = c.get("me");
  const body = await read(c.req.raw, sync);
  // A phone with a fast clock shouldn't be able to win every future conflict.
  const latest = Date.now() + 60_000;
  const db = body.playlists.length || body.saved.length ? await pool.connect() : null;
  if (db) try {
    await db.query("begin");
    // Serialize graph edits per owner so simultaneous syncs cannot create a loop.
    if (body.playlists.length) await db.query('select id from "user" where id=$1 for update', [me.id]);
    // Legacy clients can edit a title or direct tracks, but cannot replace sections they cannot represent.
    const protectedIds = body.playlists.some(p => !p.deleted && !p.sections && p.rules)
      ? new Set((await db.query<{ id: string }>(
        `select id from playlists where user_id=$1 and (jsonb_array_length(rules)>1
          or coalesce(rules->0->>'name','')<>'' or rules->0->>'enabled'='false' or rules->0->>'order'='DAILY')`, [me.id])).rows.map(r => r.id))
      : new Set<string>();
    const nestedIds=!body.supportsConditions && body.playlists.length
      ? new Set((await db.query<{id:string}>(`select id from playlists where user_id=$1 and exists
        (select from jsonb_array_elements(rules) r where r ? 'groups')`,[me.id])).rows.map(r=>r.id))
      : new Set<string>();
    for (const p of body.playlists) {
      const sections = nestedIds.has(p.id) ? undefined : p.sections ?? (protectedIds.has(p.id) ? undefined : p.rules);
      await db.query(
        `insert into playlists (id, user_id, name, description, is_public, tracks, updated_at, deleted, children, rules, hidden_tracks, room_draft)
         values ($1, $2, $3, $4, $5, $6, $7, $8, coalesce($9::jsonb, '[]'::jsonb), coalesce($10::jsonb, '[]'::jsonb), coalesce($11::jsonb, '[]'::jsonb), $12::jsonb)
         on conflict (id) do update set name = excluded.name, description = excluded.description, is_public = excluded.is_public and coalesce($9::jsonb, playlists.children) = '[]'::jsonb
             and coalesce($10::jsonb, playlists.rules) = '[]'::jsonb
             and coalesce($11::jsonb, playlists.hidden_tracks) = '[]'::jsonb,
           room_draft = case when excluded.deleted or excluded.is_public then null else coalesce(excluded.room_draft,playlists.room_draft) end,
           hidden_tracks = coalesce($11::jsonb, playlists.hidden_tracks),
           rules = coalesce($10::jsonb, playlists.rules),
           children = coalesce($9::jsonb, playlists.children),
           tracks = excluded.tracks, updated_at = excluded.updated_at, deleted = excluded.deleted
         where playlists.user_id = $2 and excluded.updated_at >= playlists.updated_at`,
        [p.id, me.id, p.name, p.description, p.isPublic && !p.deleted && !p.children?.length && !sections?.length && !p.excluded?.length,
          JSON.stringify(p.deleted ? [] : p.tracks), Math.min(p.updatedAt, latest), p.deleted,
          p.deleted ? "[]" : p.children === undefined ? null : JSON.stringify(p.children),
          p.deleted ? "[]" : sections === undefined ? null : JSON.stringify(sections),
          p.deleted ? "[]" : p.excluded === undefined ? null : JSON.stringify([...new Set(p.excluded)]),
          p.deleted || p.isPublic || !p.draft ? null : JSON.stringify(p.draft)]);
    }
    if (body.playlists.length) {
      // Older links win conflicts. Never expand private tracks into a shared playlist.
      const { rows } = await db.query<{ id: string; children: string[] }>(
        "select id, children from playlists where user_id=$1 and not deleted order by updated_at, id", [me.id]);
      const valid = new Set(rows.map(row => row.id));
      const edges = new Map<string, string[]>();
      function reaches(child: string, parent: string) {
        const pending = [child], seen = new Set<string>();
        while (pending.length) {
          const id = pending.pop()!;
          if (id === parent) return true;
          if (seen.has(id)) continue;
          seen.add(id);
          pending.push(...(edges.get(id) ?? []));
        }
        return false;
      }
      for (const row of rows) {
        if (!row.children.length) continue;
        const children = [...new Set(row.children)].filter(child => valid.has(child) && !reaches(child, row.id));
        edges.set(row.id, children);
        if (children.length !== row.children.length)
          await db.query("update playlists set children=$1, updated_at=updated_at+1 where user_id=$2 and id=$3", [JSON.stringify(children), me.id, row.id]);
      }
    }
    if (body.saved.length) {
      const rows = [...new Map(body.saved.map((s) => [`${s.kind} ${s.itemId}`, { ...s, at: Math.min(s.at, latest) }])).values()];
      await db.query(
        `insert into saved_items (user_id, kind, item_id, data, at, removed)
         select $1, x.kind, x."itemId", x.data, x.at, x.removed from jsonb_to_recordset($2::jsonb) as x(kind text, "itemId" text, data jsonb, at bigint, removed boolean)
         on conflict (user_id, kind, item_id) do update set data = excluded.data, at = excluded.at, removed = excluded.removed
         where excluded.at >= saved_items.at`, [me.id, JSON.stringify(rows)]);
    }
    await db.query("commit");
  } catch (error) {
    await db.query("rollback").catch(() => {});
    throw error;
  } finally {
    db.release();
  }
  const changes = body.known && await differences(me.id, body.known, body.playlists.map(p => p.id), body.saved.map(s => `${s.kind}:${s.itemId}`));
  const [playlists, saved] = await Promise.all([
    query(`select id, name, description, is_public as "isPublic", updated_at::float8 as "updatedAt", deleted, tracks, children, room_draft as draft, rules as sections,
      case when jsonb_array_length(rules) > 1 or rules->0->>'enabled'='false' or rules->0->>'order'='DAILY'
           then '[]'::jsonb else rules end as rules, hidden_tracks as "excluded" from playlists where user_id = $1${changes ? " and id = any($2::uuid[])" : ""}`,
      changes ? [me.id, changes.playlists] : [me.id]),
    changes ? changes.saved : query(`select kind, item_id as "itemId", data, at::float8 as at, removed from saved_items where user_id = $1`, [me.id]),
  ]);
  if(!body.supportsConditions) for(const playlist of playlists) {
    if(playlist.sections.some((r:{groups?:unknown})=>r.groups)) {
      playlist.sections=[];
      playlist.rules=[];
    }
  }
  const shared=body.supportsConditions && body.watchedRooms.length ? await watchedRules(me.id,body.watchedRooms) : undefined;
  return c.json({ playlists, saved, shared, more: changes?.more ?? false });
});

app.route("/", signedIn as unknown as Hono<Env>);
