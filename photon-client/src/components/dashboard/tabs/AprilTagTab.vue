<script setup lang="ts">
import {
  FiducialAlgorithm,
  PipelineType,
  type AprilTagPipelineSettings,
  AprilTagFamily,
  NapaMode
} from "@/types/PipelineTypes";
import { type WebsocketNumberPair } from "@/types/WebsocketDataTypes";

import { computed } from "vue";
import { useStateStore } from "@/stores/StateStore";
import { useCameraSettingsStore } from "@/stores/settings/CameraSettingsStore";
import { useCustomBreakpoints } from "@/lib/Breakpoints";
import { normalizeNumberPair } from "@/lib/PhotonUtils";

const currentPipelineSettings = computed<AprilTagPipelineSettings>(
  () => useCameraSettingsStore().currentPipelineSettings as AprilTagPipelineSettings
);
const algorithm = computed<FiducialAlgorithm>(() => currentPipelineSettings.value.algorithm);
const breakpoints = useCustomBreakpoints();
const mdAndDown = breakpoints.smallerOrEqual("md");
const interactiveCols = computed(() =>
  mdAndDown.value && (!useStateStore().sidebarFolded || useCameraSettingsStore().isDriverMode) ? 8 : 7
);

const napaScheduleDefaults: Partial<AprilTagPipelineSettings> = {
  napaEmptyFullEvery: 1,
  napaTrackingFullEvery: 0,
  napaCropExpandPx: 72,
  napaDropAfterMisses: 0
};

// Keep in sync with NapaMode.java and AprilTagPipeline.applyNapaMode.
const napaPresets: Record<Exclude<NapaMode, NapaMode.Custom | NapaMode.Upstream>, Partial<AprilTagPipelineSettings>> = {
  [NapaMode.Full32]: {
    ...napaScheduleDefaults,
    napaFullMinTagPx: 32,
    napaCropMinTagPx: 32,
    napaCropMarginPx: 64,
    napaAcquireEvery: 0,
    napaEmptyAcquireEvery: 0,
    napaUseCrops: false,
    napaMaxHamming: 3
  },
  [NapaMode.Full16Hamming1]: {
    ...napaScheduleDefaults,
    napaFullMinTagPx: 16,
    napaCropMinTagPx: 16,
    napaCropMarginPx: 64,
    napaAcquireEvery: 0,
    napaEmptyAcquireEvery: 0,
    napaUseCrops: false,
    napaMaxHamming: 1
  },
  [NapaMode.Track32_16]: {
    ...napaScheduleDefaults,
    napaFullMinTagPx: 32,
    napaCropMinTagPx: 16,
    napaCropMarginPx: 64,
    napaAcquireEvery: 8,
    napaEmptyAcquireEvery: 8,
    napaUseCrops: true,
    napaMaxHamming: 3
  }
};

const applyNapaMode = (mode: NapaMode) => {
  const preset =
    mode === NapaMode.Custom || mode === NapaMode.Upstream
      ? { napaMode: NapaMode.Custom }
      : { napaMode: mode, ...napaPresets[mode] };
  useCameraSettingsStore().changeCurrentPipelineSetting(preset, false);
};

const changeNapa = (partial: Partial<AprilTagPipelineSettings>) => {
  useCameraSettingsStore().changeCurrentPipelineSetting({ napaMode: NapaMode.Custom, ...partial }, false);
};
</script>

<template>
  <div v-if="currentPipelineSettings.pipelineType === PipelineType.AprilTag">
    <pv-select
      :model-value="algorithm"
      label="Algorithm"
      tooltip="Fiducial detection algorithm used by this pipeline. Switching algorithms preserves this pipeline's settings."
      :items="[
        { name: 'NAPA', value: FiducialAlgorithm.Napa },
        { name: 'UMich', value: FiducialAlgorithm.Umich },
        { name: 'ArUco', value: FiducialAlgorithm.Aruco }
      ]"
      :select-cols="interactiveCols"
      @update:modelValue="
        (value: FiducialAlgorithm) => useCameraSettingsStore().changeCurrentPipelineSetting({ algorithm: value }, true)
      "
    />
    <pv-select
      v-model="currentPipelineSettings.tagFamily"
      label="Target family"
      :items="[
        { value: AprilTagFamily.Family36h11, name: 'AprilTag 36h11 (6.5in)' },
        { value: AprilTagFamily.Family16h5, name: 'AprilTag 16h5 (6in)' }
      ]"
      :select-cols="interactiveCols"
      @update:modelValue="
        (value: AprilTagFamily) => useCameraSettingsStore().changeCurrentPipelineSetting({ tagFamily: value }, false)
      "
    />
    <template v-if="algorithm === FiducialAlgorithm.Umich">
      <pv-slider
        v-model="currentPipelineSettings.decimate"
        :slider-cols="interactiveCols"
        label="Decimate"
        tooltip="Increases FPS at the expense of range by reducing image resolution initially"
        :min="1"
        :max="8"
        @update:modelValue="
          (value: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ decimate: value }, false)
        "
      />
      <pv-slider
        v-model="currentPipelineSettings.blur"
        :slider-cols="interactiveCols"
        label="Blur"
        tooltip="Gaussian blur added to the image, high FPS cost for slightly decreased noise"
        :min="0"
        :max="5"
        :step="0.1"
        @update:modelValue="
          (value: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ blur: value }, false)
        "
      />
      <pv-slider
        v-model="currentPipelineSettings.threads"
        :slider-cols="interactiveCols"
        label="Threads"
        tooltip="Number of threads spawned by the UMich detector"
        :min="1"
        :max="8"
        @update:modelValue="
          (value: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ threads: value }, false)
        "
      />
      <pv-slider
        v-model="currentPipelineSettings.decisionMargin"
        :slider-cols="interactiveCols"
        label="Decision Margin Cutoff"
        tooltip="Tags with a 'margin' (decoding quality score) less than this wil be rejected. Increase this to reduce the number of false positive detections"
        :min="0"
        :max="250"
        @update:modelValue="
          (value: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ decisionMargin: value }, false)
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
          (value: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ numIterations: value }, false)
        "
      />
      <pv-switch
        v-model="currentPipelineSettings.refineEdges"
        :switch-cols="interactiveCols"
        label="Refine Edges"
        tooltip="Further refines the AprilTag corner position initial estimate, suggested left on"
        @update:modelValue="
          (value: boolean | undefined) =>
            value !== undefined && useCameraSettingsStore().changeCurrentPipelineSetting({ refineEdges: value }, false)
        "
      />
    </template>
    <template v-if="algorithm === FiducialAlgorithm.Aruco">
      <pv-range-slider
        v-model="currentPipelineSettings.threshWinSizes"
        label="Thresh Min/Max Size"
        tooltip="The minimum and maximum adaptive threshold window size. Larger windows tend more towards global thresholding, but small windows can be weak to noise."
        :min="3"
        :max="255"
        :slider-cols="interactiveCols"
        :step="2"
        @update:modelValue="
          (value: WebsocketNumberPair | [number, number]) =>
            useCameraSettingsStore().changeCurrentPipelineSetting({ threshWinSizes: normalizeNumberPair(value) }, false)
        "
      />
      <pv-slider
        v-model="currentPipelineSettings.threshStepSize"
        :slider-cols="interactiveCols"
        label="Thresh Step Size"
        tooltip="Smaller values will cause more steps between the min/max sizes. More, varied steps can improve detection robustness to lighting, but may decrease performance."
        :min="2"
        :max="128"
        :step="1"
        @update:modelValue="
          (value: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ threshStepSize: value }, false)
        "
      />
      <pv-slider
        v-model="currentPipelineSettings.threshConstant"
        :slider-cols="interactiveCols"
        label="Thresh Constant"
        tooltip="Affects the threshold window mean value cutoff for all steps. Higher values can improve performance, but may harm detection rate."
        :min="0"
        :max="128"
        :step="1"
        @update:modelValue="
          (value: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ threshConstant: value }, false)
        "
      />
      <pv-switch
        v-model="currentPipelineSettings.useCornerRefinement"
        label="Refine Corners"
        tooltip="Further refine the initial corners with subpixel accuracy."
        :switch-cols="interactiveCols"
        @update:modelValue="
          (value: boolean | undefined) =>
            value !== undefined &&
            useCameraSettingsStore().changeCurrentPipelineSetting({ useCornerRefinement: value }, false)
        "
      />
      <pv-switch
        v-model="currentPipelineSettings.debugThreshold"
        label="Debug Threshold"
        tooltip="Display the first threshold step to the color stream."
        :switch-cols="interactiveCols"
        @update:modelValue="
          (value: boolean | undefined) =>
            value !== undefined &&
            useCameraSettingsStore().changeCurrentPipelineSetting({ debugThreshold: value }, false)
        "
      />
      <pv-switch
        v-model="currentPipelineSettings.useAruco3"
        label="ArUco3"
        tooltip="Enable the faster ArUco3 detector. Trades some accuracy for speed."
        :switch-cols="interactiveCols"
        @update:modelValue="
          (value: boolean | undefined) =>
            value !== undefined && useCameraSettingsStore().changeCurrentPipelineSetting({ useAruco3: value }, false)
        "
      />
      <pv-slider
        v-model="currentPipelineSettings.aruco3MinMarkerSideRatio"
        :slider-cols="interactiveCols"
        label="ArUco3 Min Marker Side Ratio"
        tooltip="Smallest marker side as a fraction of the largest image dimension. Higher values filter noise but reduce detection range."
        :min="0.01"
        :max="0.5"
        :disabled="!currentPipelineSettings.useAruco3"
        :step="0.01"
        @update:modelValue="
          (value: number) =>
            useCameraSettingsStore().changeCurrentPipelineSetting({ aruco3MinMarkerSideRatio: value }, false)
        "
      />
      <pv-slider
        v-model="currentPipelineSettings.aruco3MinCanonicalImgSide"
        :slider-cols="interactiveCols"
        label="ArUco3 Min Canonical Image Side"
        tooltip="Minimum side length of the undistorted marker image, in pixels. Higher values reject distant or skewed markers."
        :min="16"
        :max="256"
        :disabled="!currentPipelineSettings.useAruco3"
        :step="1"
        @update:modelValue="
          (value: number) =>
            useCameraSettingsStore().changeCurrentPipelineSetting({ aruco3MinCanonicalImgSide: value }, false)
        "
      />
    </template>
    <template v-if="algorithm === FiducialAlgorithm.Napa">
      <pv-select
        :model-value="currentPipelineSettings.napaMode"
        label="NAPA mode"
        tooltip="NAPA presets from Spectrum CD 525801. Moving any slider below switches to Custom."
        :items="[
          { value: NapaMode.Track32_16, name: '32 full frame + 16 tracking crops' },
          { value: NapaMode.Full32, name: 'Full-frame 32 (fast default)' },
          { value: NapaMode.Full16Hamming1, name: 'Full-frame 16, Hamming 1 (max range)' },
          { value: NapaMode.Custom, name: 'Custom NAPA' }
        ]"
        :select-cols="interactiveCols"
        @update:modelValue="(value: NapaMode) => applyNapaMode(value)"
      />
      <pv-slider
        v-model="currentPipelineSettings.napaEmptyFullEvery"
        :slider-cols="interactiveCols"
        label="No-tag full-frame every N"
        tooltip="When no tags are tracked, run the cheap full-frame min-tag search every N frames. 1 = every empty frame. 0 = never."
        :min="0"
        :max="30"
        @update:modelValue="(value: number) => changeNapa({ napaEmptyFullEvery: value })"
      />
      <pv-slider
        v-model="currentPipelineSettings.napaEmptyAcquireEvery"
        :slider-cols="interactiveCols"
        label="No-tag fine full-frame every N"
        tooltip="When no tags are tracked, run a full-frame crop-min (finer) search instead every N frames, so tags too small for the full-frame pass can still be acquired. 0 = never (they are then never picked up from a cold start)."
        :min="0"
        :max="30"
        @update:modelValue="(value: number) => changeNapa({ napaEmptyAcquireEvery: value })"
      />
      <pv-slider
        v-model="currentPipelineSettings.napaTrackingFullEvery"
        :slider-cols="interactiveCols"
        label="Tracking full-frame every N"
        tooltip="While tags are tracked, run a full-frame full-min search every N frames. 0 = never (crop-only plus the fine acquire sweep)."
        :min="0"
        :max="30"
        @update:modelValue="(value: number) => changeNapa({ napaTrackingFullEvery: value })"
      />
      <pv-slider
        v-model="currentPipelineSettings.napaAcquireEvery"
        :slider-cols="interactiveCols"
        label="Tracking fine full-frame every N"
        tooltip="While tags are tracked, run a full-frame crop-min acquire sweep every N frames so distant/new tags can enter. 0 = never."
        :min="0"
        :max="30"
        @update:modelValue="(value: number) => changeNapa({ napaAcquireEvery: value })"
      />
      <pv-slider
        v-model="currentPipelineSettings.napaFullMinTagPx"
        :slider-cols="interactiveCols"
        label="NAPA full-frame min tag (px)"
        tooltip="Coarse full-frame search size. 32 is the fast Spectrum pass."
        :min="8"
        :max="64"
        @update:modelValue="(value: number) => changeNapa({ napaFullMinTagPx: value })"
      />
      <pv-slider
        v-model="currentPipelineSettings.napaCropMinTagPx"
        :slider-cols="interactiveCols"
        label="NAPA crop / acquire min tag (px)"
        tooltip="Used in tracking crops and fine full-frame sweeps. 16 finds distant tags."
        :min="8"
        :max="32"
        @update:modelValue="(value: number) => changeNapa({ napaCropMinTagPx: value })"
      />
      <pv-slider
        v-model="currentPipelineSettings.napaCropMarginPx"
        :slider-cols="interactiveCols"
        label="Tracking crop margin (px)"
        tooltip="Padding around last-seen tag corners before the crop search"
        :min="16"
        :max="160"
        @update:modelValue="(value: number) => changeNapa({ napaCropMarginPx: value })"
      />
      <pv-slider
        v-model="currentPipelineSettings.napaCropExpandPx"
        :slider-cols="interactiveCols"
        label="Crop expand per miss (px)"
        tooltip="Extra crop padding added for each consecutive frame a tracked tag is missed"
        :min="0"
        :max="160"
        @update:modelValue="(value: number) => changeNapa({ napaCropExpandPx: value })"
      />
      <pv-slider
        v-model="currentPipelineSettings.napaDropAfterMisses"
        :slider-cols="interactiveCols"
        label="Drop track after N misses"
        tooltip="Forget a tag after this many missed frames. 0 = auto (fine-acquire period + 2)."
        :min="0"
        :max="60"
        @update:modelValue="(value: number) => changeNapa({ napaDropAfterMisses: value })"
      />
      <pv-slider
        v-model="currentPipelineSettings.napaMaxHamming"
        :slider-cols="interactiveCols"
        label="NAPA max Hamming"
        tooltip="Bits NAPA may correct while decoding. Separate from the Hamming Dist filter below."
        :min="0"
        :max="3"
        @update:modelValue="(value: number) => changeNapa({ napaMaxHamming: value })"
      />
      <pv-switch
        v-model="currentPipelineSettings.napaUseCrops"
        :switch-cols="interactiveCols"
        label="Tracking crops"
        tooltip="Re-search last-seen tags at the crop min-tag size"
        @update:modelValue="(value: boolean | undefined) => value !== undefined && changeNapa({ napaUseCrops: value })"
      />
      <pv-switch
        v-model="currentPipelineSettings.napaFitTagEdges"
        :switch-cols="interactiveCols"
        label="Fit corners to tag edges"
        tooltip="NAPA re-fits each tag36h11 tag's corners to all its edges, keeping the ordinary corners when the fit is unsure. Mostly helps large, sharp or overexposed tags."
        @update:modelValue="
          (value: boolean | undefined) =>
            value !== undefined &&
            useCameraSettingsStore().changeCurrentPipelineSetting({ napaFitTagEdges: value }, false)
        "
      />
      <pv-slider
        v-model="currentPipelineSettings.decisionMargin"
        :slider-cols="interactiveCols"
        label="Decision Margin Cutoff"
        tooltip="Tags with a 'margin' (decoding quality score) less than this wil be rejected. Increase this to reduce the number of false positive detections"
        :min="0"
        :max="250"
        @update:modelValue="
          (value: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ decisionMargin: value }, false)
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
          (value: number) => useCameraSettingsStore().changeCurrentPipelineSetting({ numIterations: value }, false)
        "
      />
    </template>
  </div>
</template>
