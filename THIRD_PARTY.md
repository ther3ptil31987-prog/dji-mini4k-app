# Third-party components and sources

This project (GPL-3.0) bundles or depends on the following. Each is the property of its
authors and keeps its own license; all are GPL-compatible.

## Bundled in the repository

- **NanoDet-Plus** detection model — `app/assets/nanodet_416x256.onnx`
  Apache-2.0. Upstream: RangiLyu/nanodet. COCO classes. Exported to ONNX.

- **Leaflet** — `planner/leaflet/`
  BSD-2-Clause. © Volodymyr Agafonkin / Leaflet contributors. Upstream: leafletjs.com.
  Used by the standalone mission planner for map display.

## Fetched by `fetch-deps.sh` (not committed)

- **ONNX Runtime 1.22.0 for Android** — `app/lib/ort-klassen.jar`,
  `app/lib/arm64-v8a/libonnxruntime*.so`
  MIT. © Microsoft. Downloaded from Maven Central
  (`com.microsoft.onnxruntime:onnxruntime-android:1.22.0`). Runs the detector on-device.

## Protocol knowledge

- **dji-firmware-tools** (o-gs/dji-firmware-tools), GPL-3.0.
  The human-readable DUML opcode / command-set names in `tools/namen.json` and
  `app/assets/namen.json` come from that project's dissector tables. Opcode numbers and
  their short labels are treated here as factual protocol identifiers for interoperability;
  the dissector *code* is not included. Credit for the opcode map goes to that project.

## Data fetched at runtime (not bundled)

- **Elevation for "height above ground" (since 5.4):** Terrain Tiles in Terrarium format
  (Mapzen/Tilezen, hosted in the AWS Open Data registry, `elevation-tiles-prod`). Sources
  and required attributions: https://github.com/tilezen/joerd/blob/master/docs/attribution.md

## Not included on purpose

- No decompiled or extracted DJI Fly code, resources or assets (DJI's copyright).
- No signing keys, no captured flight recordings, no device serial numbers.

## Trademarks

"DJI", "Mini 4K", "RC-N1C" and related names are trademarks of their respective owner.
This project is unofficial and not affiliated with or endorsed by DJI. The names are used
only to describe what the software interoperates with.
