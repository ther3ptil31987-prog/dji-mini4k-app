# Protocol notes (DJI Mini 4K over RC-N1C, DUML/USB)

These are interoperability findings worked out from recordings of my own
aircraft. Opcodes are written `cmdset/cmdid` in hex. Only things seen in my own
captures are treated as confirmed. Human-readable opcode names come from `dji-firmware-tools`
(see THIRD_PARTY.md).

## Transport

- The controller presents a **USB accessory** (AOA). The app opens it with
  `UsbManager.openAccessory` — no root needed. It registers DJI's own accessory filter
  strings (`manufacturer="DJI"`, models `com.dji.logiclink`, `com.dji.link`, `WM160`) so
  Android offers this app when the RC-N1C is plugged in.
- DUML frames and the live video share the one link. DUML framing is the standard
  `0x55` start, length, header CRC, payload, CRC — see `tools/duml.py` for a byte-exact
  codec, and `tools/mitschnitt.py` / `tools/auswerten.py` for capture and analysis.
- Device addresses used: app = `APP`, flight controller = `FC`, plus the RC/link block.

## Control authority — the key

The Mini 4K is excluded from DJI's Mobile SDK, so the normal virtual-stick path
(`RequestJoystickControlAuth` etc. over the modern iLink/protobuf layer) is unavailable.
The legacy **ground-station** path, however, is live in this firmware and hands authority
to the app:

- `03/80` **NavigationSwitch**: payload `01` = OPEN_GROUND_STATION → FC acks `00`, and the
  OSD's controlling-device field flips to `APP`. Payload `02` = CLOSE → back to `RC`.
- This is cleanly reversible and works with motors off on the bench.

Note: `03/8e` virtual-stick data on its own is **ignored** (authority stays with the RC)
until `03/80 OPEN` has been sent. With the ground station open, the FC accepts the stick
stream.

## Virtual sticks

- `03/8e` **FlycJoystick**: 17-byte payload = flag (1 byte) + roll + pitch + yaw + throttle,
  each float32 little-endian, relative to the nose. Offsets confirmed in flight.
- While the app streams sticks, the FC ignores the physical RC sticks. The app therefore
  reads the RC stick state from telemetry and releases authority the instant the pilot
  moves a stick (see `Wache.java`). This is the primary safety interlock.

## Link keepalive and arming

- Link keepalive: `00/00` ping and `00/01/01` to the link block, continuously.
- Arming needs an **advancing** `03/da` unlock keepalive. Subtype `0x0d` carries a
  monotonic counter; the app uses `SystemClock.elapsedRealtime()` (device uptime in ms) —
  only monotonicity matters, the absolute value does not. A `03/20` GPS message goes out
  ~1/s alongside.
- `03/2a` arm/takeoff: payload `01` → FC ack `00`, mode 41 → 11, motors on. `02` = land.
- The full DJI activation / authorization blocks (`11/15`, `11/43`, `11/4a`, `11/d1` plus
  a `00/32` activate-config) are **not needed** for arming and are **not** replayed by this
  project. In fact, sending that auto-init triggered a "may run simulator" state
  (`startFail` `0x13`), so the app deliberately does not send it.

## OSD telemetry — `03/43` (pushed ~10 Hz)

Byte offsets into the payload:

| offset | field | encoding |
|-------:|-------|----------|
| 0  | longitude | double, radians → degrees |
| 8  | latitude  | double, radians → degrees |
| 16 | height above home | i16 / 10 (m) |
| 18 | velocity north | i16 / 10 (m/s) |
| 20 | velocity east  | i16 / 10 (m/s) |
| 22 | velocity down  | i16 / 10 (m/s) |
| 24 | **aircraft pitch** | i16 / 10 (°) |
| 26 | **aircraft roll**  | i16 / 10 (°) |
| 28 | yaw / heading | i16 / 10 (°) |
| 30 | flight mode | byte & 0x7f |
| 32 | status word | bit 0x01 = in-simulation |
| 36 | satellites | byte |
| 52 | controlling device | 0=RC, 1=APP, 2=ONBOARD, 3=CAM |

Pitch@24 / roll@26 were verified against recordings: with the aircraft flat and the gimbal
swept via `04/05`, bytes 24/26 stayed constant (so they track the **airframe**, not the
gimbal); with the aircraft physically tilted and moved, both swung widely. This matches
DJI's OSD layout (vgx, vgy, vgz, pitch, roll, yaw).

## Gimbal, camera, home, battery

- Gimbal attitude: `04/05` (gimbal → app, ~10 Hz): pitch = i16/10 at offset 0 (negative =
  down), roll at 2, yaw at 4. Sign verified on the bench.
- Gimbal tilt command: `04/0c` (0° / 45° / 90°), confirmed from an own DJI-Fly capture;
  −90° reached on the bench.
- Home point: `03/44` (home lon/lat as doubles; a validity bit; also the current height
  limit and ground-release reason — see the release gate below).
- Battery percent: `0d/02`, byte 20.

## Missions are not accepted

Waypoint-mission uploads were tried on the real aircraft: `03/80` always answers, but
`03/82 / 83 / 84 / 85 / 86 / 8b` stay silent. The Mini 4K does not implement the
waypoint-mission handlers. Consequently the app does **not** rely on them; it flies each
planned point itself with `03/8e` using an on-board position controller (`Flieger.java`).

## The release gate (`03/44`)

Before the aircraft is "released" once through DJI Fly, `03/44` reports a ground-release
reason and a reduced height limit (~30 m), and the FC only accepts app control within
~20 m of the home point (≈50 m distance cap). The app reads this and stays inside it; it
does not patch or bypass the limit. Opening DJI Fly on the ground, waiting for the image,
and confirming the flight-zone notice clears the gate for that power cycle.

## Live video

Without DJI Fly running, the aircraft sends H.264 (not H.265) with no regular IDR frames.
The app prepends its own grey IDR so the decoder can start (`BildTeiler.java`,
`TsPacker.java`). After DJI Fly has run, the aircraft may switch to H.265 until power-cycled,
which can leave the app's view black — power-cycle the aircraft. `tools/video.py` decodes a
captured stream offline.
