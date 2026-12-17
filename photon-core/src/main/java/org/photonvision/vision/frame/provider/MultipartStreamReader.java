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

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Minimal reader for HTTP {@code multipart/x-mixed-replace} bodies (the MJPEG streaming format
 * served by cscore's MjpegServer and most IP cameras). Unlike cscore's HttpCamera, this exposes
 * each part's headers, which the sim stream protocol uses to carry per-frame metadata.
 *
 * <p>Parts with a {@code Content-Length} header are read by length; parts without one are read up
 * to the next boundary delimiter.
 */
public class MultipartStreamReader {
    /** One part of a multipart stream. Header names are matched case-insensitively. */
    public record Part(Map<String, String> headers, byte[] body) {
        public String header(String name) {
            return headers.get(name);
        }
    }

    // Bound the size of a single header line / part so a broken stream can't exhaust memory
    private static final int MAX_LINE_LENGTH = 8192;
    private static final int MAX_PART_LENGTH = 64 * 1024 * 1024;

    private final InputStream in;
    private final byte[] delimiter; // "--" + boundary
    private boolean delimiterConsumed = false;

    public MultipartStreamReader(InputStream in, String boundary) {
        this.in = in instanceof BufferedInputStream ? in : new BufferedInputStream(in, 1 << 16);
        // Some servers put the leading dashes into the boundary parameter itself; tolerate both.
        String b = boundary.startsWith("--") ? boundary : "--" + boundary;
        this.delimiter = b.getBytes(StandardCharsets.ISO_8859_1);
    }

    /**
     * Extracts the boundary parameter from a multipart Content-Type header value.
     *
     * @return The boundary, or null if the content type is not multipart or has no boundary
     */
    public static String boundaryFromContentType(String contentType) {
        if (contentType == null) return null;
        if (!contentType.toLowerCase(Locale.ROOT).startsWith("multipart/")) return null;
        for (String param : contentType.split(";")) {
            String p = param.trim();
            if (p.toLowerCase(Locale.ROOT).startsWith("boundary=")) {
                String value = p.substring("boundary=".length()).trim();
                if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length() - 1);
                }
                return value.isEmpty() ? null : value;
            }
        }
        return null;
    }

    /**
     * Reads the next part, blocking until it has fully arrived.
     *
     * @return The next part, or null if the stream ended cleanly (EOF or closing delimiter)
     */
    public Part next() throws IOException {
        if (!delimiterConsumed) {
            // Skip the preamble / trailing CRLF of the previous part until a delimiter line
            while (true) {
                String line = readLine();
                if (line == null) return null;
                if (isDelimiterLine(line)) {
                    if (isClosingDelimiter(line)) return null;
                    break;
                }
            }
        } else {
            // The body scan already consumed the delimiter; finish its line
            String rest = readLine();
            if (rest == null || rest.startsWith("--")) return null;
        }
        delimiterConsumed = false;

        var headers = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        while (true) {
            String line = readLine();
            if (line == null) throw new EOFException("Stream ended inside part headers");
            if (line.isEmpty()) break;
            int colon = line.indexOf(':');
            if (colon > 0) {
                headers.put(line.substring(0, colon).trim(), line.substring(colon + 1).trim());
            }
        }

        byte[] body;
        String lengthHeader = headers.get("Content-Length");
        if (lengthHeader != null) {
            int length;
            try {
                length = Integer.parseInt(lengthHeader.trim());
            } catch (NumberFormatException e) {
                throw new IOException("Bad Content-Length: " + lengthHeader, e);
            }
            if (length < 0 || length > MAX_PART_LENGTH) {
                throw new IOException("Unreasonable Content-Length: " + length);
            }
            body = in.readNBytes(length);
            if (body.length != length) throw new EOFException("Stream ended inside part body");
        } else {
            body = readUntilDelimiter();
            delimiterConsumed = true;
        }

        return new Part(Collections.unmodifiableMap(headers), body);
    }

    private boolean isDelimiterLine(String line) {
        String d = new String(delimiter, StandardCharsets.ISO_8859_1);
        String trimmed = line.trim();
        return trimmed.equals(d) || trimmed.equals(d + "--");
    }

    private boolean isClosingDelimiter(String line) {
        return line.trim().equals(new String(delimiter, StandardCharsets.ISO_8859_1) + "--");
    }

    /** Reads body bytes up to (and consuming) "\r\n" + delimiter, which is not included. */
    private byte[] readUntilDelimiter() throws IOException {
        byte[] marker = new byte[delimiter.length + 2];
        marker[0] = '\r';
        marker[1] = '\n';
        System.arraycopy(delimiter, 0, marker, 2, delimiter.length);

        var out = new ByteArrayOutputStream();
        int matched = 0;
        while (true) {
            int c = in.read();
            if (c < 0) throw new EOFException("Stream ended inside part body");
            out.write(c);
            if (out.size() > MAX_PART_LENGTH) throw new IOException("Part too large");
            if (c == (marker[matched] & 0xff)) {
                matched++;
                if (matched == marker.length) {
                    byte[] all = out.toByteArray();
                    byte[] body = new byte[all.length - marker.length];
                    System.arraycopy(all, 0, body, 0, body.length);
                    return body;
                }
            } else {
                // The marker has no repeated prefix except "\r", so restarting is sufficient
                matched = (c == marker[0]) ? 1 : 0;
            }
        }
    }

    /** Reads an ISO-8859-1 line terminated by LF (optionally preceded by CR). Null at EOF. */
    private String readLine() throws IOException {
        var sb = new StringBuilder();
        while (true) {
            int c = in.read();
            if (c < 0) return sb.isEmpty() ? null : sb.toString();
            if (c == '\n') break;
            sb.append((char) c);
            if (sb.length() > MAX_LINE_LENGTH) throw new IOException("Header line too long");
        }
        int len = sb.length();
        if (len > 0 && sb.charAt(len - 1) == '\r') sb.setLength(len - 1);
        return sb.toString();
    }
}
