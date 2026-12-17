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

import io.avaje.jsonb.Json;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.wpilib.math.geometry.Pose3d;
import org.wpilib.math.geometry.Quaternion;
import org.wpilib.math.geometry.Rotation3d;
import org.wpilib.math.geometry.Transform3d;
import org.wpilib.math.geometry.Translation3d;

/**
 * Inverse camera-on-robot calibration. The robot is parked at a known pose relative to one
 * AprilTag. PhotonVision already reports {@code cameraToTarget} in NWU. That plus the known
 * robot-to-tag pose gives {@code robotToCamera}, which is what robot code / PhotonPoseEstimator
 * wants.
 *
 * <p>Layout (tag-local NWU: +X out of the tag, +Y left of the tag, +Z up):
 *
 * <ul>
 *   <li>{@code distanceM} — robot origin in front of the tag
 *   <li>{@code offsetM} — positive to the right when looking at the tag
 *   <li>{@code yawDeg} — 0 = robot facing the tag, CCW positive
 * </ul>
 */
public class CameraMountCalibrator {
    public static final int MAX_SAMPLES = 500;

    @Json
    public static class Layout {
        public int tagId = -1;
        public double distanceM = 1.0;
        public double offsetM = 0;
        public double yawDeg = 0;
        public double tagZM = 0.308;
        public double robotZM = 0;
    }

    @Json
    public static class PoseDto {
        public int tagId = -1;
        public double x;
        public double y;
        public double z;
        public double roll;
        public double pitch;
        public double yaw;
        public double rollDeg;
        public double pitchDeg;
        public double yawDeg;
        public double qw = 1;
        public double qx;
        public double qy;
        public double qz;
    }

    @Json
    public static class Status {
        public boolean ok = true;
        public String message = "No mount samples this session.";
        public String error;
        public int samples;
        public Layout layout = new Layout();
        public PoseDto mean;
        public PoseDto stdev;
        public PoseDto last;
        public PoseDto live;
        public String liveError;
        public boolean saved;
        public PoseDto savedPose;
        public String robotCode;
    }

    public record TagObservation(int id, Transform3d cameraToTarget, double ambiguity) {}

    private final Layout layout = new Layout();
    private final List<PoseDto> samples = new ArrayList<>();

    public synchronized void setLayout(Layout src) {
        if (src == null) return;
        layout.tagId = src.tagId;
        layout.distanceM = src.distanceM;
        layout.offsetM = src.offsetM;
        layout.yawDeg = src.yawDeg;
        layout.tagZM = src.tagZM;
        layout.robotZM = src.robotZM;
    }

    public synchronized Layout layout() {
        var copy = new Layout();
        copy.tagId = layout.tagId;
        copy.distanceM = layout.distanceM;
        copy.offsetM = layout.offsetM;
        copy.yawDeg = layout.yawDeg;
        copy.tagZM = layout.tagZM;
        copy.robotZM = layout.robotZM;
        return copy;
    }

    public synchronized Optional<String> capture(List<TagObservation> tags) {
        var sample = solve(layout, tags);
        if (sample.isEmpty()) {
            return Optional.of(sample.error);
        }
        if (samples.size() >= MAX_SAMPLES) {
            samples.remove(0);
        }
        samples.add(sample.pose);
        return Optional.empty();
    }

    public synchronized void reset() {
        samples.clear();
    }

    public synchronized int sampleCount() {
        return samples.size();
    }

    public synchronized Status status(List<TagObservation> liveTags, PoseDto savedPose) {
        var status = new Status();
        status.layout = layout();
        status.samples = samples.size();
        if (!samples.isEmpty()) {
            status.mean = meanOf(samples);
            status.stdev = stdevOf(samples, status.mean);
            status.last = samples.get(samples.size() - 1);
            status.message = "Session has " + samples.size() + " sample(s).";
        }
        var live = solve(layout, liveTags);
        if (live.isEmpty()) {
            status.liveError = live.error;
        } else {
            status.live = live.pose;
        }
        if (savedPose != null) {
            status.saved = true;
            status.savedPose = savedPose;
            status.robotCode = robotCodeSnippet(savedPose);
        } else if (status.mean != null) {
            status.robotCode = robotCodeSnippet(status.mean);
        }
        return status;
    }

    public synchronized Optional<PoseDto> meanPose() {
        if (samples.isEmpty()) return Optional.empty();
        return Optional.of(meanOf(samples));
    }

    public static Pose3d tagRelativeRobotPose(Layout layout) {
        var translation =
                new Translation3d(layout.distanceM, layout.offsetM, layout.robotZM - layout.tagZM);
        var rotation = new Rotation3d(0.0, 0.0, Math.PI + Math.toRadians(layout.yawDeg));
        return new Pose3d(translation, rotation);
    }

    /** {@code robotToCamera} such that {@code fieldToRobot.plus(robotToCamera) = fieldToCamera}. */
    public static Transform3d robotToCamera(Transform3d cameraToTarget, Layout layout) {
        Transform3d robotToCamera = robotToCameraUnchecked(cameraToTarget, layout);
        // PnP's ambiguous / wrong-winding solution has the tag turned 180° about its own Y axis,
        // so the camera appears to look into the robot. The tag's position in the camera frame
        // is still right; only its orientation is wrong. Flip the tag rotation before inverting,
        // so the camera's translation is recomputed rather than carried over from the bad solve.
        if (looksBackward(robotToCamera)) {
            var flippedTarget =
                    new Transform3d(
                            cameraToTarget.getTranslation(),
                            new Rotation3d(0.0, Math.PI, 0.0)
                                    .rotateBy(cameraToTarget.getRotation()));
            var corrected = robotToCameraUnchecked(flippedTarget, layout);
            if (!looksBackward(corrected)) {
                robotToCamera = corrected;
            }
        }
        return robotToCamera;
    }

    private static Transform3d robotToCameraUnchecked(
            Transform3d cameraToTarget, Layout layout) {
        Pose3d tagToRobot = tagRelativeRobotPose(layout);
        Pose3d tagToCamera = new Pose3d().plus(cameraToTarget.inverse());
        return tagToCamera.minus(tagToRobot);
    }

    private static boolean looksBackward(Transform3d robotToCamera) {
        return new Translation3d(1.0, 0.0, 0.0).rotateBy(robotToCamera.getRotation()).getX()
                < 0.0;
    }

    public static PoseDto toDto(int tagId, Transform3d robotToCamera) {
        var dto = new PoseDto();
        dto.tagId = tagId;
        dto.x = robotToCamera.getX();
        dto.y = robotToCamera.getY();
        dto.z = robotToCamera.getZ();
        var rot = robotToCamera.getRotation();
        dto.roll = rot.getX();
        dto.pitch = rot.getY();
        dto.yaw = rot.getZ();
        dto.rollDeg = Math.toDegrees(dto.roll);
        dto.pitchDeg = Math.toDegrees(dto.pitch);
        dto.yawDeg = Math.toDegrees(dto.yaw);
        Quaternion q = rot.getQuaternion();
        dto.qw = q.getW();
        dto.qx = q.getX();
        dto.qy = q.getY();
        dto.qz = q.getZ();
        return dto;
    }

    public static Transform3d fromDto(PoseDto dto) {
        if (dto == null) return new Transform3d();
        return new Transform3d(
                new Translation3d(dto.x, dto.y, dto.z),
                new Rotation3d(dto.roll, dto.pitch, dto.yaw));
    }

    public static String robotCodeSnippet(PoseDto p) {
        return String.format(
                "new Transform3d(new Translation3d(%.4f, %.4f, %.4f), new Rotation3d(Units.degreesToRadians(%.3f), Units.degreesToRadians(%.3f), Units.degreesToRadians(%.3f)))",
                p.x, p.y, p.z, p.rollDeg, p.pitchDeg, p.yawDeg);
    }

    private static final class SolveResult {
        final PoseDto pose;
        final String error;

        SolveResult(PoseDto pose, String error) {
            this.pose = pose;
            this.error = error;
        }

        boolean isEmpty() {
            return pose == null;
        }
    }

    static SolveResult solve(Layout layout, List<TagObservation> tags) {
        if (tags == null || tags.isEmpty()) {
            return new SolveResult(
                    null, "No AprilTag 3D pose in this frame. Enable 3D / solvePNP.");
        }
        TagObservation chosen = null;
        if (layout.tagId >= 0) {
            for (var tag : tags) {
                if (tag.id() == layout.tagId) {
                    chosen = tag;
                    break;
                }
            }
            if (chosen == null) {
                return new SolveResult(null, "Tag " + layout.tagId + " is not in view.");
            }
        } else {
            double bestScore = Double.POSITIVE_INFINITY;
            for (var tag : tags) {
                double n = tag.cameraToTarget().getTranslation().getNorm();
                if (n < 1e-6) continue;
                double amb = tag.ambiguity() < 0 ? 1.0 : tag.ambiguity();
                double score = amb + n * 0.01;
                if (score < bestScore) {
                    bestScore = score;
                    chosen = tag;
                }
            }
            if (chosen == null) {
                chosen = tags.get(0);
            }
        }
        if (chosen.cameraToTarget().getTranslation().getNorm() < 1e-6) {
            return new SolveResult(
                    null, "Tag pose is zero. Enable 3D / solvePNP on the AprilTag pipeline.");
        }
        var xf = robotToCamera(chosen.cameraToTarget(), layout);
        return new SolveResult(toDto(chosen.id(), xf), null);
    }

    static PoseDto meanOf(List<PoseDto> samples) {
        double x = 0, y = 0, z = 0, qw = 0, qx = 0, qy = 0, qz = 0;
        for (var p : samples) {
            x += p.x;
            y += p.y;
            z += p.z;
            double w = p.qw, ix = p.qx, iy = p.qy, iz = p.qz;
            if (qw * w + qx * ix + qy * iy + qz * iz < 0) {
                w = -w;
                ix = -ix;
                iy = -iy;
                iz = -iz;
            }
            qw += w;
            qx += ix;
            qy += iy;
            qz += iz;
        }
        int n = samples.size();
        x /= n;
        y /= n;
        z /= n;
        double qn = Math.sqrt(qw * qw + qx * qx + qy * qy + qz * qz);
        if (qn > 0) {
            qw /= qn;
            qx /= qn;
            qy /= qn;
            qz /= qn;
        }
        var rot = new Rotation3d(new Quaternion(qw, qx, qy, qz));
        return toDto(
                samples.get(samples.size() - 1).tagId,
                new Transform3d(new Translation3d(x, y, z), rot));
    }

    static PoseDto stdevOf(List<PoseDto> samples, PoseDto mean) {
        var s = new PoseDto();
        int n = samples.size();
        if (n < 2) return s;
        double sx = 0, sy = 0, sz = 0, sr = 0, sp = 0, syaw = 0;
        for (var p : samples) {
            sx += sq(p.x - mean.x);
            sy += sq(p.y - mean.y);
            sz += sq(p.z - mean.z);
            sr += sq(wrap(p.roll - mean.roll));
            sp += sq(wrap(p.pitch - mean.pitch));
            syaw += sq(wrap(p.yaw - mean.yaw));
        }
        double d = n - 1;
        s.x = Math.sqrt(sx / d);
        s.y = Math.sqrt(sy / d);
        s.z = Math.sqrt(sz / d);
        s.roll = Math.sqrt(sr / d);
        s.pitch = Math.sqrt(sp / d);
        s.yaw = Math.sqrt(syaw / d);
        s.rollDeg = Math.toDegrees(s.roll);
        s.pitchDeg = Math.toDegrees(s.pitch);
        s.yawDeg = Math.toDegrees(s.yaw);
        return s;
    }

    private static double sq(double v) {
        return v * v;
    }

    private static double wrap(double a) {
        while (a > Math.PI) a -= 2 * Math.PI;
        while (a < -Math.PI) a += 2 * Math.PI;
        return a;
    }
}
