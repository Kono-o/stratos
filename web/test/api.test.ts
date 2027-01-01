import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { after, before, test } from "node:test";
import type { app as App } from "../server/app.ts";
import { startLocal } from "./local.ts";

let app: typeof App;
const tokens: Record<string, string> = {};
let ip = 0;

async function call(who: string | null, method: string, path: string, body?: unknown) {
  const response = await app.request(`http://localhost:3000/api${path}`, {
    method,
    headers: {
      "Content-Type": "application/json", "x-forwarded-for": `10.0.0.${++ip % 250}`,
      ...(who && { Authorization: `Bearer ${tokens[who]}` }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: response.status, body: await response.json().catch(() => null), headers: response.headers };
}
const track = (n: number) => ({ id: `audius:${n}`, title: `Track ${n}`, artist: "Artist", art: `https://img/${n}`, durationMs: 1000 });
const list = (over = {}) => ({ id: randomUUID(), name: "Night", isPublic: true, updatedAt: 1000, tracks: [track(1), track(2)], ...over });

before(async () => {
  assert.ok(!process.env.DATABASE_URL, "Use an isolated in-memory database for tests");
  app = await startLocal();
  process.env.STRATOS_TEST_MEMORY = "yes";
  for (const name of ["ada", "ben", "cyd"]) {
    const made = await call(null, "POST", "/auth/sign-up/username", { password: "correct horse", username: name });
    assert.equal(made.status, 200, JSON.stringify(made.body));
    tokens[name] = made.body.token;
  }
});
after(() => setTimeout(() => process.exit(), 50).unref());

test("signs in with a handle and rejects wrong passwords, reserved and taken handles", async () => {
  assert.equal((await call(null, "POST", "/auth/sign-in/username", { username: "Ada", password: "correct horse" })).status, 200);
  assert.equal((await call(null, "POST", "/auth/sign-in/username", { username: "ada", password: "nope nope" })).status, 401);
  for (const username of ["admin", "ada", "a b"]) {
    const made = await call(null, "POST", "/auth/sign-up/username", { password: "correct horse", username });
    assert.ok(made.status >= 400, username);
  }
});

test("private data needs a session, and no profile exposes an email or ID", async () => {
  for (const path of ["/me", "/feed", "/people?q=ada", "/blocks"]) assert.equal((await call(null, "GET", path)).status, 401);
  assert.equal((await call(null, "POST", "/sync", {})).status, 401);
  const profile = await call("ben", "GET", "/people/ada");
  assert.equal(profile.status, 200);
  assert.ok(!JSON.stringify(profile.body).includes("example.com"));
  assert.equal(profile.body.id, undefined);
});

test("sync keeps the newest edit and only touches your own playlists", async () => {
  const mine = list();
  await call("ada", "POST", "/sync", { playlists: [mine] });
  await call("ada", "POST", "/sync", { playlists: [{ ...mine, name: "Older", updatedAt: 500 }] });
  let r = await call("ada", "POST", "/sync", {});
  assert.equal(r.body.playlists.find((p: any) => p.id === mine.id).name, "Night");
  await call("ben", "POST", "/sync", { playlists: [{ ...mine, name: "Hijacked", updatedAt: 9000 }] });
  r = await call("ada", "POST", "/sync", {});
  assert.equal(r.body.playlists.find((p: any) => p.id === mine.id).name, "Night");
  assert.equal((await call("ben", "POST", "/sync", {})).body.playlists.length, 0);
});

test("likes sync, and a removal beats an older like", async () => {
  const like = { kind: "track", itemId: "audius:1", data: track(1), at: 100 };
  await call("ada", "POST", "/sync", { saved: [like] });
  await call("ada", "POST", "/sync", { saved: [{ ...like, at: 200, removed: true }] });
  const r = await call("ada", "POST", "/sync", { saved: [like] });
  assert.equal(r.body.saved.find((s: any) => s.itemId === "audius:1").removed, true);
});

test("private playlists stay private, including after being public", async () => {
  const p = list({ isPublic: false });
  await call("ada", "POST", "/sync", { playlists: [p] });
  assert.equal((await call("ada", "GET", `/playlists/${p.id}`)).status, 200);
  for (const who of ["ben", null]) assert.equal((await call(who, "GET", `/playlists/${p.id}`)).status, 404);
  await call("ada", "POST", "/sync", { playlists: [{ ...p, isPublic: true, updatedAt: 2000 }] });
  const shared = await call(null, "GET", `/playlists/${p.id}`);
  assert.equal(shared.body.tracks.length, 2);
  assert.equal(shared.body.ownerHandle, "ada");
  await call("ada", "POST", "/sync", { playlists: [{ ...p, isPublic: false, updatedAt: 3000 }] });
  assert.equal((await call("ben", "GET", `/playlists/${p.id}`)).status, 404);
});

test("following fills the feed, and blocking hides both people from each other", async () => {
  await call("cyd", "POST", "/sync", { playlists: [list({ name: "Cyd's picks" })] });
  assert.equal((await call("ben", "PUT", "/people/cyd/follow")).status, 200);
  assert.equal((await call("ben", "PUT", "/people/ben/follow")).status, 400);
  assert.equal((await call("ben", "GET", "/feed")).body[0].name, "Cyd's picks");
  assert.equal((await call("ben", "GET", "/people/cyd")).body.followers, 1);
  assert.equal((await call("cyd", "GET", "/people/cyd/followers")).body[0].handle, "ben");
  await call("cyd", "PUT", "/people/ben/block");
  assert.equal((await call("ben", "GET", "/people/cyd")).status, 404);
  assert.equal((await call("cyd", "GET", "/people/ben")).status, 404);
  assert.equal((await call("ben", "GET", "/feed")).body.length, 0);
  assert.equal((await call("ben", "GET", "/people?q=cyd")).body.length, 0);
  assert.equal((await call("cyd", "GET", "/blocks")).body[0].handle, "ben");
});

test("profile edits are checked", async () => {
  assert.equal((await call("ada", "PATCH", "/me", { name: " ", bio: "" })).status, 400);
  assert.equal((await call("ada", "PATCH", "/me", { name: "Ada L", bio: "Engines" })).status, 200);
  assert.equal((await call("ada", "GET", "/me")).body.bio, "Engines");
});

test("deleting an account needs the password and removes everything", async () => {
  assert.equal((await call("ada", "POST", "/me/delete", { password: "wrong" })).status, 403);
  assert.equal((await call("ada", "POST", "/me/delete", { password: "correct horse" })).status, 200);
  assert.equal((await call("ben", "GET", "/people/ada")).status, 404);
  assert.equal((await call("ada", "GET", "/me")).status, 401);
});

test("only username and password are accepted, and sign-out revokes the token", async () => {
  assert.equal((await call(null, "GET", "/auth/available/BEN")).body.available, false);
  assert.equal((await call(null, "GET", "/auth/available/reader")).body.available, true);
  const credentials = { username: "  Reader ", password: "correct horse" };
  assert.equal((await call(null, "POST", "/auth/sign-up/email", credentials)).status, 410);
  assert.equal((await call(null, "POST", "/auth/sign-up/username", { ...credentials, email: "x@y.com" })).status, 400);
  const made = await call(null, "POST", "/auth/sign-up/username", credentials);
  assert.equal(made.body.user.username, "reader");
  assert.equal(made.body.user.email, undefined);
  tokens.reader = made.body.token;
  assert.equal((await call("reader", "POST", "/auth/sign-out")).status, 200);
  assert.equal((await call("reader", "GET", "/me")).status, 401);
  tokens.reader = (await call(null, "POST", "/auth/sign-in/username", credentials)).body.token;
});

test("message retries, references, read state, privacy and blocks", async () => {
  const message = { clientId: randomUUID(), body: "Hello", attachment: { kind: "track", id: "yt:abcdefghijk", title: "Title", artist: "Artist" } };
  const send = (body: unknown) => call("reader", "POST", "/messages/ben", body);
  assert.equal((await call(null, "GET", "/messages")).status, 401);
  assert.equal((await send({ ...message, attachment: { ...message.attachment, id: "local:x" } })).status, 400);
  const r = await send(message);
  assert.equal(r.status, 200);
  assert.equal((await send(message)).body.id, r.body.id);
  assert.equal((await send({ ...message, body: "different" })).status, 409);
  assert.equal((await call("ben", "GET", "/messages")).body[0].unread, 1);
  assert.equal((await call("ben", "GET", "/messages/reader")).body[0].attachment.id, message.attachment.id);
  assert.deepEqual((await call("cyd", "GET", "/messages/reader")).body, []);
  await call("ben", "POST", "/messages/reader/seen", { through: r.body.id });
  assert.equal((await call("ben", "GET", "/messages")).body[0].unread, 0);
  const p = list();
  const share = { clientId: randomUUID(), attachment: { kind: "playlist", id: p.id } };
  assert.equal((await send(share)).status, 403);
  await call("reader", "POST", "/sync", { playlists: [p] });
  assert.equal((await send(share)).status, 200);
  await call("reader", "POST", "/sync", { playlists: [{ ...p, updatedAt: 9000, isPublic: false }] });
  assert.equal((await call("ben", "GET", "/messages/reader")).body[0].attachment, null);
  assert.equal((await call("ben", "GET", "/messages/reader?before=" + r.body.id)).body.length, 0);
  await call("ben", "PUT", "/people/reader/block");
  assert.equal((await send(message)).status, 404);
  assert.deepEqual((await call("reader", "GET", "/messages")).body, []);
});

// This suite must never truncate a configured or remote database.
test("explicit reset empties Stratos and invalidates every token, ordinary migrations preserve accounts", async () => {
  const { pool } = await import("../server/db.ts");
  const { migrate } = await import("../server/migrate.ts");
  const { readFile } = await import("node:fs/promises");
  assert.equal(process.env.STRATOS_TEST_MEMORY, "yes");
  await migrate();
  assert.equal((await call("ben","GET","/me")).status, 200);
  await pool.query(await readFile(new URL("../server/reset.sql", import.meta.url), "utf8"));
  for (const table of ["user", "account", "session", "verification", "rateLimit", "direct_messages", "reports", "blocks", "follows", "saved_items", "playlists"])
    assert.equal((await pool.query(`select count(*)::int as n from "${table}"`)).rows[0].n, 0, table);
  assert.equal((await call(null, "GET", "/account-version")).body.version, 1);
  const newUser = await call(null, "POST", "/auth/sign-up/username", { username: "ben", password: "another password" });
  assert.equal(newUser.status, 200);
  await pool.query(await readFile(new URL("../server/reset.sql", import.meta.url), "utf8"));
  assert.equal((await pool.query('select count(*)::int as n from "user"')).rows[0].n, 1);
  for (const who of Object.keys(tokens)) assert.equal((await call(who, "GET", "/me")).status, 401);
});
