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

import org.junit.jupiter.api.Test;

public class NapaDetectionsTest {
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
    public void offsetMovesAllCorners() {
        var obs = new NapaObservation(3, 0, 40f, new double[] {1, 2, 3, 4, 5, 6, 7, 8});
        var moved = obs.offset(10, -2);
        assertArrayEquals(new double[] {11, 0, 13, 2, 15, 4, 17, 6}, moved.corners(), 1e-9);
        assertEquals(3, moved.id());
    }
}
