/**
 * 1인칭 화면(three.js). 판정은 지금처럼 서버가 2D로 하고, 여기는 같은 스냅숏을 입체로 "보여 주기"만 한다.
 *
 * 좌표: 맵의 (x, y)타일 → three의 (X, Z), 위쪽이 Y. 1타일 = 1.
 * - 벽: 높이 WALL_H의 면(바닥과 맞닿은 쪽만 만든다)
 * - 바닥: 칸마다 사각형 하나. 1층은 높이 0, 2층은 1.6, 계단은 낮은 끝에서 높은 끝으로 기운 경사면, 낮은 상자('b')는 높이 0.8의 상자
 *   (높이는 game/heights.ts — 서버·예측기와 같은 계산)
 * - 높이가 다른 칸이 벽 없이 맞닿은 곳: 그 사이를 잇는 세로 면(2층·상자의 옆면) + 2층 가장자리(걸어서는 못 내려가는 턱)의 난간
 * - 좀비·사람·아이템: 카메라를 향해 서는 판(빌보드). 손전등 빛을 받도록 Lambert 재질을 쓴다. 높이는 스냅숏의 z(뛰면 떠오른다)
 * - 손전등: 카메라에 붙은 스포트라이트 + 발밑을 밝히는 약한 점광원. 멀리는 안개로 어둡게
 *
 * 그림(docs/survival-spec.md 6장, public/assets/art/fp/): 좀비는 zN.png(정면)·zN_side.png(오른쪽을 봄)·zN_back.png,
 * 생존자는 sN_front.png·sN_side.png·sN_back.png. 보는 방향과 그 대상이 향한 방향(좀비는 이동 방향, 사람은 조준)의 차이로
 * 정면·옆(왼쪽을 보면 좌우 뒤집기)·뒤를 고른다. 없는 그림은 정면 그림으로, 정면도 없으면 좀비는 코드로 그린 임시 실루엣,
 * 생존자는 서 있는 모습(survivors/sN_stand.png)으로 대신한다.
 * 소품: 화물 상자·낮은 상자는 fp/crate_side.png·crate_top.png, 바리케이드(드럼통)는 fp/drum_side.png·drum_top.png가 있으면 그 무늬.
 */
import * as THREE from 'three';
import type { ViewItem, ViewPlayer, ViewZombie } from '../game/snapshotBuffer';
import type { MapView } from '../net/protocol';
import { BOX_H, Heights, KIND_BOX, KIND_STAIRS, KIND_UPPER } from '../game/heights';
import { LEDGE_DROP } from '../game/predictor';
import { pickFacingView, type FacingView } from './facing';
import { ZOMBIE_STYLES } from './renderer';

/** 눈높이, 벽 높이(타일). 바닥 높이(2층 1.6, 낮은 상자 0.8, 계단 경사)는 game/heights.ts — 서버와 같은 값 */
const EYE = 1.45;
const WALL_H = 5;
const RAIL_H = 0.55;
/** 화물 상자(홀 안의 작은 벽 덩어리) 높이. 눈높이보다 높아야 '넘겨다보이는데 총알은 막히는' 일이 없다 */
const CRATE_H = 1.75;
/** 이 크기(칸) 이하이고 바깥 벽과 떨어진 벽 덩어리는 화물 상자로 본다(탑뷰 렌더러와 같은 기준) */
const CRATE_MAX_SPAN = 4;
/** 이보다 먼 좀비는 그리지 않는다(안개에 가려 보이지 않는 거리) */
const FAR = 26;
const FOV = 74;

const ART = '/assets/art/';
/** 산성액 웅덩이 반지름(탑뷰와 같은 값) */
const ACID_RADIUS = 1.3;
/** 한 대상(좀비 종류·생존자 스킨)의 방향별 재질. 그림이 아직 없거나 못 불러온 방향은 정면을 쓴다 */
interface ViewSet {
  front: { mat: THREE.MeshLambertMaterial; flash: THREE.MeshBasicMaterial; aspect: number };
  side: { mat: THREE.MeshLambertMaterial; flash: THREE.MeshBasicMaterial; aspect: number } | null;
  back: { mat: THREE.MeshLambertMaterial; flash: THREE.MeshBasicMaterial; aspect: number } | null;
}

/** 그림 한 장을 불러와 성공하면 onLoad(그림이 없으면 조용히 넘어간다) */
function loadOptionalImage(url: string, onLoad: (img: HTMLImageElement) => void): void {
  const img = new Image();
  img.onload = () => onLoad(img);
  img.src = url;
}

function imageTexture(img: HTMLImageElement | HTMLCanvasElement, repeat = false): THREE.Texture {
  const t = img instanceof HTMLCanvasElement ? new THREE.CanvasTexture(img) : new THREE.Texture(img);
  t.colorSpace = THREE.SRGBColorSpace;
  if (repeat) t.wrapS = t.wrapT = THREE.RepeatWrapping;
  t.needsUpdate = true;
  return t;
}

function spriteMats(tex: THREE.Texture): { mat: THREE.MeshLambertMaterial; flash: THREE.MeshBasicMaterial } {
  return {
    mat: new THREE.MeshLambertMaterial({ map: tex, alphaTest: 0.5, side: THREE.DoubleSide }),
    flash: new THREE.MeshBasicMaterial({ map: tex, alphaTest: 0.5, side: THREE.DoubleSide, color: 0xffffff, fog: false }),
  };
}

export interface FpFrame {
  players: ViewPlayer[];
  zombies: ViewZombie[];
  items: ViewItem[];
  barricades: number[];
  spits: number[];
  exitIndex: number;
  names: Map<number, string>;
  skins: Map<number, number>;
  colors: Map<number, number>;
  myId: number;
  now: number;
  difficulty?: string;
  /** 산성액 [x, y, 남은 초, ...] */
  acid?: number[];
}

/** 난이도별 손전등: 닿는 거리, 퍼지는 각도(라디안), 안개 짙기 */
const LIGHT: Record<string, { reach: number; angle: number; fog: number; ambient: number }> = {
  NORMAL: { reach: 20, angle: 0.62, fog: 0.07, ambient: 0.5 },
  HARD: { reach: 16, angle: 0.5, fog: 0.085, ambient: 0.4 },
  VERY_HARD: { reach: 13, angle: 0.4, fog: 0.1, ambient: 0.3 },
};

/** 임시 좀비 실루엣의 옷 색(서버 ZombieType 순서: 일반·러너·탱커·부머·스피터·비명·돌격·원피스) */
const ZOMBIE_TINT = ['#5b6f8f', '#4a4f57', '#6b6f78', '#5f7a3c', '#6d4c8a', '#9aa0a6', '#8a4b3c', '#d8cfb4'];

interface ZombieNode {
  mesh: THREE.Mesh;
  type: number;
  x: number;
  y: number;
  phase: number;
  flashUntil: number;
  seen: number;
  view?: FacingView;
  /** 상태 표시: 발밑 고리(달리기·비명·돌진 준비)와 몸을 감싸는 막(방어·돌진) — 필요할 때 만든다 */
  ring?: THREE.Mesh;
  shell?: THREE.Mesh;
  /** 돌진 준비(상태 비트 2)를 처음 본 시각 */
  chargeAt?: number;
}

export class FpRenderer {
  private readonly gl: THREE.WebGLRenderer;
  private readonly scene = new THREE.Scene();
  private readonly camera = new THREE.PerspectiveCamera(FOV, 16 / 10, 0.05, 80);
  private readonly ambient = new THREE.AmbientLight(0x8a93b0, 0.4);
  private readonly torch = new THREE.SpotLight(0xfff0d0, 60, 18, 0.5, 0.55, 1.4);
  private readonly glow = new THREE.PointLight(0xffe8c0, 4, 5, 1.6);
  private readonly muzzle = new THREE.PointLight(0xffc060, 0, 9, 1.5);
  private readonly loader = new THREE.TextureLoader();

  private map: MapView | null = null;
  private mapGroup: THREE.Group | null = null;
  /** 바닥 높이(서버와 같은 계산) */
  private heights: Heights | null = null;

  private readonly plane = new THREE.PlaneGeometry(1, 1);
  /** 좀비 종류별 방향 그림(서버 ZombieType 순서, 8종) */
  private readonly zombieViews: ViewSet[] = [];
  private readonly zombies = new Map<number, ZombieNode>();
  private readonly players = new Map<number, { mesh: THREE.Mesh; skin: number; label: THREE.Sprite; name: string; view?: FacingView }>();
  /** 생존자 스킨별 방향 그림 */
  private readonly playerViews = new Map<number, ViewSet>();
  private readonly ringGeo = new THREE.RingGeometry(0.62, 0.78, 32).rotateX(-Math.PI / 2);
  private readonly shellGeo = new THREE.CylinderGeometry(0.62, 0.62, 1, 20, 1, true);
  private readonly acidGeo = new THREE.CircleGeometry(1, 28).rotateX(-Math.PI / 2);
  private readonly acidMat = new THREE.MeshBasicMaterial({ color: 0x8cf03c, transparent: true, opacity: 0.6, depthWrite: false });
  private acidPool: THREE.Mesh[] = [];
  private readonly items = new Map<number, THREE.Sprite>();
  private readonly itemMats = new Map<number, THREE.SpriteMaterial>();
  private readonly barrels = new Map<string, THREE.Mesh>();
  private readonly barrelGeo = new THREE.CylinderGeometry(0.42, 0.42, 1.05, 18);
  /** 드럼통 재질: [옆, 뚜껑, 바닥](CylinderGeometry의 면 묶음 순서). fp/drum_side.png·drum_top.png가 있으면 그 무늬 */
  private readonly barrelMats = [
    new THREE.MeshLambertMaterial({ color: 0x6f7f96 }),
    new THREE.MeshLambertMaterial({ color: 0x7d8ca2 }),
    new THREE.MeshLambertMaterial({ color: 0x5c6a7e }),
  ];
  /** 화물 상자·낮은 상자의 옆면·윗면 재질(fp/crate_side.png·crate_top.png가 있으면 그 무늬, 없으면 탑뷰 상자 그림) */
  private crateSideMat: THREE.MeshLambertMaterial | null = null;
  private crateTopMat: THREE.MeshLambertMaterial | null = null;
  private readonly spitGeo = new THREE.SphereGeometry(0.16, 8, 6);
  private readonly spitMat = new THREE.MeshBasicMaterial({ color: 0x9cff5a });
  private spitPool: THREE.Mesh[] = [];
  private exitMesh: THREE.Mesh | null = null;
  private tracers: { line: THREE.Line; until: number }[] = [];
  private muzzleUntil = 0;
  private recoilAt = -1e9;
  private hurtAt = -1e9;
  private cssW = 0;
  private cssH = 0;
  private eyeGround = 0;
  private lastDrawAt = 0;
  /** 아이템 아이콘을 그려 주는 함수(탑뷰 렌더러의 drawItemIcon을 빌려 쓴다) */
  drawItemIcon: (canvas: HTMLCanvasElement, type: number) => void = () => {};

  constructor(private readonly canvas: HTMLCanvasElement) {
    this.gl = new THREE.WebGLRenderer({ canvas, antialias: true, powerPreference: 'high-performance' });
    this.gl.outputColorSpace = THREE.SRGBColorSpace;
    this.scene.background = new THREE.Color(0x05060a);
    this.scene.fog = new THREE.FogExp2(0x05060a, 0.07);
    this.scene.add(this.ambient);
    this.torch.position.set(0.18, -0.12, 0.1);
    this.torch.target.position.set(0, -0.05, -6);
    this.camera.add(this.torch, this.torch.target, this.glow, this.muzzle);
    this.muzzle.position.set(0.2, -0.15, -0.9);
    this.scene.add(this.camera);
    this.camera.rotation.order = 'YXZ';
    this.buildZombieMaterials();
    this.loadPropTextures();
  }

  /** 소품 무늬(있으면): 드럼통 옆·뚜껑 */
  private loadPropTextures(): void {
    loadOptionalImage(`${ART}fp/drum_side.png`, (img) => {
      this.barrelMats[0].map = imageTexture(img);
      this.barrelMats[0].color.set(0xffffff);
      this.barrelMats[0].needsUpdate = true;
    });
    loadOptionalImage(`${ART}fp/drum_top.png`, (img) => {
      for (const m of [this.barrelMats[1], this.barrelMats[2]]) {
        m.map = imageTexture(img);
        m.color.set(0xffffff);
        m.needsUpdate = true;
      }
    });
  }

  // ---------------------------------------------------------------- 그림

  private texture(url: string, onLoad?: (t: THREE.Texture) => void): THREE.Texture {
    const t = this.loader.load(url, onLoad, undefined, () => undefined);
    t.colorSpace = THREE.SRGBColorSpace;
    return t;
  }

  /**
   * 방향 그림 한 벌: 정면은 fallback(코드로 그린 그림이나 대신할 그림 주소)으로 먼저 만들고, front 주소의 그림이 오면 바꾼다.
   * 옆·뒤는 그림이 올 때만 생긴다(그 전에는 정면을 쓴다).
   */
  private viewSet(urls: { front: string; side: string; back: string }, fallback: HTMLCanvasElement | string): ViewSet {
    const set: ViewSet = { front: { ...spriteMats(new THREE.Texture()), aspect: 0.5 }, side: null, back: null };
    const useFront = (img: HTMLImageElement | HTMLCanvasElement) => {
      const tex = imageTexture(img);
      set.front.mat.map = tex;
      set.front.flash.map = tex;
      set.front.mat.needsUpdate = true;
      set.front.flash.needsUpdate = true;
      set.front.aspect = img.width / img.height;
    };
    let gotFront = false;
    if (typeof fallback === 'string') loadOptionalImage(fallback, (img) => !gotFront && useFront(img));
    else useFront(fallback);
    loadOptionalImage(urls.front, (img) => {
      gotFront = true;
      useFront(img);
    });
    loadOptionalImage(urls.side, (img) => (set.side = { ...spriteMats(imageTexture(img)), aspect: img.width / img.height }));
    loadOptionalImage(urls.back, (img) => (set.back = { ...spriteMats(imageTexture(img)), aspect: img.width / img.height }));
    return set;
  }

  /** 좀비 방향 그림: fp/zN.png·zN_side.png·zN_back.png. 정면이 없으면 코드로 그린 임시 실루엣 */
  private buildZombieMaterials(): void {
    for (let type = 0; type < ZOMBIE_TINT.length; type++) {
      const n = type + 1;
      this.zombieViews.push(
        this.viewSet({ front: `${ART}fp/z${n}.png`, side: `${ART}fp/z${n}_side.png`, back: `${ART}fp/z${n}_back.png` }, placeholderZombie(type)),
      );
    }
  }

  /** 생존자 방향 그림: fp/sN_front.png·sN_side.png·sN_back.png. 정면이 없으면 서 있는 모습(survivors/sN_stand.png) */
  private playerView(skin: number): ViewSet {
    let set = this.playerViews.get(skin);
    if (!set) {
      const n = skin + 1;
      set = this.viewSet(
        { front: `${ART}fp/s${n}_front.png`, side: `${ART}fp/s${n}_side.png`, back: `${ART}fp/s${n}_back.png` },
        `${ART}survivors/s${n}_stand.png`,
      );
      this.playerViews.set(skin, set);
    }
    return set;
  }

  /** 고른 방향의 재질(그 방향 그림이 없으면 정면)과 좌우 뒤집기 여부 */
  private static viewOf(set: ViewSet, view: FacingView): { mat: THREE.MeshLambertMaterial; flash: THREE.MeshBasicMaterial; aspect: number; flip: boolean } {
    const v = view === 'back' ? set.back : view === 'front' ? null : set.side;
    const pick = v ?? set.front;
    return { ...pick, flip: view === 'sideFlip' && !!v };
  }

  // ---------------------------------------------------------------- 맵

  setMap(map: MapView): void {
    if (this.map === map) return;
    this.map = map;
    if (this.mapGroup) {
      this.scene.remove(this.mapGroup);
      this.mapGroup.traverse((o) => {
        if (o instanceof THREE.Mesh) o.geometry.dispose();
      });
    }
    this.heights = new Heights(map);
    this.mapGroup = this.buildMap(map);
    this.scene.add(this.mapGroup);
    this.clearEntities();
  }

  /** (x, y)의 바닥 높이(서버와 같은 계산 — game/heights.ts) */
  heightAt(x: number, y: number): number {
    return this.heights ? this.heights.floorAt(x, y) : 0;
  }

  private buildMap(map: MapView): THREE.Group {
    const group = new THREE.Group();
    const w = map.w;
    const open = (x: number, y: number) => x >= 0 && y >= 0 && x < w && y < map.h && map.rows[y][x] !== '#';
    const hs = this.heights!;
    const cornerOf = (x: number, y: number, k: number) => hs.corner(x, y, k);

    const crateTile = findCrates(map);
    const isCrate = (x: number, y: number) => x >= 0 && y >= 0 && x < w && y < map.h && crateTile[y * w + x] === 1;
    const crate = new Quads(); // 옆면
    const crateTop = new Quads(); // 윗면
    // 상자 윗면(2층에서 내려다보면 보인다)
    for (let y = 0; y < map.h; y++) {
      for (let x = 0; x < w; x++) {
        if (isCrate(x, y)) crateTop.quad([x, CRATE_H, y], [x, CRATE_H, y + 1], [x + 1, CRATE_H, y + 1], [x + 1, CRATE_H, y], 0, 0, 1, 1);
      }
    }
    const floor = new Quads();
    const upper = new Quads();
    const stair = new Quads();
    const wall = new Quads();
    const face = new Quads();
    const rail = new Quads();

    for (let y = 0; y < map.h; y++) {
      for (let x = 0; x < w; x++) {
        if (!open(x, y)) continue;
        const kind = hs.kindAt(x, y);
        const h0 = cornerOf(x, y, 0);
        const h1 = cornerOf(x, y, 1);
        const h2 = cornerOf(x, y, 2);
        const h3 = cornerOf(x, y, 3);
        // 바닥(위를 보게): 왼위 → 왼아래 → 오른아래 → 오른위. 낮은 상자는 윗면에 상자 무늬 한 장
        if (kind === KIND_BOX) {
          crateTop.quad([x, h0, y], [x, h3, y + 1], [x + 1, h2, y + 1], [x + 1, h1, y], 0, 0, 1, 1);
        } else {
          const target = kind === KIND_STAIRS ? stair : kind === KIND_UPPER ? upper : floor;
          target.quad([x, h0, y], [x, h3, y + 1], [x + 1, h2, y + 1], [x + 1, h1, y], x, y, x + 1, y + 1);
        }

        // 네 방향: 벽이면 벽면, 높이가 다른 칸이면 옆면(+ 난간)
        // 각 변: [이웃 dx, dy, 내 모서리 a, b, 이웃 모서리 a', b', 변의 두 점]
        const edges: [number, number, number, number, number, number, [number, number], [number, number]][] = [
          [0, -1, 0, 1, 3, 2, [x, y], [x + 1, y]], // 위쪽(북)
          [1, 0, 1, 2, 0, 3, [x + 1, y], [x + 1, y + 1]], // 오른쪽(동)
          [0, 1, 2, 3, 1, 0, [x + 1, y + 1], [x, y + 1]], // 아래쪽(남)
          [-1, 0, 3, 0, 2, 1, [x, y + 1], [x, y]], // 왼쪽(서)
        ];
        for (const [dx, dy, ka, kb, na, nb, p, q] of edges) {
          const ha = cornerOf(x, y, ka);
          const hb = cornerOf(x, y, kb);
          if (isCrate(x + dx, y + dy)) {
            // 화물 상자 옆면
            const base = Math.min(ha, hb);
            crate.quad([p[0], base + CRATE_H, p[1]], [p[0], base, p[1]], [q[0], base, q[1]], [q[0], base + CRATE_H, q[1]], 0, 0, 1, 1.75);
            continue;
          }
          if (!open(x + dx, y + dy)) {
            // 벽면: 안쪽(이 칸)을 보게. 바닥 높이부터 벽 꼭대기까지
            wall.quad([p[0], WALL_H, p[1]], [p[0], Math.min(ha, hb), p[1]], [q[0], Math.min(ha, hb), q[1]], [q[0], WALL_H, q[1]], 0, 0, 1, WALL_H);
            continue;
          }
          const oa = cornerOf(x + dx, y + dy, na);
          const ob = cornerOf(x + dx, y + dy, nb);
          // 내가 더 높은 쪽일 때만 옆면을 만든다(양쪽에서 두 번 만들지 않게)
          if (ha > oa + 1e-3 || hb > ob + 1e-3) {
            const drop = Math.max(ha - oa, hb - ob);
            // 낮은 상자의 옆면은 상자 무늬, 그 밖(2층·계단)의 옆면은 돌담
            if (kind === KIND_BOX) crate.quad([p[0], ha, p[1]], [p[0], oa, p[1]], [q[0], ob, q[1]], [q[0], hb, q[1]], 0, 0, 1, drop / BOX_H);
            else face.quad([p[0], ha, p[1]], [p[0], oa, p[1]], [q[0], ob, q[1]], [q[0], hb, q[1]], 0, 0, 1, drop);
            // 난간: 2층(높이 1.6) 가장자리 가운데 걸어서는 못 내려가는 턱(LEDGE_DROP 초과)에만. 상자 쪽(0.8 차이)은 그냥 내려설 수 있으므로 없다
            if (kind === KIND_UPPER && hs.kindAt(x + dx, y + dy) !== KIND_STAIRS && Math.min(ha - oa, hb - ob) > LEDGE_DROP) {
              rail.quad([p[0], ha + RAIL_H, p[1]], [p[0], ha, p[1]], [q[0], hb, q[1]], [q[0], hb + RAIL_H, q[1]], 0, 0, 2, 1);
            }
          }
        }
      }
    }

    const floorTex = this.texture(`${ART}floors/floor3.jpg`);
    floorTex.wrapS = floorTex.wrapT = THREE.RepeatWrapping;
    floorTex.repeat.set(1 / 6, 1 / 6);
    const wallTex = canvasTexture(wallCanvas(), true);
    const faceTex = canvasTexture(wallCanvas('#8f7d63', '#6b5b46'), true);
    const stairTex = canvasTexture(stairCanvas(), true);
    const railTex = canvasTexture(railCanvas(), true);

    const add = (q: Quads, mat: THREE.Material) => {
      if (q.count > 0) group.add(new THREE.Mesh(q.build(), mat));
    };
    const both = THREE.DoubleSide; // 면의 앞뒤를 따지지 않고 그린다(맵은 작아서 비용 차이가 없다)
    add(floor, new THREE.MeshLambertMaterial({ map: floorTex, color: 0xb8b2a8, side: both }));
    add(upper, new THREE.MeshLambertMaterial({ map: floorTex, color: 0xf2dcb4, side: both }));
    add(stair, new THREE.MeshLambertMaterial({ map: stairTex, side: both }));
    add(wall, new THREE.MeshLambertMaterial({ map: wallTex, side: both }));
    // 상자: 처음에는 탑뷰 상자 그림을 옆·윗면에 쓰고, 1인칭용 무늬(fp/crate_side.png·crate_top.png)가 오면 바꾼다
    if (!this.crateSideMat || !this.crateTopMat) {
      const crateTex = this.texture(`${ART}props/crate.png`);
      crateTex.wrapS = crateTex.wrapT = THREE.RepeatWrapping;
      const sideMat = new THREE.MeshLambertMaterial({ map: crateTex, side: both });
      const topMat = new THREE.MeshLambertMaterial({ map: crateTex, side: both });
      this.crateSideMat = sideMat;
      this.crateTopMat = topMat;
      loadOptionalImage(`${ART}fp/crate_side.png`, (img) => {
        sideMat.map = imageTexture(img, true);
        sideMat.needsUpdate = true;
      });
      loadOptionalImage(`${ART}fp/crate_top.png`, (img) => {
        topMat.map = imageTexture(img, true);
        topMat.needsUpdate = true;
      });
    }
    add(crate, this.crateSideMat);
    add(crateTop, this.crateTopMat);
    add(face, new THREE.MeshLambertMaterial({ map: faceTex, side: THREE.DoubleSide }));
    add(rail, new THREE.MeshLambertMaterial({ map: railTex, transparent: true, alphaTest: 0.4, side: THREE.DoubleSide }));
    return group;
  }

  // ---------------------------------------------------------------- 효과(메인 코드가 이벤트마다 부른다)

  /** 총을 쐈다: 궤적 한 줄. 내가 쏜 것이면 총구 불빛과 반동도 */
  addShot(x1: number, y1: number, x2: number, y2: number, now: number, mine: boolean): void {
    // 내가 쏜 탄은 지금 내 눈높이(뛰는 중이면 그 높이)에서, 남이 쏜 탄은 그 자리의 바닥 기준으로
    const h1 = (mine ? this.eyeGround : this.heightAt(x1, y1)) + EYE - 0.25;
    const h2 = this.heightAt(x2, y2) + 0.9;
    const geo = new THREE.BufferGeometry().setFromPoints([new THREE.Vector3(x1, h1, y1), new THREE.Vector3(x2, h2, y2)]);
    const line = new THREE.Line(geo, new THREE.LineBasicMaterial({ color: 0xffe0a0, transparent: true, opacity: 0.85, fog: false }));
    this.scene.add(line);
    this.tracers.push({ line, until: now + 70 });
    if (mine) {
      this.muzzleUntil = now + 55;
      this.recoilAt = now;
    }
  }

  markHit(zombieId: number, now: number): void {
    const z = this.zombies.get(zombieId);
    if (z) z.flashUntil = now + 90;
  }

  markHurt(now: number): void {
    this.hurtAt = now;
  }

  /** 내가 맞은 뒤 지난 시간으로 화면 붉어짐 정도(0~1) */
  hurtAmount(now: number): number {
    return Math.max(0, 1 - (now - this.hurtAt) / 450);
  }

  /** 방금 쏜 정도(0~1). 총 그림을 뒤로 튕기는 데 쓴다 */
  recoilAmount(now: number): number {
    return Math.max(0, 1 - (now - this.recoilAt) / 110);
  }

  clearEffects(): void {
    for (const t of this.tracers) this.disposeLine(t.line);
    this.tracers = [];
    this.clearEntities();
  }

  private disposeLine(line: THREE.Line): void {
    this.scene.remove(line);
    line.geometry.dispose();
    (line.material as THREE.Material).dispose();
  }

  private clearEntities(): void {
    for (const z of this.zombies.values()) {
      this.scene.remove(z.mesh);
      if (z.ring) this.scene.remove(z.ring);
      if (z.shell) this.scene.remove(z.shell);
    }
    this.zombies.clear();
    for (const m of this.acidPool) m.visible = false;
    for (const p of this.players.values()) this.scene.remove(p.mesh, p.label);
    this.players.clear();
    for (const s of this.items.values()) this.scene.remove(s);
    this.items.clear();
    for (const b of this.barrels.values()) this.scene.remove(b);
    this.barrels.clear();
  }

  // ---------------------------------------------------------------- 그리기

  resize(): void {
    const rect = this.canvas.getBoundingClientRect();
    if (rect.width === 0 || rect.height === 0) return;
    this.cssW = rect.width;
    this.cssH = rect.height;
    // 고해상도 화면에서도 1.5배까지만(1인칭은 화면 전체를 칠하므로 픽셀 수가 곧 비용이다)
    this.gl.setPixelRatio(Math.min(window.devicePixelRatio || 1, 1.5));
    this.gl.setSize(rect.width, rect.height, false);
    this.camera.aspect = rect.width / rect.height;
    this.camera.updateProjectionMatrix();
  }

  /**
   * @param eye 내 위치(예측한 내 캐릭터, 관전 중이면 따라가는 사람). z = 발 높이(없으면 그 자리의 바닥) — 눈은 z + EYE
   * @param yaw 바라보는 방향(맵 각도: 0이 +x, 시계 방향이 +)
   * @param pitch 위아래(라디안, 위가 +). 보기만 바뀌고 사격 판정에는 쓰이지 않는다
   */
  draw(f: FpFrame, eye: { x: number; y: number; z?: number }, yaw: number, pitch: number): void {
    if (!this.map) return;
    const rect = this.canvas.getBoundingClientRect();
    if (Math.abs(rect.width - this.cssW) > 1 || Math.abs(rect.height - this.cssH) > 1) this.resize();
    const now = f.now;
    const light = LIGHT[f.difficulty ?? 'NORMAL'] ?? LIGHT.NORMAL;
    (this.scene.fog as THREE.FogExp2).density = light.fog;
    this.ambient.intensity = light.ambient;
    this.torch.distance = light.reach;
    this.torch.angle = light.angle;

    // 카메라: 맵 각도 yaw → three의 Y축 회전(기본은 -Z를 봄. +X를 보려면 -90도)
    // 눈높이는 발 높이를 부드럽게 따라간다(계단·턱에서 화면이 뚝 끊기지 않게)
    const ground = eye.z ?? this.heightAt(eye.x, eye.y);
    const dtSec = Math.min(0.1, Math.max(0, (now - this.lastDrawAt) / 1000));
    this.lastDrawAt = now;
    // 발 높이(z)는 이미 프레임마다 이어지는 값이라, 뛰는 느낌이 무뎌지지 않게 빠르게 따라간다(서버 보정으로 튀는 것만 눌러 준다)
    this.eyeGround = Math.abs(ground - this.eyeGround) > 2.5 ? ground : this.eyeGround + (ground - this.eyeGround) * Math.min(1, dtSec * 24);
    this.camera.position.set(eye.x, this.eyeGround + EYE, eye.y);
    this.camera.rotation.set(pitch, -yaw - Math.PI / 2, 0);
    this.muzzle.intensity = now < this.muzzleUntil ? 26 : 0;

    this.syncZombies(f, eye, yaw, now);
    this.syncPlayers(f, eye, now);
    this.syncItems(f, now);
    this.syncBarrels(f.barricades);
    this.syncSpits(f.spits);
    this.syncAcid(f.acid ?? [], now);
    this.syncExit(f.exitIndex, now);

    this.tracers = this.tracers.filter((t) => {
      if (now < t.until) return true;
      this.disposeLine(t.line);
      return false;
    });
    this.gl.render(this.scene, this.camera);
  }

  private syncZombies(f: FpFrame, eye: { x: number; y: number }, yaw: number, now: number): void {
    const face = -yaw - Math.PI / 2; // 카메라와 같은 방향을 보게 세우면 판이 화면과 나란해진다
    for (const z of f.zombies) {
      const dx = z.x - eye.x;
      const dy = z.y - eye.y;
      if (dx * dx + dy * dy > FAR * FAR) continue;
      const views = this.zombieViews[z.type] ?? this.zombieViews[0];
      let node = this.zombies.get(z.id);
      if (!node) {
        const mesh = new THREE.Mesh(this.plane, views.front.mat);
        this.scene.add(mesh);
        node = { mesh, type: z.type, x: z.x, y: z.y, phase: Math.random() * 6.28, flashUntil: 0, seen: now };
        this.zombies.set(z.id, node);
      }
      // 걸음: 움직인 거리만큼 위상이 늘고, 그에 맞춰 위아래·좌우로 흔들린다
      const moved = Math.hypot(z.x - node.x, z.y - node.y);
      if (moved < 1) node.phase += moved * 5.2;
      node.x = z.x;
      node.y = z.y;
      node.seen = now;
      const scale = ZOMBIE_STYLES[z.type]?.scale ?? 1;
      const hgt = 1.75 * scale;
      // 정면·옆·뒤: 좀비가 향한 방향(이동 방향)과 내가 좀비를 보는 방향의 차이로
      node.view = pickFacingView(z.a, Math.atan2(dy, dx), node.view);
      const v = FpRenderer.viewOf(views, node.view);
      const wid = hgt * v.aspect;
      const m = node.mesh;
      m.material = now < node.flashUntil ? v.flash : v.mat;
      m.scale.set(v.flip ? -wid : wid, hgt, 1);
      const foot = z.z ?? this.heightAt(z.x, z.y);
      m.position.set(z.x, foot + hgt / 2 + Math.abs(Math.sin(node.phase)) * 0.05, z.y);
      m.rotation.set(0, face, Math.sin(node.phase) * 0.06);
      this.syncZombieStatus(node, z.f, z.x, z.y, foot, scale, hgt, now);
    }
    for (const [id, node] of this.zombies) {
      if (node.seen !== now) {
        this.scene.remove(node.mesh);
        if (node.ring) this.scene.remove(node.ring);
        if (node.shell) this.scene.remove(node.shell);
        this.zombies.delete(id);
      }
    }
  }

  /**
   * 좀비 상태 표시(docs/survival-spec.md 3장): 발밑 고리 — 달리기(노랑, 맥박), 비명(보라, 퍼짐), 돌진 준비(빨강, 3초 동안 점점 강하게),
   * 몸을 감싸는 막 — 방어(회색), 돌진 준비·돌진(빨강). 빛을 받지 않는 재질이라 어둠 속에서도 보인다.
   */
  private syncZombieStatus(node: ZombieNode, flags: number, x: number, y: number, foot: number, scale: number, hgt: number, now: number): void {
    if (flags & 2) node.chargeAt ??= now;
    else node.chargeAt = undefined;
    const charge = node.chargeAt === undefined ? 0 : Math.min(1, (now - node.chargeAt) / 3000);
    // 발밑 고리
    let ringColor = -1;
    let ringOpacity = 0;
    let ringScale = scale;
    if (flags & 16) {
      const p = (now / 600) % 1;
      ringColor = 0xbe78ff;
      ringOpacity = 0.75 * (1 - p);
      ringScale = scale * (1 + p * 4);
    } else if (flags & 2) {
      ringColor = 0xff3c28;
      ringOpacity = 0.3 + 0.6 * charge * (0.5 + 0.5 * Math.sin(now / (90 - 60 * charge)));
      ringScale = scale * (1.3 - 0.35 * charge);
    } else if (flags & 1) {
      ringColor = 0xffd25a;
      ringOpacity = 0.45 + 0.25 * Math.sin(now / 80);
    }
    if (ringColor >= 0) {
      if (!node.ring) {
        node.ring = new THREE.Mesh(this.ringGeo, new THREE.MeshBasicMaterial({ transparent: true, depthWrite: false, side: THREE.DoubleSide }));
        this.scene.add(node.ring);
      }
      const mat = node.ring.material as THREE.MeshBasicMaterial;
      mat.color.setHex(ringColor);
      mat.opacity = ringOpacity;
      node.ring.visible = true;
      node.ring.scale.set(ringScale, 1, ringScale);
      node.ring.position.set(x, foot + 0.03, y);
    } else if (node.ring) {
      node.ring.visible = false;
    }
    // 몸을 감싸는 막
    let shellColor = -1;
    let shellOpacity = 0;
    if (flags & 4) {
      shellColor = 0xff5028;
      shellOpacity = 0.35;
    } else if (flags & 8) {
      shellColor = 0xc8d2e6;
      shellOpacity = 0.22 + 0.08 * Math.sin(now / 160);
    } else if (flags & 2) {
      shellColor = 0xff3c28;
      shellOpacity = 0.08 + 0.22 * charge;
    }
    if (shellColor >= 0) {
      if (!node.shell) {
        node.shell = new THREE.Mesh(this.shellGeo, new THREE.MeshBasicMaterial({ transparent: true, depthWrite: false, side: THREE.DoubleSide }));
        this.scene.add(node.shell);
      }
      const mat = node.shell.material as THREE.MeshBasicMaterial;
      mat.color.setHex(shellColor);
      mat.opacity = shellOpacity;
      node.shell.visible = true;
      node.shell.scale.set(scale, hgt * 1.05, scale);
      node.shell.position.set(x, foot + hgt * 0.52, y);
    } else if (node.shell) {
      node.shell.visible = false;
    }
  }

  /** 산성액: 바닥 높이에 맞춘 초록 원판(빛을 받지 않아 어둠 속에서도 보인다). 남은 시간이 1.5초 아래면 흐려진다 */
  private syncAcid(acid: number[], now: number): void {
    const n = Math.floor(acid.length / 3);
    while (this.acidPool.length < n) {
      const m = new THREE.Mesh(this.acidGeo, this.acidMat.clone());
      m.renderOrder = 1;
      this.scene.add(m);
      this.acidPool.push(m);
    }
    this.acidPool.forEach((m, i) => {
      m.visible = i < n;
      if (i >= n) return;
      const x = acid[i * 3];
      const y = acid[i * 3 + 1];
      const left = acid[i * 3 + 2];
      const r = ACID_RADIUS * (1 + Math.sin(now / 350 + x * 3 + y * 5) * 0.05);
      m.scale.set(r, 1, r);
      m.position.set(x, this.heightAt(x, y) + 0.02, y);
      (m.material as THREE.MeshBasicMaterial).opacity = 0.62 * Math.max(0, Math.min(1, left / 1.5));
    });
  }

  private syncPlayers(f: FpFrame, eye: { x: number; y: number }, now: number): void {
    const seen = new Set<number>();
    for (const p of f.players) {
      if (p.id === f.myId && p.s !== 'I') continue; // 내 몸은 그리지 않는다
      if (p.s === 'E') continue;
      seen.add(p.id);
      const skin = f.skins.get(p.id) ?? f.colors.get(p.id) ?? 0;
      const name = f.names.get(p.id) ?? `#${p.id}`;
      let node = this.players.get(p.id);
      const views = this.playerView(skin);
      if (!node || node.skin !== skin || node.name !== name) {
        if (node) this.scene.remove(node.mesh, node.label);
        const mesh = new THREE.Mesh(this.plane, views.front.mat);
        const label = nameSprite(name);
        this.scene.add(mesh, label);
        node = { mesh, skin, label, name };
        this.players.set(p.id, node);
      }
      const base = p.z ?? this.heightAt(p.x, p.y);
      const down = p.s === 'I';
      const hgt = down ? 0.75 : 1.7;
      // 정면·옆·뒤: 그 사람이 조준하는 방향과 내가 그 사람을 보는 방향의 차이로(쓰러진 사람은 정면)
      node.view = down ? 'front' : pickFacingView(p.a, Math.atan2(p.y - eye.y, p.x - eye.x), node.view);
      const v = FpRenderer.viewOf(views, node.view);
      node.mesh.material = v.mat;
      const wid = 1.7 * v.aspect;
      node.mesh.scale.set(v.flip ? -wid : wid, hgt, 1);
      node.mesh.position.set(p.x, base + hgt / 2, p.y);
      node.mesh.rotation.set(0, Math.atan2(eye.x - p.x, eye.y - p.y), 0);
      node.label.position.set(p.x, base + hgt + 0.28, p.y);
      node.label.visible = p.id !== f.myId;
      void now;
    }
    for (const [id, node] of this.players) {
      if (!seen.has(id)) {
        this.scene.remove(node.mesh, node.label);
        this.players.delete(id);
      }
    }
  }

  private syncItems(f: FpFrame, now: number): void {
    const seen = new Set<number>();
    for (const it of f.items) {
      seen.add(it.id);
      let s = this.items.get(it.id);
      if (!s) {
        let mat = this.itemMats.get(it.type);
        if (!mat) {
          const c = document.createElement('canvas');
          c.width = 96;
          c.height = 96;
          this.drawItemIcon(c, it.type);
          mat = new THREE.SpriteMaterial({ map: canvasTexture(c, false), transparent: true, fog: true });
          this.itemMats.set(it.type, mat);
        }
        s = new THREE.Sprite(mat);
        s.scale.set(0.6, 0.6, 1);
        this.scene.add(s);
        this.items.set(it.id, s);
      }
      s.position.set(it.x, this.heightAt(it.x, it.y) + 0.55 + Math.sin(now / 350 + it.id) * 0.07, it.y);
    }
    for (const [id, s] of this.items) {
      if (!seen.has(id)) {
        this.scene.remove(s);
        this.items.delete(id);
      }
    }
  }

  private syncBarrels(b: number[]): void {
    const seen = new Set<string>();
    for (let i = 0; i + 2 < b.length; i += 3) {
      const key = `${b[i]},${b[i + 1]}`;
      seen.add(key);
      if (this.barrels.has(key)) continue;
      const mesh = new THREE.Mesh(this.barrelGeo, this.barrelMats);
      const x = b[i] + 0.5;
      const y = b[i + 1] + 0.5;
      mesh.position.set(x, this.heightAt(x, y) + 0.525, y);
      this.scene.add(mesh);
      this.barrels.set(key, mesh);
    }
    for (const [key, mesh] of this.barrels) {
      if (!seen.has(key)) {
        this.scene.remove(mesh);
        this.barrels.delete(key);
      }
    }
  }

  private syncSpits(spits: number[]): void {
    const n = spits.length >> 1;
    while (this.spitPool.length < n) {
      const m = new THREE.Mesh(this.spitGeo, this.spitMat);
      this.scene.add(m);
      this.spitPool.push(m);
    }
    this.spitPool.forEach((m, i) => {
      m.visible = i < n;
      if (i < n) m.position.set(spits[i * 2], this.heightAt(spits[i * 2], spits[i * 2 + 1]) + 1.1, spits[i * 2 + 1]);
    });
  }

  /** 열린 탈출구: 바닥에서 솟는 초록 빛기둥 */
  private syncExit(exitIndex: number, now: number): void {
    const e = exitIndex >= 0 ? this.map?.exits[exitIndex] : undefined;
    if (!e) {
      if (this.exitMesh) this.exitMesh.visible = false;
      return;
    }
    if (!this.exitMesh) {
      this.exitMesh = new THREE.Mesh(
        new THREE.BoxGeometry(1, 1, 1),
        new THREE.MeshBasicMaterial({ color: 0x3cdc78, transparent: true, opacity: 0.3, fog: false, depthWrite: false }),
      );
      this.scene.add(this.exitMesh);
    }
    const [x, y, w, h] = e;
    this.exitMesh.visible = true;
    this.exitMesh.scale.set(w, 3, h);
    this.exitMesh.position.set(x + w / 2, 1.5, y + h / 2);
    (this.exitMesh.material as THREE.MeshBasicMaterial).opacity = 0.22 + 0.12 * Math.sin(now / 200);
  }
}

// ---------------------------------------------------------------- 도형·그림 만들기

/** 화물 상자로 그릴 벽 칸(1)을 찾는다: 바깥 테두리와 이어지지 않은, 작고 계단 옆이 아닌 벽 덩어리 */
function findCrates(map: MapView): Uint8Array {
  const w = map.w;
  const out = new Uint8Array(w * map.h);
  const seen = new Uint8Array(w * map.h);
  const isWall = (x: number, y: number) => x >= 0 && y >= 0 && x < w && y < map.h && map.rows[y][x] === '#';
  for (let sy = 0; sy < map.h; sy++) {
    for (let sx = 0; sx < w; sx++) {
      if (!isWall(sx, sy) || seen[sy * w + sx]) continue;
      const tiles: number[] = [];
      let minX = sx, maxX = sx, minY = sy, maxY = sy;
      let byStairs = false;
      const stack: [number, number][] = [[sx, sy]];
      seen[sy * w + sx] = 1;
      while (stack.length) {
        const [x, y] = stack.pop()!;
        tiles.push(y * w + x);
        minX = Math.min(minX, x); maxX = Math.max(maxX, x);
        minY = Math.min(minY, y); maxY = Math.max(maxY, y);
        for (const [nx, ny] of [[x + 1, y], [x - 1, y], [x, y + 1], [x, y - 1]]) {
          if (isWall(nx, ny)) {
            if (!seen[ny * w + nx]) {
              seen[ny * w + nx] = 1;
              stack.push([nx, ny]);
            }
          } else if (map.levels?.[ny]?.[nx] === 's') {
            byStairs = true;
          }
        }
      }
      const border = minX === 0 || minY === 0 || maxX === w - 1 || maxY === map.h - 1;
      const long = maxX - minX + 1 > CRATE_MAX_SPAN || maxY - minY + 1 > CRATE_MAX_SPAN;
      if (!border && !long && !byStairs) for (const t of tiles) out[t] = 1;
    }
  }
  return out;
}

/** 사각형을 모아 한 번에 그릴 도형으로 만든다 */
class Quads {
  private readonly pos: number[] = [];
  private readonly uv: number[] = [];
  private readonly idx: number[] = [];
  count = 0;

  /** 네 점(반시계 방향이 앞면)과 텍스처 좌표 범위 */
  quad(a: number[], b: number[], c: number[], d: number[], u0: number, v0: number, u1: number, v1: number): void {
    const base = this.pos.length / 3;
    this.pos.push(...a, ...b, ...c, ...d);
    this.uv.push(u0, v1, u0, v0, u1, v0, u1, v1);
    this.idx.push(base, base + 1, base + 2, base, base + 2, base + 3);
    this.count++;
  }

  build(): THREE.BufferGeometry {
    const g = new THREE.BufferGeometry();
    g.setAttribute('position', new THREE.Float32BufferAttribute(this.pos, 3));
    g.setAttribute('uv', new THREE.Float32BufferAttribute(this.uv, 2));
    g.setIndex(this.idx);
    g.computeVertexNormals();
    return g;
  }
}

function canvasTexture(c: HTMLCanvasElement, repeat: boolean): THREE.CanvasTexture {
  const t = new THREE.CanvasTexture(c);
  t.colorSpace = THREE.SRGBColorSpace;
  if (repeat) t.wrapS = t.wrapT = THREE.RepeatWrapping;
  return t;
}

/** 회반죽 벽: 큰 돌 줄눈과 얼룩(가로 1타일, 세로 1타일이 한 장) */
function wallCanvas(top = '#b9a586', bottom = '#8a765c'): HTMLCanvasElement {
  const c = document.createElement('canvas');
  c.width = 128;
  c.height = 128;
  const g = c.getContext('2d')!;
  const grad = g.createLinearGradient(0, 0, 0, 128);
  grad.addColorStop(0, top);
  grad.addColorStop(1, bottom);
  g.fillStyle = grad;
  g.fillRect(0, 0, 128, 128);
  g.strokeStyle = 'rgba(0, 0, 0, 0.28)';
  g.lineWidth = 2;
  for (let row = 0; row < 4; row++) {
    const y = row * 32;
    g.beginPath();
    g.moveTo(0, y + 1);
    g.lineTo(128, y + 1);
    g.stroke();
    for (let col = 0; col < 2; col++) {
      const x = col * 64 + (row % 2 ? 32 : 0);
      g.beginPath();
      g.moveTo(x, y);
      g.lineTo(x, y + 32);
      g.stroke();
    }
  }
  let seed = 11;
  const rnd = () => (seed = (seed * 16807) % 2147483647) / 2147483647;
  for (let i = 0; i < 26; i++) {
    g.fillStyle = `rgba(${rnd() < 0.5 ? '0,0,0' : '255,255,255'}, ${0.03 + rnd() * 0.06})`;
    g.fillRect(rnd() * 128, rnd() * 128, 6 + rnd() * 26, 4 + rnd() * 14);
  }
  return c;
}

/** 계단: 디딤판 네 단(밝은 윗면 + 어두운 앞면) */
function stairCanvas(): HTMLCanvasElement {
  const c = document.createElement('canvas');
  c.width = 64;
  c.height = 64;
  const g = c.getContext('2d')!;
  for (let i = 0; i < 4; i++) {
    g.fillStyle = '#a89a84';
    g.fillRect(0, i * 16, 64, 16);
    g.fillStyle = '#5d5246';
    g.fillRect(0, i * 16 + 11, 64, 5);
    g.fillStyle = 'rgba(255, 255, 255, 0.18)';
    g.fillRect(0, i * 16, 64, 2);
  }
  return c;
}

/** 난간: 위 손잡이 + 가는 기둥(사이는 투명) */
function railCanvas(): HTMLCanvasElement {
  const c = document.createElement('canvas');
  c.width = 64;
  c.height = 64;
  const g = c.getContext('2d')!;
  g.clearRect(0, 0, 64, 64);
  g.fillStyle = '#d9c9a8';
  g.fillRect(0, 0, 64, 10);
  g.fillRect(0, 54, 64, 10);
  for (let x = 4; x < 64; x += 16) g.fillRect(x, 10, 7, 44);
  g.fillStyle = 'rgba(0, 0, 0, 0.25)';
  g.fillRect(0, 8, 64, 2);
  return c;
}

/** 이름표(머리 위에 뜨는 글자) */
function nameSprite(name: string): THREE.Sprite {
  const c = document.createElement('canvas');
  c.width = 256;
  c.height = 64;
  const g = c.getContext('2d')!;
  g.font = '700 34px system-ui, sans-serif';
  g.textAlign = 'center';
  g.textBaseline = 'middle';
  g.lineWidth = 7;
  g.strokeStyle = 'rgba(0, 0, 0, 0.85)';
  g.strokeText(name, 128, 32);
  g.fillStyle = '#ffffff';
  g.fillText(name, 128, 32);
  const s = new THREE.Sprite(new THREE.SpriteMaterial({ map: canvasTexture(c, false), transparent: true, depthTest: false, fog: false }));
  s.scale.set(1.5, 0.375, 1);
  return s;
}

/**
 * 임시 좀비 그림(1인칭용 그림이 오기 전까지): 정면에서 본 실루엣. 종류마다 옷 색과 몸집이 다르고 눈이 붉게 빛난다.
 */
function placeholderZombie(type: number): HTMLCanvasElement {
  const c = document.createElement('canvas');
  c.width = 160;
  c.height = 288;
  const g = c.getContext('2d')!;
  const tint = ZOMBIE_TINT[type] ?? ZOMBIE_TINT[0];
  const skin = type === 3 ? '#8fa46a' : type === 4 ? '#a58fb8' : '#9fa58f';
  const wide = type === 2 ? 1.35 : type === 3 ? 1.25 : type === 1 ? 0.82 : 1;
  const cx = 80;
  g.lineJoin = 'round';
  g.lineCap = 'round';
  const outline = (draw: () => void, fill: string) => {
    g.fillStyle = fill;
    g.strokeStyle = '#0b0b0d';
    g.lineWidth = 6;
    g.beginPath();
    draw();
    g.closePath();
    g.fill();
    g.stroke();
  };
  // 다리
  outline(() => g.rect(cx - 30 * wide, 190, 24 * wide, 84), '#3b3336');
  outline(() => g.rect(cx + 6 * wide, 190, 24 * wide, 84), '#3b3336');
  // 내민 두 팔
  outline(() => g.rect(cx - 62 * wide, 104, 22, 92), skin);
  outline(() => g.rect(cx + 62 * wide - 22, 104, 22, 92), skin);
  // 몸통(찢어진 옷). 원피스 좀비는 무릎까지 오는 치마
  if (type === 7) outline(() => g.roundRect(cx - 44 * wide, 92, 88 * wide, 150, 16), tint);
  else outline(() => g.roundRect(cx - 44 * wide, 92, 88 * wide, 112, 16), tint);
  g.fillStyle = 'rgba(120, 20, 20, 0.7)';
  g.beginPath();
  g.ellipse(cx - 12, 150, 16, 22, 0.4, 0, Math.PI * 2);
  g.fill();
  // 머리
  outline(() => g.ellipse(cx, 56, 34, 40, 0, 0, Math.PI * 2), skin);
  // 눈(붉게 빛남)과 벌린 입
  g.fillStyle = '#ff3b2f';
  g.shadowColor = '#ff3b2f';
  g.shadowBlur = 14;
  g.beginPath();
  g.arc(cx - 13, 50, 6, 0, Math.PI * 2);
  g.arc(cx + 13, 50, 6, 0, Math.PI * 2);
  g.fill();
  g.shadowBlur = 0;
  g.fillStyle = '#2a0e0e';
  g.beginPath();
  g.ellipse(cx, 76, 13, 8, 0, 0, Math.PI * 2);
  g.fill();
  return c;
}
