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

import org.junit.jupiter.api.Test;

public class TagExposureMeterTest {
    @Test
    public void roiPadsAndClips() {
        double[] corners = {10, 10, 30, 10, 30, 30, 10, 30};
        int[] roi = TagExposureMeter.roiFromCorners(corners, 40, 40);
        assertEquals(6, roi[0]);
        assertEquals(6, roi[1]);
        assertEquals(28, roi[2]);
        assertEquals(28, roi[3]);
    }

    @Test
    public void roiClipsToFrame() {
        double[] corners = {0, 0, 8, 0, 8, 8, 0, 8};
        int[] roi = TagExposureMeter.roiFromCorners(corners, 10, 10);
        assertEquals(0, roi[0]);
        assertEquals(0, roi[1]);
        assertTrue(roi[2] <= 10);
        assertTrue(roi[3] <= 10);
    }

    @Test
    public void raisesWhenTagsAreMuddy() {
        var reading = new TagExposureMeter.Reading(true, true, 50, 0.4, 0, 100);
        var next = TagExposureMeter.nextExposure(reading, 20, 1, 100);
        assertTrue(next.isPresent());
        assertTrue(next.getAsDouble() > 20);
    }

    @Test
    public void lowersWhenTagsAreHot() {
        var reading = new TagExposureMeter.Reading(true, true, 180, 0, 0.2, 100);
        var next = TagExposureMeter.nextExposure(reading, 40, 1, 100);
        assertTrue(next.isPresent());
        assertTrue(next.getAsDouble() < 40);
    }

    @Test
    public void holdsInTheTargetBand() {
        var reading = new TagExposureMeter.Reading(true, true, 112, 0.05, 0.02, 100);
        assertTrue(TagExposureMeter.nextExposure(reading, 25, 1, 100).isEmpty());
    }

    @Test
    public void holdsWithoutSamples() {
        assertTrue(
                TagExposureMeter.nextExposure(TagExposureMeter.Reading.empty(), 20, 1, 100)
                        .isEmpty());
    }

    @Test
    public void clampsToLimits() {
        var reading = new TagExposureMeter.Reading(true, true, 10, 0.9, 0, 100);
        var next = TagExposureMeter.nextExposure(reading, 99, 1, 100);
        assertTrue(next.isEmpty() || next.getAsDouble() <= 100);
        assertFalse(TagExposureMeter.nextExposure(reading, 100, 1, 100).isPresent());
    }

    @Test
    public void raisesExposureBeforeGain() {
        var reading = new TagExposureMeter.Reading(true, true, 50, 0.4, 0, 100);
        var next =
                TagExposureMeter.nextControls(
                        reading,
                        new TagExposureMeter.Limits(10, 1, 40, 20, 0, 100, true, 50, 0, 100));
        assertTrue(next.isPresent());
        assertEquals("exposure", next.get().knob());
        assertTrue(next.get().exposure() > 10);
        assertEquals(20, next.get().gain());
    }

    @Test
    public void raisesGainWhenExposureIsCapped() {
        var reading = new TagExposureMeter.Reading(true, true, 50, 0.4, 0, 100);
        var next =
                TagExposureMeter.nextControls(
                        reading,
                        new TagExposureMeter.Limits(40, 1, 40, 20, 0, 100, true, 50, 0, 100));
        assertTrue(next.isPresent());
        assertEquals("gain", next.get().knob());
        assertEquals(40, next.get().exposure(), 1e-6);
        assertTrue(next.get().gain() > 20);
    }

    @Test
    public void raisesBrightnessWhenGainIsUnavailable() {
        var reading = new TagExposureMeter.Reading(true, true, 50, 0.4, 0, 100);
        var next =
                TagExposureMeter.nextControls(
                        reading,
                        new TagExposureMeter.Limits(40, 1, 40, 0, 0, 0, false, 50, 0, 100));
        assertTrue(next.isPresent());
        assertEquals("brightness", next.get().knob());
        assertTrue(next.get().brightness() > 50);
    }

    @Test
    public void lowersGainBeforeExposureWhenHot() {
        var reading = new TagExposureMeter.Reading(true, true, 180, 0, 0.2, 100);
        var next =
                TagExposureMeter.nextControls(
                        reading,
                        new TagExposureMeter.Limits(40, 1, 40, 40, 0, 100, true, 50, 0, 100));
        assertTrue(next.isPresent());
        assertEquals("gain", next.get().knob());
        assertTrue(next.get().gain() < 40);
        assertEquals(40, next.get().exposure(), 1e-6);
    }

    @Test
    public void holdsWhenEveryKnobIsPinned() {
        var reading = new TagExposureMeter.Reading(true, true, 10, 0.9, 0, 100);
        assertTrue(
                TagExposureMeter.nextControls(
                                reading,
                                new TagExposureMeter.Limits(
                                        40, 1, 40, 100, 0, 100, true, 100, 0, 100))
                        .isEmpty());
    }
}
