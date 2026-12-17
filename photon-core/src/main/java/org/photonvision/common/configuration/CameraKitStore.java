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

package org.photonvision.common.configuration;

import io.avaje.jsonb.Json;
import io.avaje.jsonb.JsonType;
import io.avaje.jsonb.Jsonb;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import org.photonvision.common.logging.LogGroup;
import org.photonvision.common.logging.Logger;
import org.photonvision.vision.calibration.CameraCalibrationCoefficients;
import org.photonvision.vision.camera.CameraIdentity;
import org.photonvision.vision.camera.PVCameraInfo;

/**
 * Coprocessor-local library of physical cameras. Calibrations are written whenever a cal is
 * committed and reapplied when that USB identity shows up again — including a spare plugged into a
 * different port.
 */
public class CameraKitStore {
    private static final Logger logger = new Logger(CameraKitStore.class, LogGroup.Config);
    private static final String FILE_NAME = "camera-kits.json";

    private static CameraKitStore INSTANCE;

    @Json
    public static class Library {
        public List<CameraKit> kits = new ArrayList<>();
    }

    private final Path file;
    private final JsonType<Library> jsonb;
    private Library library = new Library();

    public CameraKitStore(Path configDir) {
        this.file = configDir.resolve(FILE_NAME);
        this.jsonb = Jsonb.instance().type(Library.class);
        load();
    }

    public static synchronized CameraKitStore getInstance() {
        if (INSTANCE == null) {
            INSTANCE = new CameraKitStore(PathManager.getInstance().getConfigDir());
        }
        return INSTANCE;
    }

    public static void setInstanceForTests(CameraKitStore store) {
        INSTANCE = store;
    }

    public synchronized List<CameraKit> kits() {
        return List.copyOf(library.kits);
    }

    public synchronized Optional<CameraKit> find(PVCameraInfo info) {
        if (info == null) {
            return Optional.empty();
        }
        var strong = CameraIdentity.strongKeys(info);
        if (strong.isEmpty()) {
            return Optional.empty();
        }
        return library.kits.stream()
                .filter(
                        kit ->
                                CameraIdentity.sharesStrongIdentity(
                                        new LinkedHashSet<>(kit.identities), info))
                .findFirst();
    }

    /** Same camera on the same port, used when renaming a kit that has no USB serial yet. */
    public synchronized Optional<CameraKit> findByPath(PVCameraInfo info) {
        if (info == null || info.uniquePath() == null || info.uniquePath().isBlank()) {
            return Optional.empty();
        }
        String pathKey = "path:" + info.uniquePath();
        return library.kits.stream().filter(kit -> kit.identities.contains(pathKey)).findFirst();
    }

    public synchronized Optional<CameraKit> findByName(String kitName) {
        String name = CameraIdentity.sanitizeKitName(kitName);
        if (name.isBlank()) {
            return Optional.empty();
        }
        return library.kits.stream().filter(kit -> name.equalsIgnoreCase(kit.kitName)).findFirst();
    }

    public synchronized CameraKit remember(CameraConfiguration config) {
        if (config == null || config.matchedCameraInfo == null) {
            return null;
        }
        String kitName = resolveKitName(config);
        config.kitName = kitName;

        CameraKit kit =
                findByName(kitName)
                        .or(() -> find(config.matchedCameraInfo))
                        .or(() -> findByPath(config.matchedCameraInfo))
                        .orElseGet(() -> new CameraKit(kitName));
        kit.kitName = kitName;
        kit.rememberIdentity(config.matchedCameraInfo);
        if (config.calibrations != null) {
            for (CameraCalibrationCoefficients cal : config.calibrations) {
                kit.upsertCalibration(cal);
            }
        }
        if (!library.kits.contains(kit)) {
            library.kits.removeIf(it -> it.kitName.equalsIgnoreCase(kitName));
            library.kits.add(kit);
        }
        save();
        return kit;
    }

    private static String resolveKitName(CameraConfiguration config) {
        String kitName = CameraIdentity.sanitizeKitName(config.kitName);
        if (!kitName.isBlank()) {
            return kitName;
        }
        String nickname = CameraIdentity.sanitizeKitName(config.nickname);
        String model = CameraIdentity.sanitizeKitName(config.matchedCameraInfo.humanReadableName());
        if (!nickname.isBlank() && !nickname.equalsIgnoreCase(model)) {
            return nickname;
        }
        String serial =
                CameraIdentity.sanitizeKitName(
                        CameraIdentity.preferredSerial(config.matchedCameraInfo));
        if (!serial.isBlank()) {
            return serial;
        }
        String unique = CameraIdentity.sanitizeKitName(config.uniqueName);
        return unique.isBlank() ? "camera" : unique;
    }

    public synchronized boolean applyTo(CameraConfiguration config) {
        if (config == null) {
            return false;
        }
        var kit = find(config.matchedCameraInfo).or(() -> findByName(config.kitName));
        if (kit.isEmpty()) {
            return false;
        }
        config.kitName = kit.get().kitName;
        if (config.nickname == null
                || config.nickname.isBlank()
                || config.nickname.equals(config.matchedCameraInfo.humanReadableName())) {
            config.nickname = kit.get().kitName;
        }
        if (config.calibrations == null || config.calibrations.isEmpty()) {
            config.calibrations = new ArrayList<>();
            for (var cal : kit.get().calibrations) {
                config.addCalibration(cal);
            }
        }
        logger.info(
                "Restored kit "
                        + kit.get().kitName
                        + " ("
                        + kit.get().calibrations.size()
                        + " calibrations) onto "
                        + config.uniqueName);
        return true;
    }

    public synchronized CameraKit setKitName(CameraConfiguration config, String requestedName) {
        if (config == null) {
            return null;
        }
        config.kitName = CameraIdentity.sanitizeKitName(requestedName);
        return remember(config);
    }

    public synchronized Optional<CameraKit> hint(PVCameraInfo info) {
        return find(info);
    }

    private void load() {
        if (!Files.exists(file)) {
            library = new Library();
            return;
        }
        try {
            library = jsonb.fromJson(Files.readString(file));
            if (library == null || library.kits == null) {
                library = new Library();
            }
        } catch (Exception e) {
            logger.error("Failed to read camera kit library; starting empty", e);
            library = new Library();
        }
    }

    private void save() {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, jsonb.toJson(library));
        } catch (IOException e) {
            logger.error("Failed to write camera kit library", e);
        }
    }
}
