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

package org.photonvision.vision.calibration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.opencv.core.Point;
import org.photonvision.common.LoadJNI;

public class CalCoverageCoachTest {
    @BeforeAll
    public static void load() {
        LoadJNI.loadLibraries();
    }

    @Test
    public void binsCentroidIntoNineCells() {
        var left =
                List.of(
                        new Point(20, 240),
                        new Point(40, 240),
                        new Point(40, 260),
                        new Point(20, 260));
        assertEquals("middle left", CalCoverageCoach.classify(left, 640, 480));
        var far =
                List.of(
                        new Point(300, 220),
                        new Point(340, 220),
                        new Point(340, 260),
                        new Point(300, 260));
        assertEquals("middle center", CalCoverageCoach.classify(far, 640, 480));
        assertFalse(CalCoverageCoach.isClose(far, 640, 480));
    }

    @Test
    public void closeShotFillsTheFrameBin() {
        var close =
                List.of(
                        new Point(40, 40),
                        new Point(600, 40),
                        new Point(600, 440),
                        new Point(40, 440));
        assertTrue(CalCoverageCoach.isClose(close, 640, 480));
        var status = CalCoverageCoach.evaluate(List.of(close), 640, 480);
        assertTrue(status.filled().contains("middle center"));
        assertTrue(status.filled().contains(CalCoverageCoach.CLOSE));
        assertTrue(status.needed().contains("top left"));
    }

    @Test
    public void emptySnapshotsAskForEverything() {
        var status = CalCoverageCoach.evaluate(List.of(), 640, 480);
        assertEquals(10, status.needed().size());
        assertEquals(0, status.coveragePct(), 1e-6);
    }
}
