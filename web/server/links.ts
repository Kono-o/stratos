// Links people share. Everything a link can show is turned into one Shown, which the page, picture, embed and app all use.
import { randomInt } from "node:crypto";
import { HTTPException } from "hono/http-exception";
import { z } from "zod";
import { siteUrl } from "./auth.ts";
import { pool, query } from "./db.ts";
import { limit } from "./limits.ts";

const clip = (max: number) => z.string().transform(value => value.trim().slice(0, max).toWellFormed());
const HOSTS = /^(?:(?:lh\d|yt\d)\.(?:googleusercontent|ggpht)\.com|i\.ytimg\.com|is\d-ssl\.mzstatic\.com)$/;
/** Pictures only come from the services the app uses, so a link can't make this server call anywhere else. */
export function picture(value: unknown): string | null {
  if (typeof value !== "string" || value.length > 1000) return null;
  try {
    const url = new URL(value);
    return url.protocol === "https:" && !url.port && !url.username && HOSTS.test(url.hostname) ? url.href : null;
  } catch { return null; }
}
/** Lists carry thumbnails of about 120 pixels. The same address gives a sharp one when asked. */
export function sized(art: string | null, pixels: number) {
  if (!art) return null;
  return art.replace(/=(?:w\d+-h\d+|s\d+)[^/]*$/, `=w${pixels}-h${pixels}-l90-rj`).replace(/\/\d+x\d+bb(?:-\d+)?\.(?:jpg|png|webp)$/, `/${pixels}x${pixels}bb.jpg`);
}

const VIDEO = /^yt:[\w-]{11}$/;
const song = z.object({
  id: z.string().min(1).max(200), title: clip(200), artist: clip(200), art: z.unknown().optional().transform(picture), durationMs: z.number().nonnegative().max(604_800_000).catch(0),
});
export type Song = z.infer<typeof song>;
export const KINDS = ["song", "album", "artist", "playlist", "profile", "party", "show", "episode"] as const;
export type Kind = typeof KINDS[number];
const TARGETS: Record<Kind, RegExp> = {
  song: VIDEO, episode: VIDEO, album: /^yt:[\w-]{4,100}$/, artist: /^yt:[\w-]{4,100}$/, show: /^yt:[\w-]{4,100}$/,
  playlist: /^(?:yt:[\w-]{4,100}|[0-9a-f-]{36})$/, profile: /^[a-z0-9_]{3,24}$/, party: /^[0-9a-f-]{36}$/,
};
export const STYLES = ["case", "sleeve", "type"] as const;
export const look = z.object({
  style: z.enum(STYLES).catch("case"),
  colour: z.string().regex(/^#[0-9a-f]{6}$/i).catch("#e62b3e"),
  paper: z.enum(["black", "colour", "white"]).catch("black"),
});
export type Look = z.infer<typeof look>;
const ending = z.string().trim().toLowerCase().regex(/^[a-z0-9](?:[a-z0-9-]{1,38}[a-z0-9])$/, "Use 3 to 40 letters, digits or dashes");
const options = {
  look: look.default({ style: "case", colour: "#e62b3e", paper: "black" }),
  note: clip(200).default(""), start: z.int().min(0).max(604_800).default(0), signed: z.boolean().default(true),
  /** Hours until the link stops working. */
  hours: z.int().min(1).max(24 * 365).nullish(),
};
export const newLink = z.object({
  kind: z.enum(KINDS), target: z.string().max(200), title: clip(200).default(""), subtitle: clip(200).default(""),
  art: z.unknown().optional().transform(picture), tracks: z.array(song).max(300).default([]), slug: ending.nullish(), ...options,
}).refine(item => TARGETS[item.kind].test(item.target), "This can't be shared");
export const editLink = z.object({ slug: ending.optional(), look: options.look.optional(), note: clip(200).optional(), start: options.start.optional(), signed: z.boolean().optional(), hours: options.hours });

type Data = { title: string; subtitle: string; art: string | null; tracks: Song[] };
export type Shown = Data & {
  kind: Kind; target: string; path: string; note: string; start: number; look: Look; by: { handle: string; name: string } | null;
  count: number; face?: string; version: string; slug?: string; expiresAt?: number | null; covers: string[]; detail: string; lists?: { id: string; name: string; count: number }[];
};
type Row = { slug: string; user_id: string; kind: Kind; target: string; data: Data; look: Look; note: string; start_s: number; signed: boolean; expires_at: Date | null; created_at: Date; changed_at: Date; views: number; plays: number; handle: string; name: string };

const gone = (message = "This link has ended or never existed") => new HTTPException(404, { message });
const plain: Look = { style: "case", colour: "#e62b3e", paper: "black" };
const many = (n: number, one: string) => `${n.toLocaleString("en")} ${n === 1 ? one : one + "s"}`;
const blank = { note: "", start: 0, look: plain, by: null, count: 0, covers: [] as string[], detail: "", tracks: [] as Song[], art: null, subtitle: "" };

const ownerOf = `select p.id, p.name, p.description, p.is_public, p.updated_at::text as version, p.tracks, p.user_id,
  jsonb_array_length(p.rules) + jsonb_array_length(p.children) > 0 as smart, u.username as handle, u.name as owner
  from playlists p join "user" u on u.id = p.user_id where p.id = $1 and not p.deleted`;
/** A playlist as it is now. Private ones are only found through a link its owner made. */
async function playlist(id: string, through: string | null): Promise<Shown & { smart: boolean } | null> {
  const [found] = await query(ownerOf, [id]);
  if (!found || !found.is_public && found.user_id !== through) return null;
  const all: Song[] = z.array(song).catch([]).parse(found.tracks);
  const covers = [...new Set(all.map(track => track.art).filter(art => art !== null))].slice(0, 4);
  return {
    ...blank, kind: "playlist", target: id, path: `/playlist/${id}`, title: found.name, subtitle: `By ${found.owner}`, detail: many(all.length, "song"),
    by: { handle: found.handle, name: found.owner }, tracks: all.slice(0, 300), count: all.length, covers, art: covers[0] ?? null, version: found.version, smart: found.smart,
  };
}

export async function profile(handle: string): Promise<Shown | null> {
  const [found] = await query(
    `select u.username as handle, u.name, coalesce(u.bio, '') as bio, coalesce(u.face, '') as face, u."updatedAt" as at,
      (select count(*)::int from follows where followee = u.id) as followers,
      (select count(*)::int from playlists where user_id = u.id and is_public and not deleted) as lists
     from "user" u where u.username = $1 or u.id = (select user_id from old_handles where handle = $1) order by u.username = $1 desc limit 1`, [handle.toLowerCase()]);
  const lists = found ? await query<{ id: string; name: string; count: number }>(`select p.id, p.name, jsonb_array_length(p.tracks) as count from playlists p join "user" u on u.id = p.user_id
    where u.username = $1 and p.is_public and not p.deleted order by p.updated_at desc limit 50`, [found.handle]) : [];
  return found && {
    ...blank, lists, kind: "profile", target: found.handle, path: `/@${found.handle}`, title: found.name, subtitle: `@${found.handle}`, note: found.bio, face: found.face,
    detail: `${many(found.followers, "follower")}, ${many(found.lists, "public playlist")}`, by: null, version: `${+found.at}-${found.followers}-${found.lists}`,
  };
}

async function party(id: string, host: string): Promise<Shown | null> {
  const [room] = await query(
    `select r.revision, r.state->>'name' as name, r.state->>'kind' as kind, r.state->'tracks' as tracks, r.state->>'current' as current, u.username as handle, u.name as owner,
      1 + (select count(*)::int from jsonb_each(coalesce(r.state->'members', '{}'::jsonb)) m where m.value->>'accepted' = 'true') as people
     from listening_rooms r join "user" u on u.id = r.owner_id where r.id = $1 and r.owner_id = $2 and r.state->>'kind' in ('party', 'playlist') and r.state ? 'members'`, [id, host]);
  if (!room) return null;
  const tracks: Song[] = z.array(song).catch([]).parse((room.tracks ?? []).map((t: Song) => ({ ...t, art: `https://i.ytimg.com/vi/${t.id.slice(3)}/hqdefault.jpg` })));
  const now = tracks.find(t => t.id === room.current) ?? tracks[0];
  return {
    ...blank, kind: "party", target: id, path: "", title: room.name, subtitle: room.kind === "party" ? `${room.owner} invites you to listen together` : `${room.owner} invites you to build a playlist together`,
    detail: room.kind === "party" ? `${many(room.people, "person").replace("persons", "people")} in, ${many(tracks.length, "song")} queued` : many(tracks.length, "song"),
    by: { handle: room.handle, name: room.owner }, tracks: tracks.slice(0, 20), count: tracks.length, art: now?.art ?? null, version: String(room.revision),
  };
}

async function songById(id: string): Promise<Shown | null> {
  const video = id.slice(3);
  const answer = await fetch(`https://www.youtube.com/oembed?format=json&url=${encodeURIComponent(`https://www.youtube.com/watch?v=${video}`)}`, { signal: AbortSignal.timeout(5000) }).catch(() => null);
  if (answer?.status === 400 || answer?.status === 404) return null;
  const found = answer?.ok ? await answer.json().catch(() => null) as { title?: string; author_name?: string } | null : null;
  const title = (found?.title ?? "A song").slice(0, 200), artist = (found?.author_name ?? "").replace(/ - Topic$/, "").slice(0, 200);
  // The wide still has no black bars, but old videos lack it.
  const still = `https://i.ytimg.com/vi/${video}/hq720.jpg`;
  const art = await fetch(still, { method: "HEAD", signal: AbortSignal.timeout(3000) }).then(r => r.ok, () => false) ? still : `https://i.ytimg.com/vi/${video}/hqdefault.jpg`;
  return { ...blank, kind: "song", target: id, path: `/song/${video}`, title, subtitle: artist, art, tracks: [{ id, title, artist, art, durationMs: 0 }], count: 1, version: found ? "1" : "0" };
}

const LINK = `select l.*, u.username as handle, u.name from share_links l join "user" u on u.id = l.user_id where l.slug = $1 and (l.expires_at is null or l.expires_at > now())`;
export async function byLink(slug: string): Promise<{ row: Row; shown: Shown } | null> {
  const [row] = await query<Row>(LINK, [slug.toLowerCase()]);
  if (!row) return null;
  const { data } = row;
  let live: Shown | null = null;
  if (row.kind === "profile") { live = await profile(row.target); if (!live) return null; }
  if (row.kind === "party") { live = await party(row.target, row.user_id); if (!live) return null; }
  if (row.kind === "playlist" && !row.target.startsWith("yt:")) {
    const found = await playlist(row.target, row.user_id);
    if (!found) return null;
    // Smart playlists are worked out on the phone, so their link keeps the songs it was made with.
    live = found.smart ? { ...found, tracks: data.tracks, count: data.tracks.length, detail: many(data.tracks.length, "song"), art: data.art ?? data.tracks[0]?.art ?? null,
      covers: [...new Set(data.tracks.map(t => t.art).filter(art => art !== null))].slice(0, 4) } : found;
  }
  const base = live ?? {
    ...blank, kind: row.kind, target: row.target, path: "", ...data, count: data.tracks.length, version: "",
    detail: row.kind === "album" || row.kind === "playlist" ? many(data.tracks.length, "song") : "",
  };
  return {
    row, shown: {
      ...base, path: `/s/${row.slug}`, slug: row.slug, note: row.note || (row.kind === "profile" ? base.note : ""), start: row.start_s, look: look.parse(row.look),
      by: row.signed ? { handle: row.handle, name: row.name } : null, expiresAt: row.expires_at ? +row.expires_at : null,
      version: `${base.version}-${+row.changed_at}`,
    },
  };
}

/** What a page address on this site shows, or null when there's nothing there. */
export async function resolve(raw: string): Promise<Shown | null> {
  let path: string;
  try { path = decodeURIComponent(raw); } catch { return null; }
  const [, first = "", second = ""] = path.split("/");
  if (path.includes("\0") || path.split("/").length > 3) return null;
  if (first === "s" && second) return (await byLink(second))?.shown ?? null;
  if (first === "song" && VIDEO.test(`yt:${second}`)) return songById(`yt:${second}`);
  if (first === "playlist" && z.uuid().safeParse(second).success) return playlist(second, null);
  if (first.startsWith("@") && !second) return profile(first.slice(1));
  return null;
}

const letters = "abcdefghjkmnpqrstuvwxyz23456789";
const random = () => Array.from({ length: 10 }, () => letters[randomInt(letters.length)]).join("");
const until = (hours?: number | null) => hours ? new Date(Date.now() + hours * 3_600_000) : null;
const answer = (row: Row) => ({
  slug: row.slug, url: `${siteUrl}/s/${row.slug}`, kind: row.kind, target: row.target, title: row.data.title, subtitle: row.data.subtitle, art: row.data.art,
  note: row.note, start: row.start_s, signed: row.signed, look: look.parse(row.look), expiresAt: row.expires_at ? +row.expires_at : null, at: +row.created_at, views: row.views, plays: row.plays,
});

/** The details of something only this server knows are read here, never taken from the phone. */
async function facts(uid: string, item: z.infer<typeof newLink>): Promise<Data> {
  const sent: Data = { title: item.title, subtitle: item.subtitle, art: item.art, tracks: item.tracks };
  if (item.kind === "profile") {
    const found = await profile(item.target);
    if (!found) throw gone("That profile isn't available");
    return { title: found.title, subtitle: found.subtitle, art: null, tracks: [] };
  }
  if (item.kind === "party") {
    const room = await party(item.target, uid);
    if (!room) throw new HTTPException(403, { message: "Only the host can share this invitation" });
    return { title: room.title, subtitle: "", art: null, tracks: [] };
  }
  if (item.kind === "playlist" && !item.target.startsWith("yt:")) {
    const found = await playlist(item.target, uid);
    if (!found) throw gone("This playlist hasn't reached your account yet. Sync and try again.");
    return { title: found.title, subtitle: found.subtitle, art: found.art ?? item.art, tracks: found.smart ? item.tracks : [] };
  }
  if (!item.title) throw new HTTPException(400, { message: "Nothing to share yet" });
  if (item.kind === "song" || item.kind === "episode") sent.tracks = [{ id: item.target, title: item.title, artist: item.subtitle, art: item.art, durationMs: item.tracks[0]?.durationMs ?? 0 }];
  return sent;
}

/** What a link would show, before it's made. */
export async function draft(uid: string, by: { handle: string; name: string }, item: z.infer<typeof newLink>): Promise<Shown> {
  const data = await facts(uid, item);
  const live = item.kind === "profile" ? await profile(item.target) : item.kind === "party" ? await party(item.target, uid)
    : item.kind === "playlist" && !item.target.startsWith("yt:") ? await playlist(item.target, uid) : null;
  const tracks = data.tracks.length ? data.tracks : live?.tracks ?? [];
  const covers = [...new Set(tracks.map(t => t.art).filter(art => art !== null))].slice(0, 4);
  return {
    ...blank, ...data, ...live, kind: item.kind, target: item.target, tracks, covers: item.kind === "playlist" ? covers : [], count: tracks.length, path: `/s/${item.slug ?? "preview"}`,
    detail: live && !data.tracks.length ? live.detail : item.kind === "album" || item.kind === "playlist" ? many(tracks.length, "song") : "",
    note: item.note || (item.kind === "profile" ? live?.note ?? "" : ""), start: item.start, look: item.look, by: item.signed ? by : null, version: "preview",
  };
}

export async function makeLink(uid: string, item: z.infer<typeof newLink>) {
  await limit(`link:${uid}`, 120, 3600);
  const data = await facts(uid, item);
  // An invitation to a room shouldn't keep working for ever by accident.
  const expires = until(item.hours ?? (item.kind === "party" ? 24 : null));
  const values = [uid, item.kind, item.target, JSON.stringify(data), JSON.stringify(item.look), item.note, item.start, item.signed, expires];
  if (!item.slug) {
    // Sharing the same thing the same way twice gives the same link.
    const [same] = await query<Row>(
      `update share_links set data = $4, changed_at = case when data = $4::jsonb then changed_at else now() end where slug = (select slug from share_links where user_id = $1 and kind = $2 and target = $3 and look = $5::jsonb and note = $6 and start_s = $7 and signed = $8
         and expires_at is null and $9::timestamptz is null and slug ~ '^[a-hjkmnp-z2-9]{10}$' order by created_at desc limit 1) returning *`, values);
    if (same) return answer(same);
  }
  for (let tries = 0; tries < 4; tries++) {
    const slug = item.slug ?? random();
    const [made] = await query<Row>(
      `insert into share_links (user_id, kind, target, data, look, note, start_s, signed, expires_at, slug)
       select $1, $2, $3, $4, $5, $6, $7, $8, $9, $10 where (select count(*) from share_links where user_id = $1) < 1000
       on conflict (slug) do update set user_id = excluded.user_id, kind = excluded.kind, target = excluded.target, data = excluded.data, look = excluded.look, note = excluded.note,
         start_s = excluded.start_s, signed = excluded.signed, expires_at = excluded.expires_at, created_at = now(), changed_at = now(), views = 0, plays = 0
         where share_links.expires_at < now() returning *`, [...values, slug]);
    if (made) return answer(made);
    if (item.slug) {
      if (!(await query("select 1 from share_links where slug = $1", [slug])).length) break;
      throw new HTTPException(409, { message: "That ending is taken. Try another one." });
    }
  }
  throw new HTTPException(429, { message: "You have 1,000 links. Delete some you no longer need." });
}

export const myLinks = async (uid: string) =>
  (await query<Row>("select * from share_links where user_id = $1 and (expires_at is null or expires_at > now()) order by created_at desc limit 1000", [uid])).map(answer);

export async function changeLink(uid: string, slug: string, item: z.infer<typeof editLink>) {
  const fields: Record<string, unknown> = {
    slug: item.slug, look: item.look && JSON.stringify(item.look), note: item.note, start_s: item.start, signed: item.signed,
    expires_at: item.hours === undefined ? undefined : until(item.hours),
  };
  const set = Object.entries(fields).filter(([, value]) => value !== undefined);
  try {
    const [row] = await query<Row>(
      `update share_links set changed_at = now()${set.map(([name], i) => `, ${name} = $${i + 3}`).join("")} where user_id = $1 and slug = $2 returning *`, [uid, slug, ...set.map(([, value]) => value)]);
    if (!row) throw gone();
    return answer(row);
  } catch (error) {
    if ((error as { code?: string }).code === "23505") throw new HTTPException(409, { message: "That ending is taken. Try another one." });
    throw error;
  }
}
export async function dropLink(uid: string, slug: string) {
  if (!(await query("delete from share_links where user_id = $1 and slug = $2 returning slug", [uid, slug])).length) throw gone();
}

export const counted = (slug: string, what: "views" | "plays") => query(`update share_links set ${what} = ${what} + 1 where slug = $1`, [slug]).catch(() => []);

/** Opening a party link joins at once: the host already said yes by sending it. */
export async function join(uid: string, handle: string, slug: string) {
  const found = await byLink(slug);
  if (!found || found.shown.kind !== "party") throw gone("This invitation has ended");
  const room = found.row.target, host = found.row.user_id;
  if (uid === host) return { room };
  const db = await pool.connect();
  try {
    await db.query("begin");
    const { rows: [row] } = await db.query("select state from listening_rooms where id = $1 and owner_id = $2 for update", [room, host]);
    if (!row?.state.members) throw gone("This invitation has ended");
    const members = row.state.members as Record<string, { handle: string; accepted: boolean; editor: boolean }>;
    if ((await db.query("select 1 from blocks where (blocker = $1 and blocked = any($2)) or (blocked = $1 and blocker = any($2)) limit 1", [uid, [host, ...Object.keys(members)]])).rowCount)
      throw gone("This invitation has ended");
    if (!members[uid]?.accepted) {
      if (!members[uid] && Object.keys(members).length >= 24) throw new HTTPException(409, { message: "This room is full" });
      members[uid] = { ...(members[uid] ?? { editor: false }), handle, accepted: true };
      row.state.history = [`${handle} joined with a link`, ...(row.state.history ?? [])].slice(0, 20);
      await db.query("update listening_rooms set state = $2, revision = revision + 1, changed_at = now() where id = $1", [room, JSON.stringify(row.state)]);
    }
    await db.query("commit");
    return { room };
  } catch (error) {
    await db.query("rollback").catch(() => {});
    throw error;
  } finally {
    db.release();
  }
}
