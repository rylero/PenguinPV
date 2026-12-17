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
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.photonvision.common.util.TestUtils;
import org.photonvision.jni.CombinedRuntimeLoader;
import org.photonvision.jni.LibraryLoader;

/**
 * Loads photontargetingJNI (needed for NetworkTablesManager's time sync client) for tests that run
 * a whole VisionModule. When the packaged library isn't on the classpath (local non-Linux builds),
 * falls back to the photon-targeting native build output; skips the test if that is missing too.
 */
public final class TargetingJni {
    private static boolean loaded = false;

    private TargetingJni() {}

    public static synchronized void loadOrSkip() {
        if (loaded || LibraryLoader.loadTargeting()) {
            loaded = true;
            return;
        }
        var libs =
                TestUtils.getResourcesFolderPath(false)
                        .toAbsolutePath()
                        .getParent()
                        .resolve("photon-targeting/build/libs");
        var core = find(libs.resolve("photontargeting"), "photontargeting");
        var jni = find(libs.resolve("photontargetingJNI"), "photontargetingJNI");
        Assumptions.assumeTrue(
                core.isPresent() && jni.isPresent(),
                "photontargetingJNI is not packaged for this platform; build it with"
                        + " ./gradlew :photon-targeting:link"
                        + "PhotontargetingJNI<Platform>ReleaseSharedLibrary");
        // Put them next to the already-extracted WPILib/OpenCV libraries so their dependencies
        // resolve, then load
        try {
            var dir = Path.of(CombinedRuntimeLoader.getExtractionDirectory());
            for (var lib : new Path[] {core.get(), jni.get()}) {
                var dest = dir.resolve(lib.getFileName());
                Files.copy(lib, dest, StandardCopyOption.REPLACE_EXISTING);
                System.load(dest.toString());
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        loaded = true;
    }

    private static Optional<Path> find(Path dir, String baseName) {
        if (!Files.isDirectory(dir)) return Optional.empty();
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(
                            p -> {
                                var n = p.getFileName().toString();
                                return p.toString().contains("release")
                                        && (n.equals(baseName + ".dll")
                                                || n.equals("lib" + baseName + ".so")
                                                || n.equals("lib" + baseName + ".dylib"));
                            })
                    .findFirst();
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
