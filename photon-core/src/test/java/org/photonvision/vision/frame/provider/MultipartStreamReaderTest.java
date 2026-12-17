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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

public class MultipartStreamReaderTest {
    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] concat(byte[]... parts) {
        var out = new ByteArrayOutputStream();
        for (var p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    @Test
    public void parsesBoundaryParameter() {
        assertEquals(
                "boundarydonotcross",
                MultipartStreamReader.boundaryFromContentType(
                        "multipart/x-mixed-replace;boundary=boundarydonotcross"));
        assertEquals(
                "abc",
                MultipartStreamReader.boundaryFromContentType(
                        "multipart/x-mixed-replace; charset=x; boundary=\"abc\""));
        assertNull(MultipartStreamReader.boundaryFromContentType("image/jpeg"));
        assertNull(MultipartStreamReader.boundaryFromContentType(null));
        assertNull(MultipartStreamReader.boundaryFromContentType("multipart/x-mixed-replace"));
    }

    @Test
    public void readsPartsWithContentLength() throws Exception {
        // Body deliberately contains CRLF and something that looks like a delimiter
        byte[] body1 = bytes("\r\n--bnd\r\nfake");
        byte[] body2 = new byte[] {0, (byte) 0xff, 13, 10, 45, 45};
        var stream =
                concat(
                        bytes("--bnd\r\nContent-Type: image/jpeg\r\nContent-Length: "),
                        bytes(body1.length + "\r\nX-Robot-Capture-Time-Us: 42\r\n"),
                        bytes("x-frame-seq: 7\r\n\r\n"),
                        body1,
                        bytes("\r\n--bnd\r\nContent-Length: " + body2.length + "\r\n\r\n"),
                        body2,
                        bytes("\r\n--bnd--\r\n"));

        var reader = new MultipartStreamReader(new ByteArrayInputStream(stream), "bnd");
        var p1 = reader.next();
        assertArrayEquals(body1, p1.body());
        assertEquals("42", p1.header("x-robot-capture-time-us"));
        assertEquals("7", p1.header("X-Frame-Seq"));
        assertEquals("image/jpeg", p1.header("CONTENT-TYPE"));

        var p2 = reader.next();
        assertArrayEquals(body2, p2.body());
        assertNull(p2.header("X-Frame-Seq"));

        assertNull(reader.next()); // closing delimiter
    }

    @Test
    public void readsPartsWithoutContentLength() throws Exception {
        var stream =
                bytes(
                        "preamble\r\n--b\r\nX-Frame-Seq: 1\r\n\r\nAAA\r\n"
                                + "--b\r\nX-Frame-Seq: 2\r\n\r\nB\rB\r\n--b\r\n\r\nC\r\n--b--");
        var reader = new MultipartStreamReader(new ByteArrayInputStream(stream), "b");
        var p1 = reader.next();
        assertEquals("AAA", new String(p1.body(), StandardCharsets.ISO_8859_1));
        assertEquals("1", p1.header("X-Frame-Seq"));
        var p2 = reader.next();
        assertEquals("B\rB", new String(p2.body(), StandardCharsets.ISO_8859_1));
        var p3 = reader.next();
        assertEquals("C", new String(p3.body(), StandardCharsets.ISO_8859_1));
        assertNull(reader.next());
    }

    @Test
    public void boundaryWithLeadingDashesAndBareLf() throws Exception {
        // Some servers put "--" in the boundary parameter, and some use bare LF line endings
        var stream = bytes("--myboundary\nContent-Length: 3\n\nxyz\n--myboundary\n");
        var reader = new MultipartStreamReader(new ByteArrayInputStream(stream), "--myboundary");
        assertEquals("xyz", new String(reader.next().body(), StandardCharsets.ISO_8859_1));
        assertThrows(EOFException.class, reader::next); // stream ends inside the next headers
    }

    @Test
    public void eofEndsStream() throws Exception {
        var reader = new MultipartStreamReader(new ByteArrayInputStream(new byte[0]), "b");
        assertNull(reader.next());
    }

    @Test
    public void truncatedBodyThrows() {
        var stream = bytes("--b\r\nContent-Length: 10\r\n\r\nabc");
        var reader = new MultipartStreamReader(new ByteArrayInputStream(stream), "b");
        assertThrows(EOFException.class, reader::next);
    }
}
