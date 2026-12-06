# Fork notes

**Revera** (`caruno-git/Revera`) is a modified GPL-3.0 fork of [Myspoti](https://github.com/kota-zo/myspoti) / [kota-zo/Orpheon](https://github.com/kota-zo/Orpheon), named as the origin per the project's GPL-3.0 notice (`LICENSE`, `AGENTS.md`).

Modifications in this fork:

- Rebranded package and app labels to **Revera** (`app.revera.dev` across all debug and release builds, updates via `caruno-git/Revera`; APK signing cert `CN=Android Debug, O=Android, C=US`, alias `androiddebugkey`, `SHA-256: 2168918614771421e3247050597896923591cf147edd0ee23bdbd96768a24dac`).
- Visible downloads saved in `Download/Revera` (with backwards-compatible reading of `Download/Orpheon` and `Music/Orpheon`).
- Lyrics and cover embedded in the downloaded file (USLT+SYLT / APIC for MP3, ©lyr / covr for M4A, Vorbis LYRICS + PICTURE + `.lrc` sidecar for FLAC), before the public scan or the private encryption.
- A lyrics badge in the track rows (checked over Wi-Fi only, cached).
- Server-verified profile badges and launcher icons (`ECDSA P-256`).
- Rust ARM64 CDN audio transport (`orpheon-audio-transport`) and Compose backdrop rendering optimizations.
- Login flow and diagnostic log improvements.
- YouTube Music as an Android music account: Home, library, account mutations, web playback, native queue, background playback, lyrics position, downloads through extensions and online radio after downloaded songs. Radio after a playlist is a separate opt-in; recommendation shelves are excluded from the playlist itself.
- YTM document-start ad filtering adapted from uBlock Origin/uAssets, with source revisions and license notices in THIRD_PARTY_NOTICES.md.
- Immersive regular cover sizing (maximum 45% of the former expansion range) with a separate full-screen switch, and Russian display/thermal-setting translations.

Upstream license (GPL-3.0) and credits are kept unchanged.

Added December 2026:

- Apple Music motion artwork behind the player, before Spotify Canvas (adapted from [BitChord](https://github.com/kushagrasinghx/BitChord), GPL-3.0). Uses the Apple Music web player's anonymous token, an unofficial route.
- Spicy Lyrics as a lyrics source with the listener's own publishable key, credits shown with the lyrics (response parsing adapted from [Square](https://github.com/Lelonio/Square), GPL-3.0). Not kept with downloads.
- Immersive lyrics on phones fade with BitChord's steeper falloff.

## Soloist (stage 1)

The Soloist runtime (`base/soloist/`, `base/app/src/soloist/jniLibs/`) and the Kotlin in
`com.music.spotui.soloist` come from Square (https://github.com/Lelonio/Square, GPL-3.0).
The glibc libraries are Debian's glibc 2.41 (LGPL-2.1+) with byte patches; libgcc/libatomic
are GPL-3.0 with the GCC Runtime Library Exception. Soloist itself is Spotify's: never
shipped, downloaded on the device and used with the user's own key. See `base/soloist/README.md`.
