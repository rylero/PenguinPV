<script setup lang="ts">
import { computed, defineAsyncComponent, onMounted, onUnmounted, reactive, ref, watch } from "vue";
import axios from "axios";
import { useTheme } from "vuetify";
import { useCameraSettingsStore } from "@/stores/settings/CameraSettingsStore";
import PvNumberInput from "@/components/common/pv-number-input.vue";

const PhotonMountVisualizer = defineAsyncComponent(() => import("@/components/app/photon-mount-visualizer.vue"));

const theme = useTheme();

interface MountPose {
  tagId: number;
  x: number;
  y: number;
  z: number;
  rollDeg: number;
  pitchDeg: number;
  yawDeg: number;
  qw?: number;
  qx?: number;
  qy?: number;
  qz?: number;
}

interface MountStatus {
  ok: boolean;
  message: string;
  error?: string;
  samples: number;
  layout: {
    tagId: number;
    distanceM: number;
    offsetM: number;
    yawDeg: number;
    tagZM: number;
    robotZM: number;
  };
  mean?: MountPose;
  stdev?: MountPose;
  live?: MountPose;
  liveError?: string;
  saved?: boolean;
  savedPose?: MountPose;
  robotCode?: string;
}

const layout = reactive({
  tagId: 20,
  distanceM: 1,
  offsetM: 0,
  yawDeg: 0,
  tagZM: 0.308,
  robotZM: 0
});
const status = ref<MountStatus | null>(null);
const busy = ref(false);
let timer: number | undefined;

const mm = (m?: number) => ((m ?? 0) * 1000).toFixed(1);
const deg = (d?: number) => (d ?? 0).toFixed(2);

const displayPose = computed(() => status.value?.live || status.value?.mean || status.value?.savedPose || null);
const displaySource = computed(() => {
  if (status.value?.live) return "live";
  if (status.value?.mean) return "session mean";
  if (status.value?.savedPose) return "saved";
  return "none";
});

const payload = () => ({
  cameraUniqueName: useCameraSettingsStore().currentCameraSettings.uniqueName,
  ...layout
});

const load = async () => {
  const uniqueName = useCameraSettingsStore().currentCameraSettings.uniqueName;
  if (!uniqueName || uniqueName === "Placeholder Name") return;
  try {
    const r = await axios.get<MountStatus>("/mount", { params: { cameraUniqueName: uniqueName } });
    status.value = r.data;
  } catch {
    /* camera list may not be ready yet */
  }
};

const post = async (path: string, extra: Record<string, unknown> = {}) => {
  busy.value = true;
  try {
    const r = await axios.post<MountStatus>(path, { ...payload(), ...extra });
    status.value = r.data;
  } finally {
    busy.value = false;
  }
};

watch(
  () => useCameraSettingsStore().currentCameraSettings.uniqueName,
  () => load()
);

onMounted(() => {
  load();
  timer = window.setInterval(load, 400);
});
onUnmounted(() => {
  if (timer) window.clearInterval(timer);
});
</script>

<template>
  <v-card class="mb-3" color="background" :style="{ 'border-top': `2px solid ${theme.current.value.colors.accent}` }">
    <v-card-title>3D camera mount</v-card-title>
    <v-card-subtitle>
      Park the robot at a known pose in front of one AprilTag, then average detections into robotToCamera (WPILib NWU).
      3D / solvePNP must be on. Tag id −1 uses the best tag in view.
    </v-card-subtitle>
    <v-card-text>
      <v-row dense>
        <v-col cols="12" md="6">
      <pv-number-input v-model="layout.tagId" label="Tag id" tooltip="AprilTag ID. −1 uses the best tag in view." :step="1" />
      <pv-number-input
        v-model="layout.distanceM"
        label="Distance m"
        tooltip="Robot origin distance in front of the tag, along the tag normal."
        :step="0.01"
      />
      <pv-number-input
        v-model="layout.offsetM"
        label="Right offset m"
        tooltip="Positive moves the robot to the right when you are looking at the tag."
        :step="0.01"
      />
      <pv-number-input
        v-model="layout.yawDeg"
        label="Yaw deg"
        tooltip="0 = robot facing the tag. Positive is CCW."
        :step="0.5"
      />
      <pv-number-input
        v-model="layout.tagZM"
        label="Tag height m"
        tooltip="Tag center above the floor. Reefscape welded faces are about 0.308 m."
        :step="0.001"
      />
      <pv-number-input
        v-model="layout.robotZM"
        label="Robot origin z m"
        tooltip="Usually 0 if the robot origin is on the floor."
        :step="0.001"
      />
        </v-col>
        <v-col cols="12" md="6">
          <Suspense>
            <PhotonMountVisualizer
              :tag-id="layout.tagId"
              :distance-m="layout.distanceM"
              :offset-m="layout.offsetM"
              :yaw-deg="layout.yawDeg"
              :tag-z-m="layout.tagZM"
              :robot-z-m="layout.robotZM"
              :camera="displayPose"
              :source="displaySource"
            />
            <template #fallback>
              <div class="text-caption text-medium-emphasis">Loading 3D view…</div>
            </template>
          </Suspense>
        </v-col>
      </v-row>

      <div v-if="status?.savedPose" class="text-body-2 mt-3">
        <div class="font-weight-medium">Saved robotToCamera</div>
        <div>
          xyz {{ mm(status.savedPose.x) }} / {{ mm(status.savedPose.y) }} / {{ mm(status.savedPose.z) }} mm
        </div>
        <div>
          rpy {{ deg(status.savedPose.rollDeg) }}° / {{ deg(status.savedPose.pitchDeg) }}° /
          {{ deg(status.savedPose.yawDeg) }}°
        </div>
      </div>
      <div v-if="status?.mean && status.samples" class="text-body-2 mt-3">
        <div class="font-weight-medium">Session mean ({{ status.samples }})</div>
        <div>xyz {{ mm(status.mean.x) }} / {{ mm(status.mean.y) }} / {{ mm(status.mean.z) }} mm</div>
        <div>
          rpy {{ deg(status.mean.rollDeg) }}° / {{ deg(status.mean.pitchDeg) }}° / {{ deg(status.mean.yawDeg) }}°
        </div>
        <div v-if="status.stdev">
          σ xyz {{ mm(status.stdev.x) }} / {{ mm(status.stdev.y) }} / {{ mm(status.stdev.z) }} mm · σ yaw
          {{ deg(status.stdev.yawDeg) }}°
        </div>
      </div>
      <div class="text-body-2 mt-3">
        <div class="font-weight-medium">Live</div>
        <div v-if="status?.live">
          xyz {{ mm(status.live.x) }} / {{ mm(status.live.y) }} / {{ mm(status.live.z) }} mm · yaw
          {{ deg(status.live.yawDeg) }}° · tag {{ status.live.tagId }}
        </div>
        <div v-else class="text-medium-emphasis">{{ status?.liveError || "Waiting for a 3D tag pose." }}</div>
      </div>
      <div v-if="status?.robotCode" class="text-caption mt-3" style="word-break: break-all">
        {{ status.robotCode }}
      </div>
      <div class="text-caption mt-2">{{ status?.error || status?.message }}</div>
    </v-card-text>
    <v-card-actions class="flex-wrap ga-1">
      <v-btn size="small" color="buttonActive" :disabled="busy" @click="post('/mount/capture')">Capture</v-btn>
      <v-btn size="small" :disabled="busy" @click="post('/mount/burst', { count: 30 })">Capture 30</v-btn>
      <v-btn size="small" color="buttonActive" :disabled="busy" @click="post('/mount/commit')">Average &amp; save</v-btn>
      <v-btn size="small" :disabled="busy" @click="post('/mount/reset')">Reset samples</v-btn>
      <v-btn size="small" color="error" :disabled="busy" @click="post('/mount/clear')">Delete saved</v-btn>
    </v-card-actions>
  </v-card>
</template>
