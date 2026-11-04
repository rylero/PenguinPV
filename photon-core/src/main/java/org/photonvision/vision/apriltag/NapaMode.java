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
 * Detector presets. NAPA values follow Spectrum's CD 525801 comparison. {@link #Upstream} is the
 * stock WPILib AprilTag 3 detector. Keep {@link #Upstream} last so existing ordinals stay stable.
 *
 * @param fullMinTagPx full-frame {@code min_tag_px}
 * @param cropMinTagPx crop / acquire {@code min_tag_px}
 * @param cropMarginPx padding around last-seen tags
 * @param acquireEvery full-frame 16-px acquire period; {@link Integer#MAX_VALUE} disables it
 * @param useCrops whether to run the tracking-crop pass
 * @param maxHamming NAPA decode Hamming budget
 */
public enum NapaMode {
    Full32(32, 32, 64, Integer.MAX_VALUE, false, 3),
    Full16Hamming1(16, 16, 64, Integer.MAX_VALUE, false, 1),
    Track32_16(32, 16, 64, 8, true, 3),
    Custom(32, 16, 64, 8, true, 3),
    Upstream(32, 16, 64, 8, true, 3);

    public final int fullMinTagPx;
    public final int cropMinTagPx;
    public final int cropMarginPx;
    public final int acquireEvery;
    public final boolean useCrops;
    public final int maxHamming;

    NapaMode(
            int fullMinTagPx,
            int cropMinTagPx,
            int cropMarginPx,
            int acquireEvery,
            boolean useCrops,
            int maxHamming) {
        this.fullMinTagPx = fullMinTagPx;
        this.cropMinTagPx = cropMinTagPx;
        this.cropMarginPx = cropMarginPx;
        this.acquireEvery = acquireEvery;
        this.useCrops = useCrops;
        this.maxHamming = maxHamming;
    }
}
