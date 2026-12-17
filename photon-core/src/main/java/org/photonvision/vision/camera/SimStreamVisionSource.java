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

import java.util.ArrayList;
import java.util.List;
import org.photonvision.common.configuration.CameraConfiguration;
import org.photonvision.vision.frame.FrameProvider;
import org.photonvision.vision.frame.FrameStaticProperties;
import org.photonvision.vision.frame.provider.SimStreamFrameProvider;
import org.photonvision.vision.processes.VisionSource;
import org.photonvision.vision.processes.VisionSourceSettables;
import org.wpilib.util.PixelFormat;
import org.wpilib.vision.camera.VideoMode;

/**
 * A camera fed by an MJPEG stream from a robot simulation. See docs/sim-stream-camera.md.
 *
 * <p>The stream decides the resolution: the single video mode follows whatever size the frames
 * arrive at, and the calibration for that resolution (if any) is applied.
 */
public class SimStreamVisionSource extends VisionSource {
    private final SimStreamSettables settables;
    private final SimStreamFrameProvider frameProvider;

    public SimStreamVisionSource(CameraConfiguration cameraConfiguration) {
        super(cameraConfiguration);
        if (cameraConfiguration.matchedCameraInfo.type() != CameraType.SimStream) {
            throw new IllegalArgumentException(
                    "SimStreamVisionSource requires a SimStream camera, got "
                            + cameraConfiguration.matchedCameraInfo);
        }
        if (getCameraConfiguration().cameraQuirks == null)
            getCameraConfiguration().cameraQuirks = QuirkyCamera.DefaultCamera;

        settables = new SimStreamSettables(cameraConfiguration);
        frameProvider =
                new SimStreamFrameProvider(
                        cameraConfiguration.nickname,
                        cameraConfiguration.matchedCameraInfo.path(),
                        settables::propertiesForResolution);
    }

    @Override
    public FrameProvider getFrameProvider() {
        return frameProvider;
    }

    @Override
    public VisionSourceSettables getSettables() {
        return settables;
    }

    @Override
    public boolean isVendorCamera() {
        return false;
    }

    @Override
    public void remakeSettables() {
        // Nothing to do; the stream has no device settings
    }

    @Override
    public boolean hasLEDs() {
        return false;
    }

    @Override
    public void release() {
        frameProvider.release();
    }

    public static class SimStreamSettables extends VisionSourceSettables {
        // Used until the first frame tells us the real resolution
        static final int DEFAULT_WIDTH = 1280;
        static final int DEFAULT_HEIGHT = 800;

        private VideoMode videoMode;

        SimStreamSettables(CameraConfiguration configuration) {
            super(configuration);
            setResolution(DEFAULT_WIDTH, DEFAULT_HEIGHT);
        }

        private void setResolution(int width, int height) {
            videoMode = new VideoMode(PixelFormat.MJPEG, width, height, 50);
            videoModes = new ArrayList<>(List.of(videoMode));
            calculateFrameStaticProps();
        }

        /**
         * Returns frame properties for a frame of the given size, switching the video mode (and so
         * the calibration in use) if the stream's resolution changed. Called on the vision thread
         * for every frame. A size of 0x0 (no frame) returns the current properties.
         */
        public synchronized FrameStaticProperties propertiesForResolution(int width, int height) {
            if (width > 0
                    && height > 0
                    && (width != videoMode.width || height != videoMode.height)) {
                logger.info(
                        "Sim stream resolution is "
                                + width
                                + "x"
                                + height
                                + (getConfiguration().calibrations.stream()
                                                .anyMatch(
                                                        c ->
                                                                c.resolution.width == width
                                                                        && c.resolution.height
                                                                                == height)
                                        ? " (calibrated)"
                                        : " (NO calibration for this resolution; 3D/solvePNP"
                                                + " results will be missing)"));
                setResolution(width, height);
            }
            return frameStaticProperties;
        }

        @Override
        public synchronized FrameStaticProperties getFrameStaticProperties() {
            return super.getFrameStaticProperties();
        }

        @Override
        public void setExposureRaw(double exposureRaw) {}

        @Override
        public void setAutoExposure(boolean cameraAutoExposure) {}

        @Override
        public void setBrightness(int brightness) {}

        @Override
        public void setGain(int gain) {}

        @Override
        public VideoMode getCurrentVideoMode() {
            return videoMode;
        }

        @Override
        protected void setVideoModeInternal(VideoMode videoMode) {
            // The stream decides the resolution
        }

        @Override
        public List<VideoMode> getAllVideoModes() {
            return videoModes;
        }

        @Override
        public double getMinExposureRaw() {
            return 1f;
        }

        @Override
        public double getMaxExposureRaw() {
            return 100f;
        }

        @Override
        public void setAutoWhiteBalance(boolean autowb) {}

        @Override
        public void setWhiteBalanceTemp(double temp) {}

        @Override
        public double getMaxWhiteBalanceTemp() {
            return 2;
        }

        @Override
        public double getMinWhiteBalanceTemp() {
            return 1;
        }
    }
}
