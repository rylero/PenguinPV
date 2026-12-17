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

package org.photonvision.vision.processes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.photonvision.common.LoadJNI;
import org.photonvision.common.configuration.ConfigProvider;
import org.photonvision.common.dataflow.networktables.NetworkTablesManager;
import org.photonvision.common.hardware.HardwareManager;
import org.photonvision.common.util.TestUtils;
import org.photonvision.simstream.LockstepRobot;
import org.photonvision.simstream.SimStreamResultLog;
import org.photonvision.simstream.SimStreamTestFrames;
import org.photonvision.simstream.SimStreamTestServer;
import org.photonvision.simstream.TargetingJni;
import org.photonvision.vision.camera.SimStreamCameraSetup;
import org.photonvision.vision.camera.SimStreamVisionSource;
import org.photonvision.vision.pipeline.AprilTagPipelineSettings;

/**
 * End-to-end (in-process) test of the sim stream lockstep: frames go over HTTP into a real
 * SimStreamVisionSource and VisionModule, results come back over NetworkTables and are read the way
 * photonlib reads them. Checks exact timestamp round-trips, tag detection and run-to-run
 * determinism.
 */
public class SimStreamLockstepTest {
    private static final int FRAME_COUNT = 40;
    private static List<byte[]> frames;

    @BeforeAll
    public static void init() {
        LoadJNI.loadLibraries();
        TargetingJni.loadOrSkip();
        ConfigProvider.getInstance().load();
        var conf = ConfigProvider.getInstance().getConfig();
        HardwareManager.initialize(conf.getHardwareConfig(), conf.getHardwareSettings());
        frames = SimStreamTestFrames.generate(TestUtils.getResourcesFolderPath(false), FRAME_COUNT);
    }

    /** Runs the whole sequence through a fresh camera; returns one formatted line per frame. */
    private static List<String> runOnce(String nickname, int detectorThreads, boolean micros)
            throws Exception {
        var lines = new ArrayList<String>();
        try (var server = new SimStreamTestServer(0)) {
            var conf =
                    SimStreamCameraSetup.createOrUpdate(
                            null,
                            new SimStreamCameraSetup.CameraSpec(nickname, server.url()),
                            SimStreamTestFrames.calibration());
            ((AprilTagPipelineSettings) conf.pipelineSettings.get(0)).threads = detectorThreads;

            var vmm = new VisionModuleManager();
            var module = vmm.addSource(new SimStreamVisionSource(conf));
            try (var robot =
                    new LockstepRobot(
                            NetworkTablesManager.getInstance().kRootTable, nickname, server)) {
                assertTrue(server.awaitClient(10, TimeUnit.SECONDS), "PV never connected");

                for (int i = 0; i < frames.size(); i++) {
                    long t = SimStreamTestFrames.captureTimeNanos(i);
                    var r = robot.step(frames.get(i), t, i, micros, Duration.ofSeconds(10));

                    // What photonlib's getTimestampSeconds() is built from: exactly robot time
                    assertEquals(t, r.metadata.captureTimestampNanos);
                    assertEquals(t / 1e9, r.getTimestampSeconds());
                    assertEquals(t, r.metadata.publishTimestampNanos);
                    assertEquals(i, r.metadata.sequenceID);
                    assertEquals(0, r.metadata.timeSinceLastPong);
                    lines.add(SimStreamResultLog.format(r));
                }
                assertTrue(
                        robot.strays().isEmpty(),
                        "Unexpected extra results: " + robot.strays().size());
            } finally {
                vmm.removeModule(module);
            }
        }
        return lines;
    }

    @Test
    public void lockstepRoundTripsTimestampsAndDetectsTags() throws Exception {
        var lines = runOnce("simstream_ns", 1, false);
        long framesWithTags = lines.stream().filter(l -> !l.contains(" n=0 ")).count();
        long multitag = lines.stream().filter(l -> !l.contains("multitag=none")).count();
        System.out.println(
                "Sim stream: "
                        + framesWithTags
                        + "/"
                        + lines.size()
                        + " frames with tags, "
                        + multitag
                        + " with multi-tag");
        System.out.println("First frame: " + lines.get(0));
        assertTrue(framesWithTags >= FRAME_COUNT * 3 / 4, "Too few frames with tags detected");
        assertTrue(lines.stream().anyMatch(l -> l.contains("best=(") && !l.contains("best=(0.0,")));
    }

    @Test
    public void microsecondHeaderRoundTrips() throws Exception {
        // runOnce asserts the exact round trip; captureTimeNanos is a whole number of us
        runOnce("simstream_us", 1, true);
    }

    @Test
    public void twoRunsAreIdentical() throws Exception {
        var a = runOnce("simstream_a", 1, false);
        var b = runOnce("simstream_b", 1, false);
        assertEquals(a.size(), b.size());
        for (int i = 0; i < a.size(); i++) {
            assertEquals(a.get(i), b.get(i), "Frame " + i + " differs between runs");
        }
    }

    @Test
    public void twoRunsAreIdenticalWithMultithreadedSettings() throws Exception {
        // The upstream default is 4 detector threads. Multithreaded detection orders detections
        // that share a tag ID differently from run to run (the stress-test image repeats IDs), so
        // robot-timebase frames are detected single-threaded regardless of this setting.
        var a = runOnce("simstream_mt_a", 4, false);
        var b = runOnce("simstream_mt_b", 4, false);
        assertEquals(a.size(), b.size());
        for (int i = 0; i < a.size(); i++) {
            assertEquals(a.get(i), b.get(i), "Frame " + i + " differs between runs");
        }
    }
}
