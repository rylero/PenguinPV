<script setup lang="ts">
import PvSlider from "@/components/common/pv-slider.vue";
import { useCameraSettingsStore } from "@/stores/settings/CameraSettingsStore";
import PvSwitch from "@/components/common/pv-switch.vue";
import PvSelect from "@/components/common/pv-select.vue";
import PvInput from "@/components/common/pv-input.vue";
import { computed, ref } from "vue";
import { useSettingsStore } from "@/stores/settings/GeneralSettingsStore";
import { useStateStore } from "@/stores/StateStore";
import { getResolutionString } from "@/lib/PhotonUtils";
import { PVUsbCamera } from "@/types/SettingTypes";
import { PipelineType, type AprilTagPipelineSettings } from "@/types/PipelineTypes";
import { useDisplay, useTheme } from "vuetify";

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

  useCameraSettingsStore().changeCurrentPipelineSetting({ streamingFrameDivisor: getNumberOfSkippedDivisors() }, false);
  useCameraSettingsStore().currentPipelineSettings.streamingFrameDivisor = 0;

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
    return stored - skipped;
  },
  set: (index) => {
    useCameraSettingsStore().changeCurrentPipelineSetting({
      streamingFrameDivisor: index + getNumberOfSkippedDivisors()
    });
  }
});
const { mdAndDown } = useDisplay();

const interactiveCols = computed(() =>
  mdAndDown.value && (!useStateStore().sidebarFolded || useCameraSettingsStore().isDriverMode) ? 8 : 7
);

const isAprilTag = computed(
  () => useCameraSettingsStore().currentPipelineSettings.pipelineType === PipelineType.AprilTag
);
const aprilSettings = computed(
  () => useCameraSettingsStore().currentPipelineSettings as AprilTagPipelineSettings
);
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
    if (stored == null || stored <= 0) {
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

const theme = useTheme();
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
const lightingPresetNameOk = (name: string): string | boolean => {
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
    <div class="d-flex align-center">
      <div class="flex-grow-1">
        <pv-select
          v-model="selectedLightingPreset"
          label="Lighting preset"
          tooltip="Named snapshots of these camera settings. Changing exposure, gain, brightness, or white balance updates the selected preset."
          :items="lightingPresetItems"
          :select-cols="interactiveCols"
          :disabled="lightingPresetItems.length === 0"
        />
      </div>
      <v-btn
        class="ml-2 mb-1"
        size="small"
        color="buttonPassive"
        :variant="theme.global.current.value.dark ? 'outlined' : 'elevated'"
        @click="showAddLightingPreset = true"
      >
        Add
      </v-btn>
    </div>
    <pv-switch
      v-if="isAprilTag"
      v-model="aprilSettings.tagExposureAssistant"
      label="Tag exposure assistant"
      :switch-cols="interactiveCols"
      tooltip="Meters AprilTag pixels and nudges exposure, then gain, then brightness. Set a max exposure to keep the shutter short."
      @update:modelValue="setTagExposureAssistant"
    />
    <div v-if="isAprilTag && aprilSettings.tagExposureAssistant" class="mb-3">
      <v-progress-linear
        :model-value="tagExposure?.hasSamples ? (tagExposure.mean / 255) * 100 : 0"
        :color="
          !tagExposure?.hasSamples
            ? 'buttonPassive'
            : tagExposure.pctHigh > 0.08 || tagExposure.mean > 135 || tagExposure.mean < 90
              ? 'error'
              : 'success'
        "
        height="10"
        rounded
      />
      <p class="text-caption mt-1 mb-0">{{ tagExposureLabel }}</p>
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
      @update:modelValue="setAutoExposure"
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
        (args) => useCameraSettingsStore().changeCurrentPipelineSetting({ cameraExposureRaw: args }, false)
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
        (args) => useCameraSettingsStore().changeCurrentPipelineSetting({ cameraBrightness: args }, false)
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
      @update:modelValue="(args) => useCameraSettingsStore().changeCurrentPipelineSetting({ cameraGain: args }, false)"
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
        (args) => useCameraSettingsStore().changeCurrentPipelineSetting({ cameraRedGain: args }, false)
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
        (args) => useCameraSettingsStore().changeCurrentPipelineSetting({ cameraBlueGain: args }, false)
      "
    />
    <pv-switch
      v-model="useCameraSettingsStore().currentPipelineSettings.cameraAutoWhiteBalance"
      label="Auto White Balance"
      :switch-cols="interactiveCols"
      tooltip="Enables or Disables camera automatic adjustment for current lighting conditions"
      @update:modelValue="
        (args) => useCameraSettingsStore().changeCurrentPipelineSetting({ cameraAutoWhiteBalance: args }, false)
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
        (args) => useCameraSettingsStore().changeCurrentPipelineSetting({ cameraWhiteBalanceTemp: args }, false)
      "
    />
    <pv-switch
      v-model="useCameraSettingsStore().currentPipelineSettings.blockForFrames"
      :disabled="useCameraSettingsStore().currentCameraSettings.matchedCameraInfo.type !== PVUsbCamera"
      label="Low Latency Mode"
      :switch-cols="interactiveCols"
      tooltip="When enabled, USB cameras wait for the next camera frame for lowest latency. When disabled, uses the most recent available frame for higher FPS."
      @update:modelValue="
        (args) => useCameraSettingsStore().changeCurrentPipelineSetting({ blockForFrames: args }, false)
      "
    />
    <pv-select
      v-model="useCameraSettingsStore().currentPipelineSettings.inputImageRotationMode"
      label="Orientation"
      tooltip="Rotates the camera stream"
      :items="cameraRotations"
      :select-cols="interactiveCols"
      @update:modelValue="
        (args) => useCameraSettingsStore().changeCurrentPipelineSetting({ inputImageRotationMode: args }, false)
      "
    />
    <pv-select
      v-model="useCameraSettingsStore().currentPipelineSettings.cameraVideoModeIndex"
      label="Resolution"
      tooltip="Resolution and FPS the camera should directly capture at"
      :items="cameraResolutions()"
      :select-cols="interactiveCols"
      @update:modelValue="(args) => handleResolutionChange(args)"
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
      @update:modelValue="(args) => useCameraSettingsStore().changeCurrentPipelineSetting({ crosshair: args }, false)"
    />
    <v-dialog v-model="showAddLightingPreset" width="420">
      <v-card color="surface" dark>
        <v-card-title>New lighting preset</v-card-title>
        <v-card-text>
          Saves the current exposure, gain, brightness, and white-balance settings under this name.
          <pv-input
            v-model="newLightingPresetName"
            class="mt-3"
            label="Name"
            placeholder="arena"
            :rules="[lightingPresetNameOk]"
            :input-cols="8"
            @onEnter="addLightingPreset"
          />
        </v-card-text>
        <v-card-actions class="pa-5 pt-0">
          <v-spacer />
          <v-btn
            color="buttonPassive"
            :variant="theme.global.current.value.dark ? 'outlined' : 'elevated'"
            @click="showAddLightingPreset = false"
          >
            Cancel
          </v-btn>
          <v-btn
            color="buttonActive"
            :variant="theme.global.current.value.dark ? 'outlined' : 'elevated'"
            :disabled="lightingPresetNameOk(newLightingPresetName) !== true"
            @click="addLightingPreset"
          >
            Add
          </v-btn>
        </v-card-actions>
      </v-card>
    </v-dialog>
  </div>
</template>
