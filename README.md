<p align="center"><img src="docs/wordmark.svg" alt="Stratos" height="110"></p>

Stratos is an open source music player for Android. It streams from open music catalogues, saves songs for offline listening, plays with the screen off, and has a turntable whose grooves are drawn from the song you're hearing.

<p>
<img src="docs/screenshots/home.webp" width="24%" alt="Home, with a spindle of discs">
<img src="docs/screenshots/player.webp" width="24%" alt="Player, with a record and tonearm">
<img src="docs/screenshots/artists.webp" width="24%" alt="Favourite artists as reels on a stretchy belt">
<img src="docs/screenshots/genres.webp" width="24%" alt="Genres around the edge of a giant record">
</p>

## What it does

- Search and stream songs, albums and artists from several sources at once, including YouTube videos, albums and playlists
- Save songs offline where the source or licence allows it
- Import your own audio files, or stream from your own Navidrome, Funkwhale or other Subsonic server
- Background playback, lock screen controls, queue, sleep timer, skip silence and a ten-band equaliser
- Synced lyrics from [LRCLIB](https://lrclib.net), and song details from MusicBrainz, the iTunes Search API and each source: genres and tags, release date and era, credits, label, ISRC, BPM, key, artwork and more
- Playlists, likes, favourite artists and listening history
- Optional accounts: sync your library, share playlists and follow friends
- True black dark mode, a light mode and six colours

It needs Android 8 or newer. The liquid metal and artist belt effects use shaders from Android 13, with simpler versions on older phones.

## Install

Get the APK from [stratos-player.vercel.app](https://stratos-player.vercel.app) or [Releases](https://github.com/Kono-o/stratos/releases), open it on your phone, and allow your browser to install apps when Android asks. After that, Stratos tells you when there's a new release and can install it for you.

## Where the music comes from

| Source | Streaming | Saving offline |
| --- | --- | --- |
| [Audius](https://audius.co) | Yes | When the artist allows downloads |
| [Internet Archive](https://archive.org) netlabels and live concerts | Yes | Yes for Creative Commons releases; other concerts stream only |
| Your own Subsonic server | Yes | Yes |
| Your own files | Yes | They're already on your phone |
| [YouTube](https://www.youtube.com) videos, albums and playlists | Yes | Yes, subject to YouTube's terms and your local law |
| Other links, read with [yt-dlp](https://github.com/yt-dlp/yt-dlp) | Yes | Only with a Creative Commons or public domain licence |

**Stratos doesn't have every song.** The open catalogues don't carry most major label music, so Stratos also searches YouTube for videos, and YouTube Music for albums and playlists. That part runs entirely on your phone and can be turned off in Settings; you can also paste a YouTube album or playlist link. For other sites, "Add from a link" reads the page with yt-dlp and checks the licence the uploader chose, refusing anything that isn't open. Please keep that check if you fork the project.

## Build the app

You need JDK 21 and the Android SDK.

```sh
cd android
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug
./gradlew :app:testDebugUnitTest
```

`SITE_URL` in `android/backend.properties` is the server the app talks to. Leave it empty to build without accounts, sharing or link import. Everything else works.

`./release.sh 0.0.2 "What changed"` builds, signs and publishes a release. Installed copies offer it the next time they open, and show those notes.

## Run the server

`web/` holds the website, the accounts API (Hono, Better Auth, Postgres) and the link importer (Python, yt-dlp). It's built for Vercel and any Postgres database, such as Neon, and fits in their free tiers.

```sh
cd web
npm install
npm run dev      # site and API on localhost:3000 with an in-memory database
npm test
npm run check
```

To host your own:

1. Create a Postgres database and copy its pooled connection string.
2. Import this repository into Vercel with `web` as the root directory.
3. Set `DATABASE_URL`, and `BETTER_AUTH_SECRET` to the output of `openssl rand -base64 32`. Tables are created during the build.
4. Put your address in `SITE_URL` in `android/backend.properties`, then build the app.

`web/.env.example` lists the optional settings for password reset emails.

## Privacy

The app has no ads, analytics or tracking. Listening history stays on your phone. If you make an account, the server stores your name, handle, email, playlists, likes, saved albums and artists, and who you follow. It also keeps the IP address and device type of each sign-in, to limit abuse. Looking up lyrics sends the song's title and artist to LRCLIB, and looking up song details sends the title and artist to MusicBrainz and the iTunes Search API; both can be turned off. When it opens, the app asks GitHub whether there's a new release. The music sources you use see your requests, as any website would; YouTube searches, album pages and streams are fetched by your phone straight from YouTube, not through our server, and YouTube can be switched off in Settings.

## Licence

[Apache 2.0](LICENSE). The typefaces [Kode Mono](docs/licenses/KodeMono-OFL.txt) and [Instrument Sans](docs/licenses/InstrumentSans-OFL.txt) are under the SIL Open Font Licence. Artwork in the screenshots belongs to its artists.
