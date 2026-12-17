<script setup lang="ts">
import PvSelect, { type SelectItem } from "@/components/common/pv-select.vue";
import PvDeleteModal from "@/components/common/pv-delete-modal.vue";
import PvNumberInput from "@/components/common/pv-number-input.vue";
import PvInput from "@/components/common/pv-input.vue";
import PvSwitch from "@/components/common/pv-switch.vue";
import { useCameraSettingsStore } from "@/stores/settings/CameraSettingsStore";
import { useStateStore } from "@/stores/StateStore";
import { computed, ref, watch, watchEffect } from "vue";
import { type CameraSettingsChangeRequest, ValidQuirks } from "@/types/SettingTypes";
import { useTheme } from "vuetify";
import { axiosPost } from "@/lib/PhotonUtils";
import { WebsocketPipelineType } from "@/types/WebsocketDataTypes";

const theme = useTheme();

const tempSettingsStruct = ref<CameraSettingsChangeRequest>({
  fov: useCameraSettingsStore().currentCameraSettings.fov.value,
  quirksToChange: Object.assign({}, useCameraSettingsStore().currentCameraSettings.cameraQuirks.quirks)
});
const focusMode = computed<boolean>({
  get: () => useCameraSettingsStore().isFocusMode,
  set: (v) =>
    useCameraSettingsStore().changeCurrentPipelineIndex(
      v ? WebsocketPipelineType.FocusCamera : useCameraSettingsStore().currentCameraSettings.lastPipelineIndex || 0,
      true
    )
});
const arducamSelectWrapper = computed<number>({
  get: () => {
    if (tempSettingsStruct.value.quirksToChange.ArduOV9281Controls) return 1;
    else if (tempSettingsStruct.value.quirksToChange.ArduOV2311Controls) return 2;
    else if (tempSettingsStruct.value.quirksToChange.ArduOV9782Controls) return 3;
    else return 0;
  },
  set: (v) => {
    switch (v) {
      case 1:
        tempSettingsStruct.value.quirksToChange.ArduOV9281Controls = true;
        tempSettingsStruct.value.quirksToChange.ArduOV2311Controls = false;
        tempSettingsStruct.value.quirksToChange.ArduOV9782Controls = false;
        break;
      case 2:
        tempSettingsStruct.value.quirksToChange.ArduOV9281Controls = false;
        tempSettingsStruct.value.quirksToChange.ArduOV2311Controls = true;
        tempSettingsStruct.value.quirksToChange.ArduOV9782Controls = false;
        break;
      case 3:
        tempSettingsStruct.value.quirksToChange.ArduOV9281Controls = false;
        tempSettingsStruct.value.quirksToChange.ArduOV2311Controls = false;
        tempSettingsStruct.value.quirksToChange.ArduOV9782Controls = true;
        break;
      default:
        tempSettingsStruct.value.quirksToChange.ArduOV9281Controls = false;
        tempSettingsStruct.value.quirksToChange.ArduOV2311Controls = false;
        tempSettingsStruct.value.quirksToChange.ArduOV9782Controls = false;
        break;
    }
  }
});

const currentCameraIsArducam = computed<boolean>(
  () => useCameraSettingsStore().currentCameraSettings.cameraQuirks.quirks.ArduCamCamera
);

const settingsHaveChanged = (): boolean => {
  const a = tempSettingsStruct.value;
  const b = useCameraSettingsStore().currentCameraSettings;

  for (const quirk of Object.values(ValidQuirks)) {
    if (a.quirksToChange[quirk] !== b.cameraQuirks.quirks[quirk]) return true;
  }

  return a.fov !== b.fov.value;
};

const resetTempSettingsStruct = () => {
  tempSettingsStruct.value.fov = useCameraSettingsStore().currentCameraSettings.fov.value;
  tempSettingsStruct.value.quirksToChange = Object.assign(
    {},
    useCameraSettingsStore().currentCameraSettings.cameraQuirks.quirks
  );
};

const saveCameraSettings = () => {
  useCameraSettingsStore()
    .updateCameraSettings(tempSettingsStruct.value)
    .then((response) => {
      useStateStore().showSnackbarMessage({ color: "success", message: response.data.text || response.data });

      // Update the local settings cause the backend checked their validity. Assign is to deref value
      useCameraSettingsStore().currentCameraSettings.fov.value = tempSettingsStruct.value.fov;
      useCameraSettingsStore().currentCameraSettings.cameraQuirks.quirks = Object.assign(
        {},
        tempSettingsStruct.value.quirksToChange
      );
    })
    .catch((error) => {
      resetTempSettingsStruct();
      if (error.response) {
        useStateStore().showSnackbarMessage({
          color: "error",
          message: error.response.data.text || error.response.data
        });
      } else if (error.request) {
        useStateStore().showSnackbarMessage({
          color: "error",
          message: "Error while trying to process the request! The backend didn't respond."
        });
      } else {
        useStateStore().showSnackbarMessage({
          color: "error",
          message: "An error occurred while trying to process the request."
        });
      }
    });
};

watchEffect(() => {
  // Reset temp settings on remote camera settings change
  resetTempSettingsStruct();
});

const showDeleteCamera = ref(false);
const deleteThisCamera = async () => {
  await axiosPost("/utils/nukeOneCamera", "delete this camera", {
    cameraUniqueName: useStateStore().currentCameraUniqueName
  });
};
const wrappedCameras = computed<SelectItem<string>[]>(() =>
  Object.keys(useCameraSettingsStore().cameras).map((cameraUniqueName) => ({
    name: useCameraSettingsStore().cameras[cameraUniqueName].nickname,
    value: cameraUniqueName
  }))
);

const kitName = ref(useCameraSettingsStore().currentCameraSettings.kitName || "");
watch(
  () => useCameraSettingsStore().currentCameraSettings.kitName,
  (value) => {
    kitName.value = value || "";
  }
);

const kitNameValid = (name: string): string | boolean => {
  if (!name.trim()) return "Give this physical camera a name so backups can reload its calibration";
  if (!/^[A-Za-z0-9._-]+$/.test(name.trim())) return "Use letters, numbers, dots, underscores, or hyphens";
  return true;
};

const saveKitName = (name: string) => {
  useCameraSettingsStore()
    .changeCameraKitName(name.trim())
    .then((response) => {
      useStateStore().showSnackbarMessage({ color: "success", message: response.data.text || response.data });
    })
    .catch((error) => {
      kitName.value = useCameraSettingsStore().currentCameraSettings.kitName || "";
      if (error.response) {
        useStateStore().showSnackbarMessage({
          color: "error",
          message: error.response.data.text || error.response.data
        });
      } else {
        useStateStore().showSnackbarMessage({
          color: "error",
          message: "Failed to save physical camera name"
        });
      }
    });
};

const kitSerial = computed(() => useCameraSettingsStore().currentCameraSettings.kitSerial || "");
const kitCalCount = computed(() => useCameraSettingsStore().currentCameraSettings.kitCalCount || 0);
</script>

<template>
  <v-card class="mb-3 rounded-12" color="surface" dark>
    <v-card-title class="pb-0">Camera Settings</v-card-title>
    <v-card-text class="pt-3">
      <pv-select
        v-model="useStateStore().currentCameraUniqueName"
        label="Camera"
        :items="wrappedCameras"
        :select-cols="8"
      />
      <pv-number-input
        v-model="tempSettingsStruct.fov"
        :tooltip="
          !useCameraSettingsStore().currentCameraSettings.fov.managedByVendor
            ? 'Field of view (in degrees) of the camera measured across the diagonal of the frame, in a video mode which covers the whole sensor area.'
            : 'This setting is managed by a vendor'
        "
        label="Maximum Diagonal FOV"
        :disabled="useCameraSettingsStore().currentCameraSettings.fov.managedByVendor"
        :label-cols="4"
      />
      <pv-input
        v-model="kitName"
        label="Physical camera name"
        tooltip="Name for this USB camera itself, not the PhotonVision nickname. Calibration is saved under this name and reloaded when the same Arducam serial reconnects — including a spare on another port. Press Enter to save."
        placeholder="front-backup"
        :rules="[kitNameValid]"
        :input-cols="8"
        @onEnter="saveKitName"
      />
      <p class="text-caption mb-2">
        <span v-if="kitSerial">USB serial {{ kitSerial }}</span>
        <span v-else>No USB serial yet — set this name, then program the same string with Arducam's Serial Number Tool so a swap is automatic.</span>
        <span v-if="kitCalCount"> · {{ kitCalCount }} saved calibration{{ kitCalCount === 1 ? "" : "s" }}</span>
      </p>
      <pv-select
        v-show="currentCameraIsArducam"
        v-model="arducamSelectWrapper"
        label="Arducam Model"
        :items="[
          { name: 'None', value: 0 },
          { name: 'OV9281', value: 1 },
          { name: 'OV2311', value: 2 },
          { name: 'OV9782', value: 3 }
        ]"
        :select-cols="8"
      />
      <pv-switch
        v-model="focusMode"
        tooltip="Enable Focus Mode to start focusing the lens on your camera"
        label="Focus Mode"
      ></pv-switch>
    </v-card-text>
    <v-card-text class="d-flex pt-0">
      <v-col cols="6" class="pa-0 pr-2">
        <v-btn
          block
          size="small"
          color="buttonActive"
          :disabled="!settingsHaveChanged()"
          :variant="theme.global.current.value.dark ? 'outlined' : 'elevated'"
          @click="saveCameraSettings"
        >
          <v-icon start size="large"> mdi-content-save </v-icon>
          Save Changes
        </v-btn>
      </v-col>
      <v-col cols="6" class="pa-0 pl-2">
        <v-btn
          block
          size="small"
          color="error"
          :variant="theme.global.current.value.dark ? 'outlined' : 'elevated'"
          @click="() => (showDeleteCamera = true)"
        >
          <v-icon start size="large"> mdi-trash-can-outline </v-icon>
          Delete Camera
        </v-btn>
      </v-col>
    </v-card-text>

    <pv-delete-modal
      v-model="showDeleteCamera"
      title="Delete Camera"
      :description="`Are you sure you want to delete the camera '${useCameraSettingsStore().currentCameraSettings.nickname}'? This action cannot be undone.`"
      :expected-confirmation-text="useCameraSettingsStore().currentCameraSettings.nickname"
      :on-confirm="deleteThisCamera"
    />
  </v-card>
</template>

<style scoped>
.v-divider {
  border-color: white !important;
}
</style>
