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

package org.photonvision.vision.pipe.impl;

import java.util.ArrayList;
import java.util.List;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.imgproc.Imgproc;
import org.photonvision.common.logging.LogGroup;
import org.photonvision.common.logging.Logger;
import org.photonvision.jni.NapaJni;
import org.photonvision.vision.apriltag.AprilTagFamily;
import org.photonvision.vision.apriltag.NapaDetections;
import org.photonvision.vision.apriltag.NapaObservation;
import org.photonvision.vision.apriltag.NapaTrackingCrops;
import org.photonvision.vision.frame.Frame;
import org.photonvision.vision.pipe.CVPipe;
import org.photonvision.vision.pipeline.AprilTagPipelineSettings;
import org.wpilib.vision.apriltag.AprilTagDetection;

/**
 * NAPA detector: full-frame {@code min_tag_px=32}, then {@code min_tag_px=16} in tracking crops,
 * with a periodic full-frame 16-px acquire sweep so distant tags can enter the tracker.
 *
 * <p>This is the {@code FiducialAlgorithm.Napa} detection backend of the AprilTag pipeline. Like
 * the UMich backend, it drops detections below the pipeline's decision margin or above its Hamming
 * limit.
 */
public class NapaDetectionPipe
        extends CVPipe<Frame, List<AprilTagDetection>, AprilTagPipelineSettings> {
    private static final Logger logger = new Logger(NapaDetectionPipe.class, LogGroup.VisionModule);

    private static final int MIN_CONTRAST = 20;
    private static final int MIN_BORDER_CELLS = 22;
    private static final int SHARPENING_X100 = 25;
    // Upstream's default ("auto"): split touching shapes only on frames that need it.
    private static final int SPLIT_TOUCHING = NapaJni.SPLIT_TOUCHING_AUTO;

    private long detector;
    private NapaDetectionPipeParams config;
    private String familyName = "tag36h11";
    private NapaTrackingCrops tracker = new NapaTrackingCrops(64, 72, 8, 1, 0, 0, 0);

    private final int[] ids = new int[NapaJni.MAX_DETECTIONS];
    private final int[] hammings = new int[NapaJni.MAX_DETECTIONS];
    private final float[] margins = new float[NapaJni.MAX_DETECTIONS];
    private final double[] corners = new double[NapaJni.MAX_DETECTIONS * 8];

    public NapaDetectionPipe() {
        super();
        detector = NapaJni.create(familyName);
        if (detector == 0) {
            logger.error("Failed to create NAPA detector for " + familyName);
        }
    }

    @Override
    protected List<AprilTagDetection> process(Frame frame) {
        Mat mat = frame.processedImage.getMat();
        if (mat == null || mat.empty() || detector == 0) {
            return List.of();
        }

        Mat gray = ensureGray(mat);
        try {
            if (!config.useCrops()) {
                List<NapaObservation> full32 = List.of();
                if (tracker.shouldEmptyFull()) {
                    full32 = detect(gray, config.fullMinTagPx(), 0, 0);
                    tracker.markEmptyFull();
                }
                tracker.update(full32);
                return toAprilTags(full32);
            }

            List<NapaObservation> crop16 = List.of();
            if (!tracker.isEmpty()) {
                crop16 = detectCrops(gray, tracker.nextCrops(gray.cols(), gray.rows()));
            }

            List<NapaObservation> full32 = List.of();
            List<NapaObservation> acquire16 = List.of();
            if (tracker.isEmpty()) {
                if (tracker.shouldEmptyAcquire()) {
                    acquire16 = detect(gray, config.cropMinTagPx(), 0, 0);
                    tracker.markEmptyAcquire();
                    tracker.markEmptyFull();
                } else if (tracker.shouldEmptyFull()) {
                    full32 = detect(gray, config.fullMinTagPx(), 0, 0);
                    tracker.markEmptyFull();
                }
            } else {
                if (tracker.shouldAcquireFullFrame()) {
                    acquire16 = detect(gray, config.cropMinTagPx(), 0, 0);
                    tracker.markAcquired();
                }
                if (tracker.shouldTrackingFull()) {
                    if (acquire16.isEmpty()) {
                        full32 = detect(gray, config.fullMinTagPx(), 0, 0);
                    }
                    tracker.markTrackingFull();
                }
            }

            // First listed wins: prefer 16-px crops, then acquire, then full-frame 32.
            List<NapaObservation> merged =
                    NapaTrackingCrops.mergeDetections(crop16, acquire16, full32);
            tracker.update(merged);

            return toAprilTags(merged);
        } finally {
            if (gray != mat) {
                gray.release();
            }
        }
    }

    private List<AprilTagDetection> toAprilTags(List<NapaObservation> merged) {
        List<AprilTagDetection> out = new ArrayList<>(merged.size());
        for (NapaObservation obs : merged) {
            if (obs.decisionMargin() < params.decisionMargin) continue;
            if (obs.hamming() > params.hammingDist) continue;
            out.add(NapaDetections.toAprilTagDetection(familyName, obs));
        }
        return out;
    }

    private List<NapaObservation> detectCrops(Mat gray, List<NapaTrackingCrops.Roi> rois) {
        if (rois.isEmpty()) {
            return List.of();
        }
        List<NapaObservation> all = new ArrayList<>();
        for (NapaTrackingCrops.Roi roi : rois) {
            Mat crop = gray.submat(roi.y(), roi.y() + roi.h(), roi.x(), roi.x() + roi.w());
            try {
                all.addAll(detect(crop, config.cropMinTagPx(), roi.x(), roi.y()));
            } finally {
                crop.release();
            }
        }
        return all;
    }

    private List<NapaObservation> detect(Mat gray, int minTagPx, int offsetX, int offsetY) {
        if (gray.empty() || gray.cols() < 16 || gray.rows() < 16) {
            return List.of();
        }
        int n =
                NapaJni.detect(
                        detector,
                        gray.dataAddr(),
                        gray.cols(),
                        gray.rows(),
                        (int) gray.step1(),
                        minTagPx,
                        config.maxHamming(),
                        MIN_CONTRAST,
                        MIN_BORDER_CELLS,
                        SHARPENING_X100,
                        SPLIT_TOUCHING,
                        detectOptions(),
                        ids,
                        hammings,
                        margins,
                        corners,
                        NapaJni.MAX_DETECTIONS);
        if (n <= 0) {
            return List.of();
        }
        List<NapaObservation> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            double[] c = new double[8];
            System.arraycopy(corners, i * 8, c, 0, 8);
            NapaObservation obs = new NapaObservation(ids[i], hammings[i], margins[i], c);
            if (offsetX != 0 || offsetY != 0) {
                obs = obs.offset(offsetX, offsetY);
            }
            out.add(obs);
        }
        return out;
    }

    /** {@code fit_tag_edges} is tag36h11-only; NAPA refuses the options call for other families. */
    private int detectOptions() {
        return config.fitTagEdges() && "tag36h11".equals(familyName)
                ? NapaJni.OPTION_FIT_TAG_EDGES
                : 0;
    }

    private static Mat ensureGray(Mat mat) {
        if (mat.channels() == 1 && mat.depth() == CvType.CV_8U) {
            return mat;
        }
        Mat gray = new Mat();
        if (mat.channels() == 3) {
            Imgproc.cvtColor(mat, gray, Imgproc.COLOR_BGR2GRAY);
        } else if (mat.channels() == 4) {
            Imgproc.cvtColor(mat, gray, Imgproc.COLOR_BGRA2GRAY);
        } else {
            mat.copyTo(gray);
            if (gray.depth() != CvType.CV_8U) {
                gray.convertTo(gray, CvType.CV_8U);
            }
        }
        return gray;
    }

    @Override
    public void setParams(AprilTagPipelineSettings settings) {
        var newParams =
                new NapaDetectionPipeParams(
                        settings.tagFamily,
                        settings.napaFullMinTagPx,
                        settings.napaCropMinTagPx,
                        settings.napaCropMarginPx,
                        settings.napaCropExpandPx,
                        settings.napaAcquireEvery,
                        settings.napaEmptyFullEvery,
                        settings.napaTrackingFullEvery,
                        settings.napaEmptyAcquireEvery,
                        settings.napaDropAfterMisses,
                        settings.napaMaxHamming,
                        settings.napaUseCrops,
                        settings.napaFitTagEdges);
        String nativeName = newParams.family().getNativeName();
        if (!nativeName.equals(familyName) || detector == 0) {
            if (detector != 0) {
                NapaJni.destroy(detector);
                detector = 0;
            }
            familyName = nativeName;
            detector = NapaJni.create(familyName);
            if (detector == 0) {
                logger.error("Failed to create NAPA detector for " + familyName);
            }
            tracker = newTracker(newParams);
        } else if (config == null || !sameTrackerParams(config, newParams)) {
            tracker = newTracker(newParams);
        }
        config = newParams;
        super.setParams(settings);
    }

    private static boolean sameTrackerParams(NapaDetectionPipeParams a, NapaDetectionPipeParams b) {
        return a.cropMarginPx() == b.cropMarginPx()
                && a.cropExpandPx() == b.cropExpandPx()
                && a.acquireEvery() == b.acquireEvery()
                && a.emptyFullEvery() == b.emptyFullEvery()
                && a.trackingFullEvery() == b.trackingFullEvery()
                && a.emptyAcquireEvery() == b.emptyAcquireEvery()
                && a.dropAfterMisses() == b.dropAfterMisses();
    }

    private static NapaTrackingCrops newTracker(NapaDetectionPipeParams p) {
        return new NapaTrackingCrops(
                p.cropMarginPx(),
                p.cropExpandPx(),
                p.acquireEvery(),
                p.emptyFullEvery(),
                p.trackingFullEvery(),
                p.emptyAcquireEvery(),
                p.dropAfterMisses());
    }

    @Override
    public void release() {
        if (detector != 0) {
            NapaJni.destroy(detector);
            detector = 0;
        }
        tracker.reset();
    }

    private static record NapaDetectionPipeParams(
            AprilTagFamily family,
            int fullMinTagPx,
            int cropMinTagPx,
            int cropMarginPx,
            int cropExpandPx,
            int acquireEvery,
            int emptyFullEvery,
            int trackingFullEvery,
            int emptyAcquireEvery,
            int dropAfterMisses,
            int maxHamming,
            boolean useCrops,
            boolean fitTagEdges) {}
}
