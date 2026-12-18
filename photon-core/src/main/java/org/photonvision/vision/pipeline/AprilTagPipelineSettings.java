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

import java.util.Objects;
import org.photonvision.common.util.numbers.IntegerCouple;
import org.photonvision.vision.apriltag.AprilTagFamily;
import org.photonvision.vision.apriltag.NapaMode;
import org.photonvision.vision.frame.FrameDivisor;
import org.photonvision.vision.target.TargetModel;

public class AprilTagPipelineSettings extends AdvancedPipelineSettings {
    public FiducialAlgorithm algorithm = FiducialAlgorithm.Napa;
    public AprilTagFamily tagFamily = AprilTagFamily.kTag36h11;
    public int decimate = 1;
    public double blur = 0;
    public int threads = 4; // UMich only
    public boolean debug = false;
    public boolean refineEdges = true; // UMich only
    public int numIterations = 40;
    public int hammingDist = 0;
    public int decisionMargin = 35;
    public boolean doMultiTarget = false;
    public boolean doSingleTargetAlways = false;

    // ArUco fields (used when algorithm == FiducialAlgorithm.Aruco)
    public IntegerCouple threshWinSizes = new IntegerCouple(11, 91);
    public int threshStepSize = 40;
    public double threshConstant = 10;
    public boolean debugThreshold = false;

    public boolean useCornerRefinement = true;
    public int refineNumIterations = 30;
    public double refineMinErrorPx = 0.005;

    public boolean useAruco3 = false;
    public double aruco3MinMarkerSideRatio = 0.02;
    public int aruco3MinCanonicalImgSide = 32;

    // NAPA fields (used when algorithm == FiducialAlgorithm.Napa)
    /** Spectrum CD 525801 presets or custom NAPA sliders. */
    public NapaMode napaMode = NapaMode.Track32_16;

    public boolean napaUseCrops = true;
    public int napaMaxHamming = 3;

    /** Full-frame NAPA search. 32 is the NAPA default and Spectrum's fast pass. */
    public int napaFullMinTagPx = 32;

    /** Tracking-crop / acquire-sweep NAPA search. 16 is Spectrum's distant-tag pass. */
    public int napaCropMinTagPx = 16;

    public int napaCropMarginPx = 64;

    /**
     * Full-frame crop-min acquire sweep while tags are tracked, so smaller/new tags can enter.
     * {@code 0} disables it.
     */
    public int napaAcquireEvery = 8;

    /**
     * Full-frame full-min search period when the tracker is empty (or when crops are off). {@code
     * 1} is every empty frame; {@code 0} disables it.
     */
    public int napaEmptyFullEvery = 1;

    /**
     * Full-frame full-min search period while tags are tracked. {@code 0} disables it (crop +
     * acquire only).
     */
    public int napaTrackingFullEvery = 0;

    /**
     * Full-frame crop-min search period when the tracker is empty. {@code 0} disables it (empty
     * frames stay on the cheap full-min pass, so tags it can't see are never acquired).
     */
    public int napaEmptyAcquireEvery = 8;

    /** Extra crop padding per consecutive miss, in pixels. */
    public int napaCropExpandPx = 72;

    /**
     * Drop a tracked id after this many missed frames. {@code 0} means {@code acquireEvery + 2} (or
     * 10 if acquire is disabled).
     */
    public int napaDropAfterMisses = 0;

    /**
     * NAPA's {@code fit_tag_edges}: re-fit each tag36h11 tag's corners to all its outer and
     * interior edges, keeping NAPA's corners when the fit is unsure. Ignored for other families.
     * Presets don't change it.
     */
    public boolean napaFitTagEdges = false;

    /** Meter tag pixels and nudge manual exposure. Off by default. */
    public boolean tagExposureAssistant = false;

    /**
     * Assistant will not raise exposure above this raw value. {@code <= 0} means the camera's
     * hardware max. Once at this cap, leftover correction goes to gain, then brightness.
     */
    public double tagExposureMaxRaw = -1;

    // 3d settings

    public AprilTagPipelineSettings() {
        super();
        pipelineType = PipelineType.AprilTag;
        targetModel = TargetModel.kAprilTag6p5in_36h11;
        cameraExposureRaw = 20;
        cameraAutoExposure = false;
        ledMode = false;
        blockForFrames = false;
        streamingFrameDivisor = FrameDivisor.QUARTER;
    }

    @Override
    public int hashCode() {
        final int prime = 31;
        int result = super.hashCode();
        result = prime * result + ((algorithm == null) ? 0 : algorithm.hashCode());
        result = prime * result + ((tagFamily == null) ? 0 : tagFamily.hashCode());
        result = prime * result + decimate;
        long temp;
        temp = Double.doubleToLongBits(blur);
        result = prime * result + (int) (temp ^ (temp >>> 32));
        result = prime * result + threads;
        result = prime * result + (debug ? 1231 : 1237);
        result = prime * result + (refineEdges ? 1231 : 1237);
        result = prime * result + numIterations;
        result = prime * result + hammingDist;
        result = prime * result + decisionMargin;
        result = prime * result + (doMultiTarget ? 1231 : 1237);
        result = prime * result + (doSingleTargetAlways ? 1231 : 1237);
        result = prime * result + Objects.hashCode(threshWinSizes);
        result = prime * result + threshStepSize;
        temp = Double.doubleToLongBits(threshConstant);
        result = prime * result + (int) (temp ^ (temp >>> 32));
        result = prime * result + (debugThreshold ? 1231 : 1237);
        result = prime * result + (useCornerRefinement ? 1231 : 1237);
        result = prime * result + refineNumIterations;
        temp = Double.doubleToLongBits(refineMinErrorPx);
        result = prime * result + (int) (temp ^ (temp >>> 32));
        result = prime * result + (useAruco3 ? 1231 : 1237);
        temp = Double.doubleToLongBits(aruco3MinMarkerSideRatio);
        result = prime * result + (int) (temp ^ (temp >>> 32));
        result = prime * result + aruco3MinCanonicalImgSide;
        result = prime * result + ((napaMode == null) ? 0 : napaMode.hashCode());
        result = prime * result + (napaUseCrops ? 1231 : 1237);
        result = prime * result + napaMaxHamming;
        result = prime * result + napaFullMinTagPx;
        result = prime * result + napaCropMinTagPx;
        result = prime * result + napaCropMarginPx;
        result = prime * result + napaAcquireEvery;
        result = prime * result + napaEmptyFullEvery;
        result = prime * result + napaTrackingFullEvery;
        result = prime * result + napaEmptyAcquireEvery;
        result = prime * result + napaCropExpandPx;
        result = prime * result + napaDropAfterMisses;
        result = prime * result + (napaFitTagEdges ? 1231 : 1237);
        result = prime * result + (tagExposureAssistant ? 1231 : 1237);
        temp = Double.doubleToLongBits(tagExposureMaxRaw);
        result = prime * result + (int) (temp ^ (temp >>> 32));
        return result;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!super.equals(obj)) return false;
        if (getClass() != obj.getClass()) return false;
        AprilTagPipelineSettings other = (AprilTagPipelineSettings) obj;
        if (algorithm != other.algorithm) return false;
        if (tagFamily != other.tagFamily) return false;
        if (decimate != other.decimate) return false;
        if (Double.doubleToLongBits(blur) != Double.doubleToLongBits(other.blur)) return false;
        if (threads != other.threads) return false;
        if (debug != other.debug) return false;
        if (refineEdges != other.refineEdges) return false;
        if (numIterations != other.numIterations) return false;
        if (hammingDist != other.hammingDist) return false;
        if (decisionMargin != other.decisionMargin) return false;
        if (doMultiTarget != other.doMultiTarget) return false;
        if (doSingleTargetAlways != other.doSingleTargetAlways) return false;
        if (threshWinSizes != null
                ? !threshWinSizes.equals(other.threshWinSizes)
                : other.threshWinSizes != null) return false;
        if (threshStepSize != other.threshStepSize) return false;
        if (Double.doubleToLongBits(threshConstant)
                != Double.doubleToLongBits(other.threshConstant)) return false;
        if (debugThreshold != other.debugThreshold) return false;
        if (useCornerRefinement != other.useCornerRefinement) return false;
        if (refineNumIterations != other.refineNumIterations) return false;
        if (Double.doubleToLongBits(refineMinErrorPx)
                != Double.doubleToLongBits(other.refineMinErrorPx)) return false;
        if (useAruco3 != other.useAruco3) return false;
        if (Double.doubleToLongBits(aruco3MinMarkerSideRatio)
                != Double.doubleToLongBits(other.aruco3MinMarkerSideRatio)) return false;
        if (aruco3MinCanonicalImgSide != other.aruco3MinCanonicalImgSide) return false;
        if (napaMode != other.napaMode) return false;
        if (napaUseCrops != other.napaUseCrops) return false;
        if (napaMaxHamming != other.napaMaxHamming) return false;
        if (napaFullMinTagPx != other.napaFullMinTagPx) return false;
        if (napaCropMinTagPx != other.napaCropMinTagPx) return false;
        if (napaCropMarginPx != other.napaCropMarginPx) return false;
        if (napaAcquireEvery != other.napaAcquireEvery) return false;
        if (napaEmptyFullEvery != other.napaEmptyFullEvery) return false;
        if (napaTrackingFullEvery != other.napaTrackingFullEvery) return false;
        if (napaEmptyAcquireEvery != other.napaEmptyAcquireEvery) return false;
        if (napaCropExpandPx != other.napaCropExpandPx) return false;
        if (napaDropAfterMisses != other.napaDropAfterMisses) return false;
        if (napaFitTagEdges != other.napaFitTagEdges) return false;
        if (tagExposureAssistant != other.tagExposureAssistant) return false;
        if (Double.doubleToLongBits(tagExposureMaxRaw)
                != Double.doubleToLongBits(other.tagExposureMaxRaw)) return false;
        return true;
    }
}
