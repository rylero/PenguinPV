/*
 * Copyright (C) Photon Vision.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.photonvision.simstream;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.photonvision.common.LoadJNI;
import org.photonvision.common.util.TestUtils;
import org.wpilib.networktables.NetworkTableInstance;

/**
 * Stand-in for the robot side of the sim stream protocol, for testing against the real PhotonVision
 * jar. Acts as the NT server, serves a deterministic AprilTag frame sequence over MJPEG with
 * robot-time headers, and runs the lockstep (send frame N, wait for its result).
 *
 * <p>With {@code --pv-jar}, launches the jar headless (fresh config dir per run), repeats for
 * {@code --runs} runs and checks that every run produced byte-identical results. Without it, prints
 * the command to start PhotonVision by hand and does one run.
 *
 * <p>Run via {@code ./gradlew :photon-core:runSimStreamHarness -PharnessArgs="..."}. See
 * docs/sim-stream-camera.md.
 */
public final class SimStreamLockstepHarness {
    private String camera = "simcam";
    private int port = 1350;
    private int frameCount = 60;
    private int runs = 1;
    private long timeoutMs = 15_000;
    private long connectTimeoutMs = 120_000;
    private String pvJar = null;
    private Path outDir = Path.of("build", "sim-stream-harness");

    public static void main(String[] args) throws Exception {
        var h = new SimStreamLockstepHarness();
        h.parse(args);
        System.exit(h.run());
    }

    private void parse(String[] args) {
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            String v = i + 1 < args.length ? args[i + 1] : null;
            switch (a) {
                case "--camera" -> camera = args[++i];
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--frames" -> frameCount = Integer.parseInt(args[++i]);
                case "--runs" -> runs = Integer.parseInt(args[++i]);
                case "--timeout-ms" -> timeoutMs = Long.parseLong(args[++i]);
                case "--connect-timeout-ms" -> connectTimeoutMs = Long.parseLong(args[++i]);
                case "--pv-jar" -> pvJar = args[++i];
                case "--out" -> outDir = Path.of(args[++i]);
                default -> throw new IllegalArgumentException("Unknown argument " + a + " " + v);
            }
        }
    }

    private List<String> pvArgs(String url) {
        return List.of(
                "--sim-camera",
                camera + "=" + url,
                "--sim-camera-calibration",
                camera + "=" + SimStreamTestFrames.COMPACT_CALIBRATION,
                "--nt-server",
                "127.0.0.1",
                "-n");
    }

    private int run() throws Exception {
        LoadJNI.loadLibraries();
        Files.createDirectories(outDir);
        var frames = SimStreamTestFrames.generate(findTestResources(), frameCount);
        System.out.println("Generated " + frames.size() + " frames");

        var inst = NetworkTableInstance.getDefault();
        inst.startServer(outDir.resolve("harness-nt.json").toString(), "127.0.0.1");

        List<List<String>> allRuns = new ArrayList<>();
        boolean ok = true;
        for (int run = 1; run <= runs; run++) {
            var lines = new ArrayList<String>();
            ok &= runOnce(inst, frames, run, lines);
            var log = outDir.resolve("run" + run + ".txt");
            Files.write(log, lines);
            System.out.println("Run " + run + ": wrote " + log.toAbsolutePath());
            allRuns.add(lines);
            if (!ok) break;
        }

        if (ok && allRuns.size() > 1) {
            for (int r = 1; r < allRuns.size(); r++) {
                var a = allRuns.get(0);
                var b = allRuns.get(r);
                for (int i = 0; i < Math.min(a.size(), b.size()); i++) {
                    if (!a.get(i).equals(b.get(i))) {
                        System.out.println(
                                "DETERMINISM FAILURE: run 1 and run "
                                        + (r + 1)
                                        + " differ at frame "
                                        + i
                                        + "\n  run 1: "
                                        + a.get(i)
                                        + "\n  run "
                                        + (r + 1)
                                        + ": "
                                        + b.get(i));
                        ok = false;
                        break;
                    }
                }
                if (a.size() != b.size()) ok = false;
            }
            if (ok) {
                System.out.println(
                        "DETERMINISM OK: "
                                + allRuns.size()
                                + " runs produced identical results for all "
                                + frames.size()
                                + " frames");
            }
        }

        inst.stopServer();
        return ok ? 0 : 1;
    }

    private boolean runOnce(
            NetworkTableInstance inst, List<byte[]> frames, int run, List<String> lines)
            throws Exception {
        Process pv = null;
        try (var server = new SimStreamTestServer(port);
                var robot = new LockstepRobot(inst.getTable("photonvision"), camera, server)) {
            if (pvJar != null) {
                pv = launchPv(server.url(), run);
            } else {
                System.out.println(
                        "Start PhotonVision now, e.g.:\n  java -jar photonvision.jar "
                                + String.join(" ", quoteAll(pvArgs(server.url()))));
            }

            System.out.println("Waiting for PhotonVision to open " + server.url() + " ...");
            if (!server.awaitClient(connectTimeoutMs, TimeUnit.MILLISECONDS)) {
                System.out.println("FAIL: PhotonVision never connected to the stream");
                return false;
            }
            long ntDeadline = System.currentTimeMillis() + connectTimeoutMs;
            while (inst.getConnections().length == 0) {
                if (System.currentTimeMillis() > ntDeadline) {
                    System.out.println("FAIL: PhotonVision never connected to NetworkTables");
                    return false;
                }
                Thread.sleep(50);
            }
            System.out.println("PhotonVision connected; running lockstep");
            // The NT server keeps the topic's last value, so a new subscriber can start with the
            // final result of an earlier session. A robot should ignore such results the same way.
            for (var stale : robot.discardPending()) {
                System.out.println(
                        "Ignoring result from before frame 0: seq="
                                + stale.metadata.sequenceID
                                + " capNs="
                                + stale.metadata.captureTimestampNanos);
            }

            int withTargets = 0;
            int multitag = 0;
            long start = System.nanoTime();
            for (int i = 0; i < frames.size(); i++) {
                long t = SimStreamTestFrames.captureTimeNanos(i);
                // Alternate header units to exercise both
                var r = robot.step(frames.get(i), t, i, i % 2 == 1, Duration.ofMillis(timeoutMs));
                if (r.metadata.captureTimestampNanos != t
                        || r.metadata.publishTimestampNanos != t
                        || r.metadata.sequenceID != i) {
                    System.out.println("FAIL: frame " + i + " metadata " + r.metadata);
                    return false;
                }
                if (r.hasTargets()) withTargets++;
                if (r.multitagResult.isPresent()) multitag++;
                lines.add(SimStreamResultLog.format(r));
            }
            double secs = (System.nanoTime() - start) / 1e9;
            System.out.printf(
                    "Run %d: %d frames in %.1fs (%.1f fps), %d with targets, %d with multi-tag,"
                            + " timestamps exact, %d stray results%n",
                    run,
                    frames.size(),
                    secs,
                    frames.size() / secs,
                    withTargets,
                    multitag,
                    robot.strays().size());
            return robot.strays().isEmpty();
        } finally {
            if (pv != null) {
                pv.destroy();
                if (!pv.waitFor(15, TimeUnit.SECONDS)) pv.destroyForcibly().waitFor();
            }
        }
    }

    private Process launchPv(String url, int run) throws Exception {
        var workDir = outDir.resolve("pv-run" + run).toAbsolutePath();
        if (Files.exists(workDir)) deleteRecursively(workDir);
        Files.createDirectories(workDir);

        var java = ProcessHandle.current().info().command().orElse("java");
        var cmd = new ArrayList<String>();
        cmd.add(java);
        cmd.add("-jar");
        cmd.add(Path.of(pvJar).toAbsolutePath().toString());
        cmd.addAll(pvArgs(url));
        System.out.println("Launching (in " + workDir + "): " + String.join(" ", quoteAll(cmd)));
        return new ProcessBuilder(cmd)
                .directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(workDir.resolve("photonvision-stdout.log").toFile())
                .start();
    }

    private static List<String> quoteAll(List<String> args) {
        return args.stream().map(a -> a.contains(" ") ? "\"" + a + "\"" : a).toList();
    }

    private static void deleteRecursively(Path p) throws Exception {
        try (var walk = Files.walk(p)) {
            walk.sorted((a, b) -> b.getNameCount() - a.getNameCount())
                    .map(Path::toFile)
                    .forEach(File::delete);
        }
    }

    private static Path findTestResources() {
        // Works from the repo root or a subproject dir
        for (var candidate :
                List.of(
                        Path.of("test-resources"),
                        Path.of("..", "test-resources"),
                        TestUtils.getResourcesFolderPath(false))) {
            if (Files.isDirectory(candidate.resolve("testimages"))) return candidate;
        }
        throw new IllegalStateException("Can't find test-resources");
    }
}
