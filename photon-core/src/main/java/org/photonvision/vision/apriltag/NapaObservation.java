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

/**
 * One NAPA detection in full-frame pixel-centre coordinates, OpenCV corner order.
 *
 * <p>NAPA reports OpenCV's AprilTag order ({@code p[1], p[0], p[3], p[2]} of upstream AprilTag)
 * with the centre of the top-left pixel at (0, 0).
 */
public record NapaObservation(int id, int hamming, float decisionMargin, double[] corners) {
    public NapaObservation {
        corners = corners.clone();
    }

    public NapaObservation offset(double dx, double dy) {
        double[] shifted = corners.clone();
        for (int i = 0; i < 4; i++) {
            shifted[i * 2] += dx;
            shifted[i * 2 + 1] += dy;
        }
        return new NapaObservation(id, hamming, decisionMargin, shifted);
    }

    /** Side length of the axis-aligned box around the black square, in pixels. */
    public double tagSizePx() {
        double minX = corners[0];
        double maxX = corners[0];
        double minY = corners[1];
        double maxY = corners[1];
        for (int i = 1; i < 4; i++) {
            minX = Math.min(minX, corners[i * 2]);
            maxX = Math.max(maxX, corners[i * 2]);
            minY = Math.min(minY, corners[i * 2 + 1]);
            maxY = Math.max(maxY, corners[i * 2 + 1]);
        }
        return Math.max(maxX - minX, maxY - minY);
    }
}
