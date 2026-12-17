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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.Rect;
import org.opencv.core.Scalar;

/**
 * Meters grayscale AprilTag pixels and suggests a manual exposure nudge. Full-frame auto-exposure
 * is the wrong meter — this looks at tag bounding boxes only.
 */
public final class TagExposureMeter {
    public static final double TARGET_MEAN = 110;
    public static final double LOW_MEAN = 90;
    public static final double HIGH_MEAN = 135;
    public static final double HOT_FRACTION = 0.08;
    public static final int DARK_VALUE = 40;
    public static final int HOT_VALUE = 220;
    public static final double ROI_PAD = 0.2;

    private TagExposureMeter() {}

    public record Reading(
            boolean hasSamples,
            boolean usedLiveTags,
            double mean,
            double pctLow,
            double pctHigh,
            int sampleCount) {
        public static Reading empty() {
            return new Reading(false, false, 0, 0, 0, 0);
        }

        public Map<String, Object> toMap(double exposure) {
            return toMap(exposure, 0, 50, "hold");
        }

        public Map<String, Object> toMap(double exposure, int gain, int brightness, String knob) {
            Map<String, Object> map = new HashMap<>();
            map.put("hasSamples", hasSamples);
            map.put("usedLiveTags", usedLiveTags);
            map.put("mean", mean);
            map.put("pctLow", pctLow);
            map.put("pctHigh", pctHigh);
            map.put("sampleCount", sampleCount);
            map.put("exposure", exposure);
            map.put("gain", gain);
            map.put("brightness", brightness);
            map.put("knob", knob);
            return map;
        }
    }

    public record Limits(
            double exposure,
            double exposureMin,
            double exposureMax,
            int gain,
            int gainMin,
            int gainMax,
            boolean gainEnabled,
            int brightness,
            int brightnessMin,
            int brightnessMax) {}

    public record Controls(double exposure, int gain, int brightness, String knob) {}

    /** Axis-aligned box around tag corners, padded, clipped to the frame. */
    public static int[] roiFromCorners(double[] xy, int cols, int rows) {
        if (xy == null || xy.length < 8 || cols <= 0 || rows <= 0) {
            return null;
        }
        double minX = xy[0];
        double maxX = xy[0];
        double minY = xy[1];
        double maxY = xy[1];
        for (int i = 2; i < 8; i += 2) {
            minX = Math.min(minX, xy[i]);
            maxX = Math.max(maxX, xy[i]);
            minY = Math.min(minY, xy[i + 1]);
            maxY = Math.max(maxY, xy[i + 1]);
        }
        double w = Math.max(1, maxX - minX);
        double h = Math.max(1, maxY - minY);
        int x = (int) Math.floor(minX - w * ROI_PAD);
        int y = (int) Math.floor(minY - h * ROI_PAD);
        int rw = (int) Math.ceil(w * (1 + 2 * ROI_PAD));
        int rh = (int) Math.ceil(h * (1 + 2 * ROI_PAD));
        if (x < 0) {
            rw += x;
            x = 0;
        }
        if (y < 0) {
            rh += y;
            y = 0;
        }
        rw = Math.min(rw, cols - x);
        rh = Math.min(rh, rows - y);
        if (rw <= 0 || rh <= 0) {
            return null;
        }
        return new int[] {x, y, rw, rh};
    }

    public static Reading measure(Mat gray, List<int[]> rois, boolean usedLiveTags) {
        if (gray == null || gray.empty() || rois == null || rois.isEmpty()) {
            return Reading.empty();
        }
        long pixels = 0;
        double sum = 0;
        long low = 0;
        long high = 0;
        for (int[] roi : rois) {
            if (roi == null || roi.length < 4) {
                continue;
            }
            int x = roi[0];
            int y = roi[1];
            int w = roi[2];
            int h = roi[3];
            if (w <= 0 || h <= 0 || x < 0 || y < 0 || x + w > gray.cols() || y + h > gray.rows()) {
                continue;
            }
            Mat patch = gray.submat(new Rect(x, y, w, h));
            try {
                Scalar mean = Core.mean(patch);
                long area = (long) w * h;
                sum += mean.val[0] * area;
                pixels += area;
                Mat dark = new Mat();
                Mat hot = new Mat();
                try {
                    Core.compare(patch, new Scalar(DARK_VALUE), dark, Core.CMP_LT);
                    Core.compare(patch, new Scalar(HOT_VALUE), hot, Core.CMP_GT);
                    low += Core.countNonZero(dark);
                    high += Core.countNonZero(hot);
                } finally {
                    dark.release();
                    hot.release();
                }
            } finally {
                patch.release();
            }
        }
        if (pixels == 0) {
            return Reading.empty();
        }
        return new Reading(
                true,
                usedLiveTags,
                sum / pixels,
                low / (double) pixels,
                high / (double) pixels,
                (int) pixels);
    }

    /**
     * Next raw exposure, or empty to hold. Raises when tags are muddy, lowers when they are hot or
     * clipped.
     */
    public static OptionalDouble nextExposure(
            Reading reading, double current, double min, double max) {
        var next = nextControls(reading, new Limits(current, min, max, 0, 0, 0, false, 50, 50, 50));
        if (next.isEmpty() || Math.abs(next.get().exposure() - current) < 0.5) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(next.get().exposure());
    }

    /**
     * Exposure first up to the cap, then gain, then brightness. Unwinds in reverse when tags are
     * hot so the shutter stays as short as the user asked.
     */
    public static Optional<Controls> nextControls(Reading reading, Limits limits) {
        if (reading == null || !reading.hasSamples || limits == null) {
            return Optional.empty();
        }
        boolean tooHot = reading.pctHigh() > HOT_FRACTION;
        boolean tooBright = reading.mean() > HIGH_MEAN;
        boolean tooDark = reading.mean() < LOW_MEAN;
        if (!tooHot && !tooBright && !tooDark) {
            return Optional.empty();
        }

        double exposure = clamp(limits.exposure(), limits.exposureMin(), limits.exposureMax());
        int gain = clampInt(limits.gain(), limits.gainMin(), limits.gainMax());
        int brightness =
                clampInt(limits.brightness(), limits.brightnessMin(), limits.brightnessMax());
        double error = tooHot ? (HIGH_MEAN - reading.mean() - 25) : (TARGET_MEAN - reading.mean());

        if (tooDark) {
            if (exposure < limits.exposureMax() - 0.5) {
                double next = nudge(exposure, limits.exposureMin(), limits.exposureMax(), error);
                if (Math.abs(next - exposure) >= 0.5) {
                    return Optional.of(new Controls(next, gain, brightness, "exposure"));
                }
            }
            if (limits.gainEnabled() && gain < limits.gainMax()) {
                int next = (int) Math.round(nudge(gain, limits.gainMin(), limits.gainMax(), error));
                if (next != gain) {
                    return Optional.of(new Controls(exposure, next, brightness, "gain"));
                }
            }
            if (brightness < limits.brightnessMax()) {
                int next =
                        (int)
                                Math.round(
                                        nudge(
                                                brightness,
                                                limits.brightnessMin(),
                                                limits.brightnessMax(),
                                                error));
                if (next != brightness) {
                    return Optional.of(new Controls(exposure, gain, next, "brightness"));
                }
            }
            return Optional.empty();
        }

        if (limits.gainEnabled() && gain > limits.gainMin()) {
            int next = (int) Math.round(nudge(gain, limits.gainMin(), limits.gainMax(), error));
            if (next != gain) {
                return Optional.of(new Controls(exposure, next, brightness, "gain"));
            }
        }
        if (brightness > limits.brightnessMin()) {
            int next =
                    (int)
                            Math.round(
                                    nudge(
                                            brightness,
                                            limits.brightnessMin(),
                                            limits.brightnessMax(),
                                            error));
            if (next != brightness) {
                return Optional.of(new Controls(exposure, gain, next, "brightness"));
            }
        }
        if (exposure > limits.exposureMin() + 0.5) {
            double next = nudge(exposure, limits.exposureMin(), limits.exposureMax(), error);
            if (Math.abs(next - exposure) >= 0.5) {
                return Optional.of(new Controls(next, gain, brightness, "exposure"));
            }
        }
        return Optional.empty();
    }

    private static double nudge(double current, double min, double max, double error) {
        double span = Math.max(1.0, max - min);
        double step =
                Math.copySign(
                        Math.max(1.0, Math.min(span * 0.08, Math.abs(error) / 40.0 * span * 0.12)),
                        error);
        return clamp(current + step, min, max);
    }

    private static double clamp(double value, double min, double max) {
        if (max < min) {
            return value;
        }
        return Math.max(min, Math.min(max, value));
    }

    private static int clampInt(int value, int min, int max) {
        if (max < min) {
            return value;
        }
        return Math.max(min, Math.min(max, value));
    }
}
