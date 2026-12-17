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

/** User-named snapshot of camera input settings. Empty until the user adds one. */
@Json
public class LightingPreset {
    public String name = "";
    public boolean cameraAutoExposure;
    public double cameraExposureRaw;
    public int cameraBrightness;
    public int cameraGain;
    public int cameraRedGain;
    public int cameraBlueGain;
    public boolean cameraAutoWhiteBalance;
    public double cameraWhiteBalanceTemp;
    public boolean tagExposureAssistant;
    public double tagExposureMaxRaw = -1;

    public LightingPreset() {}
}
