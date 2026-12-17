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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.wpilib.math.geometry.Pose3d;
import org.wpilib.math.geometry.Rotation3d;
import org.wpilib.math.geometry.Transform3d;
import org.wpilib.math.geometry.Translation3d;

public class CameraMountCalibratorTest {
    @Test
    public void identityWhenCameraIsAtRobotOriginFacingTag() {
        var layout = new CameraMountCalibrator.Layout();
        layout.distanceM = 1.0;
        layout.offsetM = 0;
        layout.yawDeg = 0;
        layout.tagZM = 0.3;
        layout.robotZM = 0.3;

        // Tag 1 m in front of the camera, 180 yaw: camera looking at the tag.
        var cameraToTarget =
                new Transform3d(
                        new Translation3d(1.0, 0.0, 0.0), new Rotation3d(0.0, 0.0, Math.PI));
        var robotToCamera = CameraMountCalibrator.robotToCamera(cameraToTarget, layout);
        assertEquals(0.0, robotToCamera.getX(), 1e-9);
        assertEquals(0.0, robotToCamera.getY(), 1e-9);
        assertEquals(0.0, robotToCamera.getZ(), 1e-9);
        assertEquals(0.0, robotToCamera.getRotation().getX(), 1e-9);
        assertEquals(0.0, robotToCamera.getRotation().getY(), 1e-9);
        assertEquals(0.0, robotToCamera.getRotation().getZ(), 1e-9);
    }

    @Test
    public void cameraForwardOnRobot() {
        var layout = new CameraMountCalibrator.Layout();
        layout.distanceM = 1.0;
        layout.offsetM = 0;
        layout.yawDeg = 0;
        layout.tagZM = 0.3;
        layout.robotZM = 0.3;

        // Camera is 20 cm in front of the robot origin, so 80 cm from the tag.
        var cameraToTarget =
                new Transform3d(
                        new Translation3d(0.8, 0.0, 0.0), new Rotation3d(0.0, 0.0, Math.PI));
        var robotToCamera = CameraMountCalibrator.robotToCamera(cameraToTarget, layout);
        assertEquals(0.2, robotToCamera.getX(), 1e-9);
        assertEquals(0.0, robotToCamera.getY(), 1e-9);
        assertEquals(0.0, robotToCamera.getZ(), 1e-9);
    }

    @Test
    public void downwardCameraKeepsNegativePitch() {
        var layout = new CameraMountCalibrator.Layout();
        layout.distanceM = 1.0;
        layout.tagZM = 0.3;
        layout.robotZM = 0.3;
        var pitchDown = -Math.toRadians(25.0);
        var robotToCameraExpected =
                new Transform3d(new Translation3d(), new Rotation3d(0.0, pitchDown, 0.0));
        var tagToRobot = CameraMountCalibrator.tagRelativeRobotPose(layout);
        var tagToCamera = tagToRobot.plus(robotToCameraExpected);
        var cameraToTarget = new Transform3d(new Pose3d(), tagToCamera).inverse();
        var robotToCamera = CameraMountCalibrator.robotToCamera(cameraToTarget, layout);
        assertEquals(0.0, robotToCamera.getX(), 1e-9);
        assertEquals(pitchDown, robotToCamera.getRotation().getY(), 1e-6);
        var forward = new Translation3d(1, 0, 0).rotateBy(robotToCamera.getRotation());
        assertTrue(forward.getX() > 0.0);
    }

    @Test
    public void windingFlippedCameraLooksOutNotIn() {
        var layout = new CameraMountCalibrator.Layout();
        layout.distanceM = 1.0;
        layout.tagZM = 0.3;
        layout.robotZM = 0.3;
        var good =
                new Transform3d(
                        new Translation3d(1.0, 0.0, 0.0), new Rotation3d(0.0, 0.0, Math.PI));
        var flipped =
                new Transform3d(
                        good.getTranslation(),
                        good.getRotation().rotateBy(new Rotation3d(0.0, Math.PI, 0.0)));
        var robotToCamera = CameraMountCalibrator.robotToCamera(flipped, layout);
        var forward = new Translation3d(1, 0, 0).rotateBy(robotToCamera.getRotation());
        assertTrue(forward.getX() > 0.0, "camera +X should point out the front of the robot");
        assertEquals(0.0, robotToCamera.getX(), 1e-6);
        assertEquals(0.0, robotToCamera.getRotation().getY(), 1e-6);
    }

    @Test
    public void captureUsesSpecifiedTag() {
        var calib = new CameraMountCalibrator();
        var layout = new CameraMountCalibrator.Layout();
        layout.tagId = 27;
        layout.distanceM = 1.0;
        layout.tagZM = 0.3;
        layout.robotZM = 0.3;
        calib.setLayout(layout);

        var other =
                new CameraMountCalibrator.TagObservation(
                        1,
                        new Transform3d(
                                new Translation3d(2.0, 0.0, 0.0),
                                new Rotation3d(0.0, 0.0, Math.PI)),
                        0.1);
        var wanted =
                new CameraMountCalibrator.TagObservation(
                        27,
                        new Transform3d(
                                new Translation3d(1.0, 0.0, 0.0),
                                new Rotation3d(0.0, 0.0, Math.PI)),
                        0.05);
        assertTrue(calib.capture(List.of(other, wanted)).isEmpty());
        assertEquals(1, calib.sampleCount());
        var mean = calib.meanPose().orElseThrow();
        assertEquals(27, mean.tagId);
        assertEquals(0.0, mean.x, 1e-9);
    }
}
