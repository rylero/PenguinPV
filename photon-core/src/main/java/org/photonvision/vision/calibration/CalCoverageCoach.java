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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.opencv.core.Point;

/**
 * Tells the user which board poses are still missing. Bins snapshots by where the board sat in the
 * frame plus whether anyone filled the frame.
 */
public final class CalCoverageCoach {
    public static final String[] COLS = {"left", "center", "right"};
    public static final String[] ROWS = {"top", "middle", "bottom"};
    public static final String CLOSE = "close / fill the frame";

    private CalCoverageCoach() {}

    public record Status(List<String> filled, List<String> needed, double coveragePct) {
        public static Status empty() {
            return new Status(List.of(), allNeeded(), 0);
        }

        private static List<String> allNeeded() {
            var needed = new ArrayList<String>();
            for (String row : ROWS) {
                for (String col : COLS) {
                    needed.add(row + " " + col);
                }
            }
            needed.add(CLOSE);
            return needed;
        }
    }

    public static Status evaluate(List<List<Point>> snapshots, int imageWidth, int imageHeight) {
        if (imageWidth <= 0 || imageHeight <= 0) {
            return Status.empty();
        }
        Set<String> filled = new LinkedHashSet<>();
        if (snapshots != null) {
            for (List<Point> points : snapshots) {
                var pose = classify(points, imageWidth, imageHeight);
                if (pose != null) {
                    filled.add(pose);
                    if (isClose(points, imageWidth, imageHeight)) {
                        filled.add(CLOSE);
                    }
                }
            }
        }
        var needed = new ArrayList<String>();
        for (String row : ROWS) {
            for (String col : COLS) {
                String name = row + " " + col;
                if (!filled.contains(name)) {
                    needed.add(name);
                }
            }
        }
        if (!filled.contains(CLOSE)) {
            needed.add(CLOSE);
        }
        double coveragePct = filled.isEmpty() ? 0 : (filled.size() / 10.0);
        return new Status(List.copyOf(filled), List.copyOf(needed), Math.min(1.0, coveragePct));
    }

    public static String classify(List<Point> points, int imageWidth, int imageHeight) {
        if (points == null || points.isEmpty()) {
            return null;
        }
        double minX = points.get(0).x;
        double maxX = minX;
        double minY = points.get(0).y;
        double maxY = minY;
        for (Point p : points) {
            minX = Math.min(minX, p.x);
            maxX = Math.max(maxX, p.x);
            minY = Math.min(minY, p.y);
            maxY = Math.max(maxY, p.y);
        }
        double cx = (minX + maxX) * 0.5;
        double cy = (minY + maxY) * 0.5;
        int col = bin(cx, imageWidth);
        int row = bin(cy, imageHeight);
        return ROWS[row] + " " + COLS[col];
    }

    public static boolean isClose(List<Point> points, int imageWidth, int imageHeight) {
        if (points == null || points.isEmpty() || imageWidth <= 0 || imageHeight <= 0) {
            return false;
        }
        double minX = points.get(0).x;
        double maxX = minX;
        double minY = points.get(0).y;
        double maxY = minY;
        for (Point p : points) {
            minX = Math.min(minX, p.x);
            maxX = Math.max(maxX, p.x);
            minY = Math.min(minY, p.y);
            maxY = Math.max(maxY, p.y);
        }
        double area = (maxX - minX) * (maxY - minY);
        return area >= 0.28 * imageWidth * imageHeight;
    }

    private static int bin(double value, int span) {
        double t = value / span;
        if (t < 1.0 / 3.0) {
            return 0;
        }
        if (t < 2.0 / 3.0) {
            return 1;
        }
        return 2;
    }
}
