<p align="center"><img src="docs/wordmark.svg" alt="Stratos" height="110"></p>

Stratos is an open source music player for Android. It uses YouTube Music for discovery, saves songs for offline listening, plays with the screen off, and has a turntable whose grooves are drawn from the song you're hearing.

<p>
<img src="docs/screenshots/home.webp" width="24%" alt="Home, with a spindle of discs">
<img src="docs/screenshots/player.webp" width="24%" alt="Player, with a record and tonearm">
<img src="docs/screenshots/artists.webp" width="24%" alt="Favourite artists as reels on a stretchy belt">
<img src="docs/screenshots/genres.webp" width="24%" alt="Genres around the edge of a giant record">
</p>

## What it does

- Search YouTube Music for songs, artists, albums and playlists
- Save songs offline where the source or licence allows it
- Start song radio from a track’s menu and arrange Home to suit you
- Background playback, lock screen controls, queue, sleep timer, skip silence and a ten-band equaliser
- Line and word timing when available, plus details from MusicBrainz and the iTunes Search API including genres and tags, release date and era, credits, label, ISRC, BPM, key, artwork and more, looked up as songs play and kept for later
- Playlists, likes, favourite artists and listening history
- Username accounts with library sync, follows and direct messages for sharing songs, albums and public playlists. You need one to use the app; no email or phone number
- Share links with a picture you can restyle, a note, a start time and an end date, and pages that play in a browser or inside another site
- Sharp album covers, and moving ones for albums that have them
- Android Auto with browsing, search, and like, shuffle, repeat and podcast controls
- Import audio files through the system picker and edit song details on the phone without changing the originals
- True black dark mode, a light mode and six colours

It needs Android 8 or newer. The liquid metal and artist belt effects use shaders from Android 13, with simpler versions on older phones.

## Install

Get the APK from [stratos-player.vercel.app](https://stratos-player.vercel.app) or [Releases](https://github.com/Kono-o/stratos/releases), open it on your phone, and allow your browser to install apps when Android asks. After that, Stratos tells you when there's a new release and can install it for you.

## Where the music comes from

YouTube Music is the only streaming catalogue. Stratos uses unofficial endpoints on the phone. Availability may change, and playback and downloads are subject to YouTube’s terms and the rights to each recording. Only save music you have permission to keep. Previous offline files remain on the device. Older entries from retired services cannot stream again. Import audio from your device under **Library → Offline**. External music servers are no longer supported.

## Listening rooms

In **Profile → Listening rooms**, create a private playlist, party or blend and invite a friend by username. Playlist and party owners can invite up to 24 guests in total. Blends are for two people. The recipient opens the same page and accepts the invitation. Opening an invitation does not start playback. Use YouTube Music songs for sharing. The app sends IDs, titles, artists and durations. Local paths, audio files and podcast history stay out of rooms.

- **Playlist** lets the owner grant or withdraw editing. Add the current track or up to 50 distinct songs at once. Use a track’s menu to move or remove it. A room holds 200 songs. The owner can undo the latest queue edit. Save a copy to keep a personal playlist.
- **Party** uses the same queue. All participants can vote from a song’s menu. The host selects a song and controls play and pause. Enable **Play here** on each listening phone. Playback follows across screens, retries short outages and stops following after five minutes paused. A host can offer control to an accepted guest. The guest must accept before control changes. The server uses known track durations to advance the queue. Unknown lengths need a manual advance.
- **Blend** alternates picks and removes duplicates. The first mix appears when both listeners contribute. Compatibility is the percentage of distinct songs in both selections. Each person explicitly shares a queue. Replacing picks updates the shared mix, common artists and the last twelve overlap scores.
- **Devices** is restricted to one account. Open the room on both phones, add songs and enable **Play here** on the receiving device. Leave it off on the controller.

Simultaneous edits use revision checks. On a conflict, refresh and retry. The owner can close the room for everyone. Guests can leave a playlist or party without deleting it. Blocking hides rooms between those accounts. Rooms and playback backups require the matching server build and database migration.

## Playback, storage and account controls

Open **Settings → Account → Signed-in devices** to end another sign-in. The next authenticated request on that device will fail and sign it out. This does not erase files on a remote phone.

Under **Listening stats → Sessions**, explore up to 500 detailed plays in the selected period. A new player process or a 30-minute gap starts a group. Tap a song to inspect its history in this sample. The estimated most-heard section uses twelve equal parts of a recording, ignoring plays with a different duration.

- **Settings → Sound** offers a ten-band parametric EQ with frequency, gain and Q controls and an optional 2–10 second crossfade. It skips same-album neighbors, linked pairs and episodes. A playlist or album can override the default. Adaptive volume lowers sustained loud signals using RMS measurements. Save and apply separate sound profiles for headphones, speakers or the car. Source format details depend on the decoder. The system output switcher shows routes available to Android.
- **Chromecast** starts discovery on request. Choose a receiver and select **Cast current track** to send the current online stream address and position. **Cast online queue** sends one upcoming stream at a time starting from the current track, skipping imports. Keep the app running. Some streams require phone-specific headers or network addresses and can fail on receivers. Use **Cast saved queue** for a fully downloaded queue including imports.
- **DLNA receiver** can search the local network for AVTransport v1 receivers. Discovery only follows private same-subnet addresses that match the responding device, with same-origin control URLs. You can also enter a control URL manually. Local file playback uses unencrypted HTTP on the chosen network.
- **Keep offline** on a playlist or album schedules a refresh roughly every six hours under the current network constraints. **Storage and privacy** can cap downloaded audio. Existing files are preserved when you lower the budget. Imported audio is excluded.
- **Settings → Account** offers optional automatic sync and manual private backup and restore for collection preferences, linked YouTube songs and up to 500 recent podcast positions with bookmarks. Restore merges positions by timestamp and preserves existing local groups and preferences. During automatic sync, changes are compared with the last successful merge. Local edits win same-setting conflicts. The more recent podcast position wins. Delete the cloud copy separately.
- Follow artists on their artist pages. **Home → Artist releases** lists their releases on demand. Turn on release notifications there to check periodically. The first check establishes a baseline. **Collect new releases** creates a private playlist. New album tracks are added without duplicates while the playlist remains private.

## Your account and links

**Settings → Account** changes your username or password, makes a new recovery code, signs out every other device, and downloads everything the account holds as one file. **Edit profile** changes your name, bio and pattern. A recovery code is shown once. Use it with **I forgot my password** on the sign-in screen, which then gives you a new one.

Choose **Share** on a song, album, artist, playlist, profile, podcast or listening room. Pick how the picture looks, add a note, set where a song starts and when the link ends, or choose your own ending for the address. You can send the link, a square or tall picture, a QR code, or the code that puts a player on a web page. **Settings → Your links** lists what you shared, and lets you change a link or turn it off.

Shared pages have link previews, and song, album and playlist pages support oEmbed. Whether a site shows a player or just the picture is up to that site.

## Podcasts

Search for a show or episode title, then open **Podcasts**. Select an episode to play it on its own. If YouTube Music identifies the show, open its page to follow it or save new episodes automatically. Chapters appear in the playing episode’s menu when its listing includes timestamped descriptions. The first download check saves the latest episode, then each check saves up to five new episodes. Automatic checks rotate through ten subscriptions at a time. Use the current episode’s menu to bookmark positions. In the expanded player, jump back 15 seconds or ahead 30 seconds. Tap the speed indicator to cycle through 0.75× to 2×. Music returns to normal speed.

**Continue listening** on Home shows up to five unfinished episodes. Resuming an episode replays three seconds for context. In offline mode this shelf includes only downloaded episodes. Incognito hides the shelf and skips progress recording. Clearing listening history also clears podcast progress. Episode progress stays local unless you save a playback backup or enable playback sync. With sync enabled, Stratos schedules a playback update after two minutes of listening, on pauses after at least ten seconds since the last update and at the end of playback. Podcast progress is excluded from music play totals. Stratos keeps all saved music and episodes until you explicitly remove them. Finishing an episode, unfollowing a show, signing out, clearing history or reaching a download limit never removes saved audio.

## Listening and playback

- In **Profile → Listening stats → Recap**, select a calendar year. The monthly chart, artist and genre rankings, first listens and playable top songs use recorded history on this device. A play belongs to the local date when it started.
- **Playback preferences** on an album or playlist control Play all order, linked groups, saved-only playback and skipping tracks tagged explicit. These preferences stay on this device. Tapping a song starts there in list order. Use **Skip linked group** in the queue to move past the rest of a sequence.
- **Offline mode** pauses network requests and sync. Search and start queues with saved tracks. Reconnect from Home or Settings.
- Under **Sound**, adjust the preamp, mono mix and headphone crossfeed. On Android 10 and newer, **Latin** on the lyrics screen adds on-device transliterations where supported. Auto uses Japanese readings when kana are present. Under Sound, choose Japanese for kanji-only text or Chinese to use the general transliterator. The bundled Japanese dictionary loads on demand.
- Android Auto shows Home, Liked, Playlists and Library tabs, with saved music, albums, artists and recent plays, plus local library search. Songs have like, shuffle, repeat and “More like this” buttons. Podcasts have skip and speed buttons. Incognito hides recent plays. Android Auto may limit apps installed outside the Play Store: turn on **Unknown sources** in its developer settings. **Settings → Android Auto** in Stratos lists the steps. Testing on a car head unit is still pending.

## Smart and linked playlists

Open a private playlist and choose **Smart sections** and add a section. For example, enter Jazz as the genre, set the release years to 1990–1999, turn on **Available offline**, select **Least played** and limit the results to 25. The preview shows how many songs match and the first few titles. Save the rule even if there are no matches yet.

A private playlist supports up to 12 named sections. Pause, reorder or edit them independently. Earlier sections get first pick, so moving a section can change which songs fill a later one. **Daily mix** rotates picks each day and favors likes and less-played songs. Section sync requires the matching web backend.

A rule searches liked songs, downloads, imported files and tracks directly added to any of your playlists. All enabled filters must match. Text filters ignore case and accept partial matches. Release-year filters exclude unknown dates. Handpicked entries keep their order and take precedence over matches in the same playlist. Smart matches appear next, followed by linked playlists. The play-count sorts use this device’s basic listening history.

Under **Listening history**, choose a quick rule or set the number of calendar days yourself. **Unplayed** finds songs with no recorded play. **Old favorites** finds songs played at least three times and left alone for 30 days. **In rotation** includes plays from the past 30 days except the last two days. Each preset rests skipped songs for seven days. Applying a preset replaces count, date and sorting choices while preserving genre, artist, offline and time limits.

Today counts as day one. Plays count after ten seconds. A skip can be shorter and requires detailed history. A later qualifying play ends the skip rest. Switching detailed history off stops recording new skips, while existing ones still count. Date sorting puts unheard songs last. The dates and counts stay on this device. Only the filter settings sync.

Under **Advanced filters** you can match moods or tags, set a BPM range, constrain play counts and set a minute budget. Set maximum plays to zero for unheard songs. A time budget applies to the smart section only. It skips unknown durations and continues looking for shorter songs when a track won't fit. Hiding a smart match frees its slot for another candidate.

Rules stay private and sync as filters with the updated backend. Each device calculates its own matches, so different downloads, imports or listening histories may produce different results. Removing a rule leaves your handpicked tracks intact.

Open a private playlist and choose **Linked playlists**. Add other playlists from your library to include their songs after your own. Edits to a linked playlist flow through to every parent, including offline. The active playback queue stays as it was. Tap a linked playlist’s name to edit the original or use the × to remove just its link.

Use the up arrow to move a linked source earlier. **Used by** shows direct parents. A playlist reached by several paths contributes its songs once. If several sources contain a song, the first source wins. Deliberate repeats within that source stay in place. The same order determines library counts, playback and snapshots.

From a smart or inherited song's menu, open **Why this song?** to inspect its source, rule, matched tags and relevant listening history. Choose **Keep as a direct song** to keep it even if its source changes, or **Hide in this playlist** to exclude it here without touching its source. Restore exclusions under **Linked playlists → Hidden songs**. Hiding in a child still allows the song to arrive through a different child. Direct entries always take priority. Hidden imported file IDs stay on the device. Other exclusions sync with the updated backend.

Only private parents can contain links. **Make a snapshot** creates a new playlist from the current selection that you can edit and share independently. Account sync transfers references separately from the direct songs and requires the updated playlist API.

## Automatic album links

When a playlist has one of every track from a known YouTube Music album, the app shows a single expandable album entry. The underlying tracks stay available to older clients and offline queues. Scattered albums keep their original positions. Expand the entry to play the release in order or choose **Group in album order** to rearrange the playlist. Remove a song to dissolve the link. Adding an album skips tracks already added directly unless **Allow duplicates** is enabled.

An album’s **Follow album additions** switch controls whether this device extends private playlists on refresh. A recording can retain up to eight alternate release memberships. When complete albums overlap, Stratos prioritizes contiguous sets, then longer sets, and displays each occurrence once.

Outside incognito, adding a second individual song with the same YouTube Music album ID can request the album listing. Opening the album also refreshes its listing when the cache expires. A private playlist follows a larger listing only if every old track remains in the same release order. Public playlists never receive these additions automatically. Missing rows, duplicate tracks and mixed editions prevent automatic grouping. Imported albums need matching artist, album, year and complete single-disc numbering. Album references sync with the updated server. Local files stay on the device.

## Offline playback

Use **Library → Offline** to search local song metadata or filter by download status. Starting playback there or choosing **Play offline copies** on a playlist creates a queue that plays only saved audio, including after a restart. Starting a normal queue allows streaming again. Artwork, metadata, lyrics and account services can still access the network.

**Settings → Storage and privacy → Check offline files** checks that each completed file exists, is readable and has the expected size. It flags missing and incomplete copies without deleting files. Under **Offline → Failed** you can retry the listed downloads or reimport missing local files.

## Queue and privacy

- Choose **Linked songs** in a song’s menu. Add partners from your queue or library, use **Up** to set their order, then save. Groups are stored on this device. A new queue groups complete sets, preserves intentional duplicates and leaves unmatched songs available. Choosing a song directly starts at that song. Manual reordering and skipping can override grouping.
- **Settings → Sound** controls linked playback and balanced shuffle. Balanced shuffle spaces out artists by one to five positions where possible. The player’s shuffle button rearranges upcoming songs and keeps the current group playing. Turning shuffle off restores the remaining songs to their original order.
- Swipe the player artwork to change songs. Starting new music keeps the queue you had, and **Undo** in **Queue** brings it back.
- Open **Queue** in the player to pin upcoming songs or reshuffle the sections between pins. Manually added and repositioned songs are pinned automatically. Pinning one song in an intact linked group keeps that group in place during shuffle. Refresh offers library matches, discovery, forgotten favorites or online radio. The undo arrow restores recent edits until playback moves to another song. Clear removes all upcoming songs, including pins.
- **Incognito** in Settings or the song menu pauses listening and search history until you turn it off or the app process ends. It keeps the last public resume point until you start a new public queue. Providers can still receive requests, Android may display playback information, and explicit actions like likes, downloads and messages still work.

## Player and lyrics

Tap the player artwork or choose **Bloom** in Settings → Look for a moving cover with light and depth that respond to playback. The animation runs locally using the album image.

Settings → YouTube Music lets you choose lyrics libraries. LRCLIB is the default. Optional adapters include lrc.red, BiniLyrics (now served by lrc.red), BetterLyrics, LyricsPlus, Unison and KuGou. BetterLyrics requires a personal key for uncached requests. The app compares available matches and favours complete timing. Tap a line to seek. Use − and + to adjust timing by 100 ms and tap the number to reset.

## Build the app

You need JDK 21 and the Android SDK.

```sh
cd android
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug
./gradlew :app:testDebugUnitTest
```

`SITE_URL` in `android/backend.properties` is the server the app talks to. Leave it empty to build without accounts or sharing. Everything else works.

`./release.sh 0.0.2 "What changed"` builds, signs and publishes a release. Installed copies offer it the next time they open, and show those notes.

## Run the server

`web/` holds the website, the accounts API (Hono, Better Auth, Postgres) and the legacy link importer for older clients (Python, yt-dlp). It's built for Vercel and any Postgres database, such as Neon, and fits in their free tiers.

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

Sign-up accepts just a username and password. Better Auth uses a non-deliverable internal identifier ending in `@users.invalid`. There is no email recovery. People get a recovery code instead, and a code works once.

## Listening history

In **Made for you**, scroll the top tabs to **Mixes** or **Memories**. Mixes use local genre, mood and tempo tags, likes and plays. Choose a 15–180 minute budget. **Learn my mix routine** optionally remembers up to eight mix choices for each three-hour time window, separately for weekdays and weekends. These choices stay on the phone and are cleared when the option is disabled or history is cleared. Incognito ignores them. Mixes never split a linked set, use 3½ minutes for unknown lengths and may finish early. Memories show up to 100 distinct songs from your earliest plays, anniversaries, the same month or quarter in prior years or the most recent longest streak. Both views respect hidden picks and Offline only. Save the result as a playlist to keep it.

Open **Listening stats** from your profile or history. Choose 7, 30, 90 or 365 calendar days including today, a custom date range or all time. Refresh to include newly saved plays. Listening time, hourly activity and the top 20 songs use recorded plays of at least ten seconds, grouped by local start time. Playback habits use up to 1,000 recent detailed records in the period, including shorter plays. These records never add to listening time a second time.

**Taste DNA** compares each category’s share of listening time against all available history. For date ranges with earlier plays, it also shows each category’s percentage in the preceding period of equal length. Songs split their time evenly across distinct genres. Missing tags stay unclassified.

**Made for you** on Home opens discovery. For you and Explore rank up to 25 songs without a recorded play. Explore favors unfamiliar artists. Revisit draws from the 60 most listened-to songs last played over 30 days ago. Offline only restricts the queue to saved files. Choose **Recommend more from** on a song to boost an artist in For you. Hidden artists are excluded from recommendations and new mixes. You can hide up to 500 songs and restore them together. Choosing **Find songs like** sends that song’s ID to YouTube Music for related tracks. Incognito disables this lookup and changes to hidden picks.

The Room database keeps one detailed row per playback, including short skips. Rows share a service session ID and reference a track. Each row captures local time offset, queue context, shuffle and repeat modes, listening duration, start and end positions, peak position, seeks in each direction, pauses, interruptions, rebuffering, speed, EQ state, silence skipping and the reason playback ended. Twelve buckets approximate where someone spent time in the song. Playback checkpoints update the same row about every ten seconds and on pauses. A checkpoint without a final outcome can indicate an interrupted session. Basic history uses a ten-second threshold.

Imported files and their tags stay out of library sync. Shared playlists omit local songs. Song details can still go to lyrics or metadata services when you request them.

**Monthly trends** groups the selected listening history by calendar month and year in the phone’s current time zone. Browse six months at a time to compare listening time, active days, plays and first listens. Months at the edges of a date selection can be partial.

## Playback recovery and artist releases

In **Storage and privacy**, choose **Review older downloads** to inspect up to 30 of the largest music downloads older than 30 days without a recent recorded play. Incognito listening does not count as a recorded play. The review skips imported files, podcasts, the playback queue, pinned playlist entries and identified pinned albums. Select specific copies to remove. The review runs again before deletion and leaves the library entries intact.

Enable **Continue with saved music** in Settings to skip ahead to a saved item after a connection failure. The search follows the current queue order without wrapping. It ignores additional copies of the failing song and leaves joined parties alone. When retrying a stale stream address, the player requests the previous position.

In **Artist releases**, enable alerts or collection globally, then turn off either one for individual followed artists. Turning off collection for an artist leaves previously collected songs in the playlist. Changes apply to future checks.

## Shared playlists and devices

In a shared playlist, choose **Save a copy** before going offline. Edit the copy in Library. When connected, choose **Publish a playlist** in the same room and select that copy. **Merge** compares the saved order, your edits and the latest room order. Independent additions, removals and moves combine. Conflicting orders, moved songs removed by another editor and split links block publication. If someone edits the room during review, reopen the preview. The local copy stays separate.

The merge baseline includes the room ID and original song IDs. It syncs with the private playlist. Each phone caches up to 40 baselines until sign-out. Playlists without a matching baseline use **Replace**, which overwrites the shared order after confirmation. Both actions require edit access and support up to 200 distinct YouTube Music songs.

To work on rules together, choose **Share smart rules** and confirm which sections to publish. Other accepted members can save the rules as a private smart playlist, which evaluates against their own library. Editors can publish revisions after editing their copy. **Save smart rules as a playlist** makes an independent copy. Choose **Follow room rules** instead to update a private playlist during library sync on this phone. You can follow up to 20 rooms. Local rule edits, signing out, loss of access or the room clearing its rules stop updates. Turning off following keeps the current copy.

Open a blend to preview a 30-day Taste DNA snapshot. Each person chooses whether to share their percentages. Withdrawal removes your snapshot and hides the comparison for both members.

If Android closes Stratos during a listening party, open Listening rooms and choose **Rejoin**. Stratos checks membership and fetches the current song and position before playback. Leaving a room or signing out clears the suggestion. The player estimates network delay and requests an update near the end of each song. Devices can still drift during buffering.

Choose **Link to next song** from a shared song menu to keep neighbors together during moves and removals. Move or remove a whole group from its first song. Unlink a boundary to edit the songs separately. The owner can undo the last queue edit, including changes to links.

The Android development build needs the matching server and additive database migration for room edits, queue handoff and account history. The local Android database upgrades automatically to version 9.

## Privacy

Listening rooms store participants, shared song details, votes, playback position and recent edits on the server. Accepted members can see the shared queue and explicitly shared smart rules, including section names, filters and search terms. Private playlist drafts sync room IDs and original track IDs with your account. Optional Taste DNA sharing stores the last submitted 30-day percentages for up to five artists, genres and eras each. This includes listening to imported music. Only a mutual comparison reveals the profiles to the two blend members. Withdraw to remove your snapshot. Blends reveal the combined song list and shared artists, genres and decades after both people contribute and store up to twelve recent match scores. An optional account backup stores linked song IDs, collection preferences, and recent podcast progress and bookmarks. If enabled, playback sync updates this backup during library sync and periodically during podcast playback. Clearing local history turns off playback sync on this phone and leaves the account copy in place. You can delete it in Account settings. Queue handoff stores song details, order, playback position and playback settings in your account until you accept, replace or discard the queue or delete the account. Imported files are skipped. Local Cast and DLNA playback serve saved audio to the chosen receiver over unencrypted HTTP on the local network. Use a trusted network. Casting sends track details and a stream address to your chosen receiver.

Basic history stays on this phone unless you enable Sync listening history in Account settings. Sync includes past and future YouTube Music plays of at least ten seconds, with event and song IDs, song title, artist, album, genre, release date, start time, time zone offset and listening duration. Detailed playback events, imported audio and incognito plays stay out of history sync. Disabling sync removes downloaded plays on this phone. Clearing local history leaves account copies intact. Deleting account history stops sync as each device reconnects and preserves each phone’s original plays. Enabling sync again can upload those plays again. Detailed history is enabled by default. Storage and privacy lets you disable it or clear all history. Accounts use a username and password. The server stores your profile, a password hash, messages and shared references, read status, playlists, likes, saved albums and artists, follows, blocks and reports. Messages are readable by the server. If you make a recovery code, the server keeps only a hash of it. If you change your username, the old one is held for you for 30 days and your old links keep working for as long as nobody else takes it. Links you share store what they point to, their look and note, when they end, and how many times they were opened and played, but not by whom. Anyone with a link can open it, including to a private playlist you chose to share. Turn links off in Your links. It also keeps the IP address and device type of each sign-in, to limit abuse. Lyrics and Song info send the song title, artist and, where relevant, album, duration and recording ID to the selected libraries. Lyrics and timing adjustments are cached locally. The optional BetterLyrics key stays in app-private storage and is sent only to BetterLyrics. Automatic metadata lookup sends song details to MusicBrainz and iTunes and can be disabled in Sound settings. The app asks GitHub about releases. YouTube receives catalogue and playback requests directly from the device. Sharp and moving covers, and the album chart on Home, come from Apple, which receives the album and artist name. Drawing a shared picture in a script Stratos has no letters for asks Google Fonts for those letters. Players on shared pages use YouTube’s own player, which loads when somebody presses play.

## Licence

[Apache 2.0](LICENSE). The typefaces [Kode Mono](docs/licenses/KodeMono-OFL.txt) and [Instrument Sans](docs/licenses/InstrumentSans-OFL.txt) are under the SIL Open Font Licence. Artwork in the screenshots belongs to its artists.
