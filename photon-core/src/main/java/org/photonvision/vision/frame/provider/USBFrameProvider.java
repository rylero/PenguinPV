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

package org.photonvision.vision.frame.provider;

import org.opencv.core.Mat;
import org.photonvision.common.logging.LogGroup;
import org.photonvision.common.logging.Logger;
import org.photonvision.common.util.PhotonMetricsLog;
import org.photonvision.jni.CscoreExtras;
import org.photonvision.vision.frame.FrameThresholdType;
import org.photonvision.vision.opencv.CVMat;
import org.photonvision.vision.processes.VisionSourceSettables;
import org.wpilib.util.PixelFormat;
import org.wpilib.util.RawFrame;
import org.wpilib.vision.camera.CvSink;
import org.wpilib.vision.camera.ImageSink;
import org.wpilib.vision.camera.UsbCamera;
import org.wpilib.vision.camera.raw.RawSink;
import org.wpilib.vision.stream.CameraServer;

public class USBFrameProvider extends CpuImageProcessor {
    private final Logger logger;

    private UsbCamera camera = null;
    private ImageSink grabSink = null;
    private boolean grabRawJpeg = true;
    private int rawFails = 0;
    private boolean loggedGrabPath;

    @SuppressWarnings("SpellCheckingInspection")
    private VisionSourceSettables settables;

    private Runnable connectedCallback;

    private long lastTime = 0;

    @SuppressWarnings("SpellCheckingInspection")
    public USBFrameProvider(
            UsbCamera camera, VisionSourceSettables visionSettables, Runnable connectedCallback) {
        this.camera = camera;
        this.grabSink = new RawSink("pv_raw_" + camera.getName());
        this.grabSink.setSource(this.camera);
        this.logger =
                new Logger(
                        USBFrameProvider.class,
                        visionSettables.getConfiguration().nickname,
                        LogGroup.Camera);
        this.grabSink.setEnabled(true);

        this.settables = visionSettables;

        this.connectedCallback = connectedCallback;
    }

    final double CSCORE_DEFAULT_FRAME_TIMEOUT = 1.0 / 4.0;

    @Override
    public CapturedFrame getInputMat() {
        long t0 = System.nanoTime();
        if (!camera.isConnected()) {
            return new CapturedFrame(new CVMat(), settables.getFrameStaticProperties(), 0);
        }

        if (!cameraPropertiesCached) {
            onCameraConnected();
        }

        var cameraMode = settables.getCurrentVideoMode();
        if (cameraMode == null || cameraMode.width <= 0 || cameraMode.height <= 0) {
            return new CapturedFrame(new CVMat(), settables.getFrameStaticProperties(), 0);
        }

        var frame = new RawFrame();
        if (!grabRawJpeg) {
            frame.setInfo(
                    cameraMode.width, cameraMode.height, cameraMode.width * 3, PixelFormat.BGR);
        }

        long captureTimeNs =
                CscoreExtras.grabRawSinkFrameTimeoutLastTime(
                        grabSink.getHandle(),
                        frame.getNativeObj(),
                        CSCORE_DEFAULT_FRAME_TIMEOUT,
                        lastTime);
        lastTime = captureTimeNs;

        if (captureTimeNs == 0) {
            if (cameraPropertiesCached) {
                logger.error("Error grabbing image: " + grabSink.getError());
            }
            if (grabRawJpeg && cameraPropertiesCached && ++rawFails > 15) {
                fallbackToBgrSink();
            }
            frame.close();
            return new CapturedFrame(
                    new CVMat(), settables.getFrameStaticProperties(), captureTimeNs);
        }

        boolean wantGray = m_processType == FrameThresholdType.GREYSCALE;
        long decodedPtr = CscoreExtras.decodeFrame(frame.getNativeObj(), wantGray);
        frame.close();
        if (decodedPtr == 0) {
            logger.error("Failed to decode camera frame to " + (wantGray ? "gray" : "BGR"));
            if (grabRawJpeg && cameraPropertiesCached && ++rawFails > 15) {
                fallbackToBgrSink();
            }
            PhotonMetricsLog.lastGrabMs.set((System.nanoTime() - t0) / 1e6);
            return new CapturedFrame(
                    new CVMat(), settables.getFrameStaticProperties(), captureTimeNs);
        }

        if (!loggedGrabPath) {
            loggedGrabPath = true;
            logger.info(
                    grabRawJpeg
                            ? "USB grab: raw MJPEG + gray decode (turbojpeg if present)"
                            : "USB grab: BGR CvSink");
        }

        PhotonMetricsLog.lastGrabMs.set((System.nanoTime() - t0) / 1e6);
        return new CapturedFrame(
                new CVMat(new Mat(decodedPtr)),
                settables.getFrameStaticProperties(),
                captureTimeNs);
    }

    private void fallbackToBgrSink() {
        logger.warn("Raw MJPEG grab failed, falling back to BGR CvSink");
        grabRawJpeg = false;
        ImageSink old = grabSink;
        CvSink bgr = CameraServer.getVideo(this.camera);
        bgr.setEnabled(true);
        grabSink = bgr;
        if (old != null) {
            old.setEnabled(false);
            old.close();
        }
    }

    @Override
    public String getName() {
        return "USBFrameProvider - " + (grabSink != null ? grabSink.getName() : "none");
    }

    @Override
    public void release() {
        ImageSink grab = grabSink;
        grabSink = null;
        if (grab != null) {
            grab.close();
        }
    }

    @Override
    public void onCameraConnected() {
        logger.info("Camera connected! running callback");

        super.onCameraConnected();

        this.connectedCallback.run();
    }

    @Override
    public boolean checkCameraConnected() {
        return camera.isConnected();
    }

    public void updateSettables(VisionSourceSettables settables) {
        this.settables = settables;
    }
}
