<script setup lang="ts">
import { useCameraSettingsStore } from "@/stores/settings/CameraSettingsStore";
import { computed, ref } from "vue";
import { useSettingsStore } from "@/stores/settings/GeneralSettingsStore";
import { useStateStore } from "@/stores/StateStore";
import { getResolutionString } from "@/lib/PhotonUtils";
import { useCustomBreakpoints } from "@/lib/Breakpoints";
import { PVUsbCamera } from "@/types/SettingTypes";
import { PipelineType, type AprilTagPipelineSettings } from "@/types/PipelineTypes";

// Due to something with libcamera or something else IDK much about, the 90° rotations need to be disabled if the libcamera drivers are being used.
const cameraRotations = computed(() =>
  ["Normal", "90° CW", "180°", "90° CCW"].map((v, i) => ({
    name: v,
    value: i,
    disabled: useCameraSettingsStore().isCSICamera ? [1, 3].includes(i) : false
  }))
);

const streamDivisors = [1, 2, 4, 6];
const getFilteredStreamDivisors = (): number[] => {
  const currentResolutionWidth = useCameraSettingsStore().currentVideoFormat?.resolution.width;
  return currentResolutionWidth
    ? streamDivisors.filter(
        (x) =>
          useCameraSettingsStore().isDriverMode ||
          !useSettingsStore().gpuAccelerationEnabled ||
          currentResolutionWidth / x < 400
      )
    : [];
};
const getNumberOfSkippedDivisors = () => streamDivisors.length - getFilteredStreamDivisors().length;

const cameraResolutions = (): { name: string; value: number }[] =>
  useCameraSettingsStore().currentCameraSettings.validVideoFormats.map<{ name: string; value: number }>((f) => ({
    name: `${getResolutionString(f.resolution)} at ${f.fps} FPS, ${f.pixelFormat}`,
    value: f.index || 0 // Index won't ever be undefined
  }));
const handleResolutionChange = (value: number) => {
  useCameraSettingsStore().changeCurrentPipelineSetting({ cameraVideoModeIndex: value }, false);

  const skipped = getNumberOfSkippedDivisors();
  useCameraSettingsStore().changeCurrentPipelineSetting({ streamingFrameDivisor: skipped }, true);

  if (!useCameraSettingsStore().isCurrentVideoFormatCalibrated && !useCameraSettingsStore().isDriverMode) {
    useCameraSettingsStore().changeCurrentPipelineSetting({ solvePNPEnabled: false }, true);
  }
};

const streamResolutions = computed(() => {
  const streamDivisors = getFilteredStreamDivisors();
  const currentResolution = useCameraSettingsStore().currentVideoFormat?.resolution;
  return currentResolution
    ? streamDivisors.map((x, i) => ({
        name: `${Math.floor(currentResolution.width / x)}x${Math.floor(currentResolution.height / x)}`,
        value: i
      }))
    : [];
});
const currentStreamResolutionIndex = computed<number>({
  get: () => {
    const stored = useCameraSettingsStore().currentPipelineSettings.streamingFrameDivisor;
    const skipped = getNumberOfSkippedDivisors();
    return Math.max(0, stored - skipped);
  },
  set: (index) => {
    useCameraSettingsStore().changeCurrentPipelineSetting({
      streamingFrameDivisor: index + getNumberOfSkippedDivisors()
    });
  }
});
const breakpoints = useCustomBreakpoints();
const mdAndDown = breakpoints.smallerOrEqual("md");
const interactiveCols = computed(() =>
  mdAndDown.value && (!useStateStore().sidebarFolded || useCameraSettingsStore().isDriverMode) ? 8 : 7
);

const isAprilTag = computed(
  () => useCameraSettingsStore().currentPipelineSettings.pipelineType === PipelineType.AprilTag
);
const aprilSettings = computed(() => useCameraSettingsStore().currentPipelineSettings as AprilTagPipelineSettings);
const tagExposure = computed(() => useStateStore().currentPipelineResults?.tagExposure);
const exposureLocked = computed(
  () =>
    useCameraSettingsStore().currentCameraSettings.pipelineSettings.cameraAutoExposure ||
    (isAprilTag.value && aprilSettings.value.tagExposureAssistant)
);

const setTagExposureAssistant = (on: boolean) => {
  useCameraSettingsStore().changeCurrentPipelineSetting(
    { tagExposureAssistant: on, cameraAutoExposure: on ? false : aprilSettings.value.cameraAutoExposure },
    false
  );
};
const setAutoExposure = (on: boolean) => {
  useCameraSettingsStore().changeCurrentPipelineSetting(
    { cameraAutoExposure: on, ...(on && isAprilTag.value ? { tagExposureAssistant: false } : {}) },
    false
  );
};

const tagExposureMaxRaw = computed({
  get: () => {
    const stored = aprilSettings.value.tagExposureMaxRaw;
    const hwMax = useCameraSettingsStore().maxExposureRaw;
    if (stored === undefined || stored === null || stored <= 0) {
      return hwMax;
    }
    return Math.min(stored, hwMax);
  },
  set: (value: number) => {
    useCameraSettingsStore().changeCurrentPipelineSetting({ tagExposureMaxRaw: value }, false);
  }
});

const tagExposureLabel = computed(() => {
  const reading = tagExposure.value;
  if (!reading?.hasSamples) {
    return "No tag pixels yet — point the camera at a tag";
  }
  const mean = Math.round(reading.mean);
  const hot = Math.round(reading.pctHigh * 100);
  const source = reading.usedLiveTags ? `${reading.sampleCount.toLocaleString()} tag px` : "last tag region";
  const knob = reading.knob ?? "hold";
  const knobLabel =
    knob === "gain" ? "gain" : knob === "brightness" ? "brightness" : knob === "exposure" ? "exposure" : "";
  if (reading.pctHigh > 0.08) {
    return `${source} · mean ${mean} · ${hot}% clipped — lowering ${knobLabel || "gain / brightness / exposure"}`;
  }
  if (reading.mean < 90) {
    return `${source} · mean ${mean} — tags look muddy, raising ${knobLabel || "exposure / gain / brightness"}`;
  }
  if (reading.mean > 135) {
    return `${source} · mean ${mean} — tags look hot, lowering ${knobLabel || "gain / brightness / exposure"}`;
  }
  return `${source} · mean ${mean} · ${hot}% hot — holding`;
});

const lightingPresetItems = computed(() =>
  (useCameraSettingsStore().currentCameraSettings.lightingPresets || []).map((preset) => ({
    name: preset.name,
    value: preset.name
  }))
);
const selectedLightingPreset = computed({
  get: () => useCameraSettingsStore().currentCameraSettings.selectedLightingPreset || "",
  set: (name: string) => {
    useCameraSettingsStore()
      .selectLightingPreset(name)
      .catch(() => {
        useStateStore().showSnackbarMessage({
          color: "error",
          message: "Failed to load lighting preset"
        });
      });
  }
});
const showAddLightingPreset = ref(false);
const newLightingPresetName = ref("");
const lightingPresetNameOk = (value: string | number | null): string | boolean => {
  const name = String(value ?? "");
  if (!name.trim()) return "Name this set of camera settings";
  if (!/^[A-Za-z0-9_ \-)(.]+$/.test(name.trim())) return "Use letters, numbers, spaces, or hyphens";
  return true;
};
const addLightingPreset = () => {
  const name = newLightingPresetName.value.trim();
  if (lightingPresetNameOk(name) !== true) return;
  useCameraSettingsStore()
    .addLightingPreset(name)
    .then(() => {
      showAddLightingPreset.value = false;
      newLightingPresetName.value = "";
    })
    .catch(() => {
      useStateStore().showSnackbarMessage({
        color: "error",
        message: "Failed to save lighting preset"
      });
    });
};
</script>

<template>
  <div>
    <div class="flex items-center">
      <div class="grow">
        <pv-select
          v-model="selectedLightingPreset"
          label="Lighting preset"
          tooltip="Named snapshots of these camera settings. Changing exposure, gain, brightness, or white balance updates the selected preset."
          :items="lightingPresetItems"
          :select-cols="interactiveCols"
          :disabled="lightingPresetItems.length === 0"
        />
      </div>
      <pv-button class="mb-1 ml-2" size="sm" variant="passive" @click="showAddLightingPreset = true">Add</pv-button>
    </div>
    <pv-switch
      v-if="isAprilTag"
      v-model="aprilSettings.tagExposureAssistant"
      label="Tag exposure assistant"
      :switch-cols="interactiveCols"
      tooltip="Meters AprilTag pixels and nudges exposure, then gain, then brightness. Set a max exposure to keep the shutter short."
      @update:modelValue="(on: boolean | undefined) => on !== undefined && setTagExposureAssistant(on)"
    />
    <div v-if="isAprilTag && aprilSettings.tagExposureAssistant" class="mb-3">
      <pv-progress
        :model-value="tagExposure?.hasSamples ? (tagExposure.mean / 255) * 100 : 0"
        :show-percentage="false"
        :color="
          !tagExposure?.hasSamples
            ? 'secondary'
            : tagExposure.pctHigh > 0.08 || tagExposure.mean > 135 || tagExposure.mean < 90
              ? 'error'
              : 'success'
        "
      />
      <p class="mt-1 mb-0 text-xs opacity-80">{{ tagExposureLabel }}</p>
    </div>
    <pv-slider
      v-if="isAprilTag && aprilSettings.tagExposureAssistant"
      v-model="tagExposureMaxRaw"
      label="Max exposure"
      tooltip="Assistant will not open the shutter longer than this. Extra correction uses camera gain, then brightness."
      :min="useCameraSettingsStore().minExposureRaw"
      :max="useCameraSettingsStore().maxExposureRaw"
      :slider-cols="interactiveCols"
      :step="1"
    />
    <pv-switch
      v-model="useCameraSettingsStore().currentPipelineSettings.cameraAutoExposure"
      label="Auto Exposure"
      :switch-cols="interactiveCols"
      tooltip="Enables or Disables camera automatic adjustment for current lighting conditions"
      @update:modelValue="(args: boolean | undefined) => args !== undefined && setAutoExposure(args)"
    />
    <pv-slider
      v-model="useCameraSettingsStore().currentPipelineSettings.cameraExposureRaw"
      :disabled="exposureLocked"
      label="Exposure"
      tooltip="Directly controls how long the camera shutter remains open. Units are dependant on the underlying driver."
      :min="useCameraSettingsStore().minExposureRaw"
      :max="useCameraSettingsStore().maxExposureRaw"
      :slider-cols="interactiveCols"
      :step="1"
      @update:modelValue="
        (args: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ cameraExposureRaw: args }, false)
      "
    />
    <pv-slider
      v-model="useCameraSettingsStore().currentPipelineSettings.cameraBrightness"
      :disabled="exposureLocked"
      label="Brightness"
      :min="0"
      :max="100"
      :slider-cols="interactiveCols"
      @update:modelValue="
        (args: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ cameraBrightness: args }, false)
      "
    />
    <pv-slider
      v-if="useCameraSettingsStore().currentPipelineSettings.cameraGain >= 0"
      v-model="useCameraSettingsStore().currentPipelineSettings.cameraGain"
      :disabled="exposureLocked"
      label="Camera Gain"
      tooltip="Controls camera gain, similar to brightness"
      :min="0"
      :max="100"
      :slider-cols="interactiveCols"
      @update:modelValue="
        (args: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ cameraGain: args }, false)
      "
    />
    <pv-slider
      v-if="useCameraSettingsStore().currentPipelineSettings.cameraRedGain !== -1"
      v-model="useCameraSettingsStore().currentPipelineSettings.cameraRedGain"
      label="Red AWB Gain"
      :min="0"
      :max="100"
      :slider-cols="interactiveCols"
      tooltip="Controls red automatic white balance gain, which affects how the camera captures colors in different conditions"
      @update:modelValue="
        (args: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ cameraRedGain: args }, false)
      "
    />
    <pv-slider
      v-if="useCameraSettingsStore().currentPipelineSettings.cameraBlueGain !== -1"
      v-model="useCameraSettingsStore().currentPipelineSettings.cameraBlueGain"
      label="Blue AWB Gain"
      :min="0"
      :max="100"
      :slider-cols="interactiveCols"
      tooltip="Controls blue automatic white balance gain, which affects how the camera captures colors in different conditions"
      @update:modelValue="
        (args: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ cameraBlueGain: args }, false)
      "
    />
    <pv-switch
      v-model="useCameraSettingsStore().currentPipelineSettings.cameraAutoWhiteBalance"
      label="Auto White Balance"
      :switch-cols="interactiveCols"
      tooltip="Enables or Disables camera automatic adjustment for current lighting conditions"
      @update:modelValue="
        (args: boolean | undefined) =>
          args !== undefined &&
          useCameraSettingsStore().changeCurrentPipelineSetting({ cameraAutoWhiteBalance: args }, false)
      "
    />
    <pv-slider
      v-model="useCameraSettingsStore().currentPipelineSettings.cameraWhiteBalanceTemp"
      :disabled="useCameraSettingsStore().currentPipelineSettings.cameraAutoWhiteBalance"
      label="White Balance Temperature"
      :min="useCameraSettingsStore().minWhiteBalanceTemp"
      :max="useCameraSettingsStore().maxWhiteBalanceTemp"
      :slider-cols="interactiveCols"
      @update:modelValue="
        (args: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ cameraWhiteBalanceTemp: args }, false)
      "
    />
    <pv-switch
      v-model="useCameraSettingsStore().currentPipelineSettings.blockForFrames"
      :disabled="useCameraSettingsStore().currentCameraSettings.matchedCameraInfo.type !== PVUsbCamera"
      label="Low Latency Mode"
      :switch-cols="interactiveCols"
      tooltip="When enabled, USB cameras wait for the next camera frame for lowest latency. When disabled, uses the most recent available frame for higher FPS."
      @update:modelValue="
        (args: boolean | undefined) =>
          args !== undefined && useCameraSettingsStore().changeCurrentPipelineSetting({ blockForFrames: args }, false)
      "
    />
    <pv-select
      v-model="useCameraSettingsStore().currentPipelineSettings.inputImageRotationMode"
      label="Orientation"
      tooltip="Rotates the camera stream"
      :items="cameraRotations"
      :select-cols="interactiveCols"
      @update:modelValue="
        (args: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ inputImageRotationMode: args }, false)
      "
    />
    <pv-select
      v-model="useCameraSettingsStore().currentPipelineSettings.cameraVideoModeIndex"
      label="Resolution"
      tooltip="Resolution and FPS the camera should directly capture at"
      :items="cameraResolutions()"
      :select-cols="interactiveCols"
      @update:modelValue="(args: number) => handleResolutionChange(args)"
    />
    <pv-select
      v-model="currentStreamResolutionIndex"
      label="Stream Resolution"
      tooltip="Resolution to which camera frames are downscaled for streaming to the dashboard"
      :items="streamResolutions"
      :select-cols="interactiveCols"
    />
    <pv-switch
      v-if="useCameraSettingsStore().isDriverMode"
      v-model="useCameraSettingsStore().currentPipelineSettings.crosshair"
      label="Crosshair"
      :switch-cols="interactiveCols"
      tooltip="Enables or disables a crosshair overlay on the camera stream"
      @update:modelValue="
        (args: boolean | undefined) =>
          args !== undefined && useCameraSettingsStore().changeCurrentPipelineSetting({ crosshair: args }, false)
      "
    />
    <pv-dialog v-model="showAddLightingPreset" :width="420">
      <pv-card class="flex flex-col gap-3">
        <div class="text-lg font-semibold">New lighting preset</div>
        <div>Saves the current exposure, gain, brightness, and white-balance settings under this name.</div>
        <pv-input
          v-model="newLightingPresetName"
          label="Name"
          placeholder="arena"
          :rules="[lightingPresetNameOk]"
          :input-cols="8"
          @onEnter="addLightingPreset"
        />
        <div class="flex justify-end gap-2">
          <pv-button variant="passive" @click="showAddLightingPreset = false">Cancel</pv-button>
          <pv-button
            variant="primary"
            :disabled="lightingPresetNameOk(newLightingPresetName) !== true"
            @click="addLightingPreset"
          >
            Add
          </pv-button>
        </div>
      </pv-card>
    </pv-dialog>
  </div>
</template>
