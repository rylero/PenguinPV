# Sim stream camera: feeding robot-simulation frames to PhotonVision in lockstep

A `SimStream` camera reads its frames from an HTTP MJPEG stream instead of a device. It lets a
robot simulation render camera images (photonlib's `VideoSimUtil` / `PhotonCameraSim` raw
frames) and have the **real PhotonVision server** process them: the real detector, pipeline
config, calibration, field layout, serde and version checks, rather than photonlib's pose-math
simulation.

Frames that carry a robot timestamp are processed in **sim-time lockstep**: results are
deterministic and carry exactly the robot's timestamp, however fast or slow the computer is.

## Transport

- HTTP `GET` on the camera URL. Response: `200`, with
  `Content-Type: multipart/x-mixed-replace;boundary=<boundary>`. This is the same format as
  cscore's `MjpegServer`, so a plain MJPEG URL also works (in wall-clock mode, see below).
  A quoted boundary, or one with leading `--`, is accepted.
- Each part is one frame. Part headers:

  | Header | Required | Meaning |
  | --- | --- | --- |
  | `Content-Length` | recommended | Body length in bytes. Without it the body runs to the next `\r\n--<boundary>`. |
  | `Content-Type` | no | Ignored. The body is decoded with OpenCV `imdecode`, so **JPEG or PNG** both work. |
  | `X-Robot-Capture-Time-Ns` | for sim-time | int64, robot time in **nanoseconds** when the frame was captured. |
  | `X-Robot-Capture-Time-Us` | for sim-time | int64, the same in **microseconds** (PV multiplies by 1000). `-Ns` wins if both are sent. |
  | `X-Frame-Seq` | recommended | int64, frame sequence number, increasing by 1 per frame. |

  Header names are case-insensitive. A part with a malformed header or an undecodable body is
  logged and skipped. That drops a frame, so a lockstepped robot will time out on it, loudly.
- One connection at a time. PV connects on startup and reconnects every 250 ms if the stream is
  down or ends. There is no read timeout, so the robot may pause between frames (breakpoints,
  slow steps) for as long as it likes.

**Use `-Ns` with WPILib 2027.** Robot time in 2027 is `RobotController.getTime()` (nanoseconds,
int64), and `Timer.getTimestamp()` is `getTime() / 1e9`. The `-Us` header exists for robots that
keep time in microseconds.

## Sim-time mode (a capture-time header is present)

For each such frame PhotonVision:

1. **Uses the robot's timestamp as the capture time, exactly.** No time sync offset is applied.
   The published `PhotonPipelineMetadata` has
   - `captureTimestampNanos` = the header value (µs × 1000 for `-Us`);
   - `publishTimestampNanos` = `captureTimestampNanos` (latency reads as 0);
   - `sequenceID` = `X-Frame-Seq` (PV's own frame counter if absent);
   - `timeSinceLastPong` = 0, so photonlib's "not connected to the TimeSyncServer" alert stays
     quiet.
2. **Processes every frame, in order.** Nothing is dropped or skipped, and the latest frame does
   not win. At most 4 decoded frames are buffered. After that PV stops reading the socket, which
   blocks the sender (TCP backpressure) instead of dropping frames. Frames also aren't dropped
   when the pipeline changes while a frame is being grabbed (wall-clock mode does drop them).
3. **Ignores wall-clock pacing.** The camera's FPS limit is not applied. When the queue is empty
   no "empty" results are published, so idling produces no results nobody asked for.
4. **Runs deterministically.** AprilTag detection runs single-threaded for these frames,
   whatever the pipeline's `threads` setting (the saved setting is left alone). Multithreaded
   detection returned detections that share a tag ID in a different order from run to run (see
   [Determinism](#determinism)).
5. **Answers every frame.** If the camera is *disabled* (NT `enabled = false`), PV still publishes
   an empty result carrying the frame's timestamp, so the robot doesn't stall.
6. **Flushes NetworkTables after each result**, so it goes out immediately rather than on the next
   periodic NT update.

The result's resolution is the frame's resolution. The camera's single video mode follows the
stream, and the calibration whose resolution matches the frames is used. Without one, 3D/solvePNP
and multi-tag results are missing and PV logs a warning.

Not covered: if a pipeline throws on a frame, PV logs the exception and publishes nothing for that
frame, so the robot times out. Check the PhotonVision log.

## Wall-clock mode (no capture-time header)

This is ordinary MJPEG camera behaviour. A frame is timestamped with PV's `wpi::nt::Now()` when it
arrives and goes through the normal time sync conversion. Only the newest pending frame is kept,
and the FPS limit applies. Any MJPEG URL works this way.

## What the robot sees (photonlib 2027)

photonlib's `PhotonCamera` subscribes to `/photonvision/<camera nickname>/rawBytes` with
`SEND_ALL` and `pollStorage(20)`, and returns the deserialized `PhotonPipelineResult`s from
`getAllUnreadResults()` with no timestamp adjustment. Then:

```java
result.metadata.captureTimestampNanos  == the X-Robot-Capture-Time-Ns you sent   // exactly
result.getTimestampSeconds()           == captureTimestampNanos / 1e9           // exactly
// so, if you sent RobotController.getTime() at capture:
result.getTimestampSeconds()           == Timer.getTimestamp() at capture        // bit-for-bit
result.metadata.getLatencyMillis()     == 0
result.metadata.getSequenceID()        == the X-Frame-Seq you sent
```

`PhotonPoseEstimator` uses `getTimestampSeconds()`, so pose estimates are stamped with the
capture time. **Compare timestamps as `long` nanoseconds**, not doubles: `-Us` values become
`us * 1000` ns, so `getTimestampSeconds()` is `(us*1000)/1e9`, which may not be bit-identical to
`us/1e6`.

## Robot lockstep protocol

One frame in flight:

1. Render frame N at robot time `t` (ns).
2. Send it as one part with `X-Robot-Capture-Time-Ns: t` and `X-Frame-Seq: N`.
3. Block until a result with `captureTimestampNanos == t` arrives on NT, with a wall-clock timeout
   (e.g. 10–15 s). On timeout, fail loudly (name the frame, `t`, and point at the PV log).
4. Continue the simulation (step robot time, run robot code, which reads results normally).

PhotonVision needs no wall time to pass for this to work. Wall time only paces stream
reconnects and NT's own network flushing.

Implementation notes for the robot side:

- **Wait on a dedicated subscriber** to `/photonvision/<nickname>/rawBytes`, with the same options
  as photonlib (see `LockstepRobot.java`). Don't drain the `PhotonCamera` your robot code uses.
  ntcore hands an incoming value to every local subscriber of the topic at once, so once the
  waiter sees result N, `camera.getAllUnreadResults()` will return it too.
- **Don't let photonlib's simulation publish to the same camera name.**
  `VisionSystemSim.update()` → `PhotonCameraSim.submitProcessedFrame()` writes
  `/photonvision/<name>/rawBytes`, the same topic PV publishes on. Give the `PhotonCameraSim`
  used for *rendering* its own `PhotonCamera` name (e.g. `front-render`), or skip
  `submitProcessedFrame`, and point robot code at PV's nickname.
- Raw frames come from `PhotonCameraSim.enableRawStream(true)` and `getVideoSimFrameRaw()` (an
  OpenCV `Mat`, BGR). Encode it with `Imgcodecs.imencode(".jpg" | ".png", ...)`. Both encodings
  are deterministic. PNG is lossless, while JPEG (quality ~90–95) is smaller and faster.
- Before sending frame 0, drain and ignore whatever the waiter's subscriber already holds. A new
  NT subscriber receives the topic's current value, which can be the last result of an earlier
  PhotonVision session.
- After that, ignore results whose capture time isn't the one you're waiting for (none are
  expected), and log them.
- NAPA's tracking uses previous frames. That works because frames arrive in order with none
  dropped. Restarting the robot without restarting PV continues NAPA's state from the last run,
  so for reproducible runs, restart PV (or start from a fresh config dir) with the robot.

## Launching PhotonVision headless with a sim camera

```sh
cd <dedicated sim folder>            # PV keeps its config in ./photonvision_config/
java -jar photonvision-<version>-<platform>.jar \
  --sim-camera front=http://127.0.0.1:1350/stream.mjpg \
  --sim-camera-calibration front=1280x800:906.7,906.7,639.5,399.5:0,0,0,0,0,0,0,0 \
  --field-layout field.json \
  --nt-server 127.0.0.1 \
  -n
```

| Flag | Meaning |
| --- | --- |
| `--sim-camera <nickname>=<url>` | Repeatable. Creates camera config `<nickname>` (unique name = nickname = the NT camera name) if missing, or updates its URL and re-enables it. A new camera gets an AprilTag 36h11, 6.5 in, 3D + multi-tag pipeline using the default detector (NAPA on `penguin/main`). An existing one keeps its pipelines, so UI edits persist in the config folder. Refuses to take over a non-sim camera with the same name. |
| `--sim-camera-calibration <nickname>=<cal>` | Repeatable. `<cal>` is either PV's calibration JSON (`*.json`, as exported from the UI) or the compact form `<w>x<h>:<fx>,<fy>,<cx>,<cy>[:<d0>,<d1>,...]` (OpenCV distortion order, ≥ 4 coefficients, zero if omitted). It replaces any calibration at that resolution. Feed it `SimCameraProperties.getIntrinsics()` / `getDistCoeffs()` (8 coefficients) and the resolution you render at. |
| `--field-layout <path>` | AprilTag field layout to use (WPILib `Field` JSON, the same format the UI uploads, e.g. `Field.loadField(...).getJson()`). Without it PV uses its saved layout (WPILib's default field on a fresh config). The robot can also publish the JSON to NT topic `/photonvision/field_layout`, but that is asynchronous; use the flag for reproducible runs. |
| `--nt-server <address>` | NT server to connect to, instead of the saved team number. Use `127.0.0.1` for a local robot sim. |
| `-n` | Don't let PV manage the host's network settings. |

The config folder is `<working directory>/photonvision_config/` (SQLite + logs). Start from an
empty folder for a clean, reproducible configuration. A camera created by `--sim-camera` is
written there and reused next time. Typos in these flags make PV exit with code 1 at startup.

Ports: PV serves its web UI on 5800 and its own camera streams on 1181 and up (two per camera),
and uses 5810 for NT/time sync. Serve the robot's stream elsewhere (the examples use 1350).

## Determinism

Checked by:

- `SimStreamLockstepTest` (photon-core): in process, over HTTP and NT. Two fresh cameras run the
  same 40-frame AprilTag sequence (a camera panning and rolling across the 36h11 stress-test image:
  dozens of tags per frame, multi-tag on every frame). The formatted results (every target field,
  corners, best/alt poses, multi-tag, metadata; doubles at full precision) must be identical. It
  also checks the exact timestamp round trip for both header units.
- `SimStreamLockstepHarness` against the real jar, launching PV fresh for each run:

  ```sh
  ./gradlew :photon-server:shadowJar
  ./gradlew :photon-core:runSimStreamHarness \
      -PharnessArgs="--pv-jar photon-server/build/libs/<jar> --runs 2 --frames 60"
  ```

  Build notes:
  - Skipping the UI with `-x buildAndCopyUI` works only if
    `photon-server/src/main/resources/web/index.html` exists (any placeholder; it is gitignored).
    Otherwise the server exits at startup.
  - On Windows and macOS the jar contains `photontargetingJNI` only if photon-targeting's host
    component zip is built in the same Gradle invocation. Add e.g.
    `:photon-targeting:_GROUP_org_photonvision_photontargeting_ID_photontargeting-cpp_CLS-windowsx86-64`.
    CI gets it through `photon-targeting:build`. Without it, PV dies when it creates the time
    sync client.

  It prints `DETERMINISM OK` or the first differing frame, and writes the per-frame results to
  `build/sim-stream-harness/run<N>.txt` and PV's output to `.../pv-run<N>/`. Without `--pv-jar`
  it prints the PV command line for you to run by hand.

Result (2026-12-17, Windows, WPILib 2027.0.0-alpha-8, upstream AprilTag pipeline): two fresh
launches of the real jar, 60 frames each, gave byte-identical result logs (same SHA-256). Every
frame had targets and a multi-tag result, capture and publish timestamps matched exactly, and
there were no stray results. Throughput was about 22–26 lockstep frames/s at 800x450, with
dozens of tags per frame.

With NAPA (2026-12-17, on `penguin/main`, NAPA as the default AprilTag algorithm, preset
`Track32_16`, WPILib 2027.0.0-alpha-7): two batches of 3 fresh jar launches, 60 frames each. All 6
result logs were byte-identical. Every frame had targets and 59/60 had a multi-tag result. Capture
and publish timestamps matched exactly. Throughput was about 35–44 lockstep frames/s. NAPA's
tracking crops carry state between frames, and in-order, drop-free delivery keeps that
reproducible. In one earlier run the harness's waiter received a single result that matched no
frame. It didn't recur in 6 later runs, and the harness now drains results received before
frame 0 and logs any stray.

Not covered by determinism: the tag exposure assistant (`tagExposureAssistant`) holds its ROIs
for 2 s of *wall* time. It feeds only the exposure reading shown in the UI, never NT results, targets or poses.

Finding: with the upstream default of 4 detector threads, two runs gave the same detections with
the same values (and the same multi-tag result), but **detections sharing a tag ID came out in a
different order**. With 1 thread, runs were identical. Hence single-threaded detection for
sim-time frames. A real field has unique tag IDs, but the order isn't guaranteed even then.

## Code map

- `PVCameraInfo.PVSimStreamCameraInfo`, `CameraType.SimStream`: config type. The URL is `path`.
- `SimStreamVisionSource`: source and settables (the resolution follows the stream).
- `SimStreamFrameProvider` + `MultipartStreamReader`: HTTP/multipart reader, sim-time queue.
- `Frame.robotTimebase` → `CVPipelineResult.isCaptureTimestampRobotTime()` →
  `NTDataPublisher`: no time sync offset, publish == capture.
- `VisionRunner`: no FPS limit, no drop on pipeline switch, an answer when disabled, no idle
  results.
- `CVPipeline.deterministicMode` → `AprilTagPipeline`: single-threaded detection.
- `SimStreamCameraSetup` + `Main` flags: headless configuration.
- Tests and reference sender: `photon-core/src/test/java/org/photonvision/simstream/`.
