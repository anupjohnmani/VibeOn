# VibeOn — "Cast to device" from the long-press sheet: prompts for Claude Code

Three prompts, in order. Paste one at a time, build and commit between each.

Independent of `REMOTE_CONTROL_PROMPTS.md` — this path never touches `ExoPlayer`, so it
doesn't depend on that refactor and won't conflict with it.

---

## Read this first

**Assumption I made:** you want "Cast to device" to cover **DLNA renderers**, not just
Chromecast. Your `cast/` package already does Chromecast end to end (`CastOptionsProvider`,
`VibeOnMediaItemConverter`, `LocalMediaHttpServer`, `MkvSubtitleExtractor`), and your TV
isn't a Chromecast — so the new work is the DLNA push path, surfaced in **one** picker
alongside the Chromecast routes you already discover.

**Confirm your TV is a renderer before starting Prompt 1.** Run
`tools\ssdp-scan.ps1` and check for `>>> PUSHABLE`. If no DLNA MediaRenderer responds,
Prompt 1 builds something your TV can't use — stop and tell me instead.

**What `data/network/DlnaRepository.kt` is today:** a DLNA *client* that browses
MediaServers so VibeOn can play from a NAS. That's the opposite direction from what you
want here. Prompt 1 adds renderer discovery alongside it; it does not replace it.

**The tradeoff, stated plainly:** on this path the **TV decodes**, not your phone.
`UniversalRenderersFactory`, the Jellyfin FFmpeg audio decoder, the dialogue enhancer, and
the hardware-acceleration tiers are all bypassed. An MKV with E-AC3 audio that plays fine
over your HDMI cable may refuse to play when cast. This is a convenience feature for
TV-friendly files, not a replacement for the cable.

---

## Prompt 1 — discover DLNA renderers

> Read `data/network/DlnaRepository.kt`, `data/network/MediaServer.kt`,
> `data/network/MediaServerRepository.kt`, and `cast/MimeTypes.kt`.
>
> `DlnaRepository` currently discovers DLNA **MediaServers** so VibeOn can browse and play
> from them. I need the opposite direction too: discover DLNA **MediaRenderers** (TVs that
> can be pushed to), so VibeOn can cast a local file to my TV.
>
> Add renderer discovery. Keep the existing MediaServer discovery working and unchanged —
> add alongside it, don't refactor it into something generic unless that's clearly less code.
>
> Requirements:
> - SSDP `M-SEARCH` to `239.255.255.250:1900` with
>   `ST: urn:schemas-upnp-org:device:MediaRenderer:1`, `MAN: "ssdp:discover"`, `MX: 3`.
>   Send the probe 3 times ~250 ms apart — UDP multicast is lossy and TVs often ignore the
>   first one. CRLF line endings, trailing blank line.
> - Also listen for unsolicited `NOTIFY` / `ssdp:alive` announcements so a TV that wakes up
>   later appears without a rescan, and handle `ssdp:byebye` by removing the device.
> - Acquire a `WifiManager.MulticastLock` for the duration of discovery and release it after.
>   `CHANGE_WIFI_MULTICAST_STATE` is already in the manifest.
> - For each response, GET the `LOCATION` URL and parse the device description XML for:
>   `friendlyName`, `manufacturer`, `modelName`, `UDN`, and the `serviceList`.
> - From `serviceList`, extract the `controlURL` for
>   `urn:schemas-upnp-org:service:AVTransport:1` (required — skip the device if absent) and
>   `urn:schemas-upnp-org:service:RenderingControl:1` (optional, for volume).
> - **Resolve relative control URLs correctly:** use the `<URLBase>` element if present,
>   otherwise resolve against the LOCATION URL. Getting this wrong is the most common cause
>   of "device found but every command 404s".
> - Expose a model `DlnaRenderer(udn, friendlyName, modelName, manufacturer, address,
>   avTransportControlUrl, renderingControlUrl)` and a
>   `Flow<List<DlnaRenderer>>` that accumulates results and de-duplicates by UDN.
> - Use OkHttp for the description fetch (already a dependency). Short timeouts — 5s. Never
>   block the main thread; all of this on `Dispatchers.IO`.
> - Discovery must be startable and stoppable, and must stop when nothing is observing the
>   flow, so we aren't multicasting continuously in the background.
>
> Write a short note at the end on how I can verify discovery works via logcat before any UI
> exists.

---

## Prompt 2 — the SOAP control client

> Add `data/network/DlnaRendererController.kt` — a UPnP AVTransport control client that
> drives a `DlnaRenderer` discovered in the previous step. Use OkHttp.
>
> Every call is a SOAP 1.1 HTTP POST to the service's control URL with:
> - `Content-Type: text/xml; charset="utf-8"`
> - `SOAPACTION: "urn:schemas-upnp-org:service:AVTransport:1#<Action>"` (quoted — unquoted
>   is rejected by many renderers)
> - `InstanceID` of `0` on every action
>
> Implement these AVTransport actions: `SetAVTransportURI`, `Play` (Speed `1`), `Pause`,
> `Stop`, `Seek` (Unit `REL_TIME`, Target `hh:mm:ss`), `GetPositionInfo`,
> `GetTransportInfo`. And from RenderingControl, when that service exists:
> `SetVolume` and `GetVolume` (Channel `Master`).
>
> **Two things that make or break this — get them right:**
>
> 1. **`CurrentURIMetaData` must contain real DIDL-Lite**, not an empty string. Many TVs
>    (Hisense especially) accept `SetAVTransportURI` with empty metadata and then silently
>    play nothing. Build a `DIDL-Lite` document with a `<item>` carrying `<dc:title>`,
>    `<upnp:class>object.item.videoItem</upnp:class>`, and a `<res>` element whose
>    `protocolInfo` is
>    `http-get:*:<mimeType>:DLNA.ORG_OP=01;DLNA.ORG_FLAGS=01700000000000000000000000000000`,
>    with `size` and `duration` attributes. Derive `<mimeType>` from `cast/MimeTypes.kt`
>    rather than adding a second mapping. XML-escape the title. The whole DIDL document
>    then has to be XML-escaped again when embedded in the SOAP body — a common bug, so be
>    careful and add a comment where it happens.
>    `DLNA.ORG_OP=01` is what tells the TV byte-range seeking is available; without it some
>    TVs disable their own scrub bar.
> 2. **Parse SOAP faults properly.** On a non-2xx response, read the body, extract
>    `<errorCode>` and `<errorDescription>` from the UPnP fault detail, and surface that as a
>    typed error — not a generic IOException. 701 (transition not available), 714
>    (illegal MIME type) and 716 (resource not found) are the ones I'll actually hit, and I
>    need to see which.
>
> Also expose a `Flow` that polls `GetPositionInfo` + `GetTransportInfo` once per second
> while casting, for a progress bar and play/pause state, and stops polling when paused or
> stopped.
>
> Do not touch anything in `cast/` in this prompt.

---

## Prompt 3 — the menu item and the picker

> Wire DLNA casting into the UI.
>
> **1. The long-press sheet.** Read `ui/videos/VideoContextSheet.kt` and add a **"Cast to
> device"** item, following that file's existing item style exactly. Use
> `Icons.Default.Cast` from `material-icons-extended` (already a dependency). Place it
> directly above or below "Play" — not buried at the bottom. Hide the item entirely when
> there's no Wi-Fi connection.
>
> **2. A device picker.** New `ui/cast/CastDevicePickerSheet.kt`, a modal bottom sheet
> following the Material 3 Expressive conventions in `ui/theme/` and the sheet patterns
> already in `ui/videos/`. It lists, in one combined list:
> - Chromecast routes from the existing `cast/CastContextProvider` (so the Cast path I
>   already have is reachable from here too)
> - DLNA renderers from the new renderer discovery, labelled with `friendlyName` and
>   `modelName`
>
> States to handle: searching (spinner plus "Looking for devices…"), results, and empty
> ("No devices found" plus a "Search again" action). Start discovery when the sheet opens,
> stop it when it closes.
>
> **3. Serving the file.** A DLNA renderer fetches the video over HTTP from the phone, same
> as the Cast receiver does. Reuse `cast/LocalMediaHttpServer.kt` rather than starting a
> second server. Before wiring it up, **verify it handles HTTP `Range` requests** — if it
> doesn't, add that, because without range support the TV's seek bar won't work and some
> TVs refuse to start playback at all. Report what you found.
>
> **4. Casting.** On picking a DLNA renderer: start `LocalMediaHttpServer`, call
> `SetAVTransportURI` with the served URL and DIDL metadata, then `Play`. On picking a
> Chromecast device, use the existing Cast path unchanged.
>
> **5. A "Now casting" bar** pinned above the bottom navigation in `ui/MainScaffold.kt`
> while a DLNA cast is active: video title, device name, play/pause, ∓10s, a progress bar
> fed by the polling flow, volume if `RenderingControl` exists, and a stop button that
> sends `Stop` and shuts down the HTTP server.
>
> **6. Error surfacing.** If `SetAVTransportURI` or `Play` returns a UPnP fault, show a
> snackbar with the plain-English cause — "This TV can't play this file's format" for 714,
> "TV rejected the request" for 701 — not a raw error code. Then stop the server so we
> don't leave it running.
>
> Constraints:
> - Don't change the existing Chromecast behaviour or anything else in `cast/`.
> - Don't involve `ExoPlayer`, `VideoPlayerViewModel`, or the external-display path at all —
>   casting is a separate playback destination, and the local player must be untouched.
> - Subtitles are **out of scope** for this prompt. Don't wire up
>   `MkvSubtitleExtractor`/`SubtitleConversion` yet; DLNA subtitle delivery is renderer-
>   specific and deserves its own pass.

---

## If it doesn't work

In rough order of likelihood, and worth pasting to Claude Code as a follow-up:

1. **Nothing plays, no error** → empty or malformed `CurrentURIMetaData`. Log the exact SOAP
   body you sent and check the DIDL is double-escaped correctly.
2. **714 Illegal MIME type** → the `protocolInfo` MIME doesn't match what the TV accepts.
   Try `video/mp4` even for MKV; some TVs are stricter about the declared type than the
   actual bytes.
3. **Plays but can't seek** → `LocalMediaHttpServer` isn't honouring `Range`, or
   `DLNA.ORG_OP=01` is missing from `protocolInfo`.
4. **Found then lost** → `MulticastLock` not held, or discovery stopped when the sheet
   recomposed.
5. **Every command 404s** → relative `controlURL` resolved against the wrong base.

Hisense DLNA renderer implementations are well documented as unreliable, so budget for
some of this rather than assuming a clean first run.
