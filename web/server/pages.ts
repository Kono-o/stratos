// Pages for shared links, and the small player other sites can put on theirs.
import { type Context, Hono } from "hono";
import { siteUrl } from "./auth.ts";
import { face } from "./card.ts";
import { counted, resolve, sized, type Shown, type Song } from "./links.ts";

const escape = (text: unknown) => String(text).replace(/[&<>"']/g, char => `&#${char.charCodeAt(0)};`);
class Html { text: string; constructor(text: string) { this.text = text; } }
/** Everything put into a page is escaped unless it was made by this same function. */
function html(parts: TemplateStringsArray, ...values: unknown[]): Html {
  const put = (value: unknown): string => value instanceof Html ? value.text : Array.isArray(value) ? value.map(put).join("") : value === null || value === undefined || value === false ? "" : escape(value);
  return new Html(parts.reduce((out, part, i) => out + put(values[i - 1]) + part));
}

const YOUTUBE = "https://www.youtube.com https://www.youtube-nocookie.com";
const policy = (embed: boolean) => `default-src 'self'; img-src 'self' https: data:; script-src 'self' https://www.youtube.com; frame-src ${YOUTUBE}; style-src 'self' 'unsafe-inline'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors ${embed ? "*" : "'none'"}`;
const send = (page: Html, status = 200, embed = false) => new Response(page.text, { status, headers: {
  "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-cache", "Content-Security-Policy": policy(embed), "X-Content-Type-Options": "nosniff", "Referrer-Policy": "strict-origin-when-cross-origin",
} });

const video = (song: Song) => /^yt:[\w-]{11}$/.test(song.id) ? song.id.slice(3) : null;
const playable = (shown: Shown) => shown.kind !== "party" && shown.kind !== "profile" && shown.tracks.some(video);
const seconds = (ms: number) => ms ? `${Math.floor(ms / 60000)}:${String(Math.floor(ms / 1000) % 60).padStart(2, "0")}` : "";
/** Where somebody without the app can hear the same thing. */
function elsewhere(shown: Shown) {
  const id = shown.target.replace(/^yt:/, "");
  if (shown.kind === "song" || shown.kind === "episode") return `https://music.youtube.com/watch?v=${id}`;
  if (shown.kind === "artist") return `https://music.youtube.com/channel/${id}`;
  if (shown.kind === "album") return `https://music.youtube.com/browse/${id}`;
  if (shown.kind === "playlist" && id !== shown.target) return `https://music.youtube.com/playlist?list=${id.replace(/^VL/, "")}`;
  return null;
}
const TYPES: Partial<Record<Shown["kind"], string>> = { song: "music.song", album: "music.album", playlist: "music.playlist", profile: "profile" };
const describe = (shown: Shown) => [shown.note, [shown.subtitle, shown.detail].filter(Boolean).join(", "), shown.by && !["playlist", "party"].includes(shown.kind) ? `Shared by ${shown.by.name}` : ""].filter(Boolean).join(". ");
const pictureOf = (shown: Shown) => `${siteUrl}/api/og${encodeURI(shown.path)}.png?v=${encodeURIComponent(shown.version)}`;

const row = (song: Song, index: number) => html`<li><button type="button" data-video="${video(song) ?? ""}" ${video(song) ? "" : "disabled"}><span class="n">${index + 1}</span><span><b>${song.title}</b><small>${song.artist}</small></span><time>${seconds(song.durationMs)}</time></button></li>`;
const stage = (shown: Shown, name: string) => html`<div class="stage-box" data-player data-video="${shown.tracks.map(video).find(Boolean) ?? ""}" data-start="${shown.start}" data-slug="${shown.slug ?? ""}">
  ${shown.art && html`<img src="${sized(shown.art, 800)}" alt="" referrerpolicy="no-referrer">`}
  <button type="button" class="start" data-play aria-label="Play ${name}"><svg viewBox="0 0 24 24" width="38" height="38" aria-hidden="true"><path d="M7 4l14 8-14 8z"/></svg></button>
</div>`;

function head(shown: Shown, title: string) {
  const image = pictureOf(shown), url = siteUrl + shown.path, text = describe(shown);
  const first = shown.tracks.map(video).find(Boolean);
  return html`<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${title}</title>
<meta name="description" content="${text}">
<meta name="robots" content="noindex">
<meta name="theme-color" content="${shown.look.colour}">
<link rel="canonical" href="${url}">
<meta property="og:site_name" content="Stratos">
<meta property="og:type" content="${TYPES[shown.kind] ?? "website"}">
<meta property="og:title" content="${shown.title}">
<meta property="og:description" content="${text}">
<meta property="og:url" content="${url}">
<meta property="og:image" content="${image}">
<meta property="og:image:type" content="image/png">
<meta property="og:image:width" content="1200">
<meta property="og:image:height" content="630">
<meta property="og:image:alt" content="${shown.title}${shown.subtitle && `, ${shown.subtitle}`}">
<meta name="twitter:card" content="summary_large_image">
<meta name="twitter:title" content="${shown.title}">
<meta name="twitter:description" content="${text}">
<meta name="twitter:image" content="${image}">
${first && playable(shown) && html`<link rel="alternate" type="application/json+oembed" href="${siteUrl}/api/oembed?format=json&url=${encodeURIComponent(url)}" title="${shown.title}">`}
<link rel="icon" href="/assets/icon.svg" type="image/svg+xml">
<link rel="stylesheet" href="/assets/style.css">`;
}
const bar = html`<header class="bar">
  <a href="/" aria-label="Stratos home"><img src="/assets/icon.svg" width="44" height="44" alt=""></a>
  <nav><a href="/#install">Get the app</a></nav>
</header>`;

function page(shown: Shown) {
  const open = `stratos://open${shown.path}`, plays = playable(shown), other = elsewhere(shown);
  const many = shown.tracks.length > 1, more = shown.count - shown.tracks.length;
  const action = shown.kind === "party" ? "Join in Stratos" : "Open in Stratos";
  return html`<!doctype html>
<html lang="en">
<head>
${head(shown, `${shown.title}${shown.subtitle ? `, ${shown.subtitle}` : ""} on Stratos`)}
${plays && html`<script type="module" src="/assets/player.js"></script>`}
</head>
<body style="--needle: ${shown.look.colour}">
${bar}
<main class="shared">
  <div class="${plays ? "" : "picture"}">${plays ? stage(shown, shown.title) : shown.kind === "profile" ? html`<svg viewBox="0 0 420 420" role="img" aria-label="${shown.title}’s pattern">${new Html(face(shown.face || shown.title, 420, 420, shown.look.colour))}<text x="210" y="272" text-anchor="middle">${[...shown.title][0]?.toUpperCase()}</text></svg>` : html`<img src="${pictureOf(shown).replace("?", "?shape=square&")}" width="1080" height="1080" alt="">`}</div>
  <div>
    <h1>${shown.title}</h1>
    <p class="lead">${shown.subtitle}${shown.detail && html`<br><span class="note">${shown.detail}</span>`}</p>
    ${shown.note && html`<blockquote>${shown.note}</blockquote>`}
    <p class="keys"><a class="key" href="${open}">${action}</a> <a class="key quiet" href="/#install">Get the app</a></p>
    <p class="note" data-message role="status"></p>
    ${shown.by && shown.kind !== "party" && html`<p class="note">${shown.kind === "playlist" ? "Made by" : "Shared by"} <a href="/@${shown.by.handle}">${shown.by.name}</a></p>`}
    ${other && html`<p class="note"><a href="${other}" rel="noreferrer">Listen on YouTube Music</a></p>`}
    ${many && shown.kind !== "party" && html`<ol class="songs">${shown.tracks.map(row)}</ol>`}
    ${shown.kind === "party" && many && html`<h2>In the queue</h2><ol class="songs">${shown.tracks.map((song, i) => html`<li><p><span class="n">${i + 1}</span><span><b>${song.title}</b><small>${song.artist}</small></span></p></li>`)}</ol>`}
    ${shown.lists?.length ? html`<h2>Playlists</h2><ol class="songs">${shown.lists.map(list => html`<li><a href="/playlist/${list.id}"><span><b>${list.name}</b><small>${list.count} ${list.count === 1 ? "song" : "songs"}</small></span></a></li>`)}</ol>` : ""}
    ${more > 0 && html`<p class="note">${more.toLocaleString("en")} more in the app</p>`}
  </div>
</main>
</body>
</html>`;
}

const missing = (title: string, text: string) => html`<!doctype html>
<html lang="en">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>${title}</title><meta name="robots" content="noindex">
<link rel="icon" href="/assets/icon.svg" type="image/svg+xml"><link rel="stylesheet" href="/assets/style.css"></head>
<body>${bar}<main class="shared"><div><h1>${title}</h1><p class="lead">${text}</p><p><a class="key" href="/">Go to Stratos</a></p></div></main></body>
</html>`;
const nothing = () => send(missing("This link leads nowhere", "It may have ended, been deleted or been made private. Ask whoever sent it for a new one."), 404);

/** 352 pixels high holds a list beside or under the picture, which YouTube wants at least 200 pixels tall. */
const HEIGHT = 352;
function embed(shown: Shown, light: boolean) {
  const many = shown.tracks.length > 1;
  return html`<!doctype html>
<html lang="en">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>${shown.title} on Stratos</title><meta name="robots" content="noindex">
<link rel="stylesheet" href="/assets/style.css"><script type="module" src="/assets/player.js"></script></head>
<body class="embed ${light ? "light" : ""} ${many ? "many" : "one"}" style="--needle: ${shown.look.colour}">
  ${stage(shown, shown.title)}
  <section>
    <header><div><h1><a href="${siteUrl}${shown.path}" target="_blank" rel="noopener">${shown.title}</a></h1><p>${shown.subtitle}</p></div>
      <a class="mark" href="${siteUrl}${shown.path}" target="_blank" rel="noopener" aria-label="Open on Stratos"><svg viewBox="5 6 80 80" width="34" height="34" aria-hidden="true"><use href="/assets/mark.svg#m"/></svg></a></header>
    <p class="note" data-message role="status"></p>
    ${many ? html`<ol class="songs" tabindex="0" aria-label="Songs">${shown.tracks.map(row)}</ol>` : shown.note && html`<blockquote>${shown.note}</blockquote>`}
  </section>
</body>
</html>`;
}

/** Lets other sites turn a pasted link into the player by themselves. */
export async function oembed(c: Context) {
  let url: URL | null = null;
  try { url = new URL(c.req.query("url") ?? ""); } catch { /* Answered below. */ }
  if (!url || url.origin !== new URL(siteUrl).origin) return c.json({ message: "Not a Stratos link" }, 404);
  if ((c.req.query("format") ?? "json") !== "json") return c.json({ message: "Only JSON is offered" }, 501);
  const shown = await resolve(url.pathname);
  if (!shown) return c.json({ message: "Nothing to show" }, 404);
  const fits = (name: string, most: number) => Math.min(Number(c.req.query(name)) || most, most);
  const base = { version: "1.0", title: shown.title, author_name: shown.by?.name ?? shown.subtitle, author_url: shown.by ? `${siteUrl}/@${shown.by.handle}` : siteUrl,
    provider_name: "Stratos", provider_url: siteUrl, cache_age: 3600, thumbnail_url: pictureOf(shown), thumbnail_width: 1200, thumbnail_height: 630 };
  c.header("Access-Control-Allow-Origin", "*");
  c.header("Cache-Control", "public, max-age=3600");
  if (!playable(shown)) return c.json({ ...base, type: "link" });
  const width = fits("maxwidth", 720), height = Math.max(200, fits("maxheight", HEIGHT));
  return c.json({ ...base, type: "rich", width, height, html: frame(shown, height).text });
}
const frame = (shown: Shown, height: number) =>
  html`<iframe src="${siteUrl}/embed${shown.path}" width="100%" height="${height}" style="border:0;border-radius:8px" title="${shown.title} on Stratos" allow="autoplay; encrypted-media; picture-in-picture; clipboard-write" loading="lazy" allowfullscreen></iframe>`;

const ROBOT = /bot|crawl|spider|preview|facebookexternalhit|whatsapp|telegram|slack|discord|embedly|curl|fetch/i;
export const pages = new Hono();
pages.onError((error) => {
  console.error(error);
  return send(missing("Something went wrong", "It’s on our side. Try again in a moment."), 500);
});
pages.get("/playlist", c => {
  const id = c.req.query("id");
  return id && /^[0-9a-f-]{36}$/i.test(id) ? c.redirect(`/playlist/${id}`, 301) : nothing();
});
pages.get("/embed/*", async c => {
  const shown = await resolve(new URL(c.req.url).pathname.slice("/embed".length));
  return shown && playable(shown) ? send(embed(shown, c.req.query("theme") === "light"), 200, true) : send(missing("Nothing to play here", "The link may have ended."), 404, true);
});
pages.get("/*", async c => {
  const shown = await resolve(new URL(c.req.url).pathname);
  if (!shown) return nothing();
  // Somebody's earlier username leads to the present one.
  if (shown.kind === "profile" && !shown.slug && shown.path !== c.req.path) return c.redirect(shown.path, 302);
  if (shown.slug && !ROBOT.test(c.req.header("user-agent") ?? "bot")) await counted(shown.slug, "views");
  return send(page(shown));
});
