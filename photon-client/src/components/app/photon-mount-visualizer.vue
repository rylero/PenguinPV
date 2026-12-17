<script setup lang="ts">
import { onBeforeUnmount, onMounted, useTemplateRef, watch } from "vue";
import type {
  Group as GroupType,
  PerspectiveCamera as PerspectiveCameraType,
  Scene as SceneType,
  WebGLRenderer as WebGLRendererType
} from "three";
import type { TrackballControls as TrackballControlsType } from "three/examples/jsm/controls/TrackballControls.js";
import { useTheme } from "@/composables/useTheme";

const {
  AmbientLight,
  ArrowHelper,
  BoxGeometry,
  CanvasTexture,
  Color,
  ConeGeometry,
  DirectionalLight,
  Euler,
  GridHelper,
  Group,
  Mesh,
  MeshPhongMaterial,
  PerspectiveCamera,
  PlaneGeometry,
  Quaternion,
  Scene,
  Vector3,
  WebGLRenderer
} = await import("three");
const { TrackballControls } = await import("three/examples/jsm/controls/TrackballControls.js");

export interface MountViewPose {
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

const props = defineProps<{
  tagId: number;
  distanceM: number;
  offsetM: number;
  yawDeg: number;
  tagZM: number;
  robotZM: number;
  camera: MountViewPose | null;
  source: string;
}>();

const theme = useTheme();
const host = useTemplateRef<HTMLDivElement>("host");
const canvas = useTemplateRef<HTMLCanvasElement>("canvas");

let scene: SceneType | undefined;
let viewCam: PerspectiveCameraType | undefined;
let renderer: WebGLRendererType | undefined;
let controls: TrackballControlsType | undefined;
let world: GroupType | undefined;
let animationFrameId: number | null = null;
let resizeObserver: ResizeObserver | undefined;
let didFit = false;

const TAG_SIZE = 0.1651;
const ROBOT_XY = 0.65;
const ROBOT_H = 0.12;

const makeTagTexture = (id: number) => {
  const c = document.createElement("canvas");
  c.width = 256;
  c.height = 256;
  const ctx = c.getContext("2d");
  if (!ctx) return null;
  ctx.fillStyle = "#111111";
  ctx.fillRect(0, 0, 256, 256);
  ctx.fillStyle = "#f4f4f5";
  ctx.fillRect(28, 28, 200, 200);
  ctx.fillStyle = "#111111";
  ctx.fillRect(48, 48, 70, 70);
  ctx.fillRect(138, 48, 70, 70);
  ctx.fillRect(48, 138, 70, 70);
  ctx.fillStyle = "#f4f4f5";
  ctx.font = "bold 56px ui-sans-serif, system-ui, sans-serif";
  ctx.textAlign = "center";
  ctx.textBaseline = "middle";
  ctx.fillText(String(id < 0 ? "?" : id), 173, 173);
  const tex = new CanvasTexture(c);
  tex.needsUpdate = true;
  return tex;
};

const fitView = () => {
  if (!viewCam || !controls) return;
  const d = Math.max(0.6, props.distanceM);
  const o = props.offsetM;
  const z = Math.max(0.4, props.tagZM + 0.45);
  controls.reset();
  viewCam.up.set(0, 0, 1);
  viewCam.position.set(d * 0.45, -Math.max(1.1, d * 0.85), z);
  controls.target.set(d * 0.5, o * 0.5, props.tagZM * 0.45);
  controls.update();
};

const resize = () => {
  if (!host.value || !canvas.value || !viewCam || !renderer) return;
  const width = Math.max(1, Math.floor(host.value.clientWidth));
  const height = Math.max(1, Math.floor(host.value.clientHeight));
  renderer.setSize(width, height, false);
  viewCam.aspect = width / height;
  viewCam.updateProjectionMatrix();
};

const rebuildWorld = () => {
  if (!scene) return;
  if (world) scene.remove(world);
  world = new Group();

  const dark = theme.isDark.value;
  scene.background = new Color(dark ? 0x0b1220 : 0xd6dbe6);

  const grid = new GridHelper(4, 16, dark ? 0x64748b : 0x94a3b8, dark ? 0x334155 : 0xcbd5e1);
  grid.rotateX(Math.PI / 2);
  world.add(grid);

  const floor = new Mesh(
    new PlaneGeometry(4, 4),
    new MeshPhongMaterial({ color: dark ? 0x1e293b : 0xe2e8f0, transparent: true, opacity: 0.35 })
  );
  floor.rotateX(-Math.PI / 2);
  floor.position.z = -0.001;
  world.add(floor);

  const wall = new Mesh(new BoxGeometry(0.04, 1.2, 1.0), new MeshPhongMaterial({ color: dark ? 0x334155 : 0x94a3b8 }));
  wall.position.set(-0.04, 0, 0.5);
  world.add(wall);

  const tagTex = makeTagTexture(props.tagId);
  const tagMat = new MeshPhongMaterial({
    map: tagTex ?? undefined,
    color: tagTex ? 0xffffff : 0x111111
  });
  const tag = new Mesh(new PlaneGeometry(TAG_SIZE, TAG_SIZE), tagMat);
  tag.rotateY(Math.PI / 2);
  tag.position.set(0.001, 0, props.tagZM);
  world.add(tag);
  const tagAxes = new Group();
  tagAxes.position.set(0, 0, props.tagZM);
  tagAxes.add(new ArrowHelper(new Vector3(1, 0, 0), new Vector3(), 0.28, 0xef4444, 0.06, 0.04));
  tagAxes.add(new ArrowHelper(new Vector3(0, 1, 0), new Vector3(), 0.28, 0x22c55e, 0.06, 0.04));
  tagAxes.add(new ArrowHelper(new Vector3(0, 0, 1), new Vector3(), 0.28, 0x3b82f6, 0.06, 0.04));
  world.add(tagAxes);

  const robot = new Group();
  robot.position.set(props.distanceM, props.offsetM, props.robotZM);
  robot.rotation.z = Math.PI + (props.yawDeg * Math.PI) / 180;

  const chassis = new Mesh(new BoxGeometry(ROBOT_XY, ROBOT_XY, ROBOT_H), new MeshPhongMaterial({ color: 0xf97316 }));
  chassis.position.z = ROBOT_H / 2;
  robot.add(chassis);
  const bumper = new Mesh(
    new BoxGeometry(ROBOT_XY + 0.04, ROBOT_XY + 0.04, 0.05),
    new MeshPhongMaterial({ color: 0x0f172a })
  );
  bumper.position.z = 0.06;
  robot.add(bumper);
  robot.add(new ArrowHelper(new Vector3(1, 0, 0), new Vector3(0, 0, 0.16), 0.38, 0xfbbf24, 0.08, 0.06));

  if (props.camera) {
    const cam = new Group();
    cam.position.set(props.camera.x, props.camera.y, props.camera.z);
    if (
      props.camera.qw !== undefined &&
      props.camera.qx !== undefined &&
      props.camera.qy !== undefined &&
      props.camera.qz !== undefined
    ) {
      cam.setRotationFromQuaternion(new Quaternion(props.camera.qx, props.camera.qy, props.camera.qz, props.camera.qw));
    } else {
      cam.setRotationFromEuler(
        new Euler(
          (props.camera.rollDeg * Math.PI) / 180,
          (props.camera.pitchDeg * Math.PI) / 180,
          (props.camera.yawDeg * Math.PI) / 180,
          "ZYX"
        )
      );
    }
    const body = new Mesh(new BoxGeometry(0.07, 0.05, 0.05), new MeshPhongMaterial({ color: 0x22d3ee }));
    const lens = new Mesh(new ConeGeometry(0.025, 0.08, 16), new MeshPhongMaterial({ color: 0x67e8f9 }));
    lens.rotation.z = -Math.PI / 2;
    lens.position.x = 0.07;
    cam.add(body);
    cam.add(lens);
    cam.add(new ArrowHelper(new Vector3(1, 0, 0), new Vector3(), 0.22, 0xef4444, 0.05, 0.035));
    robot.add(cam);
  }

  world.add(robot);
  scene.add(world);
  if (!didFit) {
    fitView();
    didFit = true;
  }
};

onMounted(() => {
  if (!canvas.value || !host.value) return;
  scene = new Scene();
  viewCam = new PerspectiveCamera(50, 1, 0.05, 50);
  renderer = new WebGLRenderer({ canvas: canvas.value, antialias: true, alpha: true });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));

  const ambient = new AmbientLight(0xffffff, 0.7);
  const sun = new DirectionalLight(0xffffff, 0.85);
  sun.position.set(1.5, -2.2, 3.0);
  scene.add(ambient, sun);

  controls = new TrackballControls(viewCam, renderer.domElement);
  controls.rotateSpeed = 1.1;
  controls.zoomSpeed = 1.2;
  controls.panSpeed = 0.7;
  controls.staticMoving = true;
  controls.dynamicDampingFactor = 0.25;

  resize();
  rebuildWorld();
  resizeObserver = new ResizeObserver(resize);
  resizeObserver.observe(host.value);

  const animate = () => {
    if (!scene || !viewCam || !renderer || !controls) return;
    animationFrameId = requestAnimationFrame(animate);
    controls.update();
    renderer.render(scene, viewCam);
  };
  animate();
});

watch(
  () => [
    props.tagId,
    props.distanceM,
    props.offsetM,
    props.yawDeg,
    props.tagZM,
    props.robotZM,
    props.camera,
    props.source
  ],
  () => rebuildWorld()
);

const cleanup = () => {
  resizeObserver?.disconnect();
  if (animationFrameId) cancelAnimationFrame(animationFrameId);
  controls?.dispose();
  renderer?.dispose();
  renderer?.forceContextLoss();
  scene = undefined;
  viewCam = undefined;
  renderer = undefined;
  controls = undefined;
  world = undefined;
};

onBeforeUnmount(cleanup);
if (import.meta.hot) import.meta.hot.dispose(cleanup);
</script>

<template>
  <div class="mount-viz flex flex-col">
    <div class="flex items-center gap-2 pb-2">
      <div class="text-xs">
        Tag {{ tagId < 0 ? "auto" : tagId }} · robot ·
        {{ camera ? `camera (${source})` : "camera (waiting)" }}
      </div>
      <pv-button class="ml-auto" size="sm" variant="text" @click="fitView">Reset view</pv-button>
    </div>
    <div ref="host" class="mount-viz-host">
      <canvas ref="canvas" class="mount-viz-canvas" />
    </div>
    <div class="mt-2 text-xs">
      Orange box is the robot (gold arrow = +X forward). Cyan is the camera. Tag sits on the wall, +X out toward the
      robot. Drag to orbit.
    </div>
  </div>
</template>

<style scoped>
.mount-viz-host {
  position: relative;
  width: 100%;
  height: 320px;
  border-radius: 8px;
  overflow: hidden;
  background: #0b1220;
}
.mount-viz-canvas {
  display: block;
  width: 100%;
  height: 100%;
}
</style>
