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

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.core.MatOfInt;
import org.opencv.core.Point;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.imgproc.Imgproc;
import org.photonvision.vision.calibration.CameraCalibrationCoefficients;
import org.photonvision.vision.camera.SimStreamCameraSetup;

/**
 * A deterministic sequence of AprilTag frames for exercising the sim stream: a camera "pans" and
 * rolls across the 36h11 stress-test image, so tag count, positions and poses change per frame.
 */
public final class SimStreamTestFrames {
    public static final int WIDTH = 800;
    public static final int HEIGHT = 450;

    /** Pinhole calibration for the generated frames, in --sim-camera-calibration compact form. */
    public static final String COMPACT_CALIBRATION =
            WIDTH + "x" + HEIGHT + ":700,700," + (WIDTH / 2.0 - 0.5) + "," + (HEIGHT / 2.0 - 0.5);

    private SimStreamTestFrames() {}

    public static CameraCalibrationCoefficients calibration() {
        return SimStreamCameraSetup.parseCompactCalibration(COMPACT_CALIBRATION);
    }

    /** Robot capture time of frame i: 20ms robot loop starting at t=3s, in ns. */
    public static long captureTimeNanos(int i) {
        return 3_000_000_000L + i * 20_000_000L;
    }

    /**
     * Renders and JPEG-encodes the frame sequence. Requires OpenCV to be loaded.
     *
     * @param testResources The repo's test-resources folder
     */
    public static List<byte[]> generate(Path testResources, int count) {
        var src =
                Imgcodecs.imread(
                        testResources
                                .resolve("testimages/apriltag/36h11_stress_test.png")
                                .toString(),
                        Imgcodecs.IMREAD_COLOR);
        if (src.empty()) throw new IllegalStateException("Could not load stress test image");

        var frames = new ArrayList<byte[]>(count);
        var params = new MatOfInt(Imgcodecs.IMWRITE_JPEG_QUALITY, 95);
        for (int i = 0; i < count; i++) {
            double t = count > 1 ? (double) i / (count - 1) : 0;
            // Window centre sweeps across the image; zoom and roll change along the way
            double cx = 900 + t * (src.width() - 1800);
            double cy = src.height() / 2.0 + 120 * Math.sin(t * Math.PI * 2);
            double scale = 0.55 + 0.25 * Math.sin(t * Math.PI); // output px per source px
            double rollDeg = 12 * Math.sin(t * Math.PI * 3);

            // Map source (cx, cy) to the output centre, rotated and scaled
            Mat m = Imgproc.getRotationMatrix2D(new Point(cx, cy), rollDeg, scale);
            m.put(0, 2, m.get(0, 2)[0] + (WIDTH / 2.0 - cx));
            m.put(1, 2, m.get(1, 2)[0] + (HEIGHT / 2.0 - cy));

            var out = new Mat();
            Imgproc.warpAffine(
                    src,
                    out,
                    m,
                    new Size(WIDTH, HEIGHT),
                    Imgproc.INTER_LINEAR,
                    Core.BORDER_CONSTANT,
                    new Scalar(255, 255, 255));
            var buf = new MatOfByte();
            Imgcodecs.imencode(".jpg", out, buf, params);
            frames.add(buf.toArray());
            buf.release();
            out.release();
            m.release();
        }
        src.release();
        params.release();
        return frames;
    }
}
