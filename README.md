# Mini4K Bridge — scripted control for the DJI Mini 4K (no SDK)

## Fork status

This fork tracks [swigggis/dji-mini4k-app](https://github.com/swigggis/dji-mini4k-app).
The [Android manifest](app/AndroidManifest.xml) identifies this snapshot as **5.4**
(version code 24). Building from `main` gives you the development version.

| Version | Test evidence reported by the upstream author |
| --- | --- |
| 5.2 | Latest stable version. Flight-tested on a Galaxy Tab A7. |
| 5.3 and 5.4 | Offline simulation and PC checks only. Device and flight tests are still pending. |

First-person accounts below refer to the upstream author. This fork has no independent
flight-test results for this update.

See the [build instructions](BUILD.md) and [first-flight checklist](docs/FIRST-FLIGHT.md).

## Overview

A self-built Android app that talks to a **DJI Mini 4K** through the **DJI RC-N1C**
controller over USB, without DJI's Mobile SDK and without the DJI Fly app. It adds the
features DJI never gave this model: a live map, waypoint-style photo missions
(orthophoto / oblique), on-device subject detection and tracking, quick-shots, a camera
tilt readout, and manual virtual-stick flight — all driven by the phone/tablet and sent
down the controller's cable.

![The app's live overlay composited onto a real aerial from the drone](docs/img/aerial_tracking.jpg)

<sub>*Illustration — the app's live overlay (on-device detection + telemetry) composited onto a
real aerial shot by the drone, to show the look. Houses are blurred and all image metadata is
stripped. Genuine, unretouched in-app screenshots are further down.*</sub>

The Mini 4K (like the Mini 2 SE, Flip and Neo) was left out of DJI's SDK, so Litchi,
Dronelink and friends cannot fly it. This project skips the SDK entirely and speaks DJI's
**DUML** protocol straight over the controller's USB/AOA link.

> This is a hobby interoperability project for **hardware I own**. It is **not affiliated
> with, endorsed by, or connected to DJI**. "DJI", "Mini 4K" and "RC-N1C" are trademarks of
> their respective owner, used here only to say what the code talks to.

---

## ⚠️ Safety and legal — read this first

This software flies a real aircraft. You are the pilot in command and you carry all
responsibility.

- **No obstacle sensing.** The Mini 4K has no obstacle sensors, so the app cannot see what
  it is about to hit. Keep the aircraft in sight and keep clear airspace around it.
- **You can always take over.** The physical sticks are never locked out. The moment you
  touch them, control snaps back to the controller. There is also a STOP and a LAND
  action. Keep a finger near the sticks during any automatic flight.
- **It does not remove DJI's limits.** Height, distance and no-fly-zone enforcement stay
  exactly as DJI set them in the aircraft. The app reads the drone's own limit and refuses
  to plan above it; it never patches geofencing, altitude or zone restrictions. (See
  "Mountain mode" below for the one app-side soft cap, which is off by default and does not
  touch the firmware limit.)
- **Flying is regulated.** In the EU the Open category ceiling is 120 m AGL, plus
  registration, no-fly zones and keep-your-distance rules; other countries differ. Checking
  that you may fly where and how you intend is **your** job, not the app's. Check the zone
  first (e.g. the dipul map in Germany).
- **Don't fly over people** and don't track uninvolved bystanders.
- **First flights low and slow.** If the cable is pulled or the app crashes mid-flight, the
  aircraft's behaviour is not characterised. Start low, start slow, over an open field.

Using this likely violates DJI's Terms of Service. Reverse engineering for
interoperability is generally permitted in the EU; your jurisdiction may differ. Use it on
your own aircraft, at your own risk.

---

## Status (be honest about what has actually flown)

**Stable: v5.2.** I have flown and tested all functions of 5.1 and 5.2 on my Galaxy Tab A7
(30 Dec 2026): manual virtual sticks, photo missions, the follow modes with the camera
tracking the subject, the short-video moves, the phone layout, the language pack and the
adjustable battery stop.

**Pre-releases, not flown:** everything new in 5.3 and 5.4 (listed below). I have not
started these builds on a device yet; they pass the offline simulation and the checks on
the PC, nothing more. `docs/FIRST-FLIGHT.md` is the procedure I use for taking new
functions into the air step by step.

**Known weak spots:** animals are detected poorly; two similar-looking people can be
swapped for a few seconds (the app pauses and asks instead of silently switching); in
"follow" close to the minimum distance the aircraft swings between approaching and backing
off every few seconds (I saw it in a flight log, not fixed yet); after switching back from
DJI Fly the live view stays black on some phones (see below); there is no obstacle
avoidance.

**Measured on the real hardware:** stick command → aircraft reaction ≈ 0.05–0.10 s, plus
≈ 0.15–0.25 s of inertia. Live video is 1280×720 at ~30 fps and arrives ≈ 100 ms after the
telemetry. On-device detection (NanoDet-Plus, ONNX Runtime) ≈ 83–114 ms per frame on a
Galaxy Tab A7; between detections a lightweight image tracker bridges the gap, giving
13–17 evaluated frames/s.

---

## How it works (short version)

The controller exposes a USB accessory link; the app registers for it using DJI's own
accessory filter strings, so Android offers **this** app (not DJI Fly) when the RC-N1C is
plugged in. Live H.264 video and DUML telemetry/commands share the one cable.

1. **Hand-over of control authority.** The app sends `03/80 OPEN_GROUND_STATION` (payload
   `01`). The flight controller acknowledges and the OSD telemetry then reports the app as
   the controlling device (`ctrlDev = APP`). `CLOSE_GROUND_STATION` (`02`) hands control
   back to the RC. This ground-station authority path is what the SDK-based apps never
   reach on this model — it is the key that makes everything else possible.
2. **Virtual sticks.** While the app holds authority it streams `03/8e` stick values
   (roll / pitch / yaw / throttle as float32). A link keepalive and, for arming, an
   advancing `03/da` counter keep the link alive.
3. **Physical sticks win.** While the app is flying, the drone ignores the RC sticks — so
   the app reads them itself and immediately releases authority the instant the pilot moves
   them.
4. **No native missions.** The Mini 4K does not accept waypoint-mission uploads
   (`03/82…8b` stay silent), so the app flies to every point itself with stick inputs,
   using an on-board position controller.

Full protocol notes are in [`docs/PROTOCOL.md`](docs/PROTOCOL.md); what works and what does
not is in [`docs/FINDINGS.md`](docs/FINDINGS.md).

## The release gate (important, and not a bypass)

Until the aircraft has been "released" once through DJI Fly, it stays limited to ~30 m
height and ~50 m distance and only accepts app control within ~20 m of the home point —
this was the cause of early "drone won't accept app control" drop-outs. Opening DJI Fly on
the ground, waiting for the camera image and confirming the flight-zone notice clears it;
it comes back after a battery swap. The app **detects** this state, stays inside the
limit, and sends you to DJI Fly — it does not defeat the gate. Once released, flights up to
110 m high and 194 m out were stable.

---

## Features

- Live camera view with a DJI-Fly-style overlay; live map that follows the aircraft; in
  mission mode the planned route is drawn on the map; a Sony-style white tilt strip in the
  image (gimbal pitch + bank line). All overlays individually toggleable.
- Manual virtual-stick flight (Cine / Default / Sport profiles).
- On-device detection + tracking (6 modes: follow, orbit, side, lead, fixed-bearing,
  turn-only), short-video moves, search patterns, and profiles.
- Photo missions planned on a map: **orthophoto** (one nadir photo per point) and
  **oblique** (four photos N/E/S/W per point), with a configurable transit tilt.
- Pro camera menu (ISO / shutter / exposure / colour) — the set commands are taken from
  DJI's own classes and are ground/sim-tested, not yet confirmed in flight.
- Camera tilt by command (`04/0c`, 0° / 45° / 90°).
- A "Measure" recorder button that logs everything but video, to tune the controllers
  against the real aircraft after a test flight.
- STOP (hover, pilot takes over) and LAND actions; wind watchdog.

### New in 5.4 (work in progress: PC-tested only, never started on a device)

Missions and planner
- **Video in every mission type** (area, building, circle, points, corridor), not only photos.
- **Per-waypoint height, speed and camera tilt**; a **point of interest** the camera keeps
  looking at while the route is flown; **rounded corners** with an adjustable radius.
- Two new mission types: **corridor** (roads, paths, lines) and **facade grid** (a vertical
  photo grid in front of a wall).
- **Height above ground**: waypoint heights follow the terrain instead of the home point.
  Uses public elevation tiles (grid 15–30 m, a few metres of error, no trees or buildings),
  loaded once and cached. Leave generous clearance.
- **Mission library** (up to 30 named missions), **KML and Litchi-CSV import/export**, and
  a **flight preview** in the planner.
- **Own geofence**: draw a polygon in the planner. Missions only start if they lie inside
  it, follow modes and sequences slide along its edge. The way home may cross it; manual
  flight is not limited by it.
- **Yellow circle for the limit without the DJI Fly release**: while the aircraft reports
  that the release is missing, the planner map and the live map show the radius around the
  home point in which it accepts the app, and the planner warns when a plan reaches beyond
  it. This only *shows* the aircraft's own limit; the release gate itself is unchanged.

Flying
- **Follow this device**: follows the tablet's or phone's own GPS instead of the image,
  keeps roughly 10 m or more of distance and stays above head height. Needs the location
  permission.
- **Spotlight**: you fly with the on-screen sticks, the app keeps yaw and camera on the
  tapped target.

Operation
- **Pre-flight check** (link, telemetry, GPS, home point, batteries, card, live view).
- **Flight log and "find the drone"**: flights with duration, height, distance, battery, and
  the last position the aircraft reported, kept across app restarts. Stays on the device.
- **Voice announcements** for battery, height, distance, target loss and the end of an
  automatic flight (needs a text-to-speech engine on the device).
- **Flight data next to a video**: subtitles (SRT) and a track (GPX) written while recording.
- **Feet and miles** for display and announcements.

Checks for 5.4, all on the PC: the full regression run ends with 0 safety violations (plus
22 known non-safety failures: oscillation, framing, one short-video move); the new tests
for missions, geofence, device follow and the units/announcements/log code pass; the
dictionary has no gaps in the six languages. Spotlight, text-to-speech, the location
prompt, the elevation download and the yellow circle can only be checked on a device and
have not been.

Planned but **not** built: digital zoom, downloading media from the card and resetting the
home point (each needs an own capture of the command first), a re-identification network,
a detector retrained on aerial images, gestures, and RTMP streaming (the aircraft's stream
has no key frames, so the device would have to re-encode).

### New since 5.0 (5.1 and 5.2 stable, 5.3 pre-release)

- **Video in waypoint missions (5.3)**: in the planner's "Points" mode choose Photos / Video /
  None. With Video the app switches the camera to video when the mission starts, begins
  recording at the first waypoint and stops at the last one (before the flight home) or
  as soon as the mission ends for any other reason. The aircraft flies through the points
  without stopping. A recording you started yourself is left alone. Built and checked on
  the PC only — **not yet run on a device or flown.**

- **Phone layout**: on phones the screen follows DJI Fly's arrangement — small flight data
  bottom-left next to the map, camera values bottom-right, all buttons in the black bars,
  STOP and LAND always in the same place. The tablet layout is unchanged.
- **Language pack**: German, English, Spanish, French, Italian, Portuguese
  (`app/assets/sprachen.txt`, switch under Info → Language; unknown device language falls
  back to English). The translations have **not** been reviewed by native speakers.
- **Battery stop for automatic flight is adjustable** (5–50 %, default 30 %), the return
  reserve from 5 %. This only concerns missions and tracking; the distance- and
  height-dependent return reserve still applies on top. Going below ~15 % leaves little
  margin in wind or far out — your call, your risk.
- **Tracking**: "the target suddenly looks different" now only asks you to re-tap when
  another object of the same kind was actually close by; a lone subject whose appearance
  drifts (light, pose, viewing angle) is simply re-learned.
- **Live view after switching back from DJI Fly — works on some devices only**: after DJI
  Fly the aircraft streamed H.265 with gradual refresh and no key frame at all in the session
  I logged, so a decoder has nothing clean to start from. The app now requests a key frame
  (`02/b3`) and starts decoding at the next parameter sets. With that the picture came back
  on my Galaxy Tab A7 (seen on the screen, no log of it yet). On my Redmi Note 11S it stays
  black: its MediaTek HEVC decoder delivered no picture at all (logged). A fix for such
  devices is open. Since 5.3 the app switches to Android's software HEVC decoder when the
  hardware decoder delivers nothing — an untested attempt. The source still carries
  diagnostic logging for it (`H265KOPF`, `VENC-GET`). Without DJI Fly in between (H.264) the live view works as before.

### Mountain mode (off by default)

Raises **only the app's own** soft ceiling for the manual + return-path case; it requires
an explicit "I take responsibility" confirmation, resets to off on every app start, and
shows a 120 m warning. It does **not** change the aircraft's firmware limit — the app still
reads that limit and tells you to change it in DJI Fly yourself if you really mean to.
Tracking and missions stay disabled in mountain mode.

---

## Screenshots

**Map mission planner — built into the app.** Draw an area for a photo grid (orthophoto or
oblique meander) or drop a point to orbit; the app then flies every waypoint itself, since the
Mini 4K accepts no native mission uploads. These are real, unretouched screenshots from the
tablet (map data © basemap.de / BKG, © OpenStreetMap; a random Berlin location is shown).

<table>
<tr>
<td width="50%"><img src="docs/img/planner_grid.png" alt="Area mapping-grid mission"><br><sub><em>Area → orthophoto grid. Line spacing is derived from the overlap and altitude you set — 96 photos, ~1.2 km, ~17 min here.</em></sub></td>
<td width="50%"><img src="docs/img/planner_circle.png" alt="Orbit mission"><br><sub><em>Point → orbit. The gimbal faces the centre and takes a photo at every step around the circle.</em></sub></td>
</tr>
</table>

**In-app menus** — flight profiles with a return-battery estimate, the camera menu, and the
radio page (with the root-only "refuse charging" option that spares the controller's battery,
and one-tap live-view streaming to VLC on the LAN). Real screenshots:

<table>
<tr>
<td width="33%"><img src="docs/img/menu_flight.png" alt="Flight settings menu"></td>
<td width="33%"><img src="docs/img/menu_camera.png" alt="Camera menu"></td>
<td width="33%"><img src="docs/img/menu_radio.png" alt="Radio and link settings menu"></td>
</tr>
</table>

**Live HUD** — a DJI-Fly-style overlay (status pill, flight data, home-radar, and a Sony-style
gimbal-tilt strip). Shown here composited onto a real aerial, to illustrate the look:

![Live HUD overlay on an aerial](docs/img/aerial_hud.jpg)

---

## Build and run

You build the APK yourself — see **[`BUILD.md`](BUILD.md)**. In short:

1. `./fetch-deps.sh` — downloads the official ONNX Runtime 1.22.0 Android runtime.
2. Point the build at a toolchain (JDK 17, Android SDK build-tools 34.0.0, platform
   android-33) and run `app/build.sh`. There is no Gradle; it is a plain
   aapt2 → javac → d8 → zipalign → apksigner pipeline.
3. Install on an Android device, plug in the RC-N1C, and Android will offer the app.

A prebuilt APK is attached to the GitHub **release** for convenience. It is **debug-signed**
— rebuild and sign it with your own key if you want to trust it.

Root is **not** required to fly: the accessory link is plain rootless AOA. The app only
uses root, if present, to auto-stop DJI Fly when it launches; without root you just close
DJI Fly yourself.

Hardware and the passive tap used during reverse engineering are described in
[`docs/WIRING.md`](docs/WIRING.md). The `tools/` folder holds the passive DUML analysis
scripts (codec, recorder, decoder) used to work the protocol out. `planner/` is a
standalone offline Leaflet map planner that exports a mission file.

---

## Repository layout

```
app/        Android app source (package de.mini4k.bruecke), no Gradle
planner/    standalone Leaflet mission planner (exports mission JSON)
tools/      passive DUML analysis tools (Python) + opcode name table
docs/       PROTOCOL, FINDINGS, WIRING, FIRST-FLIGHT
BUILD.md    toolchain + build instructions
fetch-deps.sh  downloads ONNX Runtime (MIT)
```

A note on language: this documentation is in English; the app's interface is written in
German and translated at display time (six languages, see above); the inline code comments
are in German (my language). The protocol itself is
documented in English in `docs/`.

## License and credits

Project code: **GPL-3.0** (see [`LICENSE`](LICENSE)) — anything you distribute that builds on
it must stay open under the same license. Third-party components and the sources of
the protocol knowledge are credited in [`THIRD_PARTY.md`](THIRD_PARTY.md) — notably the
ONNX Runtime (MIT), the NanoDet-Plus model (Apache-2.0), Leaflet (BSD-2), and the
`dji-firmware-tools` project, whose opcode table the human-readable names come from.
