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

package org.photonvision.jni;

/**
 * JNI for the NAPA C AprilTag detector (https://github.com/zwatx/NAPA).
 *
 * <p>NAPA. Copyright (c) 2026 Zachary Wilson.
 */
public final class NapaJni {
    public static final int MAX_DETECTIONS = 64;

    private NapaJni() {}

    /**
     * Create a detector for one family ("tag36h11", "tag16h5", ...).
     *
     * @return native handle, or 0 if the family is unknown
     */
    public static native long create(String family);

    public static native void destroy(long detector);

    /**
     * Detect tags in an 8-bit greyscale image.
     *
     * @param imageAddr pointer to the first pixel
     * @param stride row stride in bytes
     * @param corners output, 8 values per detection (x0,y0,...) in NAPA/OpenCV order, pixel-centre
     * @return number of detections written, or a negative NAPA error code
     */
    public static native int detect(
            long detector,
            long imageAddr,
            int width,
            int height,
            int stride,
            int minTagPx,
            int maxHamming,
            int minContrast,
            int minBorderCells,
            int sharpeningX100,
            int[] ids,
            int[] hammings,
            float[] decisionMargins,
            double[] corners,
            int maxOut);
}
