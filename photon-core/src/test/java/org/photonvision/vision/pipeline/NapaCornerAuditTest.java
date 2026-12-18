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

package org.photonvision.vision.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.imgproc.Imgproc;
import org.photonvision.common.LoadJNI;
import org.photonvision.estimation.TargetModel;
import org.photonvision.estimation.VisionEstimation;
import org.photonvision.jni.NapaJni;
import org.photonvision.targeting.PhotonTrackedTarget;
import org.photonvision.vision.apriltag.NapaDetections;
import org.photonvision.vision.apriltag.NapaMode;
import org.photonvision.vision.apriltag.NapaObservation;
import org.photonvision.vision.apriltag.NapaTrackingCrops;
import org.photonvision.vision.frame.Frame;
import org.photonvision.vision.frame.FrameStaticProperties;
import org.photonvision.vision.frame.FrameThresholdType;
import org.photonvision.vision.opencv.CVMat;
import org.photonvision.vision.pipe.impl.NapaDetectionPipe;
import org.photonvision.vision.pipe.impl.UmichDetectionPipe;
import org.photonvision.vision.target.TrackedTarget;
import org.photonvision.vision.target.TrackedTarget.TargetCalculationParameters;
import org.wpilib.fields.Field;
import org.wpilib.fields.FieldTag;
import org.wpilib.math.geometry.Pose3d;
import org.wpilib.math.geometry.Rotation3d;
import org.wpilib.math.geometry.Translation3d;
import org.wpilib.math.linalg.MatBuilder;
import org.wpilib.math.linalg.Matrix;
import org.wpilib.math.util.Nat;
import org.wpilib.math.util.Units;
import org.wpilib.vision.apriltag.AprilTagDetection;
import org.wpilib.vision.apriltag.AprilTagImageGenerator;
import org.wpilib.vision.apriltag.AprilTagPoseEstimate;
import org.wpilib.vision.apriltag.AprilTagPoseEstimator;

/**
 * Audits NAPA's corners against exact ground truth and against WPILib's (upstream UMich) detector.
 *
 * <p>Tags are rendered here, not with photonlib's VideoSimUtil, by area-sampling the official
 * artwork through a known homography. Ground truth is therefore exact, in OpenCV's pixel-centre
 * convention (the centre of the top-left pixel is (0, 0)). Upstream AprilTag reports corners with
 * (0, 0) at the top-left <i>corner</i> of that pixel, so its corners should be ground truth + 0.5,
 * in order p0..p3 = tag (-1, 1), (1, 1), (1, -1), (-1, -1) (+x right, +y down on the artwork).
 * Every NAPA path through PhotonVision must report the same.
 */
public class NapaCornerAuditTest {
    private static final int W = 1280;
    private static final int H = 800;
    private static final double FX = 900;
    private static final double FY = 900;
    private static final double CX = 639.5;
    private static final double CY = 399.5;
    private static final double TAG_SIZE = Units.inchesToMeters(6.5);
    private static final double HALF = TAG_SIZE / 2;
    private static final int BACKGROUND = 128;
    private static final int SUPERSAMPLE = 8;

    /** Upstream p0..p3 in upstream tag coordinates (+x right, +y down on the artwork). */
    private static final double[][] UPSTREAM_TAG_PTS = {{-1, 1}, {1, 1}, {1, -1}, {-1, -1}};

    // Same detector parameters as NapaDetectionPipe.
    private static final int MIN_CONTRAST = 20;
    private static final int MIN_BORDER_CELLS = 22;
    private static final int SHARPENING_X100 = 25;
    private static final int MAX_HAMMING = 3;
    private static final int SPLIT_TOUCHING = NapaJni.SPLIT_TOUCHING_AUTO;

    // Per-corner tolerances against ground truth. A doubled or missing half-pixel shift is a 0.5 px
    // bias and a corner-order bug moves corners by the tag's side, so both fail these comfortably.
    private static final double MAX_CORNER_ERR_PX = 0.3;
    private static final double MAX_MEAN_BIAS_PX = 0.1;
    // UMich itself is the noisier reference: up to ~0.35 px per corner on these exact renders.
    private static final double UMICH_MAX_CORNER_ERR_PX = 0.5;
    private static final double UMICH_MAX_MEAN_BIAS_PX = 0.2;

    private static final Map<Integer, int[][]> artworkCache = new HashMap<>();
    private static long napa;

    record Tag(int id, Pose3d pose, boolean mirrored) {}

    record Scene(String name, Pose3d camera, List<Tag> tags) {}

    @BeforeAll
    public static void init() {
        assertTrue(LoadJNI.loadLibraries());
        napa = NapaJni.create("tag36h11");
        assertTrue(napa != 0);
    }

    @AfterAll
    public static void cleanup() {
        if (napa != 0) NapaJni.destroy(napa);
    }

    // ---------------------------------------------------------------- scenes

    private static final Pose3d ORIGIN_CAMERA = new Pose3d();

    /**
     * A tag in front of the origin camera whose centre lands on pixel (u, v), at range d, facing
     * the camera, then rolled about its normal and tilted.
     */
    private static Tag tagAt(
            int id, double u, double v, double d, double rollDeg, double pitchDeg, double yawDeg) {
        return tagAt(id, u, v, d, rollDeg, pitchDeg, yawDeg, false);
    }

    private static Tag tagAt(
            int id,
            double u,
            double v,
            double d,
            double rollDeg,
            double pitchDeg,
            double yawDeg,
            boolean mirrored) {
        double y = -(u - CX) * d / FX;
        double z = -(v - CY) * d / FY;
        var rot =
                new Rotation3d(
                        Math.toRadians(rollDeg),
                        Math.toRadians(pitchDeg),
                        Math.PI + Math.toRadians(yawDeg));
        return new Tag(id, new Pose3d(new Translation3d(d, y, z), rot), mirrored);
    }

    private static Scene single(String name, Tag tag) {
        return new Scene(name, ORIGIN_CAMERA, List.of(tag));
    }

    private static List<Scene> geometryScenes() {
        var scenes = new ArrayList<Scene>();
        // In-plane rotations, ~150 px tags.
        int id = 1;
        for (double roll : new double[] {0, 90, 180, 270, 33, -127, 7.5}) {
            scenes.add(single("roll " + roll, tagAt(id++, 520, 330, 1.0, roll, 0, 0)));
        }
        // Perspective.
        scenes.add(single("oblique yaw50 pitch30", tagAt(11, 700, 420, 1.2, 15, 30, 50)));
        scenes.add(single("oblique yaw-60 roll200", tagAt(12, 400, 500, 1.6, 200, -20, -60)));
        scenes.add(single("oblique pitch65", tagAt(13, 900, 250, 1.4, 80, 65, 10)));
        // Sizes: ~22 px, ~40 px, ~500 px.
        scenes.add(single("tiny 22px", tagAt(14, 300, 200, 6.7, 20, 0, 0)));
        scenes.add(single("small 40px", tagAt(15, 1000, 600, 3.7, -40, 10, 20)));
        scenes.add(single("large 500px", tagAt(16, 640, 400, 0.297, 3, 0, 0)));
        // Off-centre half-pixel phase.
        scenes.add(single("subpixel phase", tagAt(17, 611.37, 287.81, 2.13, 0, 0, 0)));
        // At the image edges, quiet zone partly (or fully) outside the frame.
        scenes.add(single("edge left/top", tagAt(18, 4 + 50, 4 + 50, 1.5, 0, 0, 0)));
        scenes.add(
                single(
                        "edge right/bottom",
                        tagAt(19, W - 1 - 6 - 50, H - 1 - 6 - 50, 1.5, 45, 0, 0)));
        scenes.add(single("edge corner touches", tagAt(20, 1 + 70, 300, 1.5, 45, 0, 0)));
        return scenes;
    }

    private static Scene multiScene() {
        var camera =
                new Pose3d(
                        new Translation3d(-0.6, 0.35, 0.42),
                        new Rotation3d(0, Math.toRadians(-4), Math.toRadians(8)));
        // Tags given in the camera's frame, then moved into the field frame.
        var local =
                List.of(
                        tagAt(3, 380, 300, 2.0, 0, 0, 20),
                        tagAt(4, 820, 330, 2.4, 90, 10, -25),
                        tagAt(5, 600, 560, 1.7, 0, -30, 0),
                        tagAt(6, 1050, 170, 3.0, 180, 0, 35));
        var tags = new ArrayList<Tag>();
        for (var t : local) {
            var fieldPose =
                    camera.transformBy(
                            new org.wpilib.math.geometry.Transform3d(new Pose3d(), t.pose()));
            tags.add(new Tag(t.id(), fieldPose, false));
        }
        return new Scene("multi-tag", camera, tags);
    }

    // ---------------------------------------------------------------- ground truth and rendering

    /** Tag-local point for upstream tag coordinates (u right, v down on the artwork). */
    private static Translation3d tagPoint(Tag tag, double u, double v) {
        double uu = tag.mirrored() ? -u : u;
        var local = new Translation3d(0, HALF * uu, -HALF * v);
        return tag.pose().getTranslation().plus(local.rotateBy(tag.pose().getRotation()));
    }

    /** OpenCV camera-frame point (x right, y down, z forward). */
    private static double[] toCv(Pose3d camera, Translation3d field) {
        var p = field.minus(camera.getTranslation()).rotateBy(camera.getRotation().inverse());
        return new double[] {-p.getY(), -p.getZ(), p.getX()};
    }

    /** Pixel-centre projection. */
    private static double[] project(Pose3d camera, Translation3d field) {
        double[] c = toCv(camera, field);
        return new double[] {FX * c[0] / c[2] + CX, FY * c[1] / c[2] + CY};
    }

    /** Exact homography from upstream tag coordinates to pixel-centre pixels. */
    private static double[] trueHomography(Pose3d camera, Tag tag) {
        var src = new Point[4];
        var dst = new Point[4];
        for (int i = 0; i < 4; i++) {
            double u = UPSTREAM_TAG_PTS[i][0];
            double v = UPSTREAM_TAG_PTS[i][1];
            src[i] = new Point(u, v);
            double[] p = project(camera, tagPoint(tag, u, v));
            dst[i] = new Point(p[0], p[1]);
        }
        Mat h = Imgproc.getPerspectiveTransform(new MatOfPoint2f(src), new MatOfPoint2f(dst));
        double[] out = new double[9];
        h.get(0, 0, out);
        h.release();
        return out;
    }

    private static double[] applyH(double[] h, double u, double v) {
        double w = h[6] * u + h[7] * v + h[8];
        return new double[] {(h[0] * u + h[1] * v + h[2]) / w, (h[3] * u + h[4] * v + h[5]) / w};
    }

    private static double[] invert3x3(double[] m) {
        double a = m[0],
                b = m[1],
                c = m[2],
                d = m[3],
                e = m[4],
                f = m[5],
                g = m[6],
                hh = m[7],
                i = m[8];
        double det = a * (e * i - f * hh) - b * (d * i - f * g) + c * (d * hh - e * g);
        return new double[] {
            (e * i - f * hh) / det,
            (c * hh - b * i) / det,
            (b * f - c * e) / det,
            (f * g - d * i) / det,
            (a * i - c * g) / det,
            (c * d - a * f) / det,
            (d * hh - e * g) / det,
            (b * g - a * hh) / det,
            (a * e - b * d) / det
        };
    }

    /** Upstream-order corners in AprilTag's top-left-of-pixel convention. */
    private static double[] expectedUpstreamCorners(Pose3d camera, Tag tag) {
        double[] h = trueHomography(camera, tag);
        double[] out = new double[8];
        for (int i = 0; i < 4; i++) {
            double[] p = applyH(h, UPSTREAM_TAG_PTS[i][0], UPSTREAM_TAG_PTS[i][1]);
            out[i * 2] = p[0] + 0.5;
            out[i * 2 + 1] = p[1] + 0.5;
        }
        return out;
    }

    private static int[][] artwork(int id) {
        return artworkCache.computeIfAbsent(
                id,
                k -> {
                    try (var frame = AprilTagImageGenerator.generate36h11AprilTagImage(k)) {
                        assertEquals(10, frame.getWidth());
                        assertEquals(10, frame.getHeight());
                        var data = frame.getData();
                        int[][] art = new int[10][10];
                        for (int y = 0; y < 10; y++) {
                            for (int x = 0; x < 10; x++) {
                                art[y][x] = data.get(y * frame.getStride() + x) & 0xff;
                            }
                        }
                        return art;
                    }
                });
    }

    /**
     * Area-samples the official artwork through the exact homography. Pixel (px, py) covers [px -
     * 0.5, px + 0.5] x [py - 0.5, py + 0.5] in pixel-centre coordinates.
     */
    private static Mat render(Scene scene) {
        Mat img = new Mat(H, W, CvType.CV_8UC1);
        byte[] buf = new byte[W * H];
        java.util.Arrays.fill(buf, (byte) BACKGROUND);
        for (var tag : scene.tags()) {
            int[][] art = artwork(tag.id());
            double[] h = trueHomography(scene.camera(), tag);
            double[] hInv = invert3x3(h);
            // The artwork is 10 cells; the black square is cells 1..9, i.e. tag coords +-1.
            double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE;
            double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
            for (double u : new double[] {-1.25, 1.25}) {
                for (double v : new double[] {-1.25, 1.25}) {
                    double[] p = applyH(h, u, v);
                    minX = Math.min(minX, p[0]);
                    maxX = Math.max(maxX, p[0]);
                    minY = Math.min(minY, p[1]);
                    maxY = Math.max(maxY, p[1]);
                }
            }
            int x0 = Math.max(0, (int) Math.floor(minX) - 1);
            int x1 = Math.min(W - 1, (int) Math.ceil(maxX) + 1);
            int y0 = Math.max(0, (int) Math.floor(minY) - 1);
            int y1 = Math.min(H - 1, (int) Math.ceil(maxY) + 1);
            for (int py = y0; py <= y1; py++) {
                for (int px = x0; px <= x1; px++) {
                    int old = buf[py * W + px] & 0xff;
                    double sum = 0;
                    for (int sy = 0; sy < SUPERSAMPLE; sy++) {
                        double y = py - 0.5 + (sy + 0.5) / SUPERSAMPLE;
                        for (int sx = 0; sx < SUPERSAMPLE; sx++) {
                            double x = px - 0.5 + (sx + 0.5) / SUPERSAMPLE;
                            double[] t = applyH(hInv, x, y);
                            // trueHomography already mirrors the tag's x, so sample the artwork
                            // as-is.
                            double ax = 5 + 4 * t[0];
                            double ay = 5 + 4 * t[1];
                            if (ax >= 0 && ax < 10 && ay >= 0 && ay < 10) {
                                sum += art[(int) ay][(int) ax];
                            } else {
                                sum += old;
                            }
                        }
                    }
                    buf[py * W + px] = (byte) Math.round(sum / (SUPERSAMPLE * SUPERSAMPLE));
                }
            }
        }
        img.put(0, 0, buf);
        return img;
    }

    // ---------------------------------------------------------------- detectors

    private static List<NapaObservation> napaRaw(Mat gray, int minTagPx, int offX, int offY) {
        int[] ids = new int[NapaJni.MAX_DETECTIONS];
        int[] ham = new int[NapaJni.MAX_DETECTIONS];
        float[] margins = new float[NapaJni.MAX_DETECTIONS];
        double[] corners = new double[NapaJni.MAX_DETECTIONS * 8];
        int n =
                NapaJni.detect(
                        napa,
                        gray.dataAddr(),
                        gray.cols(),
                        gray.rows(),
                        (int) gray.step1(),
                        minTagPx,
                        MAX_HAMMING,
                        MIN_CONTRAST,
                        MIN_BORDER_CELLS,
                        SHARPENING_X100,
                        SPLIT_TOUCHING,
                        0,
                        ids,
                        ham,
                        margins,
                        corners,
                        NapaJni.MAX_DETECTIONS);
        var out = new ArrayList<NapaObservation>();
        for (int i = 0; i < n; i++) {
            double[] c = new double[8];
            System.arraycopy(corners, i * 8, c, 0, 8);
            var obs = new NapaObservation(ids[i], ham[i], margins[i], c);
            out.add(offX != 0 || offY != 0 ? obs.offset(offX, offY) : obs);
        }
        return out;
    }

    private static List<AprilTagDetection> toUpstream(List<NapaObservation> obs) {
        var out = new ArrayList<AprilTagDetection>();
        for (var o : obs) out.add(NapaDetections.toAprilTagDetection("tag36h11", o));
        return out;
    }

    /** NAPA on tracking crops around previous detections, exactly as NapaDetectionPipe does. */
    private static List<NapaObservation> napaCrops(Mat gray, List<NapaObservation> previous) {
        var tracker = new NapaTrackingCrops(64, 72, 8, 1, 0, 0, 0);
        tracker.update(previous);
        var out = new ArrayList<NapaObservation>();
        for (var roi : tracker.nextCrops(gray.cols(), gray.rows())) {
            Mat crop = gray.submat(roi.y(), roi.y() + roi.h(), roi.x(), roi.x() + roi.w());
            out.addAll(napaRaw(crop, 16, roi.x(), roi.y()));
            crop.release();
        }
        return out;
    }

    private static Frame frameOf(Mat gray) {
        return new Frame(
                0,
                new CVMat(gray.clone()),
                new CVMat(gray.clone()),
                FrameThresholdType.GREYSCALE,
                0,
                new FrameStaticProperties(W, H, 70, null));
    }

    private static AprilTagPipelineSettings settings(NapaMode mode) {
        var s = new AprilTagPipelineSettings();
        s.algorithm = FiducialAlgorithm.Napa;
        s.napaMode = mode;
        s.decisionMargin = 0;
        s.hammingDist = 3;
        s.threads = 1;
        AprilTagPipeline.applyNapaMode(s);
        return s;
    }

    private static List<AprilTagDetection> umich(Mat gray, int decimate) {
        var pipe = new UmichDetectionPipe();
        var s = new AprilTagPipelineSettings();
        s.algorithm = FiducialAlgorithm.Umich;
        s.decisionMargin = 0;
        s.hammingDist = 0;
        s.threads = 1;
        s.decimate = decimate;
        pipe.setParams(s);
        var out = pipe.run(frameOf(gray)).output;
        pipe.release();
        return out;
    }

    // ---------------------------------------------------------------- comparison helpers

    /** {max |err|, mean dx, mean dy} of corners against the expected corners. */
    private static double[] cornerErr(double[] got, double[] expected) {
        double max = 0, sx = 0, sy = 0;
        for (int i = 0; i < 4; i++) {
            double dx = got[i * 2] - expected[i * 2];
            double dy = got[i * 2 + 1] - expected[i * 2 + 1];
            max = Math.max(max, Math.hypot(dx, dy));
            sx += dx;
            sy += dy;
        }
        return new double[] {max, sx / 4, sy / 4};
    }

    /** The cyclic/reflected index permutation that best explains got vs expected, for messages. */
    private static String bestOrder(double[] got, double[] expected) {
        int[][] perms = {
            {0, 1, 2, 3}, {1, 2, 3, 0}, {2, 3, 0, 1}, {3, 0, 1, 2},
            {1, 0, 3, 2}, {0, 3, 2, 1}, {3, 2, 1, 0}, {2, 1, 0, 3}
        };
        String best = "";
        double bestErr = Double.MAX_VALUE;
        for (int[] p : perms) {
            double err = 0;
            for (int i = 0; i < 4; i++) {
                err +=
                        Math.hypot(
                                got[i * 2] - expected[p[i] * 2],
                                got[i * 2 + 1] - expected[p[i] * 2 + 1]);
            }
            if (err < bestErr) {
                bestErr = err;
                best = java.util.Arrays.toString(p);
            }
        }
        return best;
    }

    private static AprilTagDetection byId(List<AprilTagDetection> dets, int id) {
        for (var d : dets) if (d.getId() == id) return d;
        return null;
    }

    private static void assertCornersMatchTruth(
            String what, AprilTagDetection det, double[] expected) {
        assertCornersMatchTruth(what, det, expected, MAX_CORNER_ERR_PX, MAX_MEAN_BIAS_PX);
    }

    private static void assertCornersMatchTruth(
            String what, AprilTagDetection det, double[] expected, double maxErr, double maxBias) {
        assertNotNull(det, what + ": not detected");
        double[] got = det.getCorners();
        double[] e = cornerErr(got, expected);
        String msg =
                String.format(
                        "%s: max %.3f px, bias (%.3f, %.3f) px, best order %s",
                        what, e[0], e[1], e[2], bestOrder(got, expected));
        assertTrue(e[0] <= maxErr, msg);
        assertTrue(Math.abs(e[1]) <= maxBias && Math.abs(e[2]) <= maxBias, msg);
    }

    private static String fmt(AprilTagDetection det, double[] expected) {
        if (det == null) return "      -        ";
        double[] e = cornerErr(det.getCorners(), expected);
        return String.format("%5.3f (%+.3f,%+.3f)", e[0], e[1], e[2]);
    }

    // ---------------------------------------------------------------- tests

    /**
     * Scenes the UMich reference detects reliably. It misses the yaw -60 view, which NAPA finds,
     * and edge/tiny tags are checked against ground truth only.
     */
    private static boolean umichReference(Scene scene) {
        String n = scene.name();
        return !n.startsWith("edge") && !n.startsWith("tiny") && !n.contains("yaw-60");
    }

    /** The upstream detector is the reference: confirm it reports ground truth + 0.5, p0..p3. */
    @Test
    public void upstreamDetectorReportsTopLeftOfPixelCorners() {
        for (var scene : geometryScenes()) {
            if (!umichReference(scene)) continue;
            Mat img = render(scene);
            var tag = scene.tags().get(0);
            var det = byId(umich(img, 1), tag.id());
            assertCornersMatchTruth(
                    "UMich " + scene.name(),
                    det,
                    expectedUpstreamCorners(scene.camera(), tag),
                    UMICH_MAX_CORNER_ERR_PX,
                    UMICH_MAX_MEAN_BIAS_PX);
            img.release();
        }
    }

    /** Every NAPA path, against ground truth and against UMich, corner by corner. */
    @Test
    public void everyNapaPathMatchesTruthAndUpstream() {
        System.out.println(
                "scene                    | UMich d1             | UMich d2             | NAPA full32          | NAPA full16          | NAPA crop16          | pipe Track32_16      | NAPA-UMich");
        for (var scene : geometryScenes()) {
            Mat img = render(scene);
            var tag = scene.tags().get(0);
            double[] expected = expectedUpstreamCorners(scene.camera(), tag);

            var um1 = byId(umich(img, 1), tag.id());
            var um2 = byId(umich(img, 2), tag.id());
            var raw16 = napaRaw(img, 16, 0, 0);
            var full32 = byId(toUpstream(napaRaw(img, 32, 0, 0)), tag.id());
            var full16 = byId(toUpstream(raw16), tag.id());
            var crop16 = byId(toUpstream(napaCrops(img, raw16)), tag.id());

            // The real pipe: frame 0 is full32 (empty tracker); later frames use crops (and an
            // acquire sweep on frame 1). Check every frame.
            var pipe = new NapaDetectionPipe();
            pipe.setParams(settings(NapaMode.Track32_16));
            var pipeFrames = new ArrayList<AprilTagDetection>();
            for (int f = 0; f < 10; f++) {
                pipeFrames.add(byId(pipe.run(frameOf(img)).output, tag.id()));
            }
            pipe.release();

            String napaVsUmich = "-";
            if (full16 != null && um1 != null) {
                napaVsUmich =
                        String.format("%.3f", cornerErr(full16.getCorners(), um1.getCorners())[0]);
            }
            System.out.printf(
                    "%-24s | %s | %s | %s | %s | %s | %s | %s%n",
                    scene.name(),
                    fmt(um1, expected),
                    fmt(um2, expected),
                    fmt(full32, expected),
                    fmt(full16, expected),
                    fmt(crop16, expected),
                    fmt(pipeFrames.get(pipeFrames.size() - 1), expected),
                    napaVsUmich);

            boolean edge = scene.name().startsWith("edge");
            double side = tagSidePx(expected);
            if (!edge) {
                assertCornersMatchTruth("NAPA full16 " + scene.name(), full16, expected);
                assertCornersMatchTruth("NAPA crop16 " + scene.name(), crop16, expected);
                if (side >= 40) {
                    assertCornersMatchTruth("NAPA full32 " + scene.name(), full32, expected);
                }
            }
            // Whatever NAPA reports, on any path, must be in the right order and convention.
            for (var det : new AprilTagDetection[] {full32, full16, crop16}) {
                if (det != null) assertCornersMatchTruth("NAPA " + scene.name(), det, expected);
            }
            for (int f = 0; f < pipeFrames.size(); f++) {
                var det = pipeFrames.get(f);
                if (det != null) {
                    assertCornersMatchTruth("pipe frame " + f + " " + scene.name(), det, expected);
                }
            }
            if (!edge && side >= 32) {
                for (int f = 0; f < pipeFrames.size(); f++) {
                    assertNotNull(pipeFrames.get(f), "pipe frame " + f + " " + scene.name());
                }
            }
            img.release();
        }
    }

    /**
     * A tag too small for the full-frame 32-px pass must still be picked up from a cold start in
     * Track32_16: an empty tracker has no crops, so only the periodic empty-tracker 16-px acquire
     * can see it. Without it the tag never entered the tracker.
     */
    @Test
    public void track32_16AcquiresSmallTagFromColdStart() {
        var scene = single("cold 12px", tagAt(7, 500, 350, FX * TAG_SIZE / 12, 10, 0, 20));
        Mat img = render(scene);
        var tag = scene.tags().get(0);
        double[] expected = expectedUpstreamCorners(scene.camera(), tag);
        // Precondition: full32 can't see it (if NAPA ever can, this test proves nothing).
        assertEquals(null, byId(toUpstream(napaRaw(img, 32, 0, 0)), tag.id()));
        assertNotNull(byId(toUpstream(napaRaw(img, 16, 0, 0)), tag.id()));

        var settings = settings(NapaMode.Track32_16);
        var pipe = new NapaDetectionPipe();
        pipe.setParams(settings);
        int frames = 24;
        int found = 0;
        for (int f = 0; f < frames; f++) {
            var det = byId(pipe.run(frameOf(img)).output, tag.id());
            if (det != null) {
                assertCornersMatchTruth("cold-start frame " + f, det, expected);
                found++;
            }
        }
        pipe.release();
        img.release();
        // Acquired on the first empty-tracker sweep, then held by 16-px tracking crops.
        assertEquals(frames, found);
    }

    private static double tagSidePx(double[] c) {
        double s = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            s += Math.hypot(c[j * 2] - c[i * 2], c[j * 2 + 1] - c[i * 2 + 1]);
        }
        return s / 4;
    }

    /** Centre and homography must match ground truth (and UMich) in the upstream convention. */
    @Test
    public void centreAndHomographyMatchUpstream() {
        for (var scene : geometryScenes()) {
            if (!umichReference(scene)) continue;
            Mat img = render(scene);
            var tag = scene.tags().get(0);
            double[] hTrue = trueHomography(scene.camera(), tag);
            var napaDet = byId(toUpstream(napaRaw(img, 16, 0, 0)), tag.id());
            var umDet = byId(umich(img, 1), tag.id());
            assertNotNull(napaDet, scene.name());
            assertNotNull(umDet, scene.name());

            double[] c = applyH(hTrue, 0, 0);
            assertEquals(c[0] + 0.5, napaDet.getCenterX(), 0.2, scene.name() + " centre x");
            assertEquals(c[1] + 0.5, napaDet.getCenterY(), 0.2, scene.name() + " centre y");
            assertEquals(umDet.getCenterX(), napaDet.getCenterX(), 0.5, scene.name());
            assertEquals(umDet.getCenterY(), napaDet.getCenterY(), 0.5, scene.name());

            double[] hNapa = napaDet.getHomography();
            double[] hUm = umDet.getHomography();
            for (double[] uv : new double[][] {{0, 0}, {0.5, -0.3}, {-0.8, 0.7}, {1, 1}, {-1, 1}}) {
                double[] t = applyH(hTrue, uv[0], uv[1]);
                double[] n = applyH(hNapa, uv[0], uv[1]);
                double[] u = applyH(hUm, uv[0], uv[1]);
                String msg = scene.name() + " H at " + java.util.Arrays.toString(uv);
                assertEquals(t[0] + 0.5, n[0], 0.3, msg);
                assertEquals(t[1] + 0.5, n[1], 0.3, msg);
                assertEquals(u[0], n[0], 0.5, msg + " vs UMich");
                assertEquals(u[1], n[1], 0.5, msg + " vs UMich");
            }
            img.release();
        }
    }

    /** A mirrored tag is not a valid tag. Neither detector should report it. */
    @Test
    public void mirroredTagIsNotReported() {
        var scene = single("mirrored", tagAt(21, 640, 400, 1.0, 0, 0, 0, true));
        Mat img = render(scene);
        // Make sure the mirrored artwork is not accidentally a different valid code that both find.
        var napaDets = napaRaw(img, 16, 0, 0);
        var umDets = umich(img, 1);
        System.out.println(
                "mirrored: NAPA "
                        + napaDets.stream().map(NapaObservation::id).toList()
                        + ", UMich "
                        + umDets.stream().map(AprilTagDetection::getId).toList());
        assertTrue(napaDets.isEmpty(), "NAPA reported a mirrored tag");
        assertTrue(umDets.isEmpty(), "UMich reported a mirrored tag");
        img.release();
    }

    /** A tag half out of the frame must not produce corners. */
    @Test
    public void tagHalfOutOfFrameIsNotReportedWithBadCorners() {
        var scene = single("half out", tagAt(22, 20, 400, 1.0, 0, 0, 0));
        Mat img = render(scene);
        var expected = expectedUpstreamCorners(scene.camera(), scene.tags().get(0));
        for (var det : toUpstream(napaRaw(img, 16, 0, 0))) {
            assertCornersMatchTruth("NAPA half out", det, expected);
        }
        img.release();
    }

    /**
     * Single-tag pose and ambiguity through UMich's estimator (what PV uses for NAPA), plus
     * multi-tag SQPNP through TrackedTarget / PhotonTrackedTarget, as photonlib receives them.
     */
    @Test
    public void posesFromNapaMatchUpstreamAndTruth() {
        var scene = multiScene();
        Mat img = render(scene);
        var napaPipe = new NapaDetectionPipe();
        napaPipe.setParams(settings(NapaMode.Track32_16));
        List<AprilTagDetection> napaDets = List.of();
        for (int f = 0; f < 3; f++) napaDets = napaPipe.run(frameOf(img)).output;
        napaPipe.release();
        var umDets = umich(img, 1);
        assertEquals(scene.tags().size(), napaDets.size());
        assertEquals(scene.tags().size(), umDets.size());

        var estimator =
                new AprilTagPoseEstimator(
                        new AprilTagPoseEstimator.Config(TAG_SIZE, FX, FY, CX, CY));
        for (var tag : scene.tags()) {
            var napaDet = byId(napaDets, tag.id());
            var umDet = byId(umDets, tag.id());
            double[] expected = expectedUpstreamCorners(scene.camera(), tag);
            assertCornersMatchTruth("multi NAPA " + tag.id(), napaDet, expected);
            assertCornersMatchTruth(
                    "multi UMich " + tag.id(),
                    umDet,
                    expected,
                    UMICH_MAX_CORNER_ERR_PX,
                    UMICH_MAX_MEAN_BIAS_PX);

            AprilTagPoseEstimate pn = estimator.estimateOrthogonalIteration(napaDet, 40);
            AprilTagPoseEstimate pu = estimator.estimateOrthogonalIteration(umDet, 40);
            var bestN = pn.error1 <= pn.error2 ? pn.pose1 : pn.pose2;
            var bestU = pu.error1 <= pu.error2 ? pu.pose1 : pu.pose2;
            double[] t = toCv(scene.camera(), tag.pose().getTranslation());
            double errN =
                    Math.sqrt(
                            Math.pow(bestN.getX() - t[0], 2)
                                    + Math.pow(bestN.getY() - t[1], 2)
                                    + Math.pow(bestN.getZ() - t[2], 2));
            double errU =
                    Math.sqrt(
                            Math.pow(bestU.getX() - t[0], 2)
                                    + Math.pow(bestU.getY() - t[1], 2)
                                    + Math.pow(bestU.getZ() - t[2], 2));
            double nVsU = bestN.getTranslation().getDistance(bestU.getTranslation());
            System.out.printf(
                    "tag %d single-tag: NAPA err %.2f cm amb %.3f | UMich err %.2f cm amb %.3f | NAPA-UMich %.2f cm%n",
                    tag.id(),
                    errN * 100,
                    pn.getAmbiguity(),
                    errU * 100,
                    pu.getAmbiguity(),
                    nVsU * 100);
            assertTrue(errN < 0.02, "NAPA single-tag translation error " + errN);
            assertTrue(nVsU < 0.01, "NAPA vs UMich single-tag " + nVsU);
            assertEquals(pu.getAmbiguity(), pn.getAmbiguity(), 0.1, "ambiguity tag " + tag.id());
        }

        // Multi-tag, as MultiTargetPNPPipe does it.
        var fieldTags = new ArrayList<FieldTag>();
        for (var tag : scene.tags()) fieldTags.add(new FieldTag(tag.id(), tag.pose()));
        var field = new Field("audit", "", "", null, 10, 10, "", fieldTags);
        var k = MatBuilder.fill(Nat.N3(), Nat.N3(), FX, 0, CX, 0, FY, CY, 0, 0, 1);
        var dist = new Matrix<>(Nat.N8(), Nat.N1());
        var params =
                new TargetCalculationParameters(
                        false, null, null, null, null, new FrameStaticProperties(W, H, 70, null));
        for (var dets : List.of(napaDets, umDets)) {
            var targets = new ArrayList<TrackedTarget>();
            for (var d : dets) targets.add(new TrackedTarget(d, null, params));
            List<PhotonTrackedTarget> photon = TrackedTarget.simpleFromTrackedTargets(targets);
            for (var p : photon) {
                var det = byId(dets, p.getFiducialId());
                var dc = p.getDetectedCorners();
                for (int i = 0; i < 4; i++) {
                    assertEquals(det.getCornerX(i), dc.get(i).x, 1e-9);
                    assertEquals(det.getCornerY(i), dc.get(i).y, 1e-9);
                }
                assertEquals(4, p.getMinAreaRectCorners().size());
            }
            var result =
                    VisionEstimation.estimateCamPosePNP(
                            k, dist, photon, field, TargetModel.kAprilTag36h11);
            assertTrue(result.isPresent());
            var camPose = new Pose3d().plus(result.get().best);
            double posErr = camPose.getTranslation().getDistance(scene.camera().getTranslation());
            double rotErr =
                    Math.toDegrees(
                            camPose.getRotation()
                                    .relativeTo(scene.camera().getRotation())
                                    .getAngle());
            System.out.printf(
                    "multi-tag (%s): position err %.2f cm, rotation err %.3f deg, reproj %.3f px%n",
                    dets == napaDets ? "NAPA" : "UMich",
                    posErr * 100,
                    rotErr,
                    result.get().bestReprojErr);
            assertTrue(posErr < 0.02, "multi-tag position error " + posErr);
            assertTrue(rotErr < 0.5, "multi-tag rotation error " + rotErr);
        }
        img.release();
    }

    /** Crops are offset by whole pixels, so crop and full-frame corners agree closely. */
    @Test
    public void cropOffsetIsExact() {
        var scene = single("crop", tagAt(23, 777.3, 512.6, 1.3, 25, 15, -10));
        Mat img = render(scene);
        var full = napaRaw(img, 16, 0, 0);
        var crops = napaCrops(img, full);
        assertEquals(1, full.size());
        assertEquals(1, crops.size());
        double[] e = cornerErr(crops.get(0).corners(), full.get(0).corners());
        System.out.printf("crop vs full: max %.4f px, bias (%.4f, %.4f)%n", e[0], e[1], e[2]);
        assertTrue(e[0] < 0.05, "crop vs full-frame corners " + e[0]);
        assertFalse(Math.abs(e[1]) > 0.02 || Math.abs(e[2]) > 0.02, "crop offset bias");
        img.release();
    }
}
