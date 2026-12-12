# Recognition source and license

Port modified 2026-12-12. GNU GPL version 3, see repository-root `LICENSE`.

Source: [Utaloom Android](https://github.com/cabrata/utaloom-android), commit `3d5f33ac0af8ea8f3756d757855bd79c9975213c` (v1.10.0):

- `app/src/main/kotlin/com/metrolist/music/recognition/VibraSignature.kt`
- `app/src/main/kotlin/com/metrolist/music/recognition/ShazamSignatureGenerator.kt`
- `app/src/main/kotlin/com/metrolist/shazamkit/Shazam.kt`
- `app/src/main/kotlin/com/metrolist/shazamkit/models/ShazamModels.kt`

Original Android repository credits Metrolist, InnerTune and OuterTune contributors. The fingerprint generator credits the vibra/SongRec algorithm: [marin-m/SongRec](https://github.com/marin-m/SongRec), also GPL version 3. Copyright remains with the respective contributors. The original source files contain no additional per-file copyright notice. No FFTW3 binary or native codec is included. Attribution records provenance, not affiliation or endorsement.

JVM changes: Java Base64 replaces Android Base64; Timber logging removed; PCM bounded to 12 seconds; cancellation checks added between FFT passes; microphone capture uses Java Sound `TargetDataLine`. The window, floating-point FFT, peak detection, band encoding, header and CRC algorithm are retained.

Shazam request protocol and returned metadata fields follow the Android reference. This port sends one fingerprint request with a timeout, no retries or persistent cache, no cookies and no real geolocation. Neutral zero geolocation fields and UTC meet the reference request shape without querying the user's location. This is an unofficial service endpoint and may change or stop working. No accuracy or availability guarantee is made. No warranty; GPL terms apply.

No microphone is opened before explicit consent and a record-button click. Cancellation, navigation away and live offline-mode changes close capture and cancel the attempt. A request already transmitted cannot be recalled. Raw PCM is not written to disk or uploaded. Only returned song metadata is kept in screen-local memory, at most 20 results.

`RecognitionTest` uses a synthetic in-memory `TargetDataLine` proxy and synthetic JSON. It does not record hardware audio or contact Shazam. Live microphone compatibility and recognition accuracy require a separate, explicitly consented manual test.
