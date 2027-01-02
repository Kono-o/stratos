// Draws the picture a shared link shows, in the shapes people post: a wide preview, a square, a tall story, and a QR code.
import { readFile } from "node:fs/promises";
import { join } from "node:path";
import { Resvg } from "@resvg/resvg-js";
import satori, { type Font } from "satori";
import { encode } from "uqr";
import { siteUrl } from "./auth.ts";
import { picture, sized, type Shown } from "./links.ts";

export const SHAPES = { wide: [1200, 630], square: [1080, 1080], story: [1080, 1920], qr: [1080, 1080] } as const;
export type Shape = keyof typeof SHAPES;
type Node = { type: string; props: Record<string, unknown> };
type Style = Record<string, string | number | undefined>;
type Child = Node | string | null | false | undefined;
const box = (style: Style, ...children: Child[]): Node => ({ type: "div", props: { style: { display: "flex", boxSizing: "border-box", ...style }, children: children.filter(Boolean) } });
const image = (src: string, width: number, height: number, style: Style = {}): Node => ({ type: "img", props: { src, width, height, style: { objectFit: "cover", ...style } } });
const svg = (width: number, height: number, view: string, body: string): Node =>
  image(`data:image/svg+xml;base64,${Buffer.from(`<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" viewBox="${view}">${body}</svg>`).toString("base64")}`, width, height);

const files = [["Kode", "figure", 500], ["Text", "text", 400], ["Text", "bold", 700]] as const;
let fonts: Promise<Font[]> | undefined;
const loadFonts = () => fonts ??= Promise.all(files.map(async ([name, file, weight]) => ({
  name, weight, style: "normal" as const,
  data: await readFile(new URL(`./fonts/${file}.ttf`, import.meta.url)).catch(() => readFile(join(process.cwd(), `server/fonts/${file}.ttf`))),
}))).catch(error => { fonts = undefined; throw error; });

// Song titles come in every script. The letters our own fonts lack are fetched, only those, and kept while this runs.
const SCRIPTS: Record<string, string> = {
  "ja-JP": "Noto Sans JP", "ko-KR": "Noto Sans KR", "zh-CN": "Noto Sans SC", "zh-TW": "Noto Sans TC", "zh-HK": "Noto Sans HK", "th-TH": "Noto Sans Thai", "bn-IN": "Noto Sans Bengali",
  "ar-AR": "Noto Sans Arabic", "ta-IN": "Noto Sans Tamil", "ml-IN": "Noto Sans Malayalam", "he-IL": "Noto Sans Hebrew", "te-IN": "Noto Sans Telugu", devanagari: "Noto Sans Devanagari",
  kannada: "Noto Sans Kannada", emoji: "Noto Emoji", symbol: "Noto Sans Symbols 2", math: "Noto Sans Math",
};
const extra = new Map<string, Promise<Font[]>>();
async function letters(code: string, text: string): Promise<Font[]> {
  const family = SCRIPTS[code.split("|")[0]] ?? "Noto Sans";
  const key = `${family}|${text}`;
  const known = extra.get(key);
  if (known) return known;
  const made = (async () => {
    const css = await fetch(`https://fonts.googleapis.com/css2?family=${family.replaceAll(" ", "+")}:wght@600&text=${encodeURIComponent(text)}`, { signal: AbortSignal.timeout(3000) }).then(r => r.ok ? r.text() : "");
    const url = css.match(/src: url\((https:\/\/fonts\.gstatic\.com\/[^)]+)\) format\('(?:opentype|truetype)'\)/)?.[1];
    if (!url) return [];
    const data = await fetch(url, { signal: AbortSignal.timeout(3000) }).then(r => r.ok ? r.arrayBuffer() : null);
    return data ? [{ name: `extra-${key}`, data, weight: 600 as const, style: "normal" as const }] : [];
  })().catch(() => []);
  if (extra.size > 300) extra.clear();
  extra.set(key, made);
  const fonts = await made;
  if (!fonts.length) extra.delete(key);
  return fonts;
}

const MOST = 4_000_000;
/** A cover as data, or null when it can't be had: a card without one is better than no card. */
async function cover(art: string | null, pixels: number): Promise<string | null> {
  for (const address of new Set([sized(art, pixels), art])) {
    const url = picture(address);
    if (!url) continue;
    try {
      const answer = await fetch(url, { signal: AbortSignal.timeout(5000), redirect: "error" });
      const length = Number(answer.headers.get("content-length") ?? 0);
      if (!answer.ok || length > MOST || !answer.body) continue;
      const parts: Uint8Array[] = [];
      let size = 0;
      for await (const part of answer.body) {
        size += part.length;
        if (size > MOST) break;
        parts.push(part);
      }
      if (size > MOST) continue;
      const data = Buffer.concat(parts);
      const type = data[0] === 0xff && data[1] === 0xd8 ? "jpeg" : data.subarray(1, 4).toString() === "PNG" ? "png" : null;
      if (type) return `data:image/${type};base64,${data.toString("base64")}`;
    } catch { /* The next address, or none. */ }
  }
  return null;
}

const mix = (a: string, b: string, t: number) => "#" + [1, 3, 5].map(i => Math.round(parseInt(a.slice(i, i + 2), 16) * (1 - t) + parseInt(b.slice(i, i + 2), 16) * t).toString(16).padStart(2, "0")).join("");
const bright = (c: string) => { const [r, g, b] = [1, 3, 5].map(i => parseInt(c.slice(i, i + 2), 16) / 255); return r * .3 + g * .59 + b * .11; };

const MARK = "M8.35,49.87"; // The first point of the path in icon.svg, which is read once below.
let mark: Promise<string> | undefined;
const logo = () => mark ??= readFile(new URL("./fonts/mark.txt", import.meta.url), "utf8").catch(() => readFile(join(process.cwd(), "server/fonts/mark.txt"), "utf8")).then(text => text.trim().startsWith(MARK) ? text.trim() : "");

const int = Math.imul;
/** The same pattern the app draws for a person. */
export function face(seedText: string, width: number, height: number, colour: string) {
  let seed = 0;
  for (const char of seedText.trim().toLowerCase().split("")) seed = (int(seed, 31) + char.charCodeAt(0)) | 0;
  const n = 9, cell = width / n, rows = Math.round(height / cell);
  let out = "";
  for (let r = 0; r < rows; r++) for (let c = 0; c < n; c++) {
    const a = (int(seed, 31) + int(r, 7919) + int(Math.min(c, n - 1 - c), 104729)) | 0;
    const bit = int(a ^ (a >>> 13), 1274126177);
    const v = ((bit >>> 16) & 7) / 7;
    if (!v) continue;
    const side = cell * .76 * v;
    out += `<rect x="${((c + .5) * cell - side / 2).toFixed(1)}" y="${((r + .5) * cell - side / 2).toFixed(1)}" width="${side.toFixed(1)}" height="${side.toFixed(1)}" fill="${mix(mix("#101315", colour, .35 + v * .6), "#ffffff", v > .8 ? .25 : 0)}"/>`;
  }
  return out;
}

function disc(art: string | null, size: number, colour: string): Node {
  const ring = (d: number, style: Style) => box({ position: "absolute", left: (size - d) / 2, top: (size - d) / 2, width: d, height: d, borderRadius: d, ...style });
  return box({ position: "relative", width: size, height: size },
    art ? image(art, size, size, { borderRadius: size }) : box({ width: size, height: size, borderRadius: size, backgroundImage: `linear-gradient(135deg, ${mix(colour, "#000000", .6)}, ${colour} 45%, ${mix(colour, "#ffffff", .75)} 55%, ${colour} 70%, ${mix(colour, "#000000", .5)})` }),
    ring(size, { backgroundImage: "linear-gradient(115deg, rgba(255,255,255,0) 30%, rgba(160,235,255,.28) 42%, rgba(255,150,220,.25) 50%, rgba(255,230,150,.2) 56%, rgba(255,255,255,0) 68%)", border: "3px solid rgba(255,255,255,.65)" }),
    ring(size * .25, { backgroundImage: "linear-gradient(135deg, #ffffff, #8b8eab 30%, #ffffff 50%, #b3bad0 75%, #ffffff)" }),
    ring(size * .125, { background: "#000000", border: "3px solid #797c93" }));
}
function mosaic(covers: string[], size: number): Node {
  if (covers.length < 4) return image(covers[0], size, size);
  return box({ width: size, height: size, flexWrap: "wrap" }, ...covers.slice(0, 4).map(art => image(art, size / 2, size / 2)));
}
/** A cover in its case, with the disc pulled half out. */
function jewel(shown: Shown, covers: string[], size: number, colour: string): Node {
  const spine = Math.round(size * .055), out = Math.round(size * .33), d = Math.round(size * .93);
  return box({ position: "relative", width: size + spine + out, height: size },
    box({ position: "absolute", right: 0, top: (size - d) / 2 }, disc(covers[0] ?? null, d, colour)),
    box({ position: "absolute", left: 0, top: 0, width: size + spine, height: size, borderRadius: 8, overflow: "hidden", background: "#101115", boxShadow: "12px 0 40px rgba(0,0,0,.6)" },
      box({ width: spine, height: size, backgroundImage: "linear-gradient(90deg, rgba(255,255,255,.24), rgba(255,255,255,.06) 55%, rgba(0,0,0,.5))" }),
      covers.length ? mosaic(covers, size) : box({ width: size, height: size, background: mix(colour, "#000000", .72), alignItems: "center", justifyContent: "center" }, disc(null, size * .8, colour)),
      box({ position: "absolute", left: 0, top: 0, width: size + spine, height: size, borderRadius: 8, border: "2px solid rgba(255,255,255,.28)", backgroundImage: "linear-gradient(160deg, rgba(255,255,255,.2), rgba(255,255,255,0) 38%)" })));
}

const width = (text: string) => [...text].reduce((sum, char) => sum + (/[\u2e80-\uffef]|\p{Extended_Pictographic}/u.test(char) ? 1.05 : /[\u0900-\u0dff]/.test(char) ? .62 : .5), 0);
/** The largest size at which a title fits its space, so short ones are loud and long ones still fit. */
function fit(text: string, w: number, lines: number, most: number, least: number) {
  const longest = Math.max(1, ...text.split(/\s+/).map(word => width(word)));
  for (let size = most; size > least; size -= 2) {
    if (longest * size > w) continue;
    let used = 0, rows = 1;
    for (const word of text.split(/\s+/)) {
      const wide = (width(word) + .5) * size;
      if (used && used + wide - .5 * size > w) { rows++; used = wide; } else used += wide;
    }
    if (rows <= lines) return size;
  }
  return least;
}
const cut = (text: string, most: number) => [...text].length > most ? [...text].slice(0, most - 1).join("").trimEnd() + "…" : text;

export function qr(text: string, size: number, dark: string, light: string): Node {
  const { data, size: n } = encode(text, { ecc: "M", border: 2 });
  let path = "";
  for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) if (data[y][x]) path += `M${x} ${y}h1v1h-1z`;
  return svg(size, size, `0 0 ${n} ${n}`, `<path fill="${light}" d="M0 0h${n}v${n}H0z"/><path fill="${dark}" d="${path}"/>`);
}

export async function card(shown: Shown, shape: Shape): Promise<{ png: Uint8Array<ArrayBuffer>; whole: boolean }> {
  const [W, H] = SHAPES[shape];
  const { style, colour, paper } = shown.look;
  const ground = paper === "black" ? "#000000" : paper === "white" ? "#ffffff" : colour;
  const light = bright(ground) > .55;
  const ink = light ? "#000000" : "#ffffff", soft = light ? "rgba(0,0,0,.66)" : "rgba(255,255,255,.72)";
  const person = shown.kind === "profile";
  const wide = shape === "wide";
  const wanted = shown.kind === "playlist" && shown.covers.length >= 4 ? shown.covers : shown.art ? [shown.art] : [];
  const covers = shape === "qr" ? [] : (await Promise.all(wanted.map(art => cover(art, wanted.length > 1 ? 400 : 800)))).filter(art => art !== null);
  const address = (siteUrl.replace(/^https?:\/\//, "") + shown.path);
  const title = cut(shown.title, 90);
  const path = await logo();
  const brand = (size: number) => box({ alignItems: "center", gap: size * .28 },
    svg(size, size, "5 6 80 80", `<path fill="${bright(ground) > .2 && paper === "colour" ? ink : colour}" d="${path}"/>`),
    box({ fontFamily: "Kode", fontSize: size * .62, color: ink, letterSpacing: "-.05em" }, "Stratos"));
  const note = shown.note && box({ fontSize: wide ? 29 : 38, lineHeight: 1.3, color: ink, borderLeft: `5px solid ${paper === "colour" ? ink : colour}`, paddingLeft: 20 }, cut(shown.note, wide ? 110 : 160));
  const from = shown.by && !["playlist", "party"].includes(shown.kind) ? `Shared by ${shown.by.name}` : "";

  const words = (w: number, lines: number, most: number): Node => box({ flexDirection: "column", width: w, gap: wide ? 16 : 22 },
    box({ fontFamily: "Kode", fontSize: fit(title, w, lines, most, 44), lineHeight: 1.06, letterSpacing: "-.055em", color: ink, lineClamp: lines, display: "block", wordBreak: "break-word" }, title),
    shown.subtitle && box({ fontSize: wide ? 34 : 44, lineHeight: 1.2, color: soft, display: "block", lineClamp: 2 }, cut(shown.subtitle, 90)),
    shown.detail && box({ fontSize: wide ? 25 : 34, color: soft }, shown.detail),
    note);

  const portrait = (size: number): Node => {
    if (person) return box({ position: "relative", width: size, height: size, borderRadius: 14, overflow: "hidden", background: "#060707", border: "3px solid rgba(255,255,255,.3)", alignItems: "center", justifyContent: "center" },
      box({ position: "absolute", left: 0, top: 0 }, svg(size, size, `0 0 ${size} ${size}`, face(shown.face || shown.title, size, size, colour))),
      box({ position: "absolute", left: 0, top: 0, width: size, height: size, alignItems: "center", justifyContent: "center", fontFamily: "Kode", fontSize: size * .44, color: "#ffffff", textShadow: "0 0 24px rgba(0,0,0,.9)" }, [...shown.title][0]?.toUpperCase() ?? ""));
    if (shown.kind === "artist") return covers[0] ? image(covers[0], size, size, { borderRadius: size }) : disc(null, size, colour);
    if (style === "sleeve" && covers.length) return box({ borderRadius: 4, overflow: "hidden" }, mosaic(covers, size));
    return jewel(shown, covers, size, colour);
  };

  let body: Node;
  if (shape === "qr") {
    body = box({ width: W, height: H, flexDirection: "column", alignItems: "center", justifyContent: "center", gap: 34, background: ground },
      box({ borderRadius: 18, overflow: "hidden" }, qr(siteUrl + shown.path, 700, "#000000", "#ffffff")),
      box({ fontFamily: "Kode", fontSize: fit(title, 900, 2, 66, 40), color: ink, letterSpacing: "-.05em", textAlign: "center", width: 900, justifyContent: "center", display: "block", lineClamp: 2, lineHeight: 1.08 }, title),
      box({ fontSize: 32, color: soft }, cut(address, 60)));
  } else if (style === "type") {
    const pad = wide ? 64 : 84, w = W - pad * 2, small = wide ? 150 : 260;
    body = box({ width: W, height: H, flexDirection: "column", justifyContent: "space-between", padding: pad, background: ground },
      box({ width: w, justifyContent: "space-between", alignItems: "center" }, brand(wide ? 56 : 72), (covers.length || person) ? (person ? portrait(small) : shown.kind === "artist" ? image(covers[0], small, small, { borderRadius: small }) : mosaic(covers, small)) : null),
      words(w, wide ? 2 : shape === "story" ? 6 : 4, wide ? 150 : 210),
      box({ width: w, flexDirection: "column", gap: 10, fontSize: wide ? 25 : 34, color: soft }, from || " ", shape === "story" && cut(address, 60)));
  } else if (wide && style === "sleeve" && covers.length && !person && shown.kind !== "artist") {
    body = box({ width: W, height: H, background: ground }, mosaic(covers, H),
      box({ flexDirection: "column", justifyContent: "space-between", width: W - H, height: H, padding: "52px 50px" }, brand(50), words(W - H - 100, 4, 92), box({ fontSize: 24, color: soft }, from || " ")));
  } else if (wide) {
    const size = person || shown.kind === "artist" ? 430 : 400, taken = person || shown.kind === "artist" ? size : Math.round(size * 1.385), w = W - taken - 64 * 2 - 52;
    body = box({ width: W, height: H, background: ground, alignItems: "center", padding: "0 64px", gap: 52 }, portrait(size),
      box({ flexDirection: "column", justifyContent: "space-between", width: w, height: H - 110 }, brand(50), words(w, 4, 88), box({ fontSize: 24, color: soft }, from || " ")));
  } else {
    const story = shape === "story", full = style === "sleeve" && covers.length > 0 && !person && shown.kind !== "artist";
    const size = full ? (story ? W : 620) : person || shown.kind === "artist" ? (story ? 760 : 480) : story ? 660 : shown.note ? 440 : 520;
    body = box({ width: W, height: H, background: ground, flexDirection: "column", justifyContent: "space-between", padding: story && full ? "0 0 130px" : story ? "150px 84px 130px" : full ? "0 0 64px" : "72px 84px 64px" },
      full ? (story ? mosaic(covers, W) : box({ width: W, justifyContent: "flex-start" }, mosaic(covers, size), box({ width: W - size, height: size, background: paper === "black" ? mix(colour, "#000000", .15) : mix(colour, "#000000", .3), alignItems: "center", justifyContent: "center" }, svg(300, 300, "5 6 80 80", `<path fill="${bright(colour) > .55 ? "#000" : "#fff"}" d="${path}"/>`)))) : portrait(size),
      box({ padding: full ? "0 84px" : 0 }, words(W - 168, story ? 4 : 2, story ? 132 : 92)),
      box({ width: W, padding: full ? "0 84px" : 0, paddingRight: 84, alignItems: "center", gap: 30 }, brand(story ? 76 : 58), story && box({ fontSize: 34, color: soft }, cut(address, 50))));
  }
  const drawn = await satori(box({ width: W, height: H, fontFamily: "Text" }, body) as never, { width: W, height: H, fonts: await loadFonts(), loadAdditionalAsset: letters as never });
  const made = new Resvg(drawn, { fitTo: { mode: "width", value: W }, font: { loadSystemFonts: false } }).render().asPng();
  return { png: new Uint8Array(made), whole: covers.length === wanted.length || shape === "qr" };
}
