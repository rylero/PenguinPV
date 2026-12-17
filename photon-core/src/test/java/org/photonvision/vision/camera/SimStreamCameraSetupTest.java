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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.avaje.jsonb.Jsonb;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.photonvision.common.LoadJNI;
import org.photonvision.common.configuration.CameraConfiguration;
import org.photonvision.vision.pipeline.AprilTagPipelineSettings;

public class SimStreamCameraSetupTest {
    @BeforeAll
    public static void init() {
        LoadJNI.loadLibraries();
    }

    @Test
    public void parsesCameraSpec() {
        var spec = SimStreamCameraSetup.CameraSpec.parse("front=http://127.0.0.1:1181/?a=b=c");
        assertEquals("front", spec.nickname());
        assertEquals("http://127.0.0.1:1181/?a=b=c", spec.url());

        assertThrows(
                IllegalArgumentException.class,
                () -> SimStreamCameraSetup.CameraSpec.parse("http://127.0.0.1:1181/"));
        assertThrows(
                IllegalArgumentException.class,
                () -> SimStreamCameraSetup.CameraSpec.parse("front=127.0.0.1:1181"));
        assertThrows(
                IllegalArgumentException.class,
                () -> SimStreamCameraSetup.CameraSpec.parse("front="));
    }

    @Test
    public void parsesCompactCalibration() {
        var cal =
                SimStreamCameraSetup.parseCompactCalibration(
                        "1280x800:900.5,901.25,639.5,399.5:0.1,-0.2,0.001,0.002,0.03");
        assertEquals(1280, cal.resolution.width);
        assertEquals(800, cal.resolution.height);
        var k = cal.cameraIntrinsics.data;
        assertEquals(900.5, k[0]);
        assertEquals(639.5, k[2]);
        assertEquals(901.25, k[4]);
        assertEquals(399.5, k[5]);
        assertEquals(1.0, k[8]);
        assertEquals(5, cal.distCoeffs.data.length);
        assertEquals(-0.2, cal.distCoeffs.data[1]);

        var noDist = SimStreamCameraSetup.parseCompactCalibration("640x480:500,500,319.5,239.5");
        assertEquals(5, noDist.distCoeffs.data.length);
        assertEquals(0.0, noDist.distCoeffs.data[0]);

        assertThrows(
                IllegalArgumentException.class,
                () -> SimStreamCameraSetup.parseCompactCalibration("640x480:500,500,319.5"));
        assertThrows(
                IllegalArgumentException.class,
                () -> SimStreamCameraSetup.parseCompactCalibration("640:500,500,319.5,239.5"));
    }

    @Test
    public void createsNewConfigWithDefaultPipeline() {
        var spec = new SimStreamCameraSetup.CameraSpec("sim", "http://127.0.0.1:1190/");
        var cal = SimStreamCameraSetup.parseCompactCalibration("640x480:500,500,319.5,239.5");
        var conf = SimStreamCameraSetup.createOrUpdate(null, spec, cal);

        assertEquals("sim", conf.uniqueName);
        assertEquals("sim", conf.nickname);
        assertEquals(CameraType.SimStream, conf.matchedCameraInfo.type());
        assertEquals("http://127.0.0.1:1190/", conf.matchedCameraInfo.path());
        assertEquals(1, conf.calibrations.size());
        var pipe = assertInstanceOf(AprilTagPipelineSettings.class, conf.pipelineSettings.get(0));
        assertEquals(1, pipe.threads);
        assertEquals(true, pipe.solvePNPEnabled);
        assertEquals(true, pipe.doMultiTarget);
    }

    @Test
    public void updatingKeepsPipelinesAndReplacesSameResolutionCalibration() {
        var spec = new SimStreamCameraSetup.CameraSpec("sim", "http://127.0.0.1:1190/");
        var conf =
                SimStreamCameraSetup.createOrUpdate(
                        null,
                        spec,
                        SimStreamCameraSetup.parseCompactCalibration(
                                "640x480:500,500,319.5,239.5"));
        ((AprilTagPipelineSettings) conf.pipelineSettings.get(0)).decimate = 3;
        conf.deactivated = true;

        var moved = new SimStreamCameraSetup.CameraSpec("sim", "http://127.0.0.1:2000/");
        var updated =
                SimStreamCameraSetup.createOrUpdate(
                        conf,
                        moved,
                        SimStreamCameraSetup.parseCompactCalibration(
                                "640x480:600,600,319.5,239.5"));
        assertSame(conf, updated);
        assertFalse(updated.deactivated);
        assertEquals("http://127.0.0.1:2000/", updated.matchedCameraInfo.path());
        assertEquals(3, ((AprilTagPipelineSettings) updated.pipelineSettings.get(0)).decimate);
        assertEquals(1, updated.calibrations.size());
        assertEquals(600, updated.calibrations.get(0).cameraIntrinsics.data[0]);
    }

    @Test
    public void refusesToTakeOverNonSimCamera() {
        var usb =
                new CameraConfiguration(
                        PVCameraInfo.fromFileInfo("/tmp/x.jpg", "sim"), "sim", "sim");
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        SimStreamCameraSetup.createOrUpdate(
                                usb,
                                new SimStreamCameraSetup.CameraSpec("sim", "http://127.0.0.1:1/"),
                                null));
    }

    @Test
    public void cameraInfoJsonRoundTrips() {
        var info = PVCameraInfo.fromSimStreamInfo("http://127.0.0.1:1190/stream.mjpg", "front");
        var json = Jsonb.instance().type(PVCameraInfo.class).toJson(info);
        var back = Jsonb.instance().type(PVCameraInfo.class).fromJson(json);
        assertEquals(info, back);
        assertEquals(CameraType.SimStream, back.type());
    }
}
