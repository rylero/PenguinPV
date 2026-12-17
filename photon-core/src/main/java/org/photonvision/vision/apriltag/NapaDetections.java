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

package org.photonvision.vision.apriltag;

import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.imgproc.Imgproc;
import org.wpilib.vision.apriltag.AprilTagDetection;

/**
 * Convert NAPA observations into WPILib {@link AprilTagDetection}s.
 *
 * <p>NAPA uses OpenCV corner order and pixel-centre coordinates. Upstream AprilTag / WPILib use
 * {@code p[0]..p[3]} order and put (0, 0) at the top-left corner of the top-left pixel, so each
 * axis is 0.5 px larger.
 */
public final class NapaDetections {
    private NapaDetections() {}

    /**
     * NAPA OpenCV order is upstream {@code p[1], p[0], p[3], p[2]}. Adding 0.5 moves pixel-centre
     * coordinates onto AprilTag's top-left-of-pixel convention.
     */
    public static double[] toUpstreamCorners(double[] opencvPixelCentre) {
        double[] out = new double[8];
        // p0 <- OpenCV[1], p1 <- OpenCV[0], p2 <- OpenCV[3], p3 <- OpenCV[2]
        copyCorner(opencvPixelCentre, 1, out, 0);
        copyCorner(opencvPixelCentre, 0, out, 1);
        copyCorner(opencvPixelCentre, 3, out, 2);
        copyCorner(opencvPixelCentre, 2, out, 3);
        return out;
    }

    private static void copyCorner(double[] src, int srcIdx, double[] dst, int dstIdx) {
        dst[dstIdx * 2] = src[srcIdx * 2] + 0.5;
        dst[dstIdx * 2 + 1] = src[srcIdx * 2 + 1] + 0.5;
    }

    public static double[] centerFromCorners(double[] corners) {
        // Diagonal intersection of p0-p2 and p1-p3, which is H @ (0,0) for a tag square.
        double x0 = corners[0];
        double y0 = corners[1];
        double x1 = corners[2];
        double y1 = corners[3];
        double x2 = corners[4];
        double y2 = corners[5];
        double x3 = corners[6];
        double y3 = corners[7];
        double den = (x0 - x2) * (y1 - y3) - (y0 - y2) * (x1 - x3);
        if (Math.abs(den) < 1e-9) {
            return new double[] {(x0 + x1 + x2 + x3) * 0.25, (y0 + y1 + y2 + y3) * 0.25};
        }
        double t = ((x0 - x1) * (y1 - y3) - (y0 - y1) * (x1 - x3)) / den;
        return new double[] {x0 + t * (x2 - x0), y0 + t * (y2 - y0)};
    }

    public static AprilTagDetection toAprilTagDetection(String family, NapaObservation obs) {
        double[] corners = toUpstreamCorners(obs.corners());
        double[] center = centerFromCorners(corners);
        double[] homography = homographyFromCorners(corners);
        return new AprilTagDetection(
                family,
                obs.id(),
                obs.hamming(),
                obs.decisionMargin(),
                homography,
                center[0],
                center[1],
                corners);
    }

    /**
     * Upstream AprilTag projects p[0..3] from tag coordinates (-1, 1), (1, 1), (1, -1), (-1, -1).
     * Pairing them any other way mirrors H, and WPILib's pose solver then lands on the reflected
     * solution behind the camera.
     */
    static double[] homographyFromCorners(double[] upstreamCorners) {
        MatOfPoint2f src =
                new MatOfPoint2f(
                        new Point(-1, 1), new Point(1, 1), new Point(1, -1), new Point(-1, -1));
        MatOfPoint2f dst =
                new MatOfPoint2f(
                        new Point(upstreamCorners[0], upstreamCorners[1]),
                        new Point(upstreamCorners[2], upstreamCorners[3]),
                        new Point(upstreamCorners[4], upstreamCorners[5]),
                        new Point(upstreamCorners[6], upstreamCorners[7]));
        Mat h = Imgproc.getPerspectiveTransform(src, dst);
        double[] data = new double[9];
        h.get(0, 0, data);
        h.release();
        src.release();
        dst.release();
        return data;
    }
}
