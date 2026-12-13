# Android parity snapshot

Reference: [cabrata/utaloom-android](https://github.com/cabrata/utaloom-android), v1.10.0, commit `3d5f33a` (2026-12-10). Desktop and Android use different playback engines, storage and platform APIs. This snapshot is a checklist, not an automatic upstream merge or a promise of complete platform parity.

## Ports in this update

| Area | Desktop behavior | Boundary |
| --- | --- | --- |
| App style | Material and Utaloom Glass, artwork-led chrome, library shelf, lightweight local playlist rows | Desktop Compose rendering, not Android runtime shaders |
| Themes and Settings | System, light, dark, true black; Android grouped category index and detail pages, search and keyboard Back | English and Bahasa Indonesia are selected independently of the content and lyrics languages. Provider metadata stays in its original language |
| Player and Home | Speed Dial pins for songs, albums, artists and playlists, width-aware Quick picks, listening grid and carousels, a side rail in wide windows, adaptive timeline and compact playback controls | Windows reuses a borderless player so Esc restores the previous view and scale |
| Expanded player | Artwork swipes, inline lyrics and queue, expanded lyric view and Glass output controls below the cover | Very short windows can scroll. Guests cannot skip tracks by swiping |
| Collections | Responsive search results, album and playlist artwork, library folders and grouped settings | Column counts follow the available pane and font scale |
| Content filters | Explicit songs, video songs and YouTube Shorts playlist filters; video metadata retained in local songs and backups | Shorts use YouTube SS playlist metadata, not guessed duration |
| Radio | Android recording deduplication, similarity/familiarity ranking, artist spacing and skip penalties | Timestamp-free old history uses recent unique tracks and lifetime counts, not fabricated time windows |
| Music sources | YouTube-first playback, background matching quality upgrades, optional Dolby Atmos priority, HTTPS HLS/DASH and add-on fallback if YouTube fails | Requires compatible add-ons, matching recording and seekable decoder. Failed upgrades keep current audio. Encrypted and inline manifests are unsupported |
| Quality and output | Player quality preferences, position-preserving reload for solo streams, separate source and VLC metadata, output-device picker and four loudness targets | Loudness relies on available YouTube metadata. Device PCM format and spatial rendering remain unverified |
| Downloads | Download-only mode, independent Hi-Res FLAC option, auto-download for new likes, cancellation and storage management | Requires a direct file and provider download permission for FLAC. No resumable background daemon or universal Wi-Fi/metered detection |
| Lyrics | lrc.red first default source, provider fallback, persistent positive cache, stable dated clock, RTL, per-song offset, text/PNG sharing | Existing custom provider ordering is retained; translation sends lyrics only after explicit confirmation |
| Playback | Prepared-track crossfade, reduced-gap playback, repeat and room safeguards | Preloading is not sample-perfect gapless; short crossfades can fall back to gapless handoff when VLC reaches EOF before the fade window. Silence analysis is for downloaded files and confirmed ranges on replay |
| Queue | Save displayed unique songs as a local playlist; restore shuffle order and repeat, remember queue/radio/error preferences | Local playlist model does not permit duplicate song IDs; room queues are not persisted |
| Sleep timer | Durations, optional finish-current-song and transient five-second fade | An optional start/end window arms the timer once per window during playback, including across midnight |
| Music alarms | Up to 16 daily/weekday local-playlist alarms, random first song, persistent attempted slots and DST handling | App must be running; no waking sleeping/powered-off computers or missed-alarm catch-up |
| Recognition | Explicit microphone consent, up to 12 seconds in memory, Shazam fingerprint requests and the last 20 matches stored locally with a clear action | Live microphone and service matching not verified on this host |
| Encore | Recorded-year selection, manual or timed stories with optional isolated VLC preview clips, measured top tracks/artists/days, local text/PNG summary | Older daily totals lack per-track rankings. Clips use YouTube replay markers when available and a time-based fallback otherwise |
| Account | Explicit non-destructive liked-song/collection imports; opt-in future like/unlike writes; isolated pending changes; saved-identity switching and removal | Dedicated local credential store excluded from backup; switching disables like sync. No full bidirectional playlist editing |
| Scrobbling | Persistent Last.fm/ListenBrainz retry, offline request guard, pending counts, retry and consent controls | Separate opt-in credentials required; bounded retention documented in Settings |
| Backups | Portable merge-only JSON, reviewed safe preferences, dated records and lyric offsets | Credentials, account consent, custom endpoints and downloaded audio excluded; not Android database ZIP |

## Playback and library additions

- Streams with a known size support seekable bounded reads and a size-limited local cache. Add-ons, unknown lengths and direct-stream retries bypass the cache.
- A buffering BitChord stream gets five seconds to recover before the player attempts YouTube at the last position. Starting YouTube streams have a fifteen-second recovery window.
- AutoEq loads fixed-band profiles and maps them onto the native VLC equalizer. The Android parametric processor is platform-specific.
- Spotify Library and Canvas share one Spotify sign-in. The library reads playlist and song labels displayed by the Web Player in Utaloom’s Chromium profile, then matches tracks on YouTube Music. No separate API key or Client ID is needed.
- Glass chrome crossfades between softened sleeves and animates pointer hover and press states.

## Existing desktop capabilities retained

Bundled Chromium sign-in, Spotify Canvas, native equalizer, independent speed/pitch, Google/DeepL translation, offline romanization, playlist link/file import and export, Listen Together, Discord Rich Presence, global hotkeys, tray, mini player, Dynamic Island and Linux MPRIS.

## Not ported

- Android widgets, launcher/Quick Settings integration, Android alarms, AudioTrack/offload and GMS Cast APIs are not desktop APIs.
- More interface languages, full playlist write-back, Android backup migration and complete proxy routing remain unported.

## Visual direction and delivery checks

- Utaloom blue stays the default action accent; neutral Glass surfaces keep cover art and song titles dominant.
- Existing native sans typography stays readable across long metadata; stronger Glass headings identify collections.
- Settings categories flow across one to three columns. The navigation rail moves back to the bottom on narrow windows.
- Glass reuses the same softened artwork for navigation and playback surfaces, under an 88% neutral scrim and restrained reflection so text stays readable. A small texture is prepared once per track; no live full-window blur or OS-level refraction is claimed.
- Wide Glass windows show text navigation at 1180 dp; narrower windows retain the rail or bottom navigation. This uses desktop width for readable destinations without taking space from small windows.
- Expanded Glass controls use one frosted deck with a clear play button, beside artwork or lyrics. The background artwork stays at 9% opacity so secondary labels retain AA contrast. The main window keeps only navigation and the bottom player elevated; collections stay flat so covers remain the focal point.
- UI UX Pro Max glass and Jetpack Compose guidance informed layered chrome, theme colors, visible focus and adaptive layout. Its generic music landing-page/font/palette recommendations were not applied to this existing desktop app.
- Main app: ENERGY 1 / RHYTHM 2 / MOTION 1. Glass page changes stay immediate, with interaction feedback instead of decorative motion. Encore supports manual controls and optional automatic progression.
- Media dimensions come from explicit Compose sizes or bounded layout slots. No generated logos, avatars, customer claims or invented statistics.

Run `gradlew.bat :shared:jvmTest :innertube:test :app:test` for the main checks. The Windows task `:app:packagedFullscreenTest` copies the app image, adds the test entry point to that copy and runs the bundled launcher, Java runtime and VLC with an isolated test profile. It checks fullscreen restoration, playback and layout changes in both styles. The log is in `app/build/packaged-test/profile/fullscreen.log`. Layout snapshots use local fixtures in `app/build/android-parity-ui`.

Use `:app:playerSmoke` for native paused load/play/seek/pause and `:app:networkSmoke` for external-service playback/download checks. Authenticated account writes require an explicitly configured test account and are not exercised automatically.
