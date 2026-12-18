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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.photonvision.common.LoadJNI;

public class NapaDetectionsTest {
    // homographyFromCorners builds OpenCV Mats, and forkEvery = 1 gives this class its own JVM,
    // so nothing else loads the natives for it
    @BeforeAll
    public static void load() {
        LoadJNI.loadLibraries();
    }

    @Test
    public void reordersOpencvToUpstreamAndShiftsHalfPixel() {
        // OpenCV order: p1, p0, p3, p2
        double[] opencv =
                new double[] {
                    10, 20, // OpenCV0 = p1
                    1, 2, // OpenCV1 = p0
                    7, 8, // OpenCV2 = p3
                    4, 5 // OpenCV3 = p2
                };
        double[] upstream = NapaDetections.toUpstreamCorners(opencv);
        assertArrayEquals(
                new double[] {
                    1.5, 2.5, // p0
                    10.5, 20.5, // p1
                    4.5, 5.5, // p2
                    7.5, 8.5 // p3
                },
                upstream,
                1e-9);
    }

    @Test
    public void centerIsDiagonalIntersection() {
        double[] corners =
                new double[] {
                    0, 0,
                    10, 0,
                    10, 10,
                    0, 10
                };
        double[] center = NapaDetections.centerFromCorners(corners);
        assertEquals(5.0, center[0], 1e-9);
        assertEquals(5.0, center[1], 1e-9);
    }

    @Test
    public void homographyUsesUpstreamTagCoordinates() {
        double[] p = new double[] {100, 200, 300, 210, 290, 20, 110, 30};
        double[] h = NapaDetections.homographyFromCorners(p);
        double[][] tag = {{-1, 1}, {1, 1}, {1, -1}, {-1, -1}};
        for (int i = 0; i < 4; i++) {
            double u = tag[i][0];
            double v = tag[i][1];
            double w = h[6] * u + h[7] * v + h[8];
            assertEquals(p[i * 2], (h[0] * u + h[1] * v + h[2]) / w, 1e-6);
            assertEquals(p[i * 2 + 1], (h[3] * u + h[4] * v + h[5]) / w, 1e-6);
        }
    }

    @Test
    public void offsetMovesAllCorners() {
        var obs = new NapaObservation(3, 0, 40f, new double[] {1, 2, 3, 4, 5, 6, 7, 8});
        var moved = obs.offset(10, -2);
        assertArrayEquals(new double[] {11, 0, 13, 2, 15, 4, 17, 6}, moved.corners(), 1e-9);
        assertEquals(3, moved.id());
    }
}
