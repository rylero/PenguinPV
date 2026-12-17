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

package org.photonvision.simstream;

import java.util.List;
import org.photonvision.targeting.PhotonPipelineResult;
import org.photonvision.targeting.PnpResult;
import org.photonvision.targeting.TargetCorner;
import org.wpilib.math.geometry.Transform3d;

/**
 * Formats a {@link PhotonPipelineResult} as one line of text with every double at full precision
 * (Double.toString round-trips exactly), so two runs can be compared byte for byte. Excludes
 * nothing but the NT receive time; metadata timestamps are included because in sim-time mode they
 * must be exactly the robot's capture time too.
 */
public final class SimStreamResultLog {
    private SimStreamResultLog() {}

    public static String format(PhotonPipelineResult r) {
        var sb = new StringBuilder();
        sb.append("seq=").append(r.metadata.sequenceID);
        sb.append(" capNs=").append(r.metadata.captureTimestampNanos);
        sb.append(" pubNs=").append(r.metadata.publishTimestampNanos);
        sb.append(" pong=").append(r.metadata.timeSinceLastPong);
        sb.append(" n=").append(r.targets.size());
        for (var t : r.targets) {
            sb.append(" [id=").append(t.fiducialId);
            sb.append(" yaw=").append(t.yaw);
            sb.append(" pitch=").append(t.pitch);
            sb.append(" area=").append(t.area);
            sb.append(" skew=").append(t.skew);
            sb.append(" amb=").append(t.poseAmbiguity);
            sb.append(" best=").append(tf(t.bestCameraToTarget));
            sb.append(" alt=").append(tf(t.altCameraToTarget));
            sb.append(" corners=").append(corners(t.detectedCorners));
            sb.append(" rect=").append(corners(t.minAreaRectCorners));
            sb.append(" obj=").append(t.objDetectId).append('/').append(t.objDetectConf);
            sb.append(']');
        }
        if (r.multitagResult.isPresent()) {
            var m = r.multitagResult.get();
            sb.append(" multitag={ids=").append(m.fiducialIDsUsed);
            sb.append(' ').append(pnp(m.estimatedPose)).append('}');
        } else {
            sb.append(" multitag=none");
        }
        return sb.toString();
    }

    private static String pnp(PnpResult p) {
        return "best="
                + tf(p.best)
                + " bestErr="
                + p.bestReprojErr
                + " alt="
                + tf(p.alt)
                + " altErr="
                + p.altReprojErr
                + " amb="
                + p.ambiguity;
    }

    private static String tf(Transform3d t) {
        if (t == null) return "null";
        var q = t.getRotation().getQuaternion();
        return "(" + t.getX() + "," + t.getY() + "," + t.getZ() + "|" + q.getW() + "," + q.getX()
                + "," + q.getY() + "," + q.getZ() + ")";
    }

    private static String corners(List<TargetCorner> cs) {
        if (cs == null) return "null";
        var sb = new StringBuilder("(");
        for (int i = 0; i < cs.size(); i++) {
            if (i > 0) sb.append(';');
            sb.append(cs.get(i).x).append(',').append(cs.get(i).y);
        }
        return sb.append(')').toString();
    }
}
