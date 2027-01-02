# Stratos feature roadmap

The table tracks development builds. The sections below describe the longer-term goals. Room and backup features require the matching server and schema.

See [device testing](device-testing.md) for the emulator observation, exact PCM boundary check and remaining physical tests.

## Implementation progress

| Feature | Available in the Android development build | Still planned |
| --- | --- | --- |
| Listening stats | View time, streaks, peak hours, first listens, ranked tracks and detailed playback habits over five presets or a custom date range. Sessions show detailed plays, repeat runs and estimated most-heard sections. Calendar-year recaps show monthly totals, discoveries and top music. Optional account history reconciles basic music plays using stable event IDs. Monthly trends compare play counts, active days, time and first listens across years. | — |
| Taste DNA | Compare artists, genres, albums, decades and tempo with lifetime shares on this device. Monthly trends and mutually shared 30-day profiles support comparison in blends. Compare each category’s listening share with the previous equal-length window. | — |
| Discovery | **Made for you** ranks unplayed songs locally, highlights unfamiliar artists and resurfaces old favorites. Optional YouTube Music suggestions use a song you choose. Hide individual artists from recommendations. Prioritize artists from a song menu or hide them from discovery and mixes. | — |
| Album links | Complete direct track sets become expandable album links. Scattered sets retain custom positions. Private playlists follow compatible album expansions. Additions skip direct duplicates unless enabled. Numbered multi-disc imports require complete discs. Preserve up to eight alternate memberships and control automatic expansion per album. | — |
| Contextual mixes | Build timed commute, focus, workout or evening queues from kept tracks. Honor linked groups, hidden songs and offline availability. Suggest a mix by local time and refine the duration with a bounded two-song substitution. Opt in to routine suggestions based on past mix selections. Refine durations against up to 1,024 skipped blocks. | — |
| Music Memory | Replay first listens, the same date, month or quarter from past years, or the longest listening streak. Replay listening sessions or save them as playlists. Adjust the session gap from 10 to 120 minutes. | — |
| Linked songs | Open a song’s menu, choose **Linked songs**, then select and order partners from the queue, recent plays or library. New queues keep complete groups together. Play next waits for the current group to finish. Skip the rest of a group from the queue. Room editors can link adjacent songs and move or remove the group together. | — |
| Smart shuffle | Enable **Settings → Sound → Balanced shuffle** for adjustable artist spacing. Random shuffle remains the default. Both preserve linked groups. Prioritize whole blocks containing unheard songs or tracks last heard over 30 days ago. Queue labels identify tracks prioritized by play history. | — |
| Smart queue | Pin individual entries, reshuffle unlocked sections and undo recent edits during the current track. Manual additions are pinned automatically. Replace unpinned singles with library matches, unplayed songs, forgotten favorites or radio suggestions. See the reason beside each new pick. Optional automatic extension adds up to eight picks near the end. | — |
| Smart playlists | Combine manual entries with up to 12 named live sections and linked playlists. Pause and reorder sections or rotate weighted picks daily. Preview matches, filter by mood, tags, tempo, play count, recent plays, skips, years or library status, and limit by songs or minutes. Reorder links, see direct parents, hide inherited songs, keep direct copies and make snapshots. Quick rules surface unplayed songs, old favorites or current rotation. **Why this song?** explains matches. Rule and link sync requires the updated backend. Combine nested all/any groups and exclusions. Publish resolved snapshots privately to a room. Members can publish revisions of smart sections. Each saved copy runs against its owner’s library. Follow room rules during account sync, with local edits detaching that copy. | — |
| Offline playback | Search and filter the offline library, play saved audio without streaming fallback, check for missing or incomplete files and retry failed downloads. Offline mode pauses network requests. Pin playlists and albums for periodic download checks and limit download storage without deleting files. An optional connection fallback scans ahead for saved songs. Review and remove selected older downloads after checking pins and playback. | — |
| Collection preferences | Customize order, links, explicit filters, crossfade and saved-only playback on individual playlists and albums. Three-way sync merges independent settings within a collection. | — |
| Podcasts | Search YouTube Music episodes on demand, play and save episodes, adjust speed, bookmark positions, skip back and forward, and resume from Home or the car browser. Follow shows, save new episodes and navigate timestamped descriptions. Saved copies remain until manually removed. Progress syncs with the library when enabled. Episode progress is separate from music stats. Manual queue handoff includes episode position. Playback sync publishes progress every two minutes and on qualifying pauses. | — |
| Android Auto | Browse and play saved music, liked songs, recent tracks and playlists. Search the library. Android 14 emulator verified media browsing, play-from-search and an automatic transition with silent local files. | Physical car host, microphone and road testing |
| Romanisation | Optional on-device transliteration on Android 10 and newer. A lazy offline dictionary supplies contextual Japanese readings for mixed kana and kanji. Force Japanese or Chinese reading for ambiguous text. | — |
| Audio | Preamp, mono, crossfeed, balance, ten-band parametric EQ, optional adaptive volume, source format details, three manual sound profiles, next-item preload and optional crossfade. Track and album ReplayGain support embedded tags and peak limits. | Measure gapless playback and verify hardware output |
| Artist releases | Follow artists and open their release shelves from Home. Opt in to periodic release alerts or collect new albums in a private playlist. Each artist has separate switches for collection and release alerts. | — |
| Collaborative playlists | Invite up to 24 guests, change editing access, reorder shared songs, see recent changes, undo the last edit or save a personal copy. Merge independent edits from a saved offline copy against the latest room revision. Conflicts require review. Inspect the last 20 actions. Merge baselines sync with private playlists. | — |
| Listening parties | A host and up to 24 guests can play from a server clock and vote on queue entries. Joined devices follow across screens with bounded retries. Hosts can transfer control with consent. Rejoin after process restart with a fresh position. Compensate for network delay and poll near transitions. | Sample-level timing and live testing |
| Blends | Both people contribute up to 50 YouTube Music songs. The mix alternates contributions and displays shared artists, overlap and up to 12 recent match scores. Compare common genres and decades. | — |
| Multi-device | A private device room lets another signed-in phone control play, pause and song selection. Account settings list active sessions and allow remote sign-out. Transfer a queue once with position, playback state, shuffle order and pins. | — |
| Chromecast and outputs | Cast an online track to the default receiver, control playback and select Android audio outputs. Cast saved queues including local imports or play a saved track on a DLNA receiver by entering its control endpoint. On-demand DLNA discovery and a one-track lookahead for online Cast queues. | Physical receiver tests |
| Playback backup | Manual backup or opt-in sync with revision checks and three-way merge for linked songs, collection options, bookmarks and up to 500 recent episodes. Separate opt-in history sync supports account deletion of plays, and queue handoff has a single recipient. | — |
| Incognito | Start from Settings or a song’s menu. Pauses play and search history and protects the prior resume point. Disables mix routine learning, profile sharing, receiver discovery and room rule refresh. | — |

## Playlists that stay connected

**Smart playlists should work like building blocks.** A playlist can contain individual tracks, entire albums, other playlists and rules that select music. Adding a playlist creates a live link by default. A separate “Make a snapshot” action freezes its current contents.

For example, **Road trip** could contain a handpicked opener, the **Driving** playlist, a whole album and a rule that picks 30 minutes of recent favorites. **Driving** could also appear in **Weekend**. Adding a song to **Driving** should update both parents. Removing the link from **Road trip** should leave **Driving** and **Weekend** intact.

- **Composition.** Allow multiple parents and nested playlists. Show where each track came from, which playlists use a child, and a preview of what an edit will change. Prevent direct and indirect loops, including loops introduced by concurrent edits.
- **Inheritance.** Let a parent supply playback defaults and a child override selected settings. Keep overrides specific to each use of a child. Editing a parent should never silently rewrite a shared child.
- **Dynamic rules.** Combine filters for artist, genre, era, mood, tempo, play count, recency, skips, liked status and offline availability. Support exclusions, weighted picks, ordering and limits by song count or duration. Explain why a track matched.
- **Local edits.** Pin a song, hide an inherited track or move a section within one parent. Let listeners choose whether repeated tracks are intentional or should collapse to one entry.
- **Predictable playback.** Refresh affected sections when their inputs change. Keep the playing track and manually queued songs stable. Offer to refresh the remaining queue or keep the current run. Show missing or inaccessible sections and preserve unrelated entries.
- **Offline behavior.** Keep a playable snapshot and the underlying rules. Reconcile edits after reconnecting. Clearly distinguish songs available on this device from songs that need a connection.

## Playback and queue

- **Linked songs.** Let listeners bind two or more tracks into an ordered group. With linking enabled, shuffling Tool’s *Parabol* and *Parabola* should put them together in that order and play each once. Apply this to smart shuffle, radio and shared queues. Offer controls for starting midway, skipping one track or the entire group, and handling a missing partner.
- **Smart shuffle.** Offer balanced, discovery and rediscovery modes alongside ordinary shuffle. Control artist spacing, repeat cooldowns, familiarity, energy and variety. Avoid repeats until eligible tracks run out. Show when a constraint has to relax.
- **Smart queue.** Preserve manual additions, allow pins and undo, explain automatic picks and let listeners regenerate only the automatic portion. Respect linked songs, explicit-content preferences and offline mode.
- **Album and playlist settings.** Save shuffle style, track or section order, linked groups, repeat, autoplay, transitions, normalization, EQ, download quality and offline preferences per collection. Show the effective settings and provide a one-tap reset.
- **Gapless playback and crossfade.** Support seamless album transitions, configurable fades and optional adaptive transitions. Allow albums and linked groups to suppress crossfades. Test live recordings, continuous mixes and tracks with intentional silence.
- **Audiophile controls.** Explore parametric EQ, preamp headroom, clipping protection, ReplayGain, track and album normalization, channel balance, mono, crossfeed, and output-specific headphone or DAC profiles. Show source codec, bitrate, sample rate, bit depth, resampling and active processing when known. Offer bit-perfect output only on verified paths.

## Discovery, identity and memories

- **Taste DNA.** Show long-term favorites alongside recent shifts in genres, eras, languages, artists, tempo, energy and listening habits. Let listeners correct recommendations and exclude sessions from their taste profile.
- **Discovery.** Explore related artists, deep cuts, new releases and unfamiliar genres. Tune the balance between familiar and new music. Explain recommendations and remember feedback.
- **Contextual mixes.** Build mixes for a commute, workout, focus session, evening or a chosen duration. Let users select context directly and make any automatic signals optional.
- **Music memory.** Resurface first listens, forgotten favorites, past listening streaks, songs associated with a season and “on this day” sessions. Let listeners save a memory as a playlist.
- **Personal statistics and Wrapped.** Offer custom date ranges, comparisons and drill-downs by song, artist, album and playlist. Include listening time, unique discoveries, repeat runs, completion, skips, rewinds, favorite passages, listening hours, artist loyalty and how discoveries become favorites. Distinguish measured data from estimates and explain incomplete history.
- **Follow artists.** Offer a release feed, configurable notifications and optional automatic additions to a playlist or offline collection. Handle duplicate releases and artist-name collisions.
- **Romanisation.** Show original lyrics, Latin transliteration or both. Preserve line and word timing where available, allow language-specific preferences and cache results for offline use.
- **Podcasts.** Support shows, follows, episode queues, progress, chapters, bookmarks, playback speed, silence trimming, sleep timers, automatic downloads and manual removal. Keep spoken-word history separate from music recommendations and statistics.

## Friends and shared listening

- **Collaborative playlists.** Provide owner, editor and listener roles, invitations, attribution, change history and undo. Handle simultaneous reordering, offline edits and revoked access. A link to a private playlist must never grant access by itself.
- **Listening parties.** Support synchronized playback, a shared queue, voting, host controls, optional guest contributions and late joining. Recover from drift, disconnections, host departure and tracks unavailable to some participants.
- **Blends and compatibility.** Let friends opt into a comparison of shared favorites, differences and changing overlap. Build an evolving mix with fair representation and explain each pick. Keep individual listening histories private by default.

## Devices and connectivity

- **Android Auto.** Prioritize quick resume, voice search, favorites, offline music, podcasts and simple queue controls. Design for safe use while driving. Evaluate parked experiences separately against platform capabilities.
- **Chromecast and network playback.** Discover compatible receivers, select an output, control volume and queue, and reconnect gracefully. Explore DLNA/UPnP support. Explain when a receiver cannot play a local file or source.
- **Multi-device control.** Show which device is playing and let another authorized device control playback. Support handoff with position, queue, repeat and shuffle preserved. Handle conflicting commands, device revocation and network loss.
- **Offline modes.** Offer offline-only browsing, automatic fallback on weak connections, storage budgets, pinned collections, resumable downloads, repair checks and Wi-Fi preferences. Protect imported originals and pinned music from cache eviction.

## Sync, storage and privacy

**Make durable user state recoverable across devices.** Store eligible data in the account database and maintain a local database for fast reads and offline use. Define which settings follow the account and which belong to a particular output or device.

| Data | Intended behavior |
| --- | --- |
| Library, likes, follows, playlist links, rules, overrides and song groups | Sync definitions and edits across devices. Keep stable IDs and deletion records so old devices cannot resurrect removed items. |
| Queue, playback position, podcast progress and collection settings | Resume across devices. Distinguish remote control from independent sessions. |
| History, stats, taste and memories | Support account sync with clear privacy controls. Deduplicate replayed events and preserve original timestamps and time zones. Propagate deletions. |
| Imported music and corrected metadata | Sync eligible tags and stable identifiers. Show which device has the audio. Treat transfer or cloud backup of audio as a separate opt-in decision. |
| Downloads, caches, output profiles and credentials | Sync download intent where useful. Keep actual availability, hardware-specific settings and credentials device-specific. |

- **Incognito mode.** Provide a visible, temporary private session. Exclude activity from history, recommendations, Wrapped, listening presence and later sync. Explain what streaming providers still receive and what happens to deliberate actions such as liking a song.
- **Reliable reconciliation.** Queue offline changes durably, retry safely, sync only changes, preserve independent edits and surface conflicts that need a decision. Test clock skew, duplicate requests, long offline periods, interrupted migrations and sign-out during sync.

## Quality bar for every feature

- **Performance.** Measure cold start, time to first audio, transition gaps, queue response, memory, battery, network and storage use on modest devices. Set regression budgets from measured baselines.
- **Efficiency.** Page large libraries, bound caches and background work, batch writes, and update only affected playlist branches and statistics. Avoid waking idle devices for unnecessary refreshes.
- **Reliability.** Test large nested libraries, unavailable tracks, low storage, process death, flaky networks, Bluetooth changes, incoming calls, concurrent edits and app upgrades. Preserve user work and provide a clear recovery path.
- **Usability.** Make common actions easy to find, expose advanced controls progressively, support screen readers and large text, and explain automated choices. Provide reset or undo wherever practical.
- **Release readiness.** Compare each feature with leading players on the same real-world tasks. Document gaps, test failure paths and verify migrations before rollout.
