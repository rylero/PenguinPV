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

package org.photonvision.vision.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.photonvision.common.LoadJNI;
import org.photonvision.vision.apriltag.NapaMode;

public class NapaModeTest {
    @BeforeAll
    public static void init() {
        LoadJNI.loadLibraries();
    }

    @Test
    public void full32OverwritesSliders() {
        var settings = new AprilTagPipelineSettings();
        settings.napaMode = NapaMode.Full32;
        settings.napaFullMinTagPx = 99;
        settings.napaUseCrops = true;
        AprilTagPipeline.applyNapaMode(settings);
        assertEquals(32, settings.napaFullMinTagPx);
        assertFalse(settings.napaUseCrops);
        assertEquals(3, settings.napaMaxHamming);
    }

    @Test
    public void customLeavesSlidersAlone() {
        var settings = new AprilTagPipelineSettings();
        settings.napaMode = NapaMode.Custom;
        settings.napaFullMinTagPx = 20;
        settings.napaUseCrops = false;
        AprilTagPipeline.applyNapaMode(settings);
        assertEquals(20, settings.napaFullMinTagPx);
        assertFalse(settings.napaUseCrops);
    }

    @Test
    public void legacyUpstreamFallsBackToTrackMode() {
        var settings = new AprilTagPipelineSettings();
        settings.napaMode = NapaMode.Upstream;
        settings.napaFullMinTagPx = 20;
        settings.napaUseCrops = false;
        AprilTagPipeline.applyNapaMode(settings);
        assertEquals(NapaMode.Track32_16, settings.napaMode);
        assertEquals(32, settings.napaFullMinTagPx);
        assertTrue(settings.napaUseCrops);
        // Saved configs store the ordinal, so it must not move.
        assertEquals(4, NapaMode.Upstream.ordinal());
    }

    @Test
    public void newPipelinesDefaultToNapa() {
        assertEquals(FiducialAlgorithm.Napa, new AprilTagPipelineSettings().algorithm);
    }

    @Test
    public void trackModeUsesCrops() {
        var settings = new AprilTagPipelineSettings();
        settings.napaMode = NapaMode.Track32_16;
        AprilTagPipeline.applyNapaMode(settings);
        assertEquals(32, settings.napaFullMinTagPx);
        assertEquals(16, settings.napaCropMinTagPx);
        assertTrue(settings.napaUseCrops);
        assertEquals(8, settings.napaAcquireEvery);
        assertEquals(1, settings.napaEmptyFullEvery);
        assertEquals(0, settings.napaTrackingFullEvery);
        assertEquals(8, settings.napaEmptyAcquireEvery);
    }

    @Test
    public void full32DisablesAcquireSweeps() {
        var settings = new AprilTagPipelineSettings();
        settings.napaMode = NapaMode.Full32;
        settings.napaAcquireEvery = 8;
        settings.napaEmptyFullEvery = 4;
        AprilTagPipeline.applyNapaMode(settings);
        assertEquals(0, settings.napaAcquireEvery);
        assertEquals(1, settings.napaEmptyFullEvery);
        assertEquals(0, settings.napaTrackingFullEvery);
        assertEquals(0, settings.napaEmptyAcquireEvery);
    }
}
