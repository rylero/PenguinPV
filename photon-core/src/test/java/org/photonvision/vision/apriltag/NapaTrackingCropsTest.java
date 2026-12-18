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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

public class NapaTrackingCropsTest {
    @Test
    public void roiPadsAndClips() {
        double[] corners = square(100, 80, 20);
        var roi = NapaTrackingCrops.roiFromCorners(corners, 10, 200, 160);
        assertEquals(new NapaTrackingCrops.Roi(90, 70, 40, 40), roi);
    }

    @Test
    public void roiClipsToFrame() {
        double[] corners = square(2, 2, 10);
        var roi = NapaTrackingCrops.roiFromCorners(corners, 8, 40, 40);
        assertEquals(0, roi.x());
        assertEquals(0, roi.y());
        assertTrue(roi.isUsable());
    }

    @Test
    public void mergeOverlappingCrops() {
        var a = new NapaTrackingCrops.Roi(0, 0, 40, 40);
        var b = new NapaTrackingCrops.Roi(30, 10, 40, 40);
        var merged = NapaTrackingCrops.merge(List.of(a, b));
        assertEquals(1, merged.size());
        assertEquals(new NapaTrackingCrops.Roi(0, 0, 70, 50), merged.get(0));
    }

    @Test
    public void acquireWhenEmptyThenAfterPeriod() {
        var tracker = new NapaTrackingCrops(16, 8, 3);
        assertTrue(tracker.shouldAcquireFullFrame());

        tracker.update(List.of(obs(4, square(50, 50, 24))));
        tracker.markAcquired();
        assertFalse(tracker.shouldAcquireFullFrame());

        tracker.update(List.of(obs(4, square(52, 50, 24))));
        tracker.update(List.of(obs(4, square(54, 50, 24))));
        tracker.update(List.of(obs(4, square(56, 50, 24))));
        assertTrue(tracker.shouldAcquireFullFrame());
    }

    /**
     * Found by ChillOutRobot's full-vision sim: the tracker starts empty (no acquire scan runs
     * then), picks up a tag, and from then on the tracking acquire must still come due. A ++ on the
     * initial MAX_VALUE wrapped to MIN_VALUE, so it never did, and new tags away from the tracked
     * ones were never acquired.
     */
    @Test
    public void acquireComesDueAfterStartingEmpty() {
        var tracker = new NapaTrackingCrops(64, 72, 8, 1, 0, 0, 0);
        tracker.update(List.of());
        tracker.update(List.of());
        tracker.update(List.of(obs(2, square(1090, 75, 12))));
        assertFalse(tracker.isEmpty());
        assertTrue(tracker.shouldAcquireFullFrame());
        tracker.markAcquired();
        for (int i = 0; i < 8; i++) {
            assertFalse(tracker.shouldAcquireFullFrame());
            tracker.update(List.of(obs(2, square(1090, 75, 12))));
        }
        assertTrue(tracker.shouldAcquireFullFrame());
    }

    @Test
    public void emptyDoesNotAcquireEveryFrame() {
        var tracker = new NapaTrackingCrops(16, 8, 3);
        assertTrue(tracker.shouldAcquireFullFrame());
        tracker.markAcquired();
        tracker.update(List.of());
        assertFalse(tracker.shouldAcquireFullFrame());
        tracker.update(List.of());
        tracker.update(List.of());
        assertTrue(tracker.shouldAcquireFullFrame());
    }

    @Test
    public void nextCropsFollowLastTag() {
        var tracker = new NapaTrackingCrops(8, 4, 8);
        tracker.update(List.of(obs(7, square(80, 60, 20))));
        var crops = tracker.nextCrops(320, 240);
        assertEquals(1, crops.size());
        assertTrue(crops.get(0).x() <= 80);
        assertTrue(crops.get(0).y() <= 60);
        assertTrue(crops.get(0).x() + crops.get(0).w() >= 100);
        assertTrue(crops.get(0).y() + crops.get(0).h() >= 80);
    }

    @Test
    public void mergePrefersFirstList() {
        var crop = obs(1, square(10, 10, 16));
        var full = obs(1, square(12, 12, 32));
        var extra = obs(2, square(80, 80, 20));
        var merged =
                NapaTrackingCrops.mergeDetections(List.of(crop), List.of(), List.of(full, extra));
        assertEquals(2, merged.size());
        var byId1 = merged.stream().filter(o -> o.id() == 1).findFirst().orElseThrow();
        assertEquals(16, byId1.tagSizePx(), 1e-6);
    }

    @Test
    public void disabledAcquireNeverFires() {
        var tracker = new NapaTrackingCrops(8, 4, 0);
        assertFalse(tracker.shouldAcquireFullFrame());
        tracker.update(List.of());
        assertFalse(tracker.shouldAcquireFullFrame());
        var maxed = new NapaTrackingCrops(8, 4, Integer.MAX_VALUE);
        assertFalse(maxed.shouldAcquireFullFrame());
    }

    @Test
    public void emptyFullEveryOtherFrame() {
        var tracker = new NapaTrackingCrops(8, 4, 8, 2, 0, 0, 0);
        assertTrue(tracker.shouldEmptyFull());
        tracker.markEmptyFull();
        tracker.update(List.of());
        assertFalse(tracker.shouldEmptyFull());
        tracker.update(List.of());
        assertTrue(tracker.shouldEmptyFull());
    }

    @Test
    public void trackingFullDisabledByDefault() {
        var tracker = new NapaTrackingCrops(8, 4, 8, 1, 0, 0, 0);
        tracker.update(List.of(obs(1, square(40, 40, 18))));
        assertFalse(tracker.shouldTrackingFull());
        assertFalse(tracker.shouldEmptyAcquire());
    }

    @Test
    public void dropStaleTracks() {
        var tracker = new NapaTrackingCrops(8, 4, 2);
        tracker.update(List.of(obs(3, square(40, 40, 18))));
        tracker.update(List.of());
        tracker.update(List.of());
        tracker.update(List.of());
        tracker.update(List.of());
        assertTrue(tracker.isEmpty());
    }

    private static NapaObservation obs(int id, double[] corners) {
        return new NapaObservation(id, 0, 80f, corners);
    }

    /** Axis-aligned square: OpenCV-order corners starting at top-left. */
    private static double[] square(double x, double y, double size) {
        return new double[] {x, y, x + size, y, x + size, y + size, x, y + size};
    }
}
