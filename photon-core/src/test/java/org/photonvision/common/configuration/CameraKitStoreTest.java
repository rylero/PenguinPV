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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.opencv.core.Size;
import org.photonvision.common.LoadJNI;
import org.photonvision.vision.calibration.CameraCalibrationCoefficients;
import org.photonvision.vision.calibration.CameraLensModel;
import org.photonvision.vision.calibration.JsonMatOfDouble;
import org.photonvision.vision.camera.PVCameraInfo;

public class CameraKitStoreTest {
    @BeforeAll
    public static void load() {
        LoadJNI.loadLibraries();
    }

    @Test
    public void restoresCalibrationWhenTheSameCameraMovesPorts() throws Exception {
        var dir = Files.createTempDirectory("camera-kits");
        var store = new CameraKitStore(dir);

        var firstPort =
                usb(
                        "/dev/video0",
                        "/dev/v4l/by-path/platform-usb-0:1.1:1.0-video-index0",
                        "/dev/v4l/by-id/usb-Arducam_Technology_Co.__Ltd._front-backup-video-index0");
        var config = new CameraConfiguration(firstPort);
        config.kitName = "front-backup";
        config.addCalibration(dummyCal(1280, 800));
        store.remember(config);

        var otherPort =
                usb(
                        "/dev/video2",
                        "/dev/v4l/by-path/platform-usb-0:1.4:1.0-video-index0",
                        "/dev/v4l/by-id/usb-Arducam_Technology_Co.__Ltd._front-backup-video-index0");
        var restored = new CameraConfiguration(otherPort);
        assertTrue(store.applyTo(restored));
        assertEquals("front-backup", restored.kitName);
        assertEquals(1, restored.calibrations.size());
        assertEquals(1280, restored.calibrations.get(0).resolution.width, 1e-6);
    }

    @Test
    public void sameModelWithoutSerialDoesNotStealCalibration() throws Exception {
        var dir = Files.createTempDirectory("camera-kits");
        var store = new CameraKitStore(dir);

        var named =
                usb(
                        "/dev/video0",
                        "/dev/v4l/by-path/platform-usb-0:1.1:1.0-video-index0",
                        "/dev/v4l/by-id/usb-Arducam_Technology_Co.__Ltd._front-backup-video-index0");
        var config = new CameraConfiguration(named);
        config.kitName = "front-backup";
        config.addCalibration(dummyCal(1280, 800));
        store.remember(config);

        var spareNoSerial =
                new PVCameraInfo.PVUsbCameraInfo(
                        1,
                        "/dev/video2",
                        "Arducam OV9782 USB Camera",
                        new String[] {"/dev/v4l/by-path/platform-usb-0:1.4:1.0-video-index0"},
                        0x0c45,
                        0x6366);
        var spare = new CameraConfiguration(spareNoSerial);
        assertTrue(store.find(spareNoSerial).isEmpty());
        org.junit.jupiter.api.Assertions.assertFalse(store.applyTo(spare));
        assertTrue(spare.calibrations.isEmpty());

        spare.kitName = "front-backup";
        assertTrue(store.applyTo(spare));
        assertEquals(1, spare.calibrations.size());
    }

    private static PVCameraInfo usb(String path, String byPath, String byId) {
        return new PVCameraInfo.PVUsbCameraInfo(
                0, path, "Arducam OV9782 USB Camera", new String[] {byPath, byId}, 0x0c45, 0x6366);
    }

    private static CameraCalibrationCoefficients dummyCal(int width, int height) {
        return new CameraCalibrationCoefficients(
                new Size(width, height),
                new JsonMatOfDouble(3, 3, new double[] {1, 0, 0, 0, 1, 0, 0, 0, 1}),
                new JsonMatOfDouble(1, 5, new double[] {0, 0, 0, 0, 0}),
                new double[0],
                List.of(),
                new Size(),
                0,
                CameraLensModel.LENSMODEL_OPENCV,
                null);
    }
}
