# VibeOn — Universal Media Player

A premium, universal local video player for Android, built with **Kotlin**, **Jetpack Media3
(ExoPlayer)**, and a **Material 3 Expressive** UI. It scans the device for video files and plays
virtually every container (MP4, MKV, AVI, MOV, WMV/ASF, FLV, WebM, TS, and more) through a single
immersive player surface.

## Architecture

| Layer | Key files |
|-------|-----------|
| **Universal player** | `player/UniversalRenderersFactory.kt` (extension-preferred renderers), `player/PlayerFactory.kt` (permissive extractors), `player/VideoPlayerViewModel.kt` (encapsulated `ExoPlayer` + `PlayerUiState`, resume/played persistence) |
| **Library scanning** | `data/LocalVideoItem.kt`, `data/LocalMediaScannerRepository.kt` (`ContentResolver` + `MediaStore.Video.Media` → thread-safe `Flow<List<LocalVideoItem>>`) |
| **File operations** | `data/FileSystemRepository.kt` (create/move/rename/delete via `java.io.File` + MediaStore re-index), enabled by All-Files-Access |
| **Persistence** | `data/db/*` (Room: `PlaybackEntity` resume position + played flag), `data/PlaybackStateRepository.kt`, `data/UserPrefs.kt` (SharedPreferences list/grid pref) |
| **Tabs (bottom nav)** | `ui/MainScaffold.kt` + `ui/VibeOnNavHost.kt` — **Videos** (`ui/videos/*`: list⇄grid, multi-select, Move/Delete/Create-Folder, long-press context sheet), **Browse** (`ui/browse/*`: file explorer), **Settings** (`ui/settings/*`: placeholder) |
| **M3 Expressive UI** | `ui/theme/*` (emphasized type incl. −25% `VideoTitleTextStyle`, deep shapes, neon palette), `ui/components/VideoThumbnail.kt` (Coil video frames), `ui/player/ImmersivePlayerScreen.kt` (`AnimatedVisibility` + spring overlay), `ui/player/PlayerControls.kt` (`SplitButton` + `ButtonGroup`) |

- **Min SDK 33 / Target SDK 35.** Uses **All-Files-Access** (`MANAGE_EXTERNAL_STORAGE`) for the file
  explorer + folder operations; `READ_MEDIA_VIDEO` remains as a fallback. The app is gated behind
  `ui/permission/StoragePermissionGate.kt` until access is granted.
- **Thumbnails/persistence:** Coil (`coil-compose` + `coil-video`) for video-frame thumbnails; Room
  for resume positions + played flags. Room codegen runs via the **KSP** plugin.
- **Motion:** all overlays/transitions use `spring(dampingRatio = LowBouncy, stiffness = Medium)`.

## Build & run

1. Open the project in **Android Studio Rabbit 2 (2026.2.2) or newer** — the build uses AGP 9.5,
   Gradle 9.6 (via the checked-in wrapper) and Kotlin 2.4. JDK 17+ is required; Studio's bundled
   JDK works.
2. `./gradlew :app:assembleDebug` — or just Run ▶ from the IDE onto an **Android 13+** device/emulator.
3. Grant the media permission when prompted → the library grid populates.

## Backup & restore (Settings ▸ General)

Watch History and the Watch List export to a single JSON document. Restores **merge** — an entry is
written only when the backup's copy is newer — so importing the same file twice is a no-op and a
restore can never drop data the device has but the backup doesn't. Cached cover frames are not in
the file (they're paths into this device's private cache); restored entries fall back to their TMDB
poster URL.

Both directions go through the **system save/open dialogs** (Storage Access Framework), so there is
no account setup, no API key, and no OAuth: the app only ever sees the document URI the picker hands
back.

**Getting a backup into the cloud** is the picker's job, not the app's. Those dialogs list every
storage provider installed on the device, so with the Google Drive app present you can save straight
into Drive (or Dropbox / OneDrive) from the save dialog, and restore from there the same way. Without
it, save to local storage and upload the `.json` yourself whenever you like — it's a small plain-text
file. Deliberately no Drive API integration: it would require a Google Cloud project, an OAuth
consent screen, and a per-keystore client ID for what the picker already does.

## ⚠️ Universal decoding — what FFmpeg actually covers

The player prefers software **extension** decoders via
`DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER`, so when the optional Media3 FFmpeg
extension is on the classpath, obscure/legacy **audio** codecs the device can't decode in hardware
(AC3, E-AC3, DTS, TrueHD, MLP, etc.) fall back to FFmpeg software decoding automatically.

**Important honesty note:** the *official* Media3 FFmpeg extension is an **audio-only** software
decoder. **It does not provide general video software decoding** — video still flows through the
device `MediaCodec`. In practice every listed *container* parses, and all mainstream video codecs
(H.264 / H.265 / VP9 / AV1) plus nearly all audio codecs play. A handful of genuinely exotic
*video* codecs (legacy DivX 3, old VC-1/WMV, RealVideo) may still fail on devices lacking a
hardware decoder. For true 100% video coverage, the documented upgrade path is to add a **LibVLC**
fallback engine behind the existing player abstraction.

## Optional: bundling the FFmpeg audio decoder

`media3-decoder-ffmpeg` is **not published to Maven Central** — build it from source:

```bash
# 1. Clone Media3 next to this project (sibling ../media folder)
git clone https://github.com/androidx/media.git ../media

# 2. Build the native FFmpeg libs (needs Android NDK + the FFmpeg source per Media3's README)
cd ../media/libraries/decoder_ffmpeg/src/main/jni
# Set NDK + ABIs and an enabled-codec list, then:
./build_ffmpeg.sh "<path-to>/media/libraries/decoder_ffmpeg" "<NDK_PATH>" "linux-x86_64" \
    armeabi-v7a arm64-v8a x86 x86_64 \
    mp3 aac ac3 eac3 dts truehd mlp vorbis opus flac alac pcm_mulaw pcm_alaw
```

Then wire it in via **one** of:

- **Composite build** — uncomment the `includeBuild("../media")` block in `settings.gradle.kts` and
  the `implementation(libs.androidx.media3.decoder.ffmpeg)` line in `app/build.gradle.kts`.
- **Prebuilt AAR** — drop the produced `media3-decoder-ffmpeg.aar` into `app/libs/` and add
  `implementation(files("libs/media3-decoder-ffmpeg.aar"))`.

If neither is present the app still builds and runs — `DefaultRenderersFactory`'s reflection lookup
simply finds no `FfmpegAudioRenderer` and uses platform codecs only.

## Notes & risks

- Material 3 Expressive components (`ButtonGroup`, `SplitButtonLayout`/`SplitButtonDefaults`) are
  `@ExperimentalMaterial3ExpressiveApi` (material3 `1.4.x`). Signatures can drift between alpha
  builds — if compilation fails on these, align `material3` in `gradle/libs.versions.toml` and the
  call sites in `ui/player/PlayerControls.kt` to your resolved version.
- The app icon is a hand-authored **vector** adaptive icon approximating the neon play / waveform /
  code aesthetic. For final raster/holographic art, use the design brief with an external image tool.

## License

VibeOn is licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE).

It bundles Jellyfin's prebuilt Media3 FFmpeg audio decoder (`org.jellyfin.media3:media3-ffmpeg-decoder`),
which is itself GPL-3.0; distributing the app therefore requires its source to remain available under
the same license.
