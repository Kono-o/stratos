const $ = (selector) => document.querySelector(selector);
const id = new URLSearchParams(location.search).get("id") ?? "";
const fail = (title, text) => { $("h1").textContent = title; $("[data-by]").textContent = text; };

try {
  const answer = await fetch(`/api/playlists/${encodeURIComponent(id)}`);
  if (answer.status === 404) fail("This playlist isn’t available", "It may be private or deleted. Ask whoever sent it to check that it’s public.");
  else if (!answer.ok) throw new Error(`${answer.status}`);
  else show(await answer.json());
} catch {
  fail("The playlist didn’t load", "Check your connection and refresh the page.");
}

function show(list) {
  document.title = `${list.name} on Stratos`;
  $("h1").textContent = list.name;
  $("[data-by]").textContent = `By ${list.ownerName}, ${list.count} ${list.count === 1 ? "song" : "songs"}`;
  $("[data-open]").href = `stratos://playlist/${encodeURIComponent(id)}`;
  $("[data-keys]").hidden = false;
  const covers = list.covers.filter((url) => url.startsWith("https://"));
  const sleeve = $(".sleeve");
  for (const url of covers.slice(0, covers.length >= 4 ? 4 : 1)) {
    const img = new Image();
    img.src = url; img.alt = ""; img.referrerPolicy = "no-referrer";
    img.onerror = () => { img.remove(); sleeve.hidden = !sleeve.children.length; };
    sleeve.append(img);
  }
  sleeve.hidden = !sleeve.children.length;
  $(".songs").append(...list.tracks.slice(0, 50).map((track) => {
    const row = document.createElement("li"), title = document.createElement("b"), artist = document.createElement("span");
    title.textContent = track.title; artist.textContent = track.artist;
    row.append(title, artist);
    return row;
  }));
  if (list.count > 50) $("[data-more]").textContent = `${list.count - 50} more in the app`;
}
