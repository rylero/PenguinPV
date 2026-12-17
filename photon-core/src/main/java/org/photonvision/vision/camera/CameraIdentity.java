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

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Stable keys for a physical camera. PhotonVision pins modules to USB <em>port</em> ({@code
 * by-path}). A spare camera plugged into that port looks new, and the same camera on another port
 * looks new. These keys prefer USB serial / {@code by-id} so a named backup can find its
 * calibration again.
 */
public final class CameraIdentity {
    private static final Pattern BY_ID =
            Pattern.compile(".*/by-id/usb-(.+)-video-index\\d+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern WIN_INSTANCE =
            Pattern.compile(
                    "vid_[0-9a-f]+&pid_[0-9a-f]+&mi_\\d+#([^#\\\\]+)", Pattern.CASE_INSENSITIVE);

    private CameraIdentity() {}

    public static Set<String> keys(PVCameraInfo info) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        if (info == null) {
            return keys;
        }
        add(keys, "path:" + info.uniquePath());
        add(keys, "name:" + info.name());
        if (info instanceof PVCameraInfo.PVUsbCameraInfo usb) {
            add(
                    keys,
                    String.format(
                            Locale.ROOT,
                            "usb:%04x:%04x:%s",
                            usb.vendorId,
                            usb.productId,
                            usb.name()));
        }
        for (String other : info.otherPaths()) {
            add(keys, "other:" + other);
            String byId = byIdSerial(other);
            if (byId != null) {
                add(keys, "serial:" + byId);
            }
        }
        String uniqueSerial = byIdSerial(info.uniquePath());
        if (uniqueSerial != null) {
            add(keys, "serial:" + uniqueSerial);
        }
        String win = windowsInstance(info.uniquePath());
        if (win != null) {
            add(keys, "win:" + win);
        }
        return keys;
    }

    public static String preferredSerial(PVCameraInfo info) {
        if (info == null) {
            return "";
        }
        for (String other : info.otherPaths()) {
            String serial = byIdSerial(other);
            if (serial != null) {
                return serial;
            }
        }
        String fromUnique = byIdSerial(info.uniquePath());
        if (fromUnique != null) {
            return fromUnique;
        }
        String win = windowsInstance(info.uniquePath());
        return win != null ? win : "";
    }

    public static String byIdSerial(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        var matcher = BY_ID.matcher(path.replace('\\', '/'));
        if (!matcher.find()) {
            return null;
        }
        return matcher.group(1);
    }

    public static String windowsInstance(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        var matcher = WIN_INSTANCE.matcher(path);
        if (!matcher.find()) {
            return null;
        }
        return matcher.group(1);
    }

    /**
     * Keys that identify one physical camera. USB serial / {@code by-id} and the Windows instance
     * path. Model name and VID/PID are intentionally excluded — every OV9782 would otherwise share
     * one calibration.
     */
    public static Set<String> strongKeys(PVCameraInfo info) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        if (info == null) {
            return keys;
        }
        for (String key : keys(info)) {
            if (key.startsWith("serial:") || key.startsWith("win:")) {
                keys.add(key);
            }
        }
        return keys;
    }

    public static boolean sharesIdentity(Set<String> kitKeys, PVCameraInfo info) {
        return sharesKeys(kitKeys, keys(info));
    }

    public static boolean sharesStrongIdentity(Set<String> kitKeys, PVCameraInfo info) {
        return sharesKeys(kitKeys, strongKeys(info));
    }

    private static boolean sharesKeys(Set<String> kitKeys, Set<String> cameraKeys) {
        if (kitKeys == null || kitKeys.isEmpty() || cameraKeys == null || cameraKeys.isEmpty()) {
            return false;
        }
        for (String key : cameraKeys) {
            if (kitKeys.contains(key)) {
                return true;
            }
        }
        return false;
    }

    public static String sanitizeKitName(String name) {
        if (name == null) {
            return "";
        }
        return name.trim().replaceAll("[^A-Za-z0-9._-]+", "-").replaceAll("^-+|-+$", "");
    }

    private static void add(Set<String> keys, String value) {
        if (value != null && !value.isBlank() && !value.endsWith(":")) {
            keys.add(value);
        }
    }

    public static List<String> keyList(PVCameraInfo info) {
        return List.copyOf(keys(info));
    }
}
