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

package org.photonvision.vision.camera;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class CameraIdentityTest {
    @Test
    public void readsLinuxByIdSerial() {
        String path = "/dev/v4l/by-id/usb-Arducam_Technology_Co.__Ltd._front-backup-video-index0";
        assertEquals("Arducam_Technology_Co.__Ltd._front-backup", CameraIdentity.byIdSerial(path));
    }

    @Test
    public void readsWindowsInstance() {
        String path =
                "\\\\?\\usb#vid_0c45&pid_6366&mi_00#7&f3abe03&1&0000#{e5323777-f976-4f5b-9b55-b94699c46e44}\\global";
        assertEquals("7&f3abe03&1&0000", CameraIdentity.windowsInstance(path));
    }

    @Test
    public void keysFollowTheCameraNotThePort() {
        var cam =
                new PVCameraInfo.PVUsbCameraInfo(
                        0,
                        "/dev/video0",
                        "Arducam OV9782 USB Camera",
                        new String[] {
                            "/dev/v4l/by-path/platform-usb-usb-0:1.3:1.0-video-index0",
                            "/dev/v4l/by-id/usb-Arducam_Technology_Co.__Ltd._front-backup-video-index0"
                        },
                        0x0c45,
                        0x6366);
        assertTrue(
                CameraIdentity.keys(cam)
                        .contains("serial:Arducam_Technology_Co.__Ltd._front-backup"));
        assertEquals(
                "Arducam_Technology_Co.__Ltd._front-backup", CameraIdentity.preferredSerial(cam));
        assertTrue(
                CameraIdentity.strongKeys(cam)
                        .contains("serial:Arducam_Technology_Co.__Ltd._front-backup"));
    }

    @Test
    public void sanitizeKitName() {
        assertEquals("front-backup", CameraIdentity.sanitizeKitName(" front backup "));
        assertEquals("cam_1", CameraIdentity.sanitizeKitName("cam_1"));
    }
}
