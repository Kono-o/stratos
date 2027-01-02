import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { after, before, test } from "node:test";
import type { app as App } from "../server/app.ts";
import type { pages as Pages } from "../server/pages.ts";
import { startLocal } from "./local.ts";

let app: typeof App, pages: typeof Pages;
const tokens: Record<string, string> = {};
let ip = 0;
const request = (path: string, method = "GET", who?: string | null, body?: unknown, from = `10.1.0.${++ip % 250}`) => app.request(`http://localhost:3000/api${path}`, {
  method, headers: { "Content-Type": "application/json", "x-forwarded-for": from, ...(who && { Authorization: `Bearer ${tokens[who]}` }) },
  body: body === undefined ? undefined : JSON.stringify(body),
});
async function call(who: string | null, method: string, path: string, body?: unknown, from?: string) {
  const response = await request(path, method, who, body, from);
  return { status: response.status, body: await response.json().catch(() => null) };
}
const page = async (path: string, agent = "Mozilla/5.0") => {
  const response = await pages.request(`http://localhost:3000${path}`, { headers: { "user-agent": agent } });
  return { status: response.status, text: await response.text(), headers: response.headers };
};
const song = { id: "yt:abcdefghijk", title: "Night <b>Drive</b>", artist: "Ada & Co", durationMs: 61000, art: null };
const album = { kind: "album", target: "yt:MPREb_abcdef", title: "Roads", subtitle: "Ada & Co", tracks: [song, { ...song, id: "yt:zyxwvutsrqp", title: "Second" }] };
const png = async (response: Response) => { const data = Buffer.from(await response.arrayBuffer()); return [data.subarray(1, 4).toString(), data.readUInt32BE(16), data.readUInt32BE(20)]; };

before(async () => {
  assert.ok(!process.env.DATABASE_URL, "Use an isolated in-memory database for tests");
  app = await startLocal();
  pages = (await import("../server/pages.ts")).pages;
  for (const name of ["dee", "eli", "fay", "gus"]) {
    const made = await call(null, "POST", "/auth/sign-up/username", { password: "correct horse", username: name });
    assert.equal(made.status, 200, JSON.stringify(made.body));
    tokens[name] = made.body.token;
  }
});
after(() => setTimeout(() => process.exit(), 50).unref());

test("a recovery code opens the account once, and only its newest one", async () => {
  assert.equal((await call("dee", "GET", "/me")).body.hasRecoveryCode, false);
  const first = (await call("dee", "POST", "/me/recovery-code")).body.code;
  const code = (await call("dee", "POST", "/me/recovery-code")).body.code;
  assert.match(code, /^S[0-9A-F]{3}(-[0-9A-F]{4}){7}$/);
  assert.notEqual(first, code);
  assert.equal((await call("dee", "GET", "/me")).body.hasRecoveryCode, true);
  const use = (who: string, code: string, password = "brand new horse") => call(null, "POST", "/auth/recover", { username: who, code, password });
  for (const answer of [await use("dee", first), await use("eli", code), await use("nobody_here", code)]) {
    assert.equal(answer.status, 403);
    assert.equal(answer.body.message, "That username and code don't match");
  }
  assert.equal((await use("dee", code, "short")).status, 400);
  // Typed by hand, without the dashes and in small letters.
  const both = await Promise.all([use("dee", code.toLowerCase().replaceAll("-", " ")), use("dee", code)]);
  assert.deepEqual(both.map(r => r.status).sort(), [200, 403]);
  assert.equal((await call("dee", "GET", "/me")).status, 401, "every earlier session has ended");
  assert.notEqual((await call(null, "POST", "/auth/sign-in/username", { username: "dee", password: "correct horse" })).status, 200);
  const again = await call(null, "POST", "/auth/sign-in/username", { username: "dee", password: "brand new horse" });
  assert.equal(again.status, 200);
  tokens.dee = again.body.token;
  assert.equal((await call("dee", "GET", "/me")).body.hasRecoveryCode, false);
});

test("guessing recovery codes is stopped", async () => {
  let last = 0;
  for (let i = 0; i < 11; i++) last = (await call(null, "POST", "/auth/recover", { username: "gus", code: `S000-${i}0000000`, password: "another horse" })).status;
  assert.equal(last, 429);
});

test("changing a password needs the present one and signs other devices out", async () => {
  const other = (await call(null, "POST", "/auth/sign-in/username", { username: "eli", password: "correct horse" })).body.token;
  assert.equal((await call("eli", "POST", "/me/password", { current: "wrong", next: "second horse" })).status, 403);
  assert.equal((await call("eli", "POST", "/me/password", { current: "correct horse", next: "correct horse" })).status, 400);
  const changed = await call("eli", "POST", "/me/password", { current: "correct horse", next: "second horse" });
  assert.equal(changed.status, 200, JSON.stringify(changed.body));
  const old = tokens.eli;
  tokens.eli = other;
  assert.equal((await call("eli", "GET", "/me")).status, 401);
  tokens.eli = old;
  assert.equal((await call("eli", "GET", "/me")).status, 401);
  tokens.eli = changed.body.token;
  assert.equal((await call("eli", "GET", "/me")).body.handle, "eli");
  await call(null, "POST", "/auth/sign-in/username", { username: "eli", password: "second horse" });
  assert.equal((await call("eli", "DELETE", "/devices/others")).body.ended, 1);
  assert.equal((await call("eli", "GET", "/devices")).body.length, 1);
});

test("a new username keeps links, rooms and sign-in working", async () => {
  const room = (await call("dee", "POST", "/rooms", { name: "Trip", kind: "party", guest: "fay" })).body.id;
  assert.equal((await call("fay", "POST", "/me/username", { username: "dee" })).status, 409);
  assert.equal((await call("fay", "POST", "/me/username", { username: "support" })).status, 400);
  assert.equal((await call("fay", "POST", "/me/username", { username: "No spaces" })).status, 400);
  assert.equal((await call("fay", "POST", "/me/username", { username: "Faye" })).body.username, "faye");
  assert.equal((await call("fay", "GET", "/me")).body.handle, "faye");
  assert.equal((await call("fay", "GET", "/me")).body.name, "faye");
  assert.equal((await call("dee", "GET", "/people/fay")).body.handle, "faye");
  assert.equal((await call("dee", "GET", `/rooms/${room}`)).body.guest, "faye");
  assert.equal((await page("/@fay")).headers.get("location"), "/@faye");
  assert.equal((await call(null, "GET", "/auth/available/fay")).body.available, false);
  assert.equal((await call(null, "POST", "/auth/sign-up/username", { username: "fay", password: "correct horse" })).status, 409);
  assert.equal((await call("gus", "POST", "/me/username", { username: "fay" })).status, 409);
  assert.equal((await call(null, "POST", "/auth/sign-in/username", { username: "faye", password: "correct horse" })).status, 200);
  assert.equal((await call("fay", "POST", "/me/username", { username: "fay" })).status, 200, "their own old name is theirs to take back");
  await call("dee", "POST", `/rooms/${room}`, { revision: (await call("dee", "GET", `/rooms/${room}`)).body.revision, action: "close" });
});

test("a face, privacy choices and everything kept can be read back", async () => {
  assert.equal((await call("gus", "PUT", "/me/face", { face: "k3j9x" })).status, 200);
  assert.equal((await call("gus", "PUT", "/me/face", { face: "<svg>" })).status, 400);
  assert.equal((await call("dee", "GET", "/people/gus")).body.face, "k3j9x");
  assert.deepEqual((await call("gus", "GET", "/me/privacy")).body, { messages: "everyone", invites: "everyone", listed: true });
  await call("gus", "PUT", "/me/privacy", { messages: "following", invites: "nobody", listed: false });
  const write = () => call("dee", "POST", "/messages/gus", { clientId: randomUUID(), body: "Hi" });
  assert.equal((await write()).status, 403);
  await call("gus", "PUT", "/people/dee/follow");
  assert.equal((await write()).status, 200);
  assert.equal((await call("dee", "POST", "/rooms", { name: "Trip", kind: "party", guest: "gus" })).status, 403);
  assert.deepEqual((await call("dee", "GET", "/people?q=gu")).body, []);
  assert.equal((await call("dee", "GET", "/people?q=gus")).body.length, 1, "someone who knows the whole name still finds them");
  const all = (await call("gus", "GET", "/me/export")).body;
  assert.equal(all.profile[0].username, "gus");
  assert.equal(all.messages[0].body, "Hi");
  assert.deepEqual(all.following, [{ username: "dee" }]);
});

test("a shared album has a page, pictures, an embed and its own ending", async () => {
  const sent = { ...album, note: "Play it <loud>", look: { style: "type", colour: "#2646cf", paper: "colour" }, start: 30 };
  const made = await call("dee", "POST", "/links", sent);
  assert.equal(made.status, 200, JSON.stringify(made.body));
  assert.match(made.body.url, /\/s\/[a-z2-9]{10}$/);
  assert.equal((await call("dee", "POST", "/links", sent)).body.slug, made.body.slug, "sharing it again gives the same link");
  const named = await call("dee", "POST", "/links", { ...sent, slug: "Road-Trip" });
  assert.equal(named.body.slug, "road-trip");
  assert.equal((await call("eli", "POST", "/links", { ...sent, slug: "road-trip" })).status, 409);
  assert.equal((await call("eli", "POST", "/links", { ...sent, slug: "../x" })).status, 400);
  const shown = await page("/s/road-trip");
  assert.equal(shown.status, 200);
  assert.ok(!shown.text.includes("<b>Drive") && !shown.text.includes("<loud>"), "titles and notes are only ever text");
  assert.match(shown.text, /og:image" content="[^"]*\/api\/og\/s\/road-trip\.png/);
  assert.match(shown.text, /stratos:\/\/open\/s\/road-trip/);
  assert.match(shown.headers.get("content-security-policy")!, /frame-ancestors 'none'/);
  await page("/s/road-trip", "Discordbot/2.0");
  const frame = await page("/embed/s/road-trip");
  assert.equal(frame.status, 200);
  assert.match(frame.headers.get("content-security-policy")!, /frame-ancestors \*/);
  assert.match(frame.text, /data-video="zyxwvutsrqp"/);
  for (const [shape, width, height] of [["wide", 1200, 630], ["square", 1080, 1080], ["story", 1080, 1920], ["qr", 1080, 1080]])
    assert.deepEqual(await png(await request(`/og/s/road-trip.png?shape=${shape}`)), ["PNG", width, height]);
  const info = await call(null, "GET", `/oembed?url=${encodeURIComponent("http://localhost:3000/s/road-trip")}&maxwidth=400`);
  assert.equal(info.body.type, "rich");
  assert.equal(info.body.width, 400);
  assert.match(info.body.html, /\/embed\/s\/road-trip"/);
  assert.equal((await call(null, "GET", `/oembed?url=${encodeURIComponent("https://example.com/s/road-trip")}`)).status, 404);
  const opened = (await call("eli", "GET", "/links/road-trip")).body;
  assert.deepEqual([opened.kind, opened.target, opened.start, opened.by.handle, opened.tracks.length], ["album", "yt:MPREb_abcdef", 30, "dee", 2]);
  await call(null, "POST", "/links/road-trip/played");
  const mine = (await call("dee", "GET", "/links")).body.find((l: { slug: string }) => l.slug === "road-trip");
  assert.deepEqual([mine.views, mine.plays], [2, 1], "one from a browser, one from the app, none from a preview robot");
  assert.equal((await call("eli", "PATCH", "/links/road-trip", { note: "mine now" })).status, 404);
  assert.equal((await call("dee", "PATCH", "/links/road-trip", { slug: made.body.slug })).status, 409);
  assert.equal((await call("dee", "PATCH", "/links/road-trip", { slug: "roads", signed: false })).body.slug, "roads");
  assert.equal((await call("eli", "GET", "/links/roads")).body.by, null);
  assert.equal((await page("/s/road-trip")).status, 404);
  assert.equal((await call("eli", "DELETE", "/links/roads")).status, 404);
  assert.equal((await call("dee", "DELETE", "/links/roads")).status, 200);
  assert.equal((await page("/s/roads")).status, 404);
});

test("pictures are only fetched from known places", async () => {
  const { picture, sized } = await import("../server/links.ts");
  for (const bad of ["http://i.ytimg.com/a.jpg", "https://169.254.169.254/", "https://i.ytimg.com.evil.net/a", "https://me@i.ytimg.com/a", "https://i.ytimg.com:8443/a", "file:///etc/passwd", 7]) assert.equal(picture(bad), null);
  assert.ok(picture("https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg"));
  assert.equal(sized("https://yt3.googleusercontent.com/abc=w120-h120-l90-rj", 800), "https://yt3.googleusercontent.com/abc=w800-h800-l90-rj");
  assert.equal(sized("https://is1-ssl.mzstatic.com/image/thumb/a/100x100bb.jpg", 600), "https://is1-ssl.mzstatic.com/image/thumb/a/600x600bb.jpg");
  const link = (await call("dee", "POST", "/links", { ...album, title: "Odd", art: "https://169.254.169.254/latest" })).body;
  assert.equal(link.art, null);
});

test("a private playlist opens through its owner's link and closes with it", async () => {
  const id = randomUUID();
  const list = { id, name: "Secret", isPublic: false, updatedAt: 1000, tracks: [song] };
  await call("dee", "POST", "/sync", { playlists: [list] });
  assert.equal((await page(`/playlist/${id}`)).status, 404);
  assert.equal((await request(`/og/playlist/${id}.png`)).status, 404);
  assert.equal((await call("eli", "POST", "/links", { kind: "playlist", target: id })).status, 404, "only its owner can");
  const link = (await call("dee", "POST", "/links", { kind: "playlist", target: id })).body;
  assert.equal((await call("eli", "GET", `/links/${link.slug}`)).body.title, "Secret");
  await call("dee", "POST", "/sync", { playlists: [{ ...list, name: "Renamed", updatedAt: 2000, tracks: [song, { ...song, id: "yt:zyxwvutsrqp" }] }] });
  const now = (await call("eli", "GET", `/links/${link.slug}`)).body;
  assert.deepEqual([now.title, now.count], ["Renamed", 2], "it always shows the playlist as it is");
  await call("dee", "POST", "/sync", { playlists: [{ ...list, updatedAt: 3000, deleted: true, tracks: [] }] });
  assert.equal((await call("eli", "GET", `/links/${link.slug}`)).status, 404);
  const open = randomUUID();
  await call("dee", "POST", "/sync", { playlists: [{ ...list, id: open, isPublic: true }] });
  assert.equal((await page(`/playlist?id=${open}`)).headers.get("location"), `/playlist/${open}`);
  assert.equal((await page(`/playlist/${open}`)).status, 200);
  assert.match((await page("/@dee")).text, new RegExp(`/playlist/${open}`));
  assert.deepEqual(await png(await request("/og/@dee.png")), ["PNG", 1200, 630]);
});

test("a party link lets people in until it ends", async () => {
  const room = (await call("dee", "POST", "/rooms", { name: "Friday", kind: "party", guest: "eli" })).body.id;
  assert.equal((await call("fay", "POST", "/links", { kind: "party", target: room })).status, 403);
  const link = (await call("dee", "POST", "/links", { kind: "party", target: room })).body;
  assert.ok(link.expiresAt > Date.now() && link.expiresAt < Date.now() + 25 * 3_600_000);
  assert.match((await page(`/s/${link.slug}`)).text, /Join in Stratos/);
  assert.equal((await page(`/embed/s/${link.slug}`)).status, 404);
  const joined = await Promise.all([call("fay", "POST", `/links/${link.slug}/join`), call("eli", "POST", `/links/${link.slug}/join`)]);
  assert.deepEqual(joined.map(j => [j.status, j.body.room]), [[200, room], [200, room]]);
  assert.equal((await call("fay", "GET", `/rooms/${room}`)).body.accepted, true);
  assert.equal((await call("fay", "POST", `/links/${link.slug}/join`)).status, 200, "joining twice is fine");
  await call("dee", "PUT", "/people/gus/block");
  assert.equal((await call("gus", "POST", `/links/${link.slug}/join`)).status, 404);
  await call("dee", "DELETE", "/people/gus/block");
  const { query } = await import("../server/db.ts");
  await query("update share_links set expires_at = now() - interval '1 second' where slug = $1", [link.slug]);
  assert.equal((await call("gus", "POST", `/links/${link.slug}/join`)).status, 404);
  assert.equal((await page(`/s/${link.slug}`)).status, 404);
});

test("odd addresses get an answer, not a crash", async () => {
  for (const path of ["/s/%E0%A4%A", "/s/", "/s/a/b", "/@", "/song/short", "/playlist", "/playlist/nope", "/embed/", "/embed/@dee", "/s/%00"])
    assert.equal((await page(path)).status, 404, path);
  for (const path of ["/og/", "/og/s/%E0%A4%A.png", "/og/s/none.png"]) assert.equal((await request(path)).status, 404, path);
  assert.equal((await call("dee", "POST", "/links", { kind: "song", target: "yt:abcdefghijk" })).status, 400);
  const preview = await request("/links/preview?shape=square", "POST", "dee", album);
  assert.deepEqual(await png(preview), ["PNG", 1080, 1080]);
});
