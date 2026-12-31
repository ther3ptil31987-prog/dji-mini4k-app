# Findings — what works, what doesn't

Worked out from captures of my own DJI Mini 4K + RC-N1C. "Confirmed" means seen
in my own recordings or flown; everything else is called out.

## Works

- **Rootless accessory link** without DJI Fly: registering DJI's accessory filter strings
  makes Android launch this app on controller plug-in; telemetry flows and the live view
  comes up.
- **Control-authority hand-over** via `03/80` ground-station open → telemetry shows
  `ctrlDev = APP`. Reversible with `03/80` close.
- **Virtual-stick flight** (`03/8e`): flown for real — the aircraft responds to the
  software sticks. Axis mapping (fwd/right/up/yaw at float offsets 1/5/9/13 relative to the
  nose) confirmed in flight.
- **Arming / takeoff / land** in software (`03/2a` over an advancing `03/da` counter), no
  DJI Fly and without the `11/xx` activation blocks.
- **Camera**: shutter / mode / video start-stop via the `02/xx` family; gimbal tilt via
  `04/0c`; gimbal attitude read via `04/05`. Still-photo and video confirmed; the pro
  exposure/colour *set* commands are ground/sim-tested, not yet flight-confirmed.
- **On-device detection + tracking** (NanoDet-Plus + image/colour tracker), flown as five
  short "follow" runs.

## Doesn't work / not available on this model

- **Native waypoint missions**: `03/82…8b` are silent. The aircraft has no waypoint-mission
  handler, so the app flies points itself.
- **ActiveTrack**: the Eye/vision read commands (`0a/96`, `0a/16`) to the vision device get
  no answer — no tracking handler, consistent with the hardware (no forward vision). The
  app's tracking is its own on-device vision instead.
- **SDK path**: the OSD reports drone type 107, which the DJI Mobile SDK v4 has no enum for;
  the model drops out before any capability query. This is why SDK-based apps can't fly it.
- **Modern virtual-stick authority** (`RequestJoystickControlAuth` / iLink protobuf) is not
  reachable here; `03/8e` is the legacy path, reached via the ground-station authority.

## The release gate

Before the aircraft is released once through DJI Fly, it is limited to ~30 m / ~50 m and
only accepts app control within ~20 m of home. All early control drop-outs happened
20–27 m out. Opening DJI Fly on the ground and confirming the zone notice clears it for
that power cycle; a battery swap brings the limit back. Once released, flights up to ~110 m
high and ~194 m out were stable, with no drop-outs. The app detects the gate and stays
inside it — it does not bypass it.

## Measured on the real hardware (Galaxy Tab A7, SM-T500)

- Stick command → aircraft reaction ≈ 0.05–0.10 s, plus ≈ 0.15–0.25 s of inertia.
- Live video 1280×720 @ ~30 fps, arriving ≈ 100 ms after telemetry.
- Detection (NanoDet-Plus 416×256, ONNX Runtime): 145–154 ms per frame on 2–4 cores;
  83–114 ms with XNNPACK on 4 cores. Frame copy 12–16 ms, decode 16–18 ms. 13–17 evaluated
  frames/s; detection on every 2nd frame, the image tracker bridges the gap. End-to-end
  (frame arrival → result) 125–165 ms.
- Ground telemetry run (motors off, 41.5 s): `03/43` at 10.0/s with no gaps, video 30/s,
  50 ms control tick (≤ 53 ms), USB write ≤ 0.9 ms.

## Weak spots / open questions

- Animals are detected poorly (short, flickery detections); the app pauses and asks rather
  than chase a bad box.
- Two very similar-looking people can be swapped for a few seconds; on re-appearance the
  app asks instead of silently switching target.
- No obstacle sensing at all — side / orbit / lead moves fly where the camera is not
  looking.
- Behaviour on a pulled cable or app crash mid-flight is not characterised — hence the
  "low and slow first" rule.
- Most automatic modes (orbit, quick-shots, mapping grids, oblique, gimbal-follow) are
  simulation/ground-tested only and have not been flown.
