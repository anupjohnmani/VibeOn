# VibeOn — remote playback control: prompts for Claude Code

Paste these into Claude Code **one at a time, in order**, in the repo root. Build and
commit between each. Don't paste them all at once — Prompt 1 changes the foundation
that Prompts 2 and 3 build on, and if it goes wrong you want a clean rollback point.

---

## What's already in your repo (why the prompts look like this)

Before writing a line of new code, note how much of this you already have:

| Piece | Status |
|---|---|
| `media3-session` + `PlaybackService` declared as a `MediaSessionService` in the manifest | **Present** |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `INTERNET`, `ACCESS_WIFI_STATE` permissions | **Present** |
| Embedded LAN HTTP server (`cast/LocalMediaHttpServer.kt`, NanoHTTPD 2.3.1) | **Present** — reuse it |
| External-display / Presentation support (`ui/player/ExternalDisplayController.kt`, `VideoPresentation.kt`, `res/layout/view_external_player.xml`) | **Present** |
| DLNA/SSDP (`data/network/DlnaRepository.kt`) | **Present, but client-side only** (browses servers; does not push to a renderer) |
| Web/second-screen remote control | **Missing** — this is the actual gap |
| mDNS advertising (`NsdManager`) | **Missing** |

So you are not building "casting" or "external display" from scratch. You are building
**one thing**: a control surface that isn't the phone screen.

### The one thing to check first

`player/VideoPlayerViewModel.kt` is ~37 KB and, per the README, "encapsulates `ExoPlayer`".
`player/PlaybackService.kt` is ~1.8 KB and is registered as the `MediaSessionService`.

That strongly suggests **two separate `ExoPlayer` instances** — one owned by the ViewModel
(the one actually rendering to your screen and to the TV) and one owned by the service (the
one the `MediaSession` exposes). If that's the case, then today a Bluetooth remote's
play/pause would reach the *wrong* player, and any web remote you bolt onto the session
would too.

Prompt 0 confirms this. Everything else depends on the answer.

---

## Prompt 0 — investigate, no code

> Read `app/src/main/java/com/vibeon/player/player/PlaybackService.kt`,
> `player/VideoPlayerViewModel.kt`, `player/PlayerFactory.kt`,
> `ui/player/ExternalDisplayController.kt`, `ui/player/VideoPresentation.kt`, and
> `cast/LocalMediaHttpServer.kt`.
>
> Do not change any code. Answer these questions in a short report:
>
> 1. How many `ExoPlayer` instances exist at runtime during normal playback? Specifically:
>    does `PlaybackService` build its own player via `PlayerFactory`, and does
>    `VideoPlayerViewModel` build a second one? Or does the ViewModel connect to the
>    service's player via a `MediaController`?
> 2. Which player instance is bound to the `MediaSession` in `PlaybackService`?
> 3. Which player instance's video surface is attached to the `Presentation` in
>    `VideoPresentation.kt` / `ExternalDisplayController.kt`?
> 4. If I press play/pause on a Bluetooth media remote right now, which player receives it,
>    and is that the player rendering to my TV?
> 5. `LocalMediaHttpServer` — what NanoHTTPD subclass shape does it use, how does it pick
>    a port and an IP address, and what is its lifecycle owner (who calls start/stop)?
> 6. List every playback command the UI can currently issue (play, pause, seek, speed,
>    aspect ratio, audio track, subtitle track, next/prev, audio output, dialogue
>    enhancer, hardware-acceleration tier, …) and name the ViewModel function for each.
>
> End with a recommendation: to make a single control channel drive the player that is
> actually on screen, is the smaller change (a) moving player ownership into
> `PlaybackService` and having the ViewModel drive it, or (b) keeping ViewModel ownership
> and having the service's `MediaSession` wrap that same instance?

**Read the answer before continuing.** Question 6's list becomes the API surface for the
web remote in Prompt 2 — keep it.

---

## Prompt 1 — one player, one session

> Based on your analysis, refactor so there is exactly **one** `ExoPlayer` instance in the
> process, and the `MediaSession` in `PlaybackService` is attached to that instance.
>
> Requirements:
> - The single player must be the one whose video surface goes to the external display via
>   `ExternalDisplayController` / `VideoPresentation`, and the one the immersive player
>   screen renders. Do not break external-display output — that's the whole point of the app
>   for me.
> - **Do not route the in-app UI or the external display through a `MediaController`.**
>   `MediaController` does not support video-surface calls (`setVideoSurface`,
>   `setVideoSurfaceView`, `clearVideoSurface`). Since the UI and the service are in the same
>   process, expose the real `ExoPlayer` to the UI through a bound-service / singleton
>   holder instead, and use the `MediaSession` purely as the *external* control surface.
> - Populate `MediaMetadata` on each `MediaItem` (title, duration, and the TMDB poster URI if
>   `data/poster/` already resolved one) so the media notification and lock-screen controls
>   show something useful.
> - Set the session's available commands so play/pause, seek-forward, seek-back,
>   seek-to-next, and seek-to-previous are all enabled.
> - Verify the foreground service is started when playback begins and stopped/demoted when
>   playback ends, and that the existing `DisconnectAction` behaviour for external-display
>   disconnect still works.
>
> After the refactor, confirm in writing that pressing a Bluetooth headset's play/pause
> button will now toggle the player that is rendering to the TV.

Then in `MainActivity`, one small addition worth asking for in the same session:

> Also add `onKeyDown` handling in `MainActivity` for `KEYCODE_MEDIA_PLAY_PAUSE`,
> `KEYCODE_MEDIA_PLAY`, `KEYCODE_MEDIA_PAUSE`, `KEYCODE_MEDIA_STOP`,
> `KEYCODE_MEDIA_NEXT`, `KEYCODE_MEDIA_PREVIOUS`, `KEYCODE_MEDIA_FAST_FORWARD`,
> `KEYCODE_MEDIA_REWIND`, and the DPAD keys (`DPAD_CENTER` = toggle, `DPAD_LEFT`/`DPAD_RIGHT`
> = seek ∓10s, `DPAD_UP`/`DPAD_DOWN` = volume), so a cheap Bluetooth media remote or a
> Bluetooth gamepad works as a physical remote when the app is in the foreground.

**At this point stop and test with a $10 Bluetooth media remote.** For a lot of couch use
that may be all you need, and it costs you nothing further.

---

## Prompt 2 — the web remote

> Add a browser-based remote control for VibeOn, so I can control playback from a second
> phone, tablet, or laptop on the same Wi-Fi while the phone is plugged into the TV.
>
> Create a new package `com.vibeon.player.remote`:
>
> - `RemoteControlServer.kt` — a NanoHTTPD subclass. NanoHTTPD 2.3.1 is already a
>   dependency (used by `cast/LocalMediaHttpServer.kt`); follow that file's conventions for
>   subclassing, port selection, and error handling rather than inventing a new style.
> - `RemoteCommand.kt` — a sealed type for the command set, serialized with
>   kotlinx.serialization (already on the classpath).
> - `RemoteStateSnapshot.kt` — a serializable projection of `PlayerUiState` for the client.
>
> **Endpoints:**
> - `GET /` → the remote UI page, served from `app/src/main/assets/remote/index.html`
> - `GET /state` → JSON snapshot: title, position ms, duration ms, isPlaying, playback
>   speed, volume, current audio track, current subtitle track, available audio/subtitle
>   tracks, aspect-ratio mode, and whether an external display is connected
> - `GET /events` → Server-Sent Events stream pushing the same snapshot on change, ~2 Hz
>   while playing, so the client's scrub bar stays in sync without polling
> - `POST /cmd` → `{"action": "...", "value": ...}` covering **every** command you listed in
>   Prompt 0 question 6: play, pause, toggle, seekTo, seekBy, next, previous, setSpeed,
>   setVolume, selectAudioTrack, selectSubtitleTrack, setAspectRatio, stop
>
> **Threading — this matters:** `ExoPlayer` is not thread-safe and NanoHTTPD handles each
> request on its own worker thread. Every command must be dispatched onto the player's
> thread via `Handler(player.applicationLooper).post { … }` (or a main-thread coroutine
> dispatcher). Never touch the player directly from a NanoHTTPD thread. Reads for `/state`
> must go through the same hop, or read from a `StateFlow` the player thread publishes to.
>
> **Lifecycle:** `PlaybackService` owns the server. Start it when the service starts,
> stop it in `onDestroy`. Acquire a `WifiManager.WifiLock` (`WIFI_MODE_FULL_LOW_LATENCY`)
> while it's running so Wi-Fi isn't dozed off during playback. Gate the whole feature behind
> a new boolean in `SettingsRepository`, default **off**.
>
> **Binding + security:**
> - Get the local IPv4 address from `ConnectivityManager.getLinkProperties(activeNetwork)`,
>   not the deprecated `WifiManager.getIpAddress()`. Handle the no-Wi-Fi case by reporting a
>   clear error in Settings instead of crashing.
> - Generate a random 6-character token on first enable, persist it in `SettingsRepository`,
>   and require it as a `?t=` query param on `/` and as a header or query param on the other
>   endpoints. Reject anything else with 401.
> - Reject requests whose source address is not in a private range (10/8, 172.16/12,
>   192.168/16, 169.254/16). This is a LAN-only feature and must never be reachable from
>   outside.
> - Do **not** add `android:exported` changes or any new manifest intent filters for this.
>
> **The client page** (`assets/remote/index.html`) — single self-contained file, no CDN, no
> external assets, inline CSS and JS only, since the phone won't proxy anything:
> - Big touch targets sized for a phone held in the dark
> - Play/pause, ∓10s and ∓60s, a draggable scrub bar with elapsed/remaining, volume,
>   playback-speed selector, audio-track and subtitle-track pickers, aspect-ratio toggle
> - Dark theme matching VibeOn's neon palette in `ui/theme/`
> - Optimistic UI on tap, reconciled by the next SSE frame
> - Reconnect the SSE stream automatically on drop (phone screen sleeping will drop it)
>
> Do not modify anything in `cast/` — the Cast path stays as is.

---

## Prompt 3 — make it findable

> Add discovery and setup UI for the remote control.
>
> 1. Advertise the remote server over mDNS using `NsdManager`: service type `_http._tcp`,
>    service name `VibeOn Remote`, registered when the server starts and unregistered when
>    it stops. Handle the registration-conflict callback by appending a suffix.
> 2. Add a **Remote control** section to the Settings screen (`ui/settings/`), following the
>    existing composable and `SettingsRepository` patterns in that package:
>    - A toggle to enable/disable the remote server
>    - When enabled: the full URL including token, in large selectable monospace text
>    - A "Regenerate token" action that rotates the token and restarts the server
>    - A QR code of the URL, so I can point another phone's camera at it instead of typing.
>      Generate it in-process — either add `com.google.zxing:core` to
>      `gradle/libs.versions.toml` and render the bit matrix to a Compose `Canvas`, or write
>      a minimal QR encoder. Tell me which you chose and why before you implement it.
>    - A live connection count, or "no clients connected"
> 3. When the remote server is running, add a small persistent indicator to the immersive
>    player overlay so I can tell at a glance that it's on.
>
> Follow the existing Material 3 Expressive conventions in `ui/theme/` and `ui/settings/` —
> don't introduce a new visual style.

---

## Prompt 4 — verify

> Review the remote-control feature end to end and report problems without fixing them yet:
>
> 1. Trace every path from a NanoHTTPD worker thread to the `ExoPlayer` and confirm each one
>    hops to the player's thread. Flag any that don't.
> 2. Confirm the server is stopped, the mDNS registration is unregistered, and the WifiLock
>    is released on: service destroy, app force-stop, the settings toggle being turned off,
>    and Wi-Fi dropping.
> 3. Confirm the token check cannot be bypassed on any endpoint, including `/events` and any
>    static asset path.
> 4. Confirm the private-IP source check handles IPv6 and IPv4-mapped-IPv6 source addresses
>    correctly, and that it fails closed on an address it can't parse.
> 5. Confirm nothing in the refactor from Prompt 1 broke: external display output, PiP,
>    resume positions, the Cast path, dialogue enhancer, hardware-acceleration tiers, and
>    the audio-output controller.
> 6. Run `./gradlew :app:assembleDebug` and report any warnings introduced by these changes.
>
> Then list the issues by severity and ask me which to fix.

---

## Prompting notes specific to this repo

- **Give it the file paths.** This project has ~60 Kotlin files across 8 packages and a
  37 KB ViewModel. Naming the exact files up front stops Claude Code burning a large chunk
  of context searching, and stops it recreating something that already exists — you already
  have an HTTP server and Presentation support it could easily miss.
- **Say what not to touch.** `cast/`, the FFmpeg decoder wiring, and
  `UniversalRenderersFactory` are load-bearing and fiddly. Fence them off explicitly.
- **State the threading rule every time** you ask for anything that reaches the player from
  a non-UI thread. It's the single most likely source of intermittent crashes here.
- **Commit between prompts**, and consider a branch for Prompt 1 — it's the only one that
  refactors existing behaviour rather than adding alongside it.
- **`.claude/`** already exists in the repo. If it doesn't yet have a `CLAUDE.md` with the
  "don't touch cast/, ExoPlayer is single-threaded, follow M3 Expressive conventions" rules,
  add them there once and you won't have to repeat them in every prompt.

## What this gets you

A second phone or tablet on your Wi-Fi opens a page and becomes a full VibeOn remote —
scrub bar, tracks, speed, the lot — while the phone stays plugged into the TV. Plus, from
Prompt 1 alone, any Bluetooth media remote or headset button works.

The one thing it can't do is control the app with your TV's own remote. Your phone as a
DisplayPort-Alt-Mode source doesn't expose HDMI-CEC through the adapter, so that path is
closed regardless of what the app does.
