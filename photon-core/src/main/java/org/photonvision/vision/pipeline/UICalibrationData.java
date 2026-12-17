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

import io.avaje.jsonb.Json;
import org.opencv.objdetect.Objdetect;

@Json
public class UICalibrationData {
    public int videoModeIndex;
    public int count;
    public double squareSizeMeters;
    public int patternWidth;
    public int patternHeight;
    public BoardType boardType;
    public double markerSizeMeters;
    public boolean useOldPattern;
    public TagFamily tagFamily;
    public boolean autoCalibrate = false;

    // Null when no board is visible; otherwise whether the board has moved far enough from the last
    // snapshot and the user should hold still
    public Boolean movedFarEnough = null;

    public java.util.List<String> coverageFilled = java.util.List.of();
    public java.util.List<String> coverageNeeded = java.util.List.of();
    public double coveragePct = 0;

    public UICalibrationData() {}

    public UICalibrationData(
            int count,
            int videoModeIndex,
            double squareSizeMeters,
            double markerSizeMeters,
            int patternWidth,
            int patternHeight,
            BoardType boardType,
            boolean useOldPattern,
            TagFamily tagFamily,
            boolean autoCalibrate,
            Boolean movedFarEnough) {
        this(
                count,
                videoModeIndex,
                squareSizeMeters,
                markerSizeMeters,
                patternWidth,
                patternHeight,
                boardType,
                useOldPattern,
                tagFamily,
                autoCalibrate,
                movedFarEnough,
                java.util.List.of(),
                java.util.List.of(),
                0);
    }

    public UICalibrationData(
            int count,
            int videoModeIndex,
            double squareSizeMeters,
            double markerSizeMeters,
            int patternWidth,
            int patternHeight,
            BoardType boardType,
            boolean useOldPattern,
            TagFamily tagFamily,
            boolean autoCalibrate,
            Boolean movedFarEnough,
            java.util.List<String> coverageFilled,
            java.util.List<String> coverageNeeded,
            double coveragePct) {
        this.count = count;
        this.videoModeIndex = videoModeIndex;
        this.squareSizeMeters = squareSizeMeters;
        this.markerSizeMeters = markerSizeMeters;
        this.patternWidth = patternWidth;
        this.patternHeight = patternHeight;
        this.boardType = boardType;
        this.useOldPattern = useOldPattern;
        this.tagFamily = tagFamily;
        this.autoCalibrate = autoCalibrate;
        this.movedFarEnough = movedFarEnough;
        this.coverageFilled = coverageFilled != null ? coverageFilled : java.util.List.of();
        this.coverageNeeded = coverageNeeded != null ? coverageNeeded : java.util.List.of();
        this.coveragePct = coveragePct;
    }

    @Json
    public enum BoardType {
        CHESSBOARD,
        CHARUCOBOARD;

        @Json.Value
        int toValue() {
            return ordinal();
        }
    }

    @Json
    public enum TagFamily {
        Dict_4X4_1000(Objdetect.DICT_4X4_1000),
        Dict_5X5_1000(Objdetect.DICT_5X5_1000),
        Dict_6X6_1000(Objdetect.DICT_6X6_1000),
        Dict_7X7_1000(Objdetect.DICT_7X7_1000);

        private int value;

        // getter method
        public int getValue() {
            return this.value;
        }

        // enum constructor - cannot be public or protected
        private TagFamily(int value) {
            this.value = value;
        }

        @Json.Value
        int toValue() {
            return ordinal();
        }
    }

    @Override
    public String toString() {
        return "UICalibrationData{"
                + "videoModeIndex="
                + videoModeIndex
                + ", count="
                + count
                + ", squareSizeMeters="
                + squareSizeMeters
                + ", markerSizeMeters="
                + markerSizeMeters
                + ", patternWidth="
                + patternWidth
                + ", patternHeight="
                + patternHeight
                + ", boardType="
                + boardType
                + ", tagFamily="
                + tagFamily
                + ", useOldPattern="
                + useOldPattern
                + '}';
    }
}
