# Utaloom

YouTube Music client for **Linux and Windows**.
Built with Kotlin and Compose Multiplatform (Material 3), with libVLC on desktop.

Both platforms compile the same Utaloom UI, library, extraction, lyrics and Listen Together sources. 

[Android repository](https://github.com/cabrata/utaloom-android) · [Desktop app](https://github.com/cabrata/utaloom) · [Releases](https://github.com/cabrata/utaloom/releases) · [Report an issue](https://github.com/cabrata/utaloom/issues)


## Screenshots

![Full-screen player with word-synced lyrics](docs/screenshots/lyrics-fullscreen.png)

| Home | Explore |
| --- | --- |
| ![Home](docs/screenshots/home.png) | ![Explore](docs/screenshots/explore.png) |
| **Search** | **Artist page with lyrics panel** |
| ![Search](docs/screenshots/search.png) | ![Artist page with lyrics panel](docs/screenshots/artist-lyrics.png) |
| **Up next queue** | |
| ![Queue](docs/screenshots/queue.png) | |

## Features

- Home feed, Explore (new releases, moods & genres, charts), search with suggestions and filters
- Albums, artists, playlists, podcasts, "Listen again"
- Player with queue, shuffle, repeat, personalized song radio, sleep timer, volume normalization, native equalizer, speed and pitch controls
- Preloaded transitions with crossfade and reduced-gap playback; silence analysis for downloaded audio
- Save the displayed queue as a local playlist
- Home, search, library and settings adapt to the window. Wider windows place navigation on the left and give the bottom player a longer timeline
- Press F11 with a song loaded and Esc to return to the previous view. The Windows player reuses a borderless window while a song is loaded to keep scale and placement stable
- Click the cover for lyrics or swipe it left or right for the next or previous song. In landscape, lyrics and queue use the artwork area so playback controls stay in place. **Expand lyrics** gives the words more space
- Spotify Canvas: muted video loops in the expanded player, with a first-frame fade and cover-art fallback. Sign in under **Settings → Accounts & integrations → Spotify** or **Library → Spotify Library** and enable **Spotify Canvas**. The player also has a Canvas toggle
- Synced lyrics with word-by-word (karaoke) highlighting. Providers: lrc.red, BetterLyrics, LrcLib, KuGou, Paxsenix, LyricsPlus (off by default), Zemer, YouTube subtitles, YouTube Music. They are tried in order with fallback, and you can reorder or toggle them in Settings → Lyrics providers
- Offline lyrics romanization for Japanese (Romaji), Korean (Romaja), Chinese (Pinyin), Hindi, Punjabi and the Cyrillic-script languages (Russian, Ukrainian, Serbian, Bulgarian, Belarusian, Kyrgyz, Macedonian), with per-language toggles and an optional "romanization as main line" mode
- Library: liked songs, history, local playlists, saved albums/artists/playlists
- YouTube and Spotify sign-in using bundled Chromium, with manual YouTube cookie entry as a fallback
- Explicit non-destructive imports of YouTube liked songs and saved collections; optional future like/unlike sync with account-isolated pending changes
- Download-only mode, independent download quality, auto-download for new likes, cancellation and storage management
- Cached lyrics offline, per-song timing adjustments, RTL lyrics, text sharing and PNG export
- Audio pipeline with separate provider and VLC track details, quality controls and native output-device selection
- BitChord-compatible music add-ons with Hi-Res lossless and Dolby Atmos preferences, direct audio and supported HTTPS HLS/DASH streams
- **Listen Together**: listen in sync with friends in a shared room
- Material and Utaloom Glass interface choices, artwork-based accents, system/light/dark/black themes
- Categorized, searchable Settings with desktop navigation and a compact category picker
- Encore yearly listening recap from dated measured playback, with manual stories and local summary export
- Last.fm and ListenBrainz opt-in scrobbling with persistent offline retry; Discord Rich Presence
- System tray, media keys, global keyboard shortcuts, mini player, Dynamic Island, Windows Now Playing (SMTC) and Linux MPRIS
- Portable library/settings backups with credential exclusion and merge-only restore

## Desktop listening and library controls

- **Settings → Appearance → Interface language** switches between English and Bahasa Indonesia without changing the YouTube catalog or lyrics language.
- **Speed Dial** pins songs, artists, albums and playlists to Home. Use the item menu or the collection page to pin, then click the pin on Home to remove it.
- **Settings → Downloads & storage → Streaming cache** sets the cache limit (512 MiB by default). Complete YouTube audio files with a known size appear in **Library → Cached songs** and can play offline. Clearing the cache leaves intentional downloads alone. BitChord add-ons bypass this cache.
- **Settings → Player & audio** includes AutoEq headphone search and an automatic sleep timer. A selected [AutoEq profile](https://github.com/jaakkopasanen/AutoEq/tree/master/results) is mapped onto VLC’s ten bands. The timer starts once when music plays within the selected local time window. A window can span midnight.
- **Encore → Play stories** automatically advances the yearly recap with optional short clips. Replay peaks are used when available. Clips play separately from the queue and listening statistics.
- **Recognize music** keeps the last 20 matches on this device. Clear them from the recognition screen. Audio samples and fingerprints are excluded from history.

### Spotify Library

Sign in once from **Library → Spotify Library** or **Settings → Accounts & integrations → Spotify**. Canvas, Liked Songs and playlists use the same account. No developer account or Client ID is needed. To see loops when available, choose **Settings → Appearance → Spotify Canvas**. Signing out from either page disconnects both features. Offline mode pauses online access without signing you out.

Utaloom uses its own Chromium profile. If you signed in to Canvas on an older build, Spotify may ask you to sign in again once to connect the library. The Web Player displays the collection you open, and Utaloom reads playlist names and track details from that view. Layout changes or items Spotify does not display can affect this list. Songs are matched in batches on YouTube Music. Missing matches can be skipped. Your Spotify playlists stay unchanged.

## Hi-Res and Dolby Atmos

1. Enable a compatible add-on in **Settings → Music sources**. Playback checks downloads and the matching streaming cache first, then tries YouTube Music. If no YouTube stream is available, compatible add-ons can supply the track. **Automatic**, **Lossless** and **Hi-Res lossless** check add-ons in the background, then switch at the current position only when a better matching stream is ready. Failed upgrades leave the original audio playing. If an active add-on stalls for five seconds, the player tries to resume from YouTube at the same position.
2. Enable **Prefer Dolby Atmos** to try Atmos mixes before stereo. Turn it off to prioritize stereo Hi-Res. **Hi-Res lossless** requests the highest advertised option within each source's quality limit. **High (YouTube)** and **Low (YouTube)** bypass add-ons.
3. Open **Audio details** in the player to inspect the source, selected VLC track and volume normalization. For a solo online stream, **Reload track** reloads at the current position. Spatial rendering depends on the source, decoder and output device.

**Settings → Downloads & storage → Hi-Res FLAC** independently prefers direct FLAC files from add-ons that allow downloads. The downloader checks the FLAC header and can fall back to YouTube High. Existing downloads keep their original format.

**Settings → Player & audio → Loudness target** offers −19, −14, −11 and −7 LUFS when normalization is on. It attenuates louder tracks using available YouTube loudness data and leaves quieter tracks alone. Click the audio format beside the seek bar to see the adjustment in dB. Switch off **Volume normalization** there to restore the original level without reloading the track.

## Install

### Requirements

Desktop uses **libVLC**, supplied by the installer/package manager:

| Package | VLC |
|---------|-----|
| Windows `.msi` or `.exe` | Bundled inside the installer |
| `.deb` (Debian/Ubuntu) | Pulled in automatically by `sudo apt install ./utaloom_*.deb` |
| `.rpm` (Fedora) | Pulled in automatically by `sudo dnf install ./utaloom-*.rpm` (needs [RPM Fusion](https://rpmfusion.org/Configuration) for some codecs) |
| Other / run from source | Install VLC (`sudo pacman -S vlc`, etc.) |

If VLC is installed somewhere unusual, set `VLC_PATH` to the folder that contains `libvlc`.

### Download

Grab the latest build from [Releases](../../releases) or the [Actions](../../actions) artifacts:

- **Windows**: `utaloom-x.y.z.msi`
- **Debian/Ubuntu**: `utaloom_x.y.z_amd64.deb` (`sudo apt install ./utaloom_*.deb`)
- **Other Linux**: the portable app folder, run `bin/utaloom`

Desktop packages bundle their own Java runtime.

## Keyboard shortcuts

| Keys | Action |
|------|--------|
| Ctrl + Space | Play / pause |
| Ctrl + → / ← | Next / previous |
| Ctrl + ↑ / ↓ | Volume up / down |
| Ctrl + L | Like current song |
| F11 | Toggle full-screen player (with a current song) |
| Esc | Exit full screen |
| Alt + ← | Back |
| Media keys | Play/pause, next, previous |

## Listen Together

Open **Together**, enter a username, then **Create room** and share the code, or **Join room** with a friend's code.
Everyone in a room must use the same server.

The default server is `wss://utaloom.caliph.dev/ws`. You can change it in **Settings**.

## Signing in

Open **Settings > Accounts & integrations > Sign in with browser**. Installers bundle Chromium; source builds may download it on first use. The Spotify sign-in on the same page connects both Canvas and the library.

Manual YouTube cookie fallback:

1. Open https://music.youtube.com in your browser and sign in.
2. Open DevTools (F12), choose Network, reload, and select a request to `music.youtube.com`.
3. Copy the full `Cookie` request header value.
4. Paste it through **Settings > Accounts & integrations > Paste cookie**.

The cookie is stored only on your device and is **not encrypted**. On Linux the settings file is owner-only. On Windows it inherits your user-profile folder permissions. Treat it like a password and never share `settings.json`.

## Data location

| OS | Folder |
|----|--------|
| Windows | `%APPDATA%\utaloom` |
| Linux | `~/.local/share/utaloom` |

## Build from source

Requires JDK 21 and VLC 64-bit. Run the Windows installer tasks on Windows, with WiX Toolset 3 installed.

```bash
./gradlew :app:run                 # run
./gradlew :shared:jvmTest :app:test # parser, validation and codec tests
./gradlew :app:playerSmoke         # real native VLC paused-load/play/seek/pause check
./gradlew :app:packagedFullscreenTest # Windows only, exercises a local copy of the EXE with an isolated profile
./gradlew :app:networkSmoke        # live YouTube playback, download and offline playback check
./gradlew :app:lyricsProbe         # asks every lyrics provider for one song (live network)
./gradlew :app:ltProbe             # live host/guest check against configured test server
./gradlew :app:togetherAcceptance  # live desktop app ListenTogether + Player acceptance check
./gradlew :app:packageDeb          # Linux .deb
./gradlew :app:packageMsi          # Windows .msi (run on Windows)
./gradlew :app:createDistributable # portable app folder
```

On a drive without executable permissions, use `bash ./gradlew ...`. On Windows use `gradlew.bat ...` in PowerShell or Command Prompt.
For remote/headless Linux testing, run with `JAVA_TOOL_OPTIONS=-Dskiko.renderApi=SOFTWARE` under Xvfb.
GitHub Releases build and publish the desktop installers from `appVersion`.

Project layout:

- `shared/` Kotlin Multiplatform logic (lyrics parsing, input validation)
- `innertube/` YouTube Music parsing/API module, with a JVM build and desktop logging shim
- `app/` shared Compose UI, queue/player logic, Listen Together, downloads and desktop host/adapters

## Limitations

Android and desktop remain separate applications. Current Android reference: **v1.10.0**, commit `3d5f33a`. See [Android parity notes](docs/android-parity.md) for implemented ports and platform limits.

Desktop lacks Android home-screen widgets, Quick Settings tiles, Chromecast, full bidirectional playlist editing, Android database ZIP import and automatic metered/Wi-Fi detection. The Glass interface adapts Android's visual language to desktop Compose.

Silence detection analyzes downloaded tracks and reuses confirmed ranges on replay, not live streaming PCM. Preloading reduces transition gaps but does not promise sample-perfect gapless playback. Codec/Atmos labels describe reported or selected encoded audio, not verified spatial rendering or bit-perfect output. Encore cannot reconstruct per-track yearly rankings from older lifetime totals.

Some tracks may be unavailable because of YouTube client restrictions, regional rules or authentication requirements. Stream extraction uses direct URLs supported by VLC. It intentionally does not advertise SABR or bounded-range playback support. Downloads can use bounded ranges. The interface is currently English. Windows installers are unsigned, so SmartScreen may display a warning.

## Verification

Linux and Windows CI both run parser/input/codec tests plus native VLC paused buffering, play, seek and pause checks, then build their installers. Linux live checks also covered YouTube playback, downloading and offline playback. A separate two-client live check verifies room creation, join approval and playback messages on the default Listen Together server. Account login needs your own cookie and is not automatically exercised by CI.

## License

GPL-3.0. Not affiliated with Google or YouTube.

Parts of `innertube/` and the lyrics providers are derived from the GPL-3.0 project [Metrolist](https://github.com/MetrolistGroup/Metrolist) (credited as the license requires). Utaloom is an independent project and is not affiliated with or endorsed by Metrolist or its maintainers.
