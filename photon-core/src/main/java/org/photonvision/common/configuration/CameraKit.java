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

package org.photonvision.common.configuration;

import io.avaje.jsonb.Json;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import org.photonvision.vision.calibration.CameraCalibrationCoefficients;
import org.photonvision.vision.camera.PVCameraInfo;

@Json
public class CameraKit {
    public String kitName = "";
    public List<String> identities = new ArrayList<>();
    public String modelName = "";
    public int vendorId;
    public int productId;
    public List<CameraCalibrationCoefficients> calibrations = new ArrayList<>();

    public CameraKit() {}

    public CameraKit(String kitName) {
        this.kitName = kitName;
    }

    public void rememberIdentity(PVCameraInfo info) {
        var merged = new LinkedHashSet<>(identities);
        merged.addAll(org.photonvision.vision.camera.CameraIdentity.keys(info));
        identities = new ArrayList<>(merged);
        if (info != null) {
            modelName = info.name();
        }
        if (info instanceof PVCameraInfo.PVUsbCameraInfo usb) {
            vendorId = usb.vendorId;
            productId = usb.productId;
        }
    }

    public void upsertCalibration(CameraCalibrationCoefficients calibration) {
        if (calibration == null) {
            return;
        }
        var slim =
                new CameraCalibrationCoefficients(
                        calibration.resolution,
                        calibration.cameraIntrinsics,
                        calibration.distCoeffs,
                        calibration.calobjectWarp,
                        List.of(),
                        calibration.calobjectSize,
                        calibration.calobjectSpacing,
                        calibration.lensmodel,
                        null);
        calibrations.removeIf(it -> it.resolution.equals(slim.resolution));
        calibrations.add(slim);
    }
}
