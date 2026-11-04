<script setup lang="ts">
import {
  PipelineType,
  type AprilTagPipelineSettings,
  AprilTagFamily,
  NapaMode
} from "@/types/PipelineTypes";
import PvSelect from "@/components/common/pv-select.vue";
import PvSlider from "@/components/common/pv-slider.vue";
import PvSwitch from "@/components/common/pv-switch.vue";
import { computed } from "vue";
import { useStateStore } from "@/stores/StateStore";
import { useCameraSettingsStore } from "@/stores/settings/CameraSettingsStore";
import { useDisplay } from "vuetify";

// TODO fix pipeline typing in order to fix this, the store settings call should be able to infer that only valid pipeline type settings are exposed based on pre-checks for the entire config section
// Defer reference to store access method
const currentPipelineSettings = computed<AprilTagPipelineSettings>(
  () => useCameraSettingsStore().currentPipelineSettings as AprilTagPipelineSettings
);
const { mdAndDown } = useDisplay();
const interactiveCols = computed(() =>
  mdAndDown.value && (!useStateStore().sidebarFolded || useCameraSettingsStore().isDriverMode) ? 8 : 7
);

const napaPresets: Record<
  Exclude<NapaMode, NapaMode.Custom | NapaMode.Upstream>,
  Partial<AprilTagPipelineSettings>
> = {
  [NapaMode.Full32]: {
    napaFullMinTagPx: 32,
    napaCropMinTagPx: 32,
    napaCropMarginPx: 64,
    napaAcquireEvery: 2147483647,
    napaUseCrops: false,
    napaMaxHamming: 3
  },
  [NapaMode.Full16Hamming1]: {
    napaFullMinTagPx: 16,
    napaCropMinTagPx: 16,
    napaCropMarginPx: 64,
    napaAcquireEvery: 2147483647,
    napaUseCrops: false,
    napaMaxHamming: 1
  },
  [NapaMode.Track32_16]: {
    napaFullMinTagPx: 32,
    napaCropMinTagPx: 16,
    napaCropMarginPx: 64,
    napaAcquireEvery: 8,
    napaUseCrops: true,
    napaMaxHamming: 3
  }
};

const applyNapaMode = (mode: NapaMode) => {
  const preset =
    mode === NapaMode.Custom || mode === NapaMode.Upstream
      ? { napaMode: mode }
      : { napaMode: mode, ...napaPresets[mode] };
  useCameraSettingsStore().changeCurrentPipelineSetting(preset, false);
};
</script>

<template>
  <div v-if="currentPipelineSettings.pipelineType === PipelineType.AprilTag">
    <pv-select
      v-model="currentPipelineSettings.tagFamily"
      label="Target family"
      :items="[
        { value: AprilTagFamily.Family36h11, name: 'AprilTag 36h11 (6.5in)' },
        { value: AprilTagFamily.Family16h5, name: 'AprilTag 16h5 (6in)' }
      ]"
      :select-cols="interactiveCols"
      @update:modelValue="(value) => useCameraSettingsStore().changeCurrentPipelineSetting({ tagFamily: value }, false)"
    />
    <pv-select
      v-model="currentPipelineSettings.napaMode"
      label="Detector mode"
      tooltip="NAPA presets from Spectrum CD 525801, or the stock PhotonVision AprilTag 3 detector."
      :items="[
        { value: NapaMode.Track32_16, name: '32 full frame + 16 tracking crops' },
        { value: NapaMode.Full32, name: 'Full-frame 32 (fast default)' },
        { value: NapaMode.Full16Hamming1, name: 'Full-frame 16, Hamming 1 (max range)' },
        { value: NapaMode.Custom, name: 'Custom NAPA' },
        { value: NapaMode.Upstream, name: 'AprilTag 3 (stock PhotonVision)' }
      ]"
      :select-cols="interactiveCols"
      @update:modelValue="applyNapaMode"
    />
    <template v-if="currentPipelineSettings.napaMode === NapaMode.Upstream">
      <pv-slider
        v-model="currentPipelineSettings.decimate"
        :slider-cols="interactiveCols"
        label="Decimate"
        tooltip="Increases FPS at the expense of range by reducing image resolution initially"
        :min="1"
        :max="8"
        @update:modelValue="(value) => useCameraSettingsStore().changeCurrentPipelineSetting({ decimate: value }, false)"
      />
      <pv-slider
        v-model="currentPipelineSettings.blur"
        :slider-cols="interactiveCols"
        label="Blur"
        tooltip="Gaussian blur added to the image, high FPS cost for slightly decreased noise"
        :min="0"
        :max="5"
        :step="0.1"
        @update:modelValue="(value) => useCameraSettingsStore().changeCurrentPipelineSetting({ blur: value }, false)"
      />
      <pv-slider
        v-model="currentPipelineSettings.threads"
        :slider-cols="interactiveCols"
        label="Threads"
        tooltip="Number of threads spawned by the AprilTag detector"
        :min="1"
        :max="8"
        @update:modelValue="(value) => useCameraSettingsStore().changeCurrentPipelineSetting({ threads: value }, false)"
      />
      <pv-switch
        v-model="currentPipelineSettings.refineEdges"
        :switch-cols="interactiveCols"
        label="Refine Edges"
        tooltip="Further refines the AprilTag corner position initial estimate, suggested left on"
        @update:modelValue="
          (value) => useCameraSettingsStore().changeCurrentPipelineSetting({ refineEdges: value }, false)
        "
      />
    </template>
    <template v-if="currentPipelineSettings.napaMode === NapaMode.Custom">
      <pv-slider
        v-model="currentPipelineSettings.napaFullMinTagPx"
        :slider-cols="interactiveCols"
        label="NAPA full-frame min tag (px)"
        tooltip="Every frame is searched at this size. 32 is the fast Spectrum pass."
        :min="8"
        :max="64"
        @update:modelValue="
          (value) => useCameraSettingsStore().changeCurrentPipelineSetting({ napaFullMinTagPx: value }, false)
        "
      />
      <pv-slider
        v-model="currentPipelineSettings.napaCropMinTagPx"
        :slider-cols="interactiveCols"
        label="NAPA crop / acquire min tag (px)"
        tooltip="Used in tracking crops and the periodic full-frame acquire sweep. 16 finds distant tags."
        :min="8"
        :max="32"
        @update:modelValue="
          (value) => useCameraSettingsStore().changeCurrentPipelineSetting({ napaCropMinTagPx: value }, false)
        "
      />
      <pv-slider
        v-model="currentPipelineSettings.napaCropMarginPx"
        :slider-cols="interactiveCols"
        label="Tracking crop margin (px)"
        tooltip="Padding around last-seen tag corners before the 16-px crop search"
        :min="16"
        :max="160"
        @update:modelValue="
          (value) => useCameraSettingsStore().changeCurrentPipelineSetting({ napaCropMarginPx: value }, false)
        "
      />
      <pv-slider
        v-model="currentPipelineSettings.napaAcquireEvery"
        :slider-cols="interactiveCols"
        label="Full-frame acquire every N frames"
        tooltip="Periodic full-frame crop-min sweep so tags smaller than the full-frame minimum can enter the tracker"
        :min="1"
        :max="30"
        @update:modelValue="
          (value) => useCameraSettingsStore().changeCurrentPipelineSetting({ napaAcquireEvery: value }, false)
        "
      />
      <pv-slider
        v-model="currentPipelineSettings.napaMaxHamming"
        :slider-cols="interactiveCols"
        label="NAPA max Hamming"
        tooltip="Bits NAPA may correct while decoding. Separate from the Hamming Dist filter below."
        :min="0"
        :max="3"
        @update:modelValue="
          (value) => useCameraSettingsStore().changeCurrentPipelineSetting({ napaMaxHamming: value }, false)
        "
      />
      <pv-switch
        v-model="currentPipelineSettings.napaUseCrops"
        :switch-cols="interactiveCols"
        label="Tracking crops"
        tooltip="Re-search last-seen tags at the crop min-tag size"
        @update:modelValue="
          (value) => useCameraSettingsStore().changeCurrentPipelineSetting({ napaUseCrops: value }, false)
        "
      />
    </template>
    <pv-slider
      v-model="currentPipelineSettings.decisionMargin"
      :slider-cols="interactiveCols"
      label="Decision Margin Cutoff"
      tooltip="Tags with a 'margin' (decoding quality score) less than this wil be rejected. Increase this to reduce the number of false positive detections"
      :min="0"
      :max="250"
      @update:modelValue="
        (value) => useCameraSettingsStore().changeCurrentPipelineSetting({ decisionMargin: value }, false)
      "
    />
    <pv-slider
      v-model="currentPipelineSettings.numIterations"
      :slider-cols="interactiveCols"
      label="Pose Estimation Iterations"
      tooltip="Number of iterations the pose estimation algorithm will run, 50-100 is a good starting point"
      :min="0"
      :max="500"
      @update:modelValue="
        (value) => useCameraSettingsStore().changeCurrentPipelineSetting({ numIterations: value }, false)
      "
    />
  </div>
</template>
