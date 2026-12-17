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

import io.avaje.jsonb.Jsonb;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.opencv.core.Size;
import org.photonvision.common.configuration.CameraConfiguration;
import org.photonvision.vision.apriltag.AprilTagFamily;
import org.photonvision.vision.calibration.CameraCalibrationCoefficients;
import org.photonvision.vision.calibration.CameraLensModel;
import org.photonvision.vision.calibration.JsonMatOfDouble;
import org.photonvision.vision.pipeline.AprilTagPipelineSettings;
import org.photonvision.vision.pipeline.CVPipelineSettings;
import org.photonvision.vision.target.TargetModel;

/**
 * Builds camera configurations for sim stream cameras from command-line style specs, so
 * PhotonVision can be started headless with fixed cameras. See docs/sim-stream-camera.md.
 */
public final class SimStreamCameraSetup {
    private SimStreamCameraSetup() {}

    /** A {@code <nickname>=<url>} camera spec. */
    public record CameraSpec(String nickname, String url) {
        public static CameraSpec parse(String spec) {
            int eq = spec.indexOf('=');
            if (eq <= 0 || eq == spec.length() - 1) {
                throw new IllegalArgumentException(
                        "Expected <nickname>=<url> for a sim camera, got '" + spec + "'");
            }
            String nickname = spec.substring(0, eq).trim();
            String url = spec.substring(eq + 1).trim();
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                throw new IllegalArgumentException(
                        "Sim camera URL must be http(s)://..., got '" + url + "'");
            }
            return new CameraSpec(nickname, url);
        }
    }

    /**
     * Parses a {@code <nickname>=<calibration>} spec, where the calibration is either a path to a
     * PhotonVision calibration JSON file (as exported from the UI) or the compact form {@code
     * <width>x<height>:<fx>,<fy>,<cx>,<cy>[:<d0>,<d1>,...]} (OpenCV distortion coefficients; zero
     * distortion if omitted).
     *
     * @return nickname -> calibration
     */
    public static Map.Entry<String, CameraCalibrationCoefficients> parseCalibrationSpec(
            String spec) {
        int eq = spec.indexOf('=');
        if (eq <= 0 || eq == spec.length() - 1) {
            throw new IllegalArgumentException(
                    "Expected <nickname>=<calibration> for a sim camera calibration, got '"
                            + spec
                            + "'");
        }
        String nickname = spec.substring(0, eq).trim();
        String value = spec.substring(eq + 1).trim();

        if (value.toLowerCase().endsWith(".json")) {
            try {
                var json = Files.readString(Path.of(value));
                var cal = Jsonb.instance().type(CameraCalibrationCoefficients.class).fromJson(json);
                return Map.entry(nickname, cal);
            } catch (IOException e) {
                throw new IllegalArgumentException("Could not read calibration " + value, e);
            }
        }
        return Map.entry(nickname, parseCompactCalibration(value));
    }

    /** Parses {@code <width>x<height>:<fx>,<fy>,<cx>,<cy>[:<d0>,<d1>,...]}. */
    public static CameraCalibrationCoefficients parseCompactCalibration(String value) {
        String[] sections = value.split(":");
        if (sections.length < 2 || sections.length > 3) {
            throw new IllegalArgumentException(
                    "Expected <width>x<height>:<fx>,<fy>,<cx>,<cy>[:<distortion...>], got '"
                            + value
                            + "'");
        }
        String[] res = sections[0].toLowerCase().split("x");
        if (res.length != 2) {
            throw new IllegalArgumentException("Bad resolution '" + sections[0] + "'");
        }
        int width = Integer.parseInt(res[0].trim());
        int height = Integer.parseInt(res[1].trim());

        double[] k = parseDoubles(sections[1]);
        if (k.length != 4) {
            throw new IllegalArgumentException("Expected fx,fy,cx,cy, got '" + sections[1] + "'");
        }
        double[] dist = sections.length == 3 ? parseDoubles(sections[2]) : new double[5];
        if (dist.length < 4) {
            throw new IllegalArgumentException(
                    "Expected at least 4 distortion coefficients, got '" + sections[2] + "'");
        }

        return new CameraCalibrationCoefficients(
                new Size(width, height),
                new JsonMatOfDouble(3, 3, new double[] {k[0], 0, k[2], 0, k[1], k[3], 0, 0, 1}),
                new JsonMatOfDouble(1, dist.length, dist),
                new double[0],
                List.of(),
                new Size(),
                1,
                CameraLensModel.LENSMODEL_OPENCV,
                null);
    }

    private static double[] parseDoubles(String csv) {
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .mapToDouble(Double::parseDouble)
                .toArray();
    }

    /**
     * The pipeline a newly created sim camera starts with: 36h11 AprilTags (6.5in), 3D, multi-tag
     * on the coprocessor, single-threaded detection (see docs/sim-stream-camera.md on determinism).
     */
    public static AprilTagPipelineSettings defaultPipeline() {
        var settings = new AprilTagPipelineSettings();
        settings.pipelineNickname = "Sim AprilTag";
        settings.tagFamily = AprilTagFamily.kTag36h11;
        settings.targetModel = TargetModel.kAprilTag6p5in_36h11;
        settings.solvePNPEnabled = true;
        settings.doMultiTarget = true;
        settings.threads = 1;
        return settings;
    }

    /**
     * Creates or updates the configuration for a sim camera. An existing configuration whose unique
     * name is the nickname keeps its pipelines and calibrations; only its URL is updated and it is
     * (re)activated. A new configuration gets {@link #defaultPipeline()}.
     *
     * @param existing The existing configuration with uniqueName == spec.nickname, or null
     * @param calibration A calibration to install (replacing any at the same resolution), or null
     * @return The configuration to register
     */
    public static CameraConfiguration createOrUpdate(
            CameraConfiguration existing,
            CameraSpec spec,
            CameraCalibrationCoefficients calibration) {
        var info = PVCameraInfo.fromSimStreamInfo(spec.url(), spec.nickname());

        CameraConfiguration config;
        if (existing == null) {
            config = new CameraConfiguration(info, spec.nickname(), spec.nickname());
            List<CVPipelineSettings> pipelines = new ArrayList<>();
            pipelines.add(defaultPipeline());
            config.pipelineSettings = pipelines;
            config.currentPipelineIndex = 0;
        } else {
            if (existing.matchedCameraInfo != null
                    && existing.matchedCameraInfo.type() != CameraType.SimStream) {
                throw new IllegalArgumentException(
                        "A non-sim camera configuration is already named '"
                                + spec.nickname()
                                + "' ("
                                + existing.matchedCameraInfo
                                + ")");
            }
            config = existing;
            config.matchedCameraInfo = info;
        }
        config.deactivated = false;
        if (config.cameraQuirks == null) config.cameraQuirks = QuirkyCamera.DefaultCamera;

        if (calibration != null) {
            config.calibrations.removeIf(
                    c ->
                            c.resolution.width == calibration.resolution.width
                                    && c.resolution.height == calibration.resolution.height);
            config.calibrations.add(calibration);
        }
        return config;
    }
}
