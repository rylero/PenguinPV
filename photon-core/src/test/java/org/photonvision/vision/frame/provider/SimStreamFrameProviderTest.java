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

package org.photonvision.vision.frame.provider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.core.Scalar;
import org.opencv.imgcodecs.Imgcodecs;
import org.photonvision.common.LoadJNI;
import org.photonvision.simstream.SimStreamTestServer;
import org.photonvision.vision.frame.Frame;
import org.photonvision.vision.frame.FrameStaticProperties;
import org.photonvision.vision.frame.FrameThresholdType;

public class SimStreamFrameProviderTest {
    @BeforeAll
    public static void init() {
        LoadJNI.loadLibraries();
    }

    /** A lossless 64x48 PNG whose every pixel is the given grey level. */
    private static byte[] greyPng(int level) {
        var m = new Mat(48, 64, CvType.CV_8UC3, new Scalar(level, level, level));
        var buf = new MatOfByte();
        Imgcodecs.imencode(".png", m, buf);
        m.release();
        var out = buf.toArray();
        buf.release();
        return out;
    }

    private static int greyLevel(Frame f) {
        return (int) f.colorImage.getMat().get(10, 10)[0];
    }

    private static SimStreamFrameProvider provider(String url) {
        var p =
                new SimStreamFrameProvider(
                        "test", url, (w, h) -> new FrameStaticProperties(w, h, 70, null));
        p.requestFrameThresholdType(FrameThresholdType.NONE);
        return p;
    }

    /** Polls until a non-empty frame arrives (the provider returns empty frames on timeout). */
    private static Frame nextFrame(SimStreamFrameProvider p, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            var f = p.get();
            if (!f.colorImage.getMat().empty()) return f;
            f.release();
        }
        throw new AssertionError("No frame within " + timeoutMs + " ms");
    }

    @Test
    public void robotTimeHeaders() {
        Map<String, String> h = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        assertNull(
                SimStreamFrameProvider.parseRobotTimeNanos(
                        new MultipartStreamReader.Part(h, null)));

        h.put("X-Robot-Capture-Time-Us", "1234567");
        assertEquals(
                1_234_567_000L,
                SimStreamFrameProvider.parseRobotTimeNanos(
                        new MultipartStreamReader.Part(h, null)));

        // The nanosecond header wins when both are present
        h.put("X-Robot-Capture-Time-Ns", "987654321");
        assertEquals(
                987_654_321L,
                SimStreamFrameProvider.parseRobotTimeNanos(
                        new MultipartStreamReader.Part(h, null)));

        h.put("X-Robot-Capture-Time-Ns", "12abc");
        assertThrows(
                NumberFormatException.class,
                () ->
                        SimStreamFrameProvider.parseRobotTimeNanos(
                                new MultipartStreamReader.Part(h, null)));
    }

    @Test
    public void simTimeFramesAreDeliveredInOrderWithoutDrops() throws Exception {
        int count = 3 * SimStreamFrameProvider.SIM_QUEUE_DEPTH + 5;
        try (var server = new SimStreamTestServer(0)) {
            var p = provider(server.url());
            try {
                assertTrue(server.awaitClient(10, TimeUnit.SECONDS));

                // Send everything as fast as possible from another thread; the provider must push
                // back (the sender blocks) rather than drop frames while we consume slowly.
                var sender =
                        new Thread(
                                () -> {
                                    try {
                                        for (int i = 0; i < count; i++) {
                                            server.sendFrame(
                                                    greyPng(i * 5),
                                                    "image/png",
                                                    1_000_000_000L + i * 20_000_000L,
                                                    i % 2 == 0, // alternate us / ns headers
                                                    100L + i);
                                        }
                                    } catch (Exception e) {
                                        throw new RuntimeException(e);
                                    }
                                });
                sender.start();

                for (int i = 0; i < count; i++) {
                    var f = nextFrame(p, 10_000);
                    try {
                        assertTrue(f.robotTimebase);
                        assertEquals(1_000_000_000L + i * 20_000_000L, f.timestampNanos);
                        assertEquals(100L + i, f.sequenceID);
                        assertEquals(i * 5, greyLevel(f));
                        assertEquals(64, f.frameStaticProperties.imageWidth);
                    } finally {
                        f.release();
                    }
                    if (i == 0) Thread.sleep(300); // let the queue fill and block the reader
                }
                sender.join(5000);
                assertFalse(sender.isAlive());
            } finally {
                p.release();
            }
        }
    }

    @Test
    public void wallClockFramesKeepOnlyTheLatest() throws Exception {
        try (var server = new SimStreamTestServer(0)) {
            var p = provider(server.url());
            try {
                assertTrue(server.awaitClient(10, TimeUnit.SECONDS));
                for (int i = 1; i <= 5; i++) {
                    server.sendFrame(greyPng(i * 10), "image/png", null, false, null);
                }
                Thread.sleep(500); // let the reader decode all five

                var f = nextFrame(p, 5000);
                try {
                    assertFalse(f.robotTimebase);
                    assertEquals(50, greyLevel(f)); // older frames were replaced
                } finally {
                    f.release();
                }
                // Nothing else pending
                var empty = p.get();
                assertTrue(empty.colorImage.getMat().empty());
                empty.release();
            } finally {
                p.release();
            }
        }
    }

    @Test
    public void undecodablePartsAreSkipped() throws Exception {
        try (var server = new SimStreamTestServer(0)) {
            var p = provider(server.url());
            try {
                assertTrue(server.awaitClient(10, TimeUnit.SECONDS));
                server.sendFrame(
                        "not an image".getBytes(StandardCharsets.US_ASCII),
                        "image/jpeg",
                        5_000L,
                        false,
                        1L);
                server.sendFrame(greyPng(77), "image/png", 6_000L, false, 2L);
                var f = nextFrame(p, 5000);
                try {
                    assertEquals(6_000L, f.timestampNanos);
                    assertEquals(77, greyLevel(f));
                } finally {
                    f.release();
                }
            } finally {
                p.release();
            }
        }
    }

    @Test
    public void emptyFramesAreNotPublished() {
        var p = provider("http://127.0.0.1:1/never");
        try {
            assertFalse(p.shouldPublishEmptyResults());
            assertTrue(p.isConnected()); // no wall-clock "waiting for camera" results either
        } finally {
            p.release();
        }
    }
}
