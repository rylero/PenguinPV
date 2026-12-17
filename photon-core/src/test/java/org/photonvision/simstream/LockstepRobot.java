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

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeoutException;
import org.photonvision.common.networktables.PacketSubscriber;
import org.photonvision.targeting.PhotonPipelineResult;
import org.wpilib.networktables.NetworkTable;
import org.wpilib.networktables.PubSubOption;

/**
 * Reference implementation of the robot side of the sim stream lockstep
 * (docs/sim-stream-camera.md): serve frame N, then block until a result with exactly that capture
 * timestamp arrives, failing loudly after a wall-clock timeout. Subscribes to results exactly like
 * photonlib's PhotonCamera.
 */
public class LockstepRobot implements AutoCloseable {
    private final SimStreamTestServer server;
    private final PacketSubscriber<PhotonPipelineResult> results;
    private final List<PhotonPipelineResult> strays = new ArrayList<>();

    /**
     * @param photonTable The /photonvision table on the robot's NT instance
     */
    public LockstepRobot(NetworkTable photonTable, String cameraName, SimStreamTestServer server) {
        this.server = server;
        var raw =
                photonTable
                        .getSubTable(cameraName)
                        .getRawTopic("rawBytes")
                        .subscribe(
                                PhotonPipelineResult.photonStruct.getTypeString(),
                                new byte[0],
                                PubSubOption.periodic(0.01),
                                PubSubOption.SEND_ALL,
                                PubSubOption.pollStorage(20));
        results = new PacketSubscriber<>(raw, PhotonPipelineResult.photonStruct);
    }

    /** Sends one frame and waits for its result. */
    public PhotonPipelineResult step(
            byte[] jpeg, long captureNanos, long seq, boolean microsHeader, Duration timeout)
            throws IOException, TimeoutException, InterruptedException {
        server.sendFrame(jpeg, "image/jpeg", captureNanos, microsHeader, seq);

        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            for (var change : results.getAllChanges()) {
                var r = change.value;
                if (r == null) continue;
                if (r.metadata.captureTimestampNanos == captureNanos) {
                    return r;
                }
                // Anything else is a result no frame of ours asked for (or a duplicate)
                System.out.println(
                        "Stray result while waiting for seq "
                                + seq
                                + ": seq="
                                + r.metadata.sequenceID
                                + " capNs="
                                + r.metadata.captureTimestampNanos);
                strays.add(r);
            }
            Thread.sleep(1);
        }
        throw new TimeoutException(
                "No PhotonVision result for frame seq "
                        + seq
                        + " (capture "
                        + captureNanos
                        + " ns) within "
                        + timeout.toMillis()
                        + " ms");
    }

    /**
     * Drops results that arrived before the first frame was sent. A new NT subscriber receives the
     * topic's current value, which can be the last result of an earlier PhotonVision session.
     *
     * @return The discarded results
     */
    public List<PhotonPipelineResult> discardPending() {
        var discarded = new ArrayList<PhotonPipelineResult>();
        for (var change : results.getAllChanges()) {
            if (change.value != null) discarded.add(change.value);
        }
        return discarded;
    }

    /** Results received that didn't match the frame being waited on. */
    public List<PhotonPipelineResult> strays() {
        return strays;
    }

    @Override
    public void close() {
        results.close();
    }
}
