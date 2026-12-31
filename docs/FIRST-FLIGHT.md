# First-flight checklist

Take the automatic features into the air **one step at a time**. Only start a step once the
previous one ran without surprises. On anything unexpected: **STOP**, then fly on with the
sticks. I have flown and tested all functions of 5.1 and 5.2 (30 Dec 2026, Galaxy Tab A7).
Everything added in 5.3 and 5.4 is simulation-tested only: I use this checklist for those,
and for any first flight on a new device or after a larger update.

## Before every flight, and after every battery swap: the release

Without the release the aircraft only flies ~30 m high and ~50 m out, and only accepts this
app within ~20 m of the home point. This was the cause of "drone won't accept app control".

- [ ] Aircraft on the ground, powered, motors off. Top-left shows "Not released: 30 m /
      50 m"? Tap it and "Open DJI Fly".
- [ ] Be signed in to DJI Fly, wait for the camera image, read and confirm the flight-zone
      notice.
- [ ] Switch back to this app. **Do not power off the aircraft or swap the battery** — that
      drops the release.
- [ ] Top-left now shows "Ready". "Limit in the aircraft" shows 120 m instead of 30 m.
- [ ] Whether you may fly there is **not** the app's call — check the zone first (e.g. dipul
      in Germany).

## 0. On the ground, no propellers (10 min)

- [ ] Live image is up. If it stays black after DJI Fly, switch to DJI Fly and back; a
      power-cycle of the aircraft also helps (but drops the release).
- [ ] Connect controller, aircraft and tablet. Info: "stick message" reads **yes**. If it
      reads **no**, moving the RC sticks will **not** abort an automatic flight — then use
      only STOP and do not go past step 2.
- [ ] Check the gimbal-tilt readout while turning the wheel: downward must make the number
      **larger**; level ≈ 0°. Otherwise set the tilt by hand.
- [ ] Tap Follow and walk in front of the camera: the box and number stay on you.
- [ ] Detection on, a person walks back and forth, tap "Follow" but **do not start** — the
      camera must not move yet. (Image latency is measured and set: ~100 ms.)

## 1. In the air, detect only

- [ ] Open field, ≥ 50 m clear in every direction (no trees, lines, people). Wind ≤ 4 Bft,
      battery > 70 %, ≥ 10 satellites.
- [ ] Fly manually to 6 m height, 12 m from a person (not you — you fly). Camera ~25° down.
- [ ] Detection on, tap the target, **do not** press Follow. Watch 2 minutes: box holds,
      shown state is right.

## 2. Turn only

- [ ] Mode "turn only", start (hold). The person walks a slow arc. The aircraft must stay
      put and turn the **right** way.
- [ ] **Camera-follow:** person walks toward the aircraft and back; the camera must tilt
      with them, keeping them roughly centred. If it tilts the wrong way or swings: STOP,
      turn "camera follow" off.
- [ ] Turn the RC wheel: it must respond instantly. ~2 s after releasing, the app re-points
      the camera at the person.
- [ ] Try STOP. Then restart and nudge an RC stick: both must end it immediately.
- [ ] Person steps behind an obstacle: the aircraft stops turning, shows "searching".

## 3. Slow follow

- [ ] Profile "pedestrian": top speed **2 m/s**, distance-to-home **50 m**, min distance
      **8 m**, stand-off 15 m.
- [ ] Mode "follow"; the person walks straight, stops, turns off. Finger stays over STOP.
- [ ] Check: shown distance matches reality; the aircraft brakes gently and never comes
      closer than 8 m.

## 4. Then the single modes

- [ ] Speed to 4 m/s, then side / orbit / fixed-bearing / lead.
- [ ] Rocket, panorama, then short-videos (15 m), time-lapse, search over a small area
      (20 × 20 m) at 10 m, return path.
- [ ] **Tap "Measure" before each start** (button turns red). If the aircraft behaves oddly,
      tap again (sets a marker). Tap after landing to end and save.
- [ ] Before "return path", check the **return height** (default 100 m): if the image drops
      out, the aircraft climbs vertically to that height — the space above must be clear.

## 5. Mapping mission (orthophoto, oblique)

- [ ] On the field: Mission → plan on map → area → **orthophoto**, ~30 × 30 m, 30 m height,
      3 m/s, then "hover". "Transit distance to mission" 100 m.
- [ ] Tap "Measure", climb to 5 m, then "fly mission". Finger over STOP.
- [ ] Check: en route the camera looks slightly down (−10°), nadir at the point, then the
      photo. After the last point it hovers.
- [ ] STOP mid-mission: camera to −10°, aircraft stops. "Resume" continues from the same
      point.
- [ ] Then **oblique** at −45° with only 2–4 points: at each it turns four times by 90° and
      takes one photo each; it must not drift.
- [ ] Review photos on a computer: sharp, right bearing, right count (ortho 1, oblique 4 per
      point).
- [ ] Longer transits only afterwards and in steps. Height counts from the home point: over
      rising ground the aircraft flies lower above the terrain. Keep it in sight.

## Good to know

- If the aircraft stops although the target moves on, the reason is shown in yellow (e.g.
  "Not released: only 16 m around home" or "Limit reached: 150 m around home").
- "Wind too strong": descend, fly home into the wind. No automatic flight from 5 Bft.
- Mountain mode only when needed: tracking and missions stay disabled there, only manual
  flight and the return path work.
- The aircraft sees **no obstacles**. Side, orbit and lead fly where the camera isn't
  looking.
- If the cable is pulled or the app crashes, the aircraft's behaviour is unknown — so start
  low and slow.
- Don't fly over people; don't track uninvolved bystanders; keep the aircraft in sight.
- After the flight: save the log before the app restarts.
