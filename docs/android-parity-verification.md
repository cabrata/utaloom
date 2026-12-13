# Android desktop parity verification

Reference: Android v1.10.0, `3d5f33a`. Scope: current desktop ports, not every Android feature or platform API.

## Recorded interaction checks

`AndroidParityUiTest` uses real pointer/keyboard input in Compose scenes with isolated `app/build/test-data`.

- Home: four Quick picks rows, three Keep listening columns, refresh action, Material/Glass at 360 and 1200 pixels.
- Shell: Library opens local playlist and Back returns; account action opens Settings; Search opens its landing page; Home/Together/Library navigate without changing paused playback.
- Player: square artwork and transport in tall/short windows; queue, lyrics and return-to-playing actions; share copies song text; Escape closes dialog. Optional local sleeve taken from supplied Android reference exercises artwork loading and backdrop.
- Settings: grouped index opens every category; search filters categories; Back/clear restores detail; theme and style selections persist. Separate navigation tests cover pointer scrolling, scaled text, short windows and mobile-only category exclusions.
- Audio output: loading, refresh, selection, rejected device and read failures; Tab focuses controls; Escape/Close dismisses.
- Audio details: empty/loading/error states, reported format separated from selected-track measurements; scrolling and Escape work.
- Queue: blank save rejected; trimmed name and displayed unique order saved without playback.
- Encore: measured-year selection, previous/next and keyboard navigation, summary copy, empty state and bounds.
- Recognition: consent disables recording until checked; cancel/error/offline labels; result search and service links invoke callbacks. Backend tests cover cancellation, closed microphone, transient PCM clearing and fingerprint-only payload.

## Desktop 1.7.0 checks on Windows

- The three Gradle test suites ran 418 tests in total. 413 passed and five were skipped, including the opt-in translation and platform-specific window, X11 and MPRIS checks.
- Compose interaction tests exercise the English and Indonesian interface switch while preserving the YouTube content language, Speed Dial removal, Spotify offline behavior, the automatic sleep window, keyboard focus and switching styles on the same settings page.
- A local HTTP server served bounded ranges to native VLC. Playback advanced after a seek to seven seconds. Separate tests checked partial files, cache clearing, account isolation, offline lookup and recovery timeouts.
- The packaged application JAR and bundled VLC played “Ghost” by Justin Bieber through BitChord in an isolated, muted profile. Playback advanced by over three seconds. BitChord reported Dolby Atmos with EAC3-JOC at 48 kHz. This does not measure the speaker output.
- A live AutoEq lookup loaded the Sony WH-1000XM4 profile from oratory1990 and returned ten bands. Spotify response parsing used fixtures.
- In a separate signed-out YouTube test, the extractor returned no playable client before the audio transport started. Live YouTube playback and fallback to YouTube remain unverified.

## Spotify Library and Canvas 1.7.2 on Windows

- Compose tests open the shared login without a Client ID, cancel it, check that developer controls are absent and verify the offline state in Bahasa Indonesia. A fixture checks shared account status through sign-in, offline mode and sign-out.
- In a separate test profile the bundled browser opened the shared Spotify sign-in, handled cancellation, detected signed-out Web Player access and completed sign-out. A local HTML fixture verified the playlist name, song, artist and duration. A signed-out public Spotify playlist exposed the expected track links, artist links and durations.
- Separate tests cover collection URLs, overlapping rows and duplicate songs. Access to private playlists and Liked Songs still needs verification with a signed-in account.

## Delivery gate, bounded scope

- Hard gate PASS: scoped builds and runnable tests exercise real controls, errors and keyboard actions; media slots explicitly sized; no fabricated product claims or generated assets. HTML-only rules do not apply to Compose desktop.
- Purpose gate PASS: artwork-derived player color matches user reference; grouped Settings and library folders preserve Android hierarchy; native sans keeps metadata readable; icon shapes communicate transport/navigation. Glass chrome remains limited to navigation/player accents.
- Liveliness PASS: ENERGY 1 / RHYTHM 2 / MOTION 1; artwork is player focal point, compact song rows contrast with artwork shelves, no decorative loops added.
- Craftsmanship PASS: Material/Glass light/dark/black scene checks, narrow/wide bounds, local data preservation and account/backup validation tests. Physical output and external authenticated services remain unverified, not represented as verified features.

## Limits

No exhaustive click-through of unchanged desktop integrations. No real microphone/service match, authenticated YouTube writes, physical Atmos rendering or system-mixer measurement. Music alarms need a running app and do not wake sleeping computers. See `android-parity.md` for remaining feature gaps. Portable EXE needs its whole folder and must not run beside another instance sharing user data.
