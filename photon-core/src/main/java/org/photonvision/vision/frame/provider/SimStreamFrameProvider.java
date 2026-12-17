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

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.imgcodecs.Imgcodecs;
import org.photonvision.common.logging.LogGroup;
import org.photonvision.common.logging.Logger;
import org.photonvision.vision.frame.FrameStaticProperties;
import org.photonvision.vision.opencv.CVMat;
import org.wpilib.networktables.NetworkTablesJNI;

/**
 * Frame provider that reads an HTTP {@code multipart/x-mixed-replace} (MJPEG) stream, normally
 * served by a robot simulation. See docs/sim-stream-camera.md for the protocol.
 *
 * <p>Each part is decoded with OpenCV (JPEG, PNG, or anything else imdecode accepts). If a part
 * carries {@value #CAPTURE_TIME_NS_HEADER} or {@value #CAPTURE_TIME_US_HEADER}, the frame is in
 * <em>sim-time</em> mode: its capture timestamp is exactly the robot's time, every frame is
 * delivered in order (backpressure stalls the HTTP reader instead of dropping frames), and the rest
 * of the pipeline treats it as robot-paced. Parts without either header are plain wall-clock MJPEG
 * frames, timestamped on arrival, with only the newest pending frame kept.
 */
public class SimStreamFrameProvider extends CpuImageProcessor {
    /** Robot capture time, in microseconds (int64). */
    public static final String CAPTURE_TIME_US_HEADER = "X-Robot-Capture-Time-Us";

    /** Robot capture time, in nanoseconds (int64). Takes precedence over the microsecond header. */
    public static final String CAPTURE_TIME_NS_HEADER = "X-Robot-Capture-Time-Ns";

    /** Frame sequence number (int64), published as the result's sequence ID in sim-time mode. */
    public static final String FRAME_SEQ_HEADER = "X-Frame-Seq";

    /** How many decoded sim-time frames may wait before the HTTP reader blocks. */
    static final int SIM_QUEUE_DEPTH = 4;

    /** How long {@link #getInputMat()} waits for a frame before returning an empty one. */
    static final long FRAME_WAIT_MS = 100;

    private static final long RECONNECT_DELAY_MS = 250;
    private static final int CONNECT_TIMEOUT_MS = 2000;

    /** Supplies frame static properties (incl. matching calibration) for a frame resolution. */
    @FunctionalInterface
    public interface StaticPropertiesSource {
        FrameStaticProperties forResolution(int width, int height);
    }

    /** A decoded frame waiting to be handed to the vision runner. */
    record PendingFrame(Mat image, long timestampNanos, boolean robotTime, long seq) {}

    private final Logger logger;
    private final String name;
    private final URI uri;
    private final StaticPropertiesSource staticPropertiesSource;

    private final ReentrantLock queueLock = new ReentrantLock();
    private final Condition notEmpty = queueLock.newCondition();
    private final Condition notFull = queueLock.newCondition();
    private final ArrayDeque<PendingFrame> pending = new ArrayDeque<>();

    private final Thread readerThread;
    private volatile boolean running = true;
    private volatile HttpURLConnection activeConnection;
    private volatile boolean streamConnected = false;

    // Reader-thread-only state for sanity checks
    private long lastSeq = Long.MIN_VALUE;
    private long lastRobotTimeNanos = Long.MIN_VALUE;

    public SimStreamFrameProvider(String name, String url, StaticPropertiesSource source) {
        this.name = name;
        this.uri = URI.create(url);
        this.staticPropertiesSource = source;
        this.logger = new Logger(SimStreamFrameProvider.class, name, LogGroup.Camera);

        readerThread = new Thread(this::readLoop, "SimStreamReader - " + name);
        readerThread.setDaemon(true);
        readerThread.start();
    }

    @Override
    CapturedFrame getInputMat() {
        PendingFrame frame;
        try {
            frame = take(FRAME_WAIT_MS);
        } catch (InterruptedException e) {
            // Let the vision runner's loop see the interrupt and exit
            Thread.currentThread().interrupt();
            frame = null;
        }

        if (frame == null) {
            return new CapturedFrame(
                    new CVMat(),
                    staticPropertiesSource.forResolution(0, 0),
                    NetworkTablesJNI.now());
        }

        var props = staticPropertiesSource.forResolution(frame.image.width(), frame.image.height());
        return new CapturedFrame(
                new CVMat(frame.image),
                props,
                frame.timestampNanos,
                frame.robotTime,
                frame.robotTime ? frame.seq : -1);
    }

    /** Blocks up to timeoutMs for the next frame. Null on timeout. */
    PendingFrame take(long timeoutMs) throws InterruptedException {
        queueLock.lockInterruptibly();
        try {
            long remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            while (pending.isEmpty()) {
                if (remaining <= 0) return null;
                remaining = notEmpty.awaitNanos(remaining);
            }
            var f = pending.poll();
            notFull.signalAll();
            return f;
        } finally {
            queueLock.unlock();
        }
    }

    /**
     * Queues a decoded frame. Sim-time frames are never dropped: if the queue is full this blocks,
     * which stops reading from the socket and pushes back on the sender. Wall-clock frames replace
     * any wall-clock frame still waiting ("latest frame wins").
     */
    void enqueue(PendingFrame frame) throws InterruptedException {
        queueLock.lockInterruptibly();
        try {
            if (frame.robotTime) {
                while (pending.size() >= SIM_QUEUE_DEPTH) {
                    notFull.await();
                }
            } else {
                pending.removeIf(
                        f -> {
                            if (!f.robotTime) f.image.release();
                            return !f.robotTime;
                        });
            }
            pending.add(frame);
            notEmpty.signalAll();
        } finally {
            queueLock.unlock();
        }
    }

    private void readLoop() {
        boolean loggedFailure = false;
        while (running) {
            try {
                readStream();
                if (running) logger.warn("Sim stream " + uri + " ended; reconnecting");
                loggedFailure = false;
            } catch (InterruptedException e) {
                break;
            } catch (Exception e) {
                if (running && !loggedFailure) {
                    logger.warn("Sim stream " + uri + " unavailable (" + e + "); retrying");
                    loggedFailure = true;
                }
            } finally {
                streamConnected = false;
                var conn = activeConnection;
                if (conn != null) conn.disconnect();
                activeConnection = null;
            }

            try {
                // Wall time only paces reconnect attempts, never frame processing
                Thread.sleep(RECONNECT_DELAY_MS);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private void readStream() throws IOException, InterruptedException {
        var conn = (HttpURLConnection) uri.toURL().openConnection();
        activeConnection = conn;
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        // No read timeout: a lockstepped robot may legitimately pause between frames
        // (breakpoints, slow sim steps) and that must not drop the connection.
        conn.setReadTimeout(0);
        conn.setUseCaches(false);
        conn.connect();

        int code = conn.getResponseCode();
        if (code != HttpURLConnection.HTTP_OK) {
            throw new IOException("HTTP " + code);
        }
        String boundary = MultipartStreamReader.boundaryFromContentType(conn.getContentType());
        if (boundary == null) {
            throw new IOException(
                    "Expected multipart/x-mixed-replace with a boundary, got "
                            + conn.getContentType());
        }

        try (InputStream in = conn.getInputStream()) {
            var reader = new MultipartStreamReader(in, boundary);
            streamConnected = true;
            logger.info("Connected to sim stream " + uri);

            while (running) {
                var part = reader.next();
                if (part == null) return;
                long arrivalNanos = NetworkTablesJNI.now();
                var frame = decode(part, arrivalNanos);
                if (frame != null) enqueue(frame);
            }
        }
    }

    /** Decodes one part into a pending frame. Null (after logging) if it can't be decoded. */
    PendingFrame decode(MultipartStreamReader.Part part, long arrivalNanos) {
        Long robotTimeNanos;
        Long seq;
        try {
            robotTimeNanos = parseRobotTimeNanos(part);
            seq = parseLongHeader(part, FRAME_SEQ_HEADER);
        } catch (NumberFormatException e) {
            logger.error("Dropping sim stream part with malformed header: " + e.getMessage());
            return null;
        }

        Mat image;
        var buf = new MatOfByte(part.body());
        try {
            image = Imgcodecs.imdecode(buf, Imgcodecs.IMREAD_COLOR);
        } finally {
            buf.release();
        }
        if (image.empty()) {
            image.release();
            logger.error(
                    "Could not decode sim stream frame"
                            + (seq != null ? " seq " + seq : "")
                            + " ("
                            + part.body().length
                            + " bytes)");
            return null;
        }

        boolean robotTime = robotTimeNanos != null;
        if (robotTime) {
            checkOrdering(robotTimeNanos, seq);
        }
        return new PendingFrame(
                image,
                robotTime ? robotTimeNanos : arrivalNanos,
                robotTime,
                seq != null ? seq : -1);
    }

    private void checkOrdering(long robotTimeNanos, Long seq) {
        if (seq != null) {
            if (lastSeq != Long.MIN_VALUE && seq != lastSeq + 1) {
                logger.warn(
                        "Sim stream frame sequence jumped from "
                                + lastSeq
                                + " to "
                                + seq
                                + " (robot restarted, or frames were skipped by the sender)");
            }
            lastSeq = seq;
        }
        if (lastRobotTimeNanos != Long.MIN_VALUE && robotTimeNanos <= lastRobotTimeNanos) {
            logger.warn(
                    "Sim stream capture time did not increase ("
                            + lastRobotTimeNanos
                            + " ns -> "
                            + robotTimeNanos
                            + " ns)");
        }
        lastRobotTimeNanos = robotTimeNanos;
    }

    /** Robot capture time in nanoseconds from the part headers, or null if absent. */
    static Long parseRobotTimeNanos(MultipartStreamReader.Part part) {
        Long ns = parseLongHeader(part, CAPTURE_TIME_NS_HEADER);
        if (ns != null) return ns;
        Long us = parseLongHeader(part, CAPTURE_TIME_US_HEADER);
        return us != null ? Math.multiplyExact(us, 1000L) : null;
    }

    private static Long parseLongHeader(MultipartStreamReader.Part part, String name) {
        String v = part.header(name);
        if (v == null || v.isBlank()) return null;
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            throw new NumberFormatException(name + ": '" + v + "'");
        }
    }

    /** True while an HTTP stream is open (frames may or may not be flowing). */
    public boolean isStreamConnected() {
        return streamConnected;
    }

    @Override
    public boolean shouldPublishEmptyResults() {
        // Idle polling must not publish results no frame asked for; see FrameProvider
        return false;
    }

    @Override
    public String getName() {
        return "SimStream - " + name;
    }

    @Override
    public void release() {
        running = false;
        readerThread.interrupt();
        var conn = activeConnection;
        if (conn != null) conn.disconnect();
        try {
            readerThread.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        queueLock.lock();
        try {
            pending.forEach(f -> f.image.release());
            pending.clear();
            notFull.signalAll();
        } finally {
            queueLock.unlock();
        }
    }

    @Override
    protected boolean checkCameraConnected() {
        // Report connected even before the stream is up: otherwise the vision runner would
        // publish empty wall-clock results while waiting, which a lockstepped robot would have to
        // filter out. Stream state is logged and available via isStreamConnected().
        return true;
    }
}
