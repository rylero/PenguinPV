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
 * NAPA detector presets. Values follow Spectrum's CD 525801 comparison.
 *
 * <p>{@link #Upstream} is legacy. Before {@code FiducialAlgorithm} existed, it selected the stock
 * UMich detector. The DB migration now turns it into {@code algorithm = Umich}, and the pipeline
 * treats any leftover value as {@link #Track32_16}. Keep it last so saved ordinals stay stable.
 *
 * @param fullMinTagPx full-frame {@code min_tag_px}
 * @param cropMinTagPx crop / acquire {@code min_tag_px}
 * @param cropMarginPx padding around last-seen tags
 * @param acquireEvery full-frame 16-px acquire period while tracking; {@code 0} disables it
 * @param emptyAcquireEvery full-frame 16-px acquire period while the tracker is empty; {@code 0}
 *     disables it. Without it a tag that the full-frame pass can't see never enters the tracker
 *     from a cold start.
 * @param useCrops whether to run the tracking-crop pass
 * @param maxHamming NAPA decode Hamming budget
 */
public enum NapaMode {
    Full32(32, 32, 64, 0, 0, false, 3),
    Full16Hamming1(16, 16, 64, 0, 0, false, 1),
    Track32_16(32, 16, 64, 8, 8, true, 3),
    Custom(32, 16, 64, 8, 8, true, 3),
    @Deprecated
    Upstream(32, 16, 64, 8, 8, true, 3);

    public final int fullMinTagPx;
    public final int cropMinTagPx;
    public final int cropMarginPx;
    public final int acquireEvery;
    public final int emptyAcquireEvery;
    public final boolean useCrops;
    public final int maxHamming;

    NapaMode(
            int fullMinTagPx,
            int cropMinTagPx,
            int cropMarginPx,
            int acquireEvery,
            int emptyAcquireEvery,
            boolean useCrops,
            int maxHamming) {
        this.fullMinTagPx = fullMinTagPx;
        this.cropMinTagPx = cropMinTagPx;
        this.cropMarginPx = cropMarginPx;
        this.acquireEvery = acquireEvery;
        this.emptyAcquireEvery = emptyAcquireEvery;
        this.useCrops = useCrops;
        this.maxHamming = maxHamming;
    }
}
