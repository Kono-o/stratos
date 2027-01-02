// Plays a shared song or list with YouTube's own player. Nothing is asked of YouTube until somebody presses play.
const stage = document.querySelector("[data-player]");
const message = document.querySelector("[data-message]");
const songs = [...document.querySelectorAll("button[data-video]:not(:disabled)")];
const videos = songs.length ? songs.map((song) => song.dataset.video) : [stage.dataset.video];
let player = null, at = 0, failures = 0, started = false;

const api = () => new Promise((ready, failed) => {
  if (window.YT?.Player) return ready(window.YT);
  window.onYouTubeIframeAPIReady = () => ready(window.YT);
  const script = document.createElement("script");
  script.src = "https://www.youtube.com/iframe_api";
  script.onerror = () => failed(new Error("blocked"));
  document.head.append(script);
});

function show(index) {
  at = index;
  for (const [i, song] of songs.entries()) song.toggleAttribute("aria-current", i === index);
  songs[index]?.scrollIntoView({ block: "nearest" });
}

async function play(index) {
  message.textContent = "";
  show(index);
  // The link's starting point belongs to its first song only.
  const from = started ? 0 : Number(stage.dataset.start) || 0;
  if (player?.loadVideoById) return player.loadVideoById({ videoId: videos[index], startSeconds: from });
  if (started) return;
  started = true;
  try {
    const YT = await api();
    const spot = document.createElement("div");
    stage.replaceChildren(spot);
    player = new YT.Player(spot, {
      host: "https://www.youtube-nocookie.com", width: "100%", height: "100%", videoId: videos[at],
      playerVars: { autoplay: 1, playsinline: 1, rel: 0, start: from, origin: location.origin },
      events: {
        onReady: (event) => event.target.playVideo(),
        onStateChange: ({ data }) => {
          if (data === YT.PlayerState.PLAYING) { failures = 0; message.textContent = ""; }
          if (data === YT.PlayerState.ENDED && at + 1 < videos.length) play(at + 1);
        },
        onError: () => {
          // Some labels only allow their songs on YouTube itself.
          failures++;
          if (at + 1 < videos.length && failures < videos.length) return play(at + 1);
          message.innerHTML = "This can’t be played outside YouTube. ";
          const link = document.createElement("a");
          link.href = `https://music.youtube.com/watch?v=${encodeURIComponent(videos[at])}`; link.target = "_blank"; link.rel = "noreferrer"; link.textContent = "Listen on YouTube Music";
          message.append(link);
        },
      },
    });
    if (stage.dataset.slug) fetch(`/api/links/${encodeURIComponent(stage.dataset.slug)}/played`, { method: "POST" }).catch(() => {});
  } catch {
    started = false;
    message.textContent = "The player didn’t load. Check your connection or ad blocker, then press play again.";
  }
}

stage.querySelector("[data-play]").addEventListener("click", () => play(0));
for (const [index, song] of songs.entries()) song.addEventListener("click", () => play(index));
