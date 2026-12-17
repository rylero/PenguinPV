import { defineStore } from "pinia";
import type { PvColor } from "@/lib/ComponentUtils";
import type { LogMessage, VsmState } from "@/types/SettingTypes";
import type { AutoReconnectingWebsocket } from "@/lib/AutoReconnectingWebsocket";
import type { MultitagResult, PipelineResult, Transform3d } from "@/types/PhotonTrackingTypes";
import { useCameraSettingsStore } from "@/stores/settings/CameraSettingsStore";
import type {
  WebsocketCalibrationData,
  WebsocketLogMessage,
  WebsocketNTUpdate,
  WebsocketPipelineResultUpdate
} from "@/types/WebsocketDataTypes";

export interface NTConnectionStatus {
  connected: boolean;
  address?: string;
  clients?: number;
}

interface NetworkUsageEntry {
  time: number;
  usage: number;
}

interface StateStore {
  backendConnected: boolean;
  websocket?: AutoReconnectingWebsocket;
  ntConnectionStatus: NTConnectionStatus;
  showLogModal: boolean;
  sidebarFolded: boolean;
  logMessages: LogMessage[];
  currentCameraUniqueName: string;
  networkUsageHistory: NetworkUsageEntry[];

  // Key is a string, although often used as an index, because we need to reference using the camera unique name at times.
  backendResults: Record<string, PipelineResult>;
  multitagResultBuffer: Record<string, MultitagResult[]>;
  // camera unique name -> fiducial id -> last 100 single-tag camera-to-target poses
  singleTagPoseBuffer: Record<string, Record<number, Transform3d[]>>;

  colorPickingMode: boolean;

  calibrationData: {
    imageCount: number;
    videoFormatIndex: number;
    autoCalibrate: boolean;
    // Null when the backend reports no board visible during auto calibration
    movedFarEnough: boolean | null;
    coverageFilled: string[];
    coverageNeeded: string[];
    coveragePct: number;
  };

  // UI-only flag to allow calibration with fewer than the recommended number of snapshots
  bypassMinCalibrationImages: boolean;

  snackbarData: {
    show: boolean;
    progressBar: number;
    progressBarColor: PvColor;
    message: string;
    color: PvColor;
    timeout: number;
  };

  vsmState: VsmState;
}

export const useStateStore = defineStore("state", {
  state: (): StateStore => {
    const cameraStore = useCameraSettingsStore();
    return {
      backendConnected: false,
      websocket: undefined,
      ntConnectionStatus: {
        connected: false
      },
      showLogModal: false,
      // Ignored if the display is too small
      sidebarFolded:
        localStorage.getItem("sidebarFolded") === null ? false : localStorage.getItem("sidebarFolded") === "true",
      logMessages: [],
      currentCameraUniqueName: Object.keys(cameraStore.cameras)[0],
      networkUsageHistory: [],

      backendResults: {
        0: {
          classNames: [],
          fps: 1,
          latency: 2,
          sequenceID: 3,
          targets: [],
          multitagResult: undefined
        }
      },
      multitagResultBuffer: {},
      singleTagPoseBuffer: {},

      colorPickingMode: false,

      calibrationData: {
        imageCount: 0,
        videoFormatIndex: 0,
        autoCalibrate: false,
        movedFarEnough: null,
        coverageFilled: [],
        coverageNeeded: [],
        coveragePct: 0
      },

      bypassMinCalibrationImages: false,

      snackbarData: {
        show: false,
        progressBar: -1,
        progressBarColor: "info",
        message: "No Message",
        color: "info",
        timeout: 2000
      },

      vsmState: {
        allConnectedCameras: [],
        completelyBrokenCameraUniquePaths: [],
        disabledConfigs: []
      }
    };
  },
  getters: {
    currentPipelineResults(): PipelineResult | undefined {
      return this.backendResults[this.currentCameraUniqueName.toString()];
    },
    currentMultitagBuffer(): MultitagResult[] | undefined {
      if (!this.multitagResultBuffer[this.currentCameraUniqueName])
        this.multitagResultBuffer[this.currentCameraUniqueName] = [];
      return this.multitagResultBuffer[this.currentCameraUniqueName];
    },
    currentSingleTagBuffers(): Record<number, Transform3d[]> {
      if (!this.singleTagPoseBuffer[this.currentCameraUniqueName])
        this.singleTagPoseBuffer[this.currentCameraUniqueName] = {};
      return this.singleTagPoseBuffer[this.currentCameraUniqueName];
    }
  },
  actions: {
    setSidebarFolded(value: boolean) {
      this.sidebarFolded = value;
      localStorage.setItem("sidebarFolded", Boolean(value).toString());
    },
    addLogFromWebsocket(data: WebsocketLogMessage) {
      this.logMessages.push({
        level: data.logMessage.logLevel,
        message: data.logMessage.logMessage,
        timestamp: new Date()
      });
    },
    updateNTConnectionStatusFromWebsocket(data: WebsocketNTUpdate) {
      this.ntConnectionStatus = {
        connected: data.connected,
        address: data.address,
        clients: data.clients
      };
    },
    updateBackendResultsFromWebsocket(data: WebsocketPipelineResultUpdate) {
      this.backendResults = {
        ...this.backendResults,
        ...data
      };

      for (const key in data) {
        const multitagRes = data[key].multitagResult;

        if (multitagRes) {
          if (!this.multitagResultBuffer[key]) {
            this.multitagResultBuffer[key] = [];
          }

          this.multitagResultBuffer[key].push(multitagRes);
          if (this.multitagResultBuffer[key].length > 100) {
            this.multitagResultBuffer[key].shift();
          }
        }

        if (!this.singleTagPoseBuffer[key]) {
          this.singleTagPoseBuffer[key] = {};
        }
        for (const target of data[key].targets || []) {
          // ambiguity < 0 means this tag was consumed by multi-target and has no independent PnP
          if (!target.pose || target.ambiguity < 0) continue;
          const id = target.fiducialId;
          if (!this.singleTagPoseBuffer[key][id]) {
            this.singleTagPoseBuffer[key][id] = [];
          }
          this.singleTagPoseBuffer[key][id].push(target.pose);
          if (this.singleTagPoseBuffer[key][id].length > 100) {
            this.singleTagPoseBuffer[key][id].shift();
          }
        }
      }
    },
    updateCalibrationStateValuesFromWebsocket(data: WebsocketCalibrationData) {
      this.calibrationData = {
        imageCount: data.count,
        videoFormatIndex: data.videoModeIndex,
        autoCalibrate: data.autoCalibrate ?? false,
        movedFarEnough: data.movedFarEnough ?? null,
        coverageFilled: data.coverageFilled ?? [],
        coverageNeeded: data.coverageNeeded ?? [],
        coveragePct: data.coveragePct ?? 0
      };
    },
    updateDiscoveredCameras(data: VsmState) {
      this.vsmState = data;
    },
    showSnackbarMessage(data: {
      message: string;
      color: PvColor;
      timeout?: number;
      progressBar?: number;
      progressBarColor?: PvColor;
    }) {
      this.snackbarData = {
        show: true,
        progressBar: data.progressBar || -1,
        message: data.message,
        color: data.color,
        progressBarColor: data.progressBarColor || "primary",
        timeout: data.timeout || 5000
      };
    }
  }
});
