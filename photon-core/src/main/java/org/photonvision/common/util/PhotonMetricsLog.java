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

package org.photonvision.common.util;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import org.photonvision.common.configuration.PathManager;
import org.photonvision.vision.pipeline.result.CVPipelineResult;
import org.wpilib.math.geometry.Transform3d;

/** Append-only JSONL of FPS / latency / pose for Jetson hillclimbs. */
public final class PhotonMetricsLog {
    private static final Object LOCK = new Object();
    private static BufferedWriter writer;
    private static boolean failed;
    private static long lastFlushMs;

    /** Grab+decode time for the current vision thread, in milliseconds. */
    public static final ThreadLocal<Double> lastGrabMs = ThreadLocal.withInitial(() -> 0.0);

    private PhotonMetricsLog() {}

    public static void sample(String camera, CVPipelineResult result) {
        if (result == null || (result.sequenceID & 7) != 0) {
            return;
        }
        int n = result.targets == null ? 0 : result.targets.size();
        double x = 0, y = 0, z = 0, yaw = 0;
        if (n > 0) {
            Transform3d pose = result.targets.get(0).getBestCameraToTarget3d();
            if (pose != null) {
                x = pose.getX();
                y = pose.getY();
                z = pose.getZ();
                yaw = pose.getRotation().getZ();
            }
        }
        String line =
                String.format(
                        Locale.US,
                        "{\"t\":%d,\"cam\":\"%s\",\"fps\":%.2f,\"lat_ms\":%.2f,\"proc_ms\":%.2f,\"grab_ms\":%.2f,\"n\":%d,\"x\":%.5f,\"y\":%.5f,\"z\":%.5f,\"yaw\":%.5f}%n",
                        System.currentTimeMillis(),
                        camera == null ? "" : camera.replace("\"", ""),
                        result.fps,
                        result.getLatencyMillis(),
                        result.getProcessingMillis(),
                        lastGrabMs.get(),
                        n,
                        x,
                        y,
                        z,
                        yaw);
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            if (failed) {
                return;
            }
            try {
                if (writer == null) {
                    Path dir = PathManager.getInstance().getConfigDir();
                    Files.createDirectories(dir);
                    writer =
                            Files.newBufferedWriter(
                                    dir.resolve("metrics.jsonl"),
                                    StandardOpenOption.CREATE,
                                    StandardOpenOption.APPEND);
                    lastFlushMs = now;
                }
                writer.write(line);
                if (now - lastFlushMs >= 250) {
                    writer.flush();
                    lastFlushMs = now;
                }
            } catch (IOException e) {
                failed = true;
            }
        }
    }
}
