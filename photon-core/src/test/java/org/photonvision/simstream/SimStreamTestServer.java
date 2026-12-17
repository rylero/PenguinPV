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
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Reference sender for the sim stream protocol (docs/sim-stream-camera.md): a minimal MJPEG server,
 * shaped like cscore's MjpegServer, that writes one frame per {@link #sendFrame} call with the
 * per-part robot time headers. The robot side should behave the same way.
 *
 * <p>Serves one client at a time; a new connection replaces the old one.
 */
public class SimStreamTestServer implements AutoCloseable {
    public static final String BOUNDARY = "boundarydonotcross";

    private final ServerSocket serverSocket;
    private final Thread acceptThread;
    private final Object clientLock = new Object();
    private Socket client;
    private OutputStream clientOut;

    public SimStreamTestServer(int port) throws IOException {
        serverSocket = new ServerSocket(port, 4, InetAddress.getLoopbackAddress());
        acceptThread = new Thread(this::acceptLoop, "SimStreamTestServer accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    public String url() {
        return "http://127.0.0.1:" + port() + "/stream.mjpg";
    }

    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                var s = serverSocket.accept();
                s.setTcpNoDelay(true);
                skipRequest(s.getInputStream());
                var out = s.getOutputStream();
                out.write(
                        ("HTTP/1.0 200 OK\r\n"
                                        + "Connection: close\r\n"
                                        + "Cache-Control: no-store, no-cache\r\n"
                                        + "Content-Type: multipart/x-mixed-replace;boundary="
                                        + BOUNDARY
                                        + "\r\n\r\n")
                                .getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                synchronized (clientLock) {
                    if (client != null) client.close();
                    client = s;
                    clientOut = out;
                    clientLock.notifyAll();
                }
            } catch (IOException e) {
                // closed
            }
        }
    }

    private static void skipRequest(InputStream in) throws IOException {
        // Read until the blank line ending the request headers
        int state = 0; // matches \r\n\r\n
        int c;
        while ((c = in.read()) >= 0) {
            state =
                    switch (state) {
                        case 0, 2 -> c == '\r' ? state + 1 : 0;
                        case 1 -> c == '\n' ? 2 : (c == '\r' ? 1 : 0);
                        case 3 -> c == '\n' ? 4 : (c == '\r' ? 1 : 0);
                        default -> 0;
                    };
            if (state == 4) return;
        }
    }

    /** Blocks until a client is connected. */
    public boolean awaitClient(long timeout, TimeUnit unit) throws InterruptedException {
        long deadline = System.nanoTime() + unit.toNanos(timeout);
        synchronized (clientLock) {
            while (client == null) {
                long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remainingMs <= 0) return false;
                clientLock.wait(remainingMs);
            }
            return true;
        }
    }

    /**
     * Writes one frame part.
     *
     * @param image Encoded image (JPEG or PNG)
     * @param contentType e.g. image/jpeg
     * @param captureTimeNanos Robot capture time in ns, or null for a plain wall-clock frame
     * @param useMicrosHeader Send X-Robot-Capture-Time-Us (captureTimeNanos must be a whole number
     *     of us) instead of X-Robot-Capture-Time-Ns
     * @param seq Frame sequence number, or null
     */
    public void sendFrame(
            byte[] image,
            String contentType,
            Long captureTimeNanos,
            boolean useMicrosHeader,
            Long seq)
            throws IOException {
        var headers = new StringBuilder();
        headers.append("--").append(BOUNDARY).append("\r\n");
        headers.append("Content-Type: ").append(contentType).append("\r\n");
        headers.append("Content-Length: ").append(image.length).append("\r\n");
        if (captureTimeNanos != null) {
            if (useMicrosHeader) {
                if (captureTimeNanos % 1000 != 0) {
                    throw new IllegalArgumentException("Not a whole number of microseconds");
                }
                headers.append("X-Robot-Capture-Time-Us: ")
                        .append(captureTimeNanos / 1000)
                        .append("\r\n");
            } else {
                headers.append("X-Robot-Capture-Time-Ns: ").append(captureTimeNanos).append("\r\n");
            }
        }
        if (seq != null) headers.append("X-Frame-Seq: ").append(seq).append("\r\n");
        headers.append("\r\n");

        synchronized (clientLock) {
            if (clientOut == null) throw new IOException("No client connected");
            clientOut.write(headers.toString().getBytes(StandardCharsets.ISO_8859_1));
            clientOut.write(image);
            clientOut.write("\r\n".getBytes(StandardCharsets.ISO_8859_1));
            clientOut.flush();
        }
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        synchronized (clientLock) {
            if (client != null) client.close();
            client = null;
            clientOut = null;
        }
    }
}
