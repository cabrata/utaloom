# Android parity snapshot

Reference: [cabrata/utaloom-android](https://github.com/cabrata/utaloom-android), v1.10.0, commit `3d5f33a` (2026-12-10). Desktop and Android use different playback engines, storage and platform APIs. This snapshot is a checklist, not an automatic upstream merge or a promise of complete platform parity.

## Ports in this update

| Area | Desktop behavior | Boundary |
| --- | --- | --- |
| App style | Material and Utaloom Glass, artwork-led chrome, library shelf, lightweight local playlist rows | Desktop Compose rendering, not Android runtime shaders |
| Themes and Settings | System, light, dark, true black; Android grouped category index and detail pages, search and keyboard Back | Existing interface text remains English |
| Player and Home | Artwork-derived backdrop, square cover, labeled transport, queue/timer/shuffle/lyrics/repeat/menu; four-row Quick picks and three-column Keep listening | Short player windows scroll; real unavailable artwork uses a music-note fallback |
| Content filters | Explicit songs, video songs and YouTube Shorts playlist filters; video metadata retained in local songs and backups | Shorts use YouTube SS playlist metadata, not guessed duration |
| Radio | Android recording deduplication, similarity/familiarity ranking, artist spacing and skip penalties | Timestamp-free old history uses recent unique tracks and lifetime counts, not fabricated time windows |
| Music sources | Per-add-on quality, ordering, connection checks, Atmos metadata, supported HTTPS HLS/DASH URLs and YouTube fallback | No encrypted/inline manifests, no claim of spatial or bit-perfect output |
| Quality and output | Source-reported format and selected VLC track metadata separated; output-device picker | No system mixer telemetry, casting or device pairing |
| Downloads | Download-only mode, independent quality, auto-download for new likes, cancellation and storage management | Tasks live in memory; no resumable background daemon or universal Wi-Fi/metered detection |
| Lyrics | lrc.red first default source, provider fallback, persistent positive cache, stable dated clock, RTL, per-song offset, text/PNG sharing | Existing custom provider ordering is retained; translation sends lyrics only after explicit confirmation |
| Playback | Prepared-track crossfade, reduced-gap playback, repeat and room safeguards | Preloading is not sample-perfect gapless; short crossfades can fall back to gapless handoff when VLC reaches EOF before the fade window. Silence analysis is for downloaded files and confirmed ranges on replay |
| Queue | Save displayed unique songs as a local playlist; restore shuffle order and repeat, remember queue/radio/error preferences | Local playlist model does not permit duplicate song IDs; room queues are not persisted |
| Sleep timer | Durations, optional finish-current-song and transient five-second fade | No automatic time-window timer schedule |
| Music alarms | Up to 16 daily/weekday local-playlist alarms, random first song, persistent attempted slots and DST handling | App must be running; no waking sleeping/powered-off computers or missed-alarm catch-up |
| Recognition | Explicit microphone consent, up to 12 seconds in memory, Shazam fingerprint requests and transient session history | Live microphone and service matching not verified on this host |
| Encore | Recorded-year selection, manual stories, measured top tracks/artists/days, local text/PNG summary | Old daily totals lack per-track rankings; no invented retrospective plays, best-part clips or autoplay soundtrack |
| Account | Explicit non-destructive liked-song/collection imports; opt-in future like/unlike writes; isolated pending changes; saved-identity switching and removal | Dedicated local credential store excluded from backup; switching disables like sync. No full bidirectional playlist editing |
| Scrobbling | Persistent Last.fm/ListenBrainz retry, offline request guard, pending counts, retry and consent controls | Separate opt-in credentials required; bounded retention documented in Settings |
| Backups | Portable merge-only JSON, reviewed safe preferences, dated records and lyric offsets | Credentials, account consent, custom endpoints and downloaded audio excluded; not Android database ZIP |

## Existing desktop capabilities retained

Bundled Chromium sign-in, Spotify Canvas, native equalizer, independent speed/pitch, Google/DeepL translation, offline romanization, playlist link/file import and export, Listen Together, Discord Rich Presence, global hotkeys, tray, mini player, Dynamic Island and Linux MPRIS.

## Not ported

- Android widgets, launcher/Quick Settings integration, Android alarms, AudioTrack/offload and GMS Cast APIs are not desktop APIs.
- Bounded-range streaming playback needs a seekable transport adapter. Downloads use checked byte ranges; direct VLC streaming still excludes clients requiring bounded ranges.
- Full interface translations, full playlist write-back, Android backup migration, automatic sleep schedules, configurable loudness targets, complete proxy routing, managed streaming cache and Encore best-part clips remain unported. This release is not complete Android feature parity.

## Visual direction and delivery checks

- Utaloom blue stays the default action accent; neutral Glass surfaces keep cover art and song titles dominant.
- Existing native sans typography stays readable across long metadata; stronger Glass headings identify collections.
- Settings categories replace the long mixed list, with 24 dp outer insets and native keyboard-operable controls.
- Glass frosting is limited to navigation chrome, not every row or dialog. Material behavior remains available.
- Main app: ENERGY 1 / RHYTHM 2 / MOTION 1. Encore: ENERGY 2 / RHYTHM 2 / MOTION 1, manually advanced.
- Media dimensions come from explicit Compose sizes or bounded layout slots. No generated logos, avatars, customer claims or invented statistics.

Runnable checks: `gradlew.bat :shared:jvmTest :innertube:test :app:test`, plus `:app:playerSmoke` for native paused load/play/seek/pause and `:app:networkSmoke` for external-service playback/download checks. Authenticated account writes require an explicitly configured test account and are not exercised automatically.
