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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Crops around last-seen tags so NAPA can re-search them at {@code min_tag_px=16} after a cheap
 * full-frame {@code min_tag_px=32} pass. Matches Spectrum's "32 full frame + 16 in tracking crops"
 * mode from CD 525801.
 */
public class NapaTrackingCrops {
    public record Roi(int x, int y, int w, int h) {
        public Roi clip(int width, int height) {
            int x0 = Math.max(0, x);
            int y0 = Math.max(0, y);
            int x1 = Math.min(width, x + w);
            int y1 = Math.min(height, y + h);
            return new Roi(x0, y0, Math.max(0, x1 - x0), Math.max(0, y1 - y0));
        }

        public boolean isUsable() {
            return w >= 16 && h >= 16;
        }
    }

    private final int marginPx;
    private final int expandPx;
    private final int acquireEvery;
    private final int dropAfterMisses;

    private int framesSinceAcquire = Integer.MAX_VALUE;
    private final Map<Integer, double[]> lastCorners = new HashMap<>();
    private final Map<Integer, Integer> missesById = new HashMap<>();
    private double vx;
    private double vy;

    public NapaTrackingCrops(int marginPx, int expandPx, int acquireEvery) {
        this.marginPx = marginPx;
        this.expandPx = expandPx;
        this.acquireEvery = Math.max(1, acquireEvery);
        this.dropAfterMisses = this.acquireEvery + 2;
    }

    public boolean isEmpty() {
        return lastCorners.isEmpty();
    }

    /**
     * True when the next frame should also run a full-frame {@code min_tag_px=16} acquire sweep so
     * distant tags that 32 never sees can enter the tracker.
     */
    public boolean shouldAcquireFullFrame() {
        return lastCorners.isEmpty() || framesSinceAcquire >= acquireEvery;
    }

    public void markAcquired() {
        framesSinceAcquire = 0;
    }

    public List<Roi> nextCrops(int width, int height) {
        if (lastCorners.isEmpty()) {
            return List.of();
        }
        List<Roi> rois = new ArrayList<>();
        for (var entry : lastCorners.entrySet()) {
            int missed = missesById.getOrDefault(entry.getKey(), 0);
            double[] predicted = entry.getValue().clone();
            for (int i = 0; i < 4; i++) {
                predicted[i * 2] += vx;
                predicted[i * 2 + 1] += vy;
            }
            Roi roi = roiFromCorners(predicted, marginPx + missed * expandPx, width, height);
            if (roi != null) {
                rois.add(roi);
            }
        }
        return merge(rois);
    }

    public void update(List<NapaObservation> detections) {
        framesSinceAcquire++;
        var seen = new HashMap<Integer, NapaObservation>();
        for (var det : detections) {
            seen.put(det.id(), det);
        }

        List<double[]> steps = new ArrayList<>();
        for (var det : detections) {
            double[] prev = lastCorners.get(det.id());
            if (prev != null) {
                double[] step = centerDelta(prev, det.corners());
                if (Math.hypot(step[0], step[1]) < 160) {
                    steps.add(step);
                }
            }
            lastCorners.put(det.id(), det.corners().clone());
            missesById.put(det.id(), 0);
        }
        if (!steps.isEmpty()) {
            double sx = 0;
            double sy = 0;
            for (double[] step : steps) {
                sx += step[0];
                sy += step[1];
            }
            sx /= steps.size();
            sy /= steps.size();
            vx = 0.55 * vx + 0.45 * sx;
            vy = 0.55 * vy + 0.45 * sy;
        }

        var stale = new ArrayList<Integer>();
        for (int id : lastCorners.keySet()) {
            if (seen.containsKey(id)) {
                continue;
            }
            int missed = missesById.getOrDefault(id, 0) + 1;
            missesById.put(id, missed);
            if (missed >= dropAfterMisses) {
                stale.add(id);
            }
        }
        for (int id : stale) {
            lastCorners.remove(id);
            missesById.remove(id);
        }
    }

    public void reset() {
        lastCorners.clear();
        missesById.clear();
        framesSinceAcquire = Integer.MAX_VALUE;
        vx = 0;
        vy = 0;
    }

    static Roi roiFromCorners(double[] corners, int margin, int width, int height) {
        if (corners == null || corners.length < 8) {
            return null;
        }
        for (double v : corners) {
            if (!Double.isFinite(v)) {
                return null;
            }
        }
        double minX = corners[0];
        double maxX = corners[0];
        double minY = corners[1];
        double maxY = corners[1];
        for (int i = 1; i < 4; i++) {
            minX = Math.min(minX, corners[i * 2]);
            maxX = Math.max(maxX, corners[i * 2]);
            minY = Math.min(minY, corners[i * 2 + 1]);
            maxY = Math.max(maxY, corners[i * 2 + 1]);
        }
        Roi roi =
                new Roi(
                                (int) Math.floor(minX) - margin,
                                (int) Math.floor(minY) - margin,
                                (int) Math.ceil(maxX - minX) + 2 * margin,
                                (int) Math.ceil(maxY - minY) + 2 * margin)
                        .clip(width, height);
        return roi.isUsable() ? roi : null;
    }

    static List<Roi> merge(List<Roi> rois) {
        if (rois.size() <= 1) {
            return List.copyOf(rois);
        }
        List<Roi> boxes = new ArrayList<>(rois);
        boolean changed = true;
        while (changed) {
            changed = false;
            List<Roi> merged = new ArrayList<>();
            boolean[] used = new boolean[boxes.size()];
            for (int i = 0; i < boxes.size(); i++) {
                if (used[i]) {
                    continue;
                }
                Roi a = boxes.get(i);
                int x0 = a.x();
                int y0 = a.y();
                int x1 = a.x() + a.w();
                int y1 = a.y() + a.h();
                for (int j = i + 1; j < boxes.size(); j++) {
                    Roi b = boxes.get(j);
                    if (used[j] || x1 < b.x() || b.x() + b.w() < x0 || y1 < b.y() || b.y() + b.h() < y0) {
                        continue;
                    }
                    x0 = Math.min(x0, b.x());
                    y0 = Math.min(y0, b.y());
                    x1 = Math.max(x1, b.x() + b.w());
                    y1 = Math.max(y1, b.y() + b.h());
                    used[j] = true;
                    changed = true;
                }
                merged.add(new Roi(x0, y0, x1 - x0, y1 - y0));
            }
            boxes = merged;
        }
        return boxes;
    }

    private static double[] centerDelta(double[] prev, double[] next) {
        return new double[] {meanX(next) - meanX(prev), meanY(next) - meanY(prev)};
    }

    private static double meanX(double[] corners) {
        return (corners[0] + corners[2] + corners[4] + corners[6]) * 0.25;
    }

    private static double meanY(double[] corners) {
        return (corners[1] + corners[3] + corners[5] + corners[7]) * 0.25;
    }

    /** Earlier lists win. Pass 16-px crops first so they beat a full-frame 32-px hit. */
    public static List<NapaObservation> mergeDetections(
            List<NapaObservation> first, List<NapaObservation> second, List<NapaObservation> third) {
        Map<Integer, NapaObservation> byId = new HashMap<>();
        putAllAbsent(byId, first);
        putAllAbsent(byId, second);
        putAllAbsent(byId, third);
        return new ArrayList<>(byId.values());
    }

    private static void putAllAbsent(
            Map<Integer, NapaObservation> byId, List<NapaObservation> group) {
        if (group == null) {
            return;
        }
        for (NapaObservation det : group) {
            byId.putIfAbsent(det.id(), det);
        }
    }
}
