// The page is a record: each section is a track, and scrolling moves the needle inward.
const stage = document.querySelector(".stage"), canvas = stage.querySelector("canvas"), g = canvas.getContext("2d");
const screens = [...stage.querySelectorAll(".phone img")], tracks = [...document.querySelectorAll("[data-screen]")];
const still = matchMedia("(prefers-reduced-motion: reduce)");
const RINGS = 9, STEPS = 220, OUTER = 0.985, INNER = 0.4, TAU = Math.PI * 2;

const rings = tracks.flatMap((_, t) => Array.from({ length: RINGS }, (_, i) => {
  const at = (t + (i + 0.5) / (RINGS + 1.6)) / tracks.length, seed = t * 7.3 + i * 1.7;
  // How loud this turn of the groove is, at each angle.
  const wave = Float32Array.from({ length: STEPS + 1 }, (_, s) => {
    const a = (s % STEPS) / STEPS * TAU;
    const swell = 0.5 + 0.5 * Math.sin(a * 2 + seed) * Math.sin(a * 3 - seed * 2);
    return Math.sin(a * (34 + t * 5)) * swell * (0.4 + 0.6 * Math.abs(Math.sin(seed * 3.1)));
  });
  return { at, wave, r: OUTER - (OUTER - INNER) * at };
}));
const mix = (a, b, t) => a.map((v, i) => Math.round(v + (b[i] - v) * t));
const css = (c) => `rgb(${c})`;

let W = 0, H = 0, R = 0, cx = 0, cy = 0, spin = 0, speed = 0, needle = 0, target = 0, shown = 0, last = 0, frame = 0, visible = true;
const hand = { x: 0, y: 0, tx: 0, ty: 0, push: 0, v: 0, on: false, held: false };

function size() {
  const box = stage.getBoundingClientRect(), dpr = Math.min(devicePixelRatio || 1, 2);
  [W, H] = [box.width, box.height];
  canvas.width = W * dpr; canvas.height = H * dpr;
  g.setTransform(dpr, 0, 0, dpr, 0, 0);
  const small = innerWidth <= 800;
  cx = W / 2; cy = small ? H * 0.72 : H / 2;
  R = small ? W * 0.47 : Math.min(W * 0.49, H * 0.49);
  scroll();
}

function scroll() {
  const line = innerWidth <= 800 ? innerHeight * 0.75 : innerHeight * 0.5;
  let now = 0, part = 0;
  tracks.forEach((el, i) => {
    const b = el.getBoundingClientRect();
    if (b.top <= line) { now = i; part = Math.min(1, (line - b.top) / b.height); }
  });
  target = (now + part) / tracks.length;
  const next = +tracks[now].dataset.screen;
  if (next !== shown) {
    screens.forEach((el, i) => {
      el.style.zIndex = i === next ? 2 : i === shown ? 1 : 0;
      el.className = i === shown ? "off" : "";
    });
    if (!next) screens[0].style.clipPath = "inset(100% 0 0 0)";
    screens[next].offsetWidth;
    screens[next].style.clipPath = "";
    screens[next].className = "on";
    shown = next;
  }
  wake();
}

function draw() {
  g.clearRect(0, 0, W, H);
  g.lineJoin = "round";
  const reach = R * 0.2, amp = R * 0.0075;
  g.fillStyle = "#050808";
  g.beginPath(); g.arc(cx, cy, R * 1.01, 0, TAU); g.fill();
  g.lineWidth = 1; g.strokeStyle = "#34403f"; g.stroke();
  for (const ring of rings) {
    const played = ring.at <= needle, near = Math.max(0, 1 - Math.abs(ring.at - needle) * 9);
    g.strokeStyle = css(played ? mix([116, 22, 38], [243, 178, 172], near * near) : mix([44, 74, 73], [120, 150, 149], near * 0.5));
    g.lineWidth = played ? 1.3 + near * 0.7 : 1;
    g.beginPath();
    for (let s = 0; s <= STEPS; s++) {
      const a = s / STEPS * TAU + spin, r = ring.r * R + ring.wave[s] * amp;
      let x = cx + Math.cos(a) * r, y = cy + Math.sin(a) * r;
      if (Math.abs(hand.push) > 0.004) {
        const dx = x - hand.x, dy = y - hand.y, d2 = (dx * dx + dy * dy) / (reach * reach);
        if (d2 < 6) { const k = Math.exp(-d2) * hand.push * 0.75; x += dx * k; y += dy * k; }
      }
      s ? g.lineTo(x, y) : g.moveTo(x, y);
    }
    g.stroke();
  }
  // Tonearm, from its pivot at the top right to the groove being played.
  const small = innerWidth <= 800, px = cx + R * (small ? 0.93 : 0.9), py = cy - R * (small ? 0.98 : 0.86);
  const r = (OUTER - (OUTER - INNER) * needle) * R, a = -0.1 + needle * 0.12, nx = cx + Math.cos(a) * r, ny = cy + Math.sin(a) * r;
  const ex = nx + (px - nx) * 0.2 + R * 0.05, ey = ny - R * 0.17;
  g.strokeStyle = "#000"; g.lineWidth = 9; g.beginPath(); g.moveTo(px, py); g.lineTo(ex, ey); g.lineTo(nx, ny); g.stroke();
  g.strokeStyle = "#e8efef"; g.lineWidth = 3; g.stroke();
  g.fillStyle = "#000"; g.strokeStyle = "#8b9a9a"; g.lineWidth = 1.5;
  g.beginPath(); g.arc(px, py, R * 0.055, 0, TAU); g.fill(); g.stroke();
  g.fillStyle = "#e8efef"; g.beginPath(); g.arc(px, py, R * 0.022, 0, TAU); g.fill();
  const t = Math.atan2(ny - ey, nx - ex);
  g.save(); g.translate(nx, ny); g.rotate(t); g.fillStyle = "#e62b3e"; g.fillRect(-R * 0.075, -R * 0.022, R * 0.085, R * 0.044); g.restore();
}

function tick(now) {
  frame = 0;
  const dt = Math.min(0.04, (now - last) / 1000 || 0.016); last = now;
  if (still.matches) { needle = target; hand.push = 0; draw(); return; }
  needle += (target - needle) * (1 - Math.exp(-dt * 7));
  if (!hand.held) { speed += (0.16 - speed) * (1 - Math.exp(-dt * 1.6)); spin += speed * dt; }
  hand.x += (hand.tx - hand.x) * (1 - Math.exp(-dt * 16));
  hand.y += (hand.ty - hand.y) * (1 - Math.exp(-dt * 16));
  hand.v += ((hand.on ? 1 : 0) - hand.push) * 190 * dt; hand.v *= Math.exp(-dt * 7); hand.push += hand.v * dt;
  draw();
  if (visible && !document.hidden) wake();
}
function wake() { frame ||= requestAnimationFrame(tick); }

const angle = (e) => { const b = canvas.getBoundingClientRect(); return Math.atan2(e.clientY - b.top - cy, e.clientX - b.left - cx); };
let grip = 0, gripAt = 0;
canvas.addEventListener("pointermove", (e) => {
  const b = canvas.getBoundingClientRect();
  hand.tx = e.clientX - b.left; hand.ty = e.clientY - b.top;
  if (!hand.on) { hand.x = hand.tx; hand.y = hand.ty; hand.on = true; }
  if (hand.held) {
    const a = angle(e), turn = Math.atan2(Math.sin(a - grip), Math.cos(a - grip));
    spin += turn; speed = Math.max(-14, Math.min(14, turn / Math.max(0.008, (e.timeStamp - gripAt) / 1000)));
    grip = a; gripAt = e.timeStamp;
  }
  wake();
});
canvas.addEventListener("pointerdown", (e) => { hand.held = true; grip = angle(e); gripAt = e.timeStamp; speed = 0; canvas.setPointerCapture(e.pointerId); });
for (const name of ["pointerup", "pointercancel"]) canvas.addEventListener(name, (e) => { hand.held = false; if (e.pointerType !== "mouse") hand.on = false; });
canvas.addEventListener("pointerleave", () => { hand.on = false; });
addEventListener("scroll", scroll, { passive: true });
addEventListener("resize", size);
document.addEventListener("visibilitychange", wake);
new IntersectionObserver(([e]) => { visible = e.isIntersecting; wake(); }).observe(stage);
size();

// The button already points at the newest APK; this adds its version and size.
try {
  const answer = await fetch("https://api.github.com/repos/Kono-o/stratos/releases/latest");
  if (answer.ok) {
    const release = await answer.json(), apk = release.assets.find((a) => a.name === "stratos.apk");
    if (apk) document.querySelector("[data-release]").textContent = `Version ${release.tag_name.replace(/^v/, "")}, ${(apk.size / 1e6).toFixed(1)} MB, for Android 8 or newer`;
  }
} catch { /* Offline or rate limited: the button still works. */ }
