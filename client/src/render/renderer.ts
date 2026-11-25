import { Heights, UPPER_H, KIND_WALL, KIND_FENCE, KIND_DOOR, KIND_BIGBOX, KIND_THIRD, KIND_LADDER, KIND_UNDER2, KIND_BOX, KIND_BOX2 } from '../game/heights';
import { buildLift } from './levels';
import type { ViewItem, ViewPlayer, ViewZombie } from '../game/snapshotBuffer';
import { gunLook, type GunId, type MapView } from '../net/protocol';

/**
 * Canvas 그리기는 이 파일에 모은다(설계 문서 9-(c)). 서버와 무관하게 이 파일만 바꾸면 화면이 바뀐다.
 * 월드 좌표 단위는 타일이고, 맵은 1타일 = mapTilePx 해상도로 미리 그려 둔 뒤 화면 크기에 맞게 확대·축소한다.
 *
 * 그래픽: 생존자 8명은 직접 만든 AI 그림(public/assets/art/survivors, 메인 그림과 같은 그림체).
 * 좀비 7종도 직접 만든 AI 그림(public/assets/art/zombies). 8번째 원피스 좀비도 같은 방식의 그림(z8.png)이다.
 * 바닥(public/assets/art/floors)·화물 상자·바리케이드 드럼통(public/assets/art/props)도 같은 그림체의 AI 그림.
 * 벽, 탈출 셔터, 아이템 아이콘, 화면 밖 표시는 코드로 직접 그린다.
 */

/** 화면 가로에 보이는 타일 수. 맵 전체가 아니라 주변만 보여 주고 카메라가 따라간다(서버 Rules.VIEW_HALF_WIDTH와 맞춤). */
const VIEW_TILES_X = 20;
/** 캐릭터 그림 높이(타일). 충돌 원(지름 0.7)보다 조금 크게 그려야 팔·총까지 자연스럽게 보인다. */
const SPRITE_TILES = 0.85;
/** 일반 좀비 그림(다리 없는 상체)의 세로 폭(어깨·팔 포함, 타일). 종류별 scale을 곱한다 */
const ZOMBIE_TILES = 0.85;
/** 화면 밖 표시(화살표)를 화면 가장자리에서 얼마나 안쪽에 그릴지(CSS px) */
const EDGE_INSET = 30;

const SURVIVOR_BASE = '/assets/art/survivors/';
const ZOMBIE_BASE = '/assets/art/zombies/';
/** 체력 최대값(서버 Rules.PLAYER_HP) */
const PLAYER_HP = 100;
/** 반투명해진 원피스 좀비의 진하기(윤곽만 희미하게 보인다) */
const CLOAK_ALPHA = 0.16;
/** 산성액 웅덩이 반지름(타일, docs/survival-spec.md 3장의 부머) */
export const ACID_RADIUS = 1.3;
const FLOOR_BASE = '/assets/art/floors/';
const PROP_BASE = '/assets/art/props/';
const GUN_BASE = '/assets/art/guns/';
/** 그림으로 그리는 총(public/assets/art/guns). 없는 총은 drawGun이 코드로 그린다 */
const GUN_IMAGES: Partial<Record<string, HTMLImageElement>> = {};
/**
 * 소총 그림(rifle.png, 520×131px, 오른쪽이 총구)을 놓는 자리(drawGun 좌표, 타일).
 * 길이 1.5타일(가늘고 긴 총이라 금색 장식이 보이도록 넉넉하게). 손잡이(그림 x 197.7px, 약 38% 지점)가 손 자리 x=0.25에,
 * 총열 중심선(그림 y 64.9px)이 손 높이 0.18에 오게 한다.
 */
const RIFLE_LEN = 1.5;
const RIFLE_IMG = {
  x: 0.25 - 197.7 * (RIFLE_LEN / 520),
  y: 0.18 - 64.9 * (RIFLE_LEN / 520),
  w: RIFLE_LEN,
  h: 131 * (RIFLE_LEN / 520),
};

/**
 * 바닥 그림 3장(floor1~3.jpg). 맵마다 어느 그림을 깔지 정한다. 지금 맵 둘은 1번,
 * 2·3번은 나중에 추가할 맵용으로 남겨 둔다(여기에 맵 id → 번호만 넣으면 된다).
 */
const FLOOR_FILES = ['floor1.jpg', 'floor2.jpg', 'floor3.jpg'];
const MAP_FLOOR: Record<string, number> = { warehouse: 0, subway: 0, villa: 2, italy: 2, rooftops: 1, yard: 0, mine: 1, harbor: 0 };

/** 맵마다 벽 색(위·아래 그라데이션)과 바닥에 맞닿은 테두리 색. 없으면 철판 벽(회색 + 주황 테두리) */
const MAP_WALL: Record<string, { top: string; bottom: string; edge: string }> = {
  // 언덕 위 마을: 회반죽 벽(밝은 모래색) + 테라코타(붉은 기와) 테두리
  villa: { top: '#b9a586', bottom: '#86735a', edge: '#b4552f' },
  // 이탈리아: 같은 회반죽 벽 + 테라코타
  italy: { top: '#c2ab88', bottom: '#8a745a', edge: '#b4552f' },
  // 옥상 골목: 어두운 벽돌 + 녹슨 철 테두리
  rooftops: { top: '#8d6f62', bottom: '#5e4a43', edge: '#c9772e' },
};
/** 바닥 그림 한 장이 덮는 타일 수(가로·세로). 크게 깔아야 반복 무늬가 덜 보인다 */
const FLOOR_TILES = 6;

/** 생존자 그림 배율: 그림 몇 px가 1타일인가(8장 모두 같은 배율로 줄여 두었다) */
const SURVIVOR_PX_PER_TILE = 170;
/**
 * 생존자 그림마다 몸 중심(px, py)과 두 손 사이 가운데(hx, hy). 그림은 오른쪽(+x)을 본다.
 * 몸 중심은 충돌 원의 중심, 손 가운데는 총을 쥐여 줄 자리다(그림에서 자동으로 잰 값).
 */
const SURVIVOR_META: SpriteMeta[] = [
  { px: 69, py: 70, hx: 172, hy: 70, legs: { pants: '#2f3038', shoes: '#4a3428' }, upper: true }, // 조끼
  { px: 70, py: 86, hx: 175, hy: 86, legs: { pants: '#4a4d55', shoes: '#4a3a30' }, upper: true }, // 초록 재킷
  { px: 68, py: 73, hx: 172, hy: 73, legs: { pants: '#5b5a3a', shoes: '#3d2e26' }, upper: true }, // 군복
  { px: 70, py: 75, hx: 174, hy: 75, legs: { pants: '#3e4048', shoes: '#5a3e2e' }, upper: true }, // 후드티
  { px: 64, py: 52, hx: 164, hy: 52, legs: { pants: '#2b2a30', shoes: '#1e1b1c' }, upper: true }, // 정장
  { px: 74, py: 120, hx: 176, hy: 120, legs: { pants: '#2a2630', shoes: '#5a3426' }, upper: true }, // 여우 소녀
  { px: 73, py: 85, hx: 182, hy: 85, legs: { pants: '#e8e2d2', shoes: '#1f1f22' }, upper: true }, // 천사
  { px: 78, py: 56, hx: 149, hy: 56, legs: { pants: '#2a2a2e', shoes: '#2a2526' }, upper: true }, // 근육맨
  { px: 68, py: 60, hx: 136, hy: 60, legs: { pants: '#3c3f4a', shoes: '#4a3a30' }, upper: true }, // 사무라이
];

/** 고를 수 있는 캐릭터(스킨) 이름. 번호 = 그림 s(번호+1).png */
export const SKIN_NAMES = ['조끼', '초록 재킷', '군복', '후드티', '정장맨', '여우귀 소녀', '천사 소녀', '근육맨', '사무라이'];

/**
 * 스킨 가격(크레딧, 번호 순). 0~3번은 무료, 나머지는 한 번 사면 계속 쓴다(서버 Rules.SKIN_PRICES와 같은 값).
 * 번호는 그림 파일(s1~s9)과 산 기록에 쓰이므로 바꾸지 않고, 화면 순서는 SKIN_ORDER로 정한다.
 */
export const SKIN_PRICES = [0, 0, 0, 0, 800, 1000, 1000, 400, 600];

/** 고르기 화면 순서(1~9번): 무료 4개 → 근육맨 400 · 사무라이 600 · 정장맨 800 · 천사 소녀 1000 · 여우귀 소녀 1000 */
export const SKIN_ORDER = [0, 1, 2, 3, 7, 8, 4, 6, 5];

/** 게임 속 그림(위에서 본 모습)이 준비된 스킨. 사무라이는 그림이 오기 전까지 '준비 중'(서버 Rules.SKIN_RELEASED와 같은 값) */
export const SKIN_RELEASED = [true, true, true, true, true, true, true, true, true];

/** 게임 속 그림이 있는 스킨 수(s1~s9). 그 밖의 번호는 0번 그림으로 그린다 */
const SPRITE_SKINS = 9;
function spriteSkin(skin: number): number {
  return skin >= 0 && skin < SPRITE_SKINS ? skin : 0;
}

/** 스킨 그림 주소(대기실 카드·고르기 화면에서도 쓴다) */
export function skinUrl(skin: number): string {
  return `/assets/art/survivors/s${spriteSkin(skin) + 1}.png`;
}

/**
 * 그림 한 장의 정보. legs: 다리 색.
 * upper: 그림이 '다리 없는 상체'이면 true → 걸을 때 다리·발을 코드로 그려 번갈아 내딛게 한다.
 * 지금 그림(다리까지 그려진 달리는 자세)은 false라 다리는 그리지 않고 몸 흔들림·반동·피격만 준다.
 */
interface SpriteMeta {
  px: number;
  py: number;
  hx: number;
  hy: number;
  legs: { pants: string; shoes: string };
  upper?: boolean;
}

/**
 * 난이도별 시야(조명 층). 손전등(바라보는 쪽 부채꼴)과 몸 주변 빛만 보이고, 그 밖은 거의 안 보일 만큼 어둡다.
 * around: 몸 주변 빛 반지름, cone: 손전등 길이, spread: 손전등 반각(라디안), dark: 빛 밖의 어둠(0~1). 단위는 타일.
 * 보통은 매우 넓게, 어려움은 살짝 좁게, 매우 어려움은 더 좁게.
 */
const LIGHT_BY_DIFFICULTY: Record<string, { around: number; cone: number; spread: number; dark: number }> = {
  NORMAL: { around: 4.6, cone: 15, spread: 0.85, dark: 0.93 },
  HARD: { around: 3.6, cone: 12, spread: 0.62, dark: 0.94 },
  VERY_HARD: { around: 2.7, cone: 9, spread: 0.42, dark: 0.96 },
};

/** 좀비 시체가 남는 시간(ms)과 최대 수 */
const CORPSE_MS = 8000;
const MAX_CORPSES = 60;

/** 한 걸음 주기(왼발·오른발 한 번씩)에 나아가는 거리(타일) */
const STRIDE_TILES = 0.95;
/** 사격 반동이 이어지는 시간(ms) */
const RECOIL_MS = 110;
/** 맞았을 때 움찔하는 시간(ms) */
const HURT_MS = 220;

/** 캐릭터·좀비마다 지난 프레임 위치와 걸음 상태(화면 쪽 동작에만 쓴다) */
interface Motion {
  x: number;
  y: number;
  /** 걸음 위상(라디안). 움직인 거리만큼 늘어난다 */
  phase: number;
  /** 부드럽게 만든 속도(타일/초) */
  speed: number;
  /** 움직이는 방향(라디안) */
  dir: number;
  at: number;
  /** 왼쪽을 보면 -1(그림을 좌우로 뒤집음), 오른쪽이면 1 */
  flip: number;
}

/**
 * 왼쪽을 볼 때 그림을 뒤집을지(-1) 말지(1). 그림을 180° 돌리면 머리·헤일로가 거꾸로 서서 어색하므로
 * 왼쪽을 볼 때는 좌우로 뒤집어 그리고, 조준은 위아래 기울기로만 따라간다.
 * 바로 위·아래를 겨눌 때 매 프레임 뒤집혔다 돌아왔다 하지 않도록 경계에 여유(±0.15)를 둔다.
 */
function updateFlip(mo: Motion, angle: number): number {
  const c = Math.cos(angle);
  if (c < -0.15) mo.flip = -1;
  else if (c > 0.15) mo.flip = 1;
  return mo.flip;
}

const COLORS = {
  background: '#0e1014',
  floorShade: 'rgba(10, 12, 18, 0.3)',
  wall: '#3d3f45',
  wallEdge: '#d4782f',
  spawn: 'rgba(80, 180, 110, 0.22)',
};

/** 플레이어 색(8명). 서버가 방 안에서 겹치지 않게 번호(0~7)를 정해 준다. 캐릭터 그림도 같은 번호를 쓴다. */
export const PLAYER_COLORS = ['#4fc3f7', '#ffb74d', '#aed581', '#f06292', '#ba68c8', '#4db6ac', '#fff176', '#90a4ae'];

export function playerColor(colorIndex: number): string {
  return PLAYER_COLORS[((colorIndex % 8) + 8) % 8];
}

export interface Camera {
  /** 화면 중앙에 오는 월드 좌표(타일) */
  x: number;
  y: number;
  /** 1타일이 화면에서 몇 CSS px인지 */
  scale: number;
}

/** 한 프레임을 그리는 데 필요한 것 */
export interface Frame {
  players: ViewPlayer[];
  zombies: ViewZombie[];
  items: ViewItem[];
  /** [tx, ty, 체력%, ...] */
  barricades: number[];
  /** [x, y, ...] */
  spits: number[];
  /** 열린 탈출구 후보 번호(-1 닫힘) */
  exitIndex: number;
  names: Map<number, string>;
  /** 플레이어 id → 색 번호 */
  colors: Map<number, number>;
  /** 플레이어 id → 캐릭터 그림(스킨) 번호. 없으면 색 번호와 같은 그림 */
  skins: Map<number, number>;
  myId: number;
  radius: number;
  now: number;
  /** 재장전 중인 플레이어 id → 진행(0~1). 머리 위 회색 막대로 보여 준다 */
  reloads: Map<number, number>;
  /** 바리케이드 설치 모드: 마우스가 가리키는 칸(ok면 초록, 아니면 빨강) */
  ghost?: { tx: number; ty: number; ok: boolean } | null;
  /** 난이도(NORMAL·HARD·VERY_HARD). 손전등 범위와 어둠 정도가 달라진다 */
  difficulty?: string;
  /** 산성액(부머가 쓰러진 자리): [x, y, 남은 초, ...] (docs/survival-spec.md) */
  acid?: number[];
}

/**
 * 동작별 그림(선택). public/assets/art/poses.json에 있는 것만 불러온다:
 * { "s1": { "move": {px,py,hx,hy}, "shoot": {...}, ... }, "z3": { "dead": {...} } }
 * 그림 파일은 survivors/s1_move.png, zombies/z3_dead.png 처럼 '기본 그림 이름_동작'.
 * 없는 동작은 기본 그림(s1.png 등)과 코드 동작(흔들림·반동·움찔)으로 대신한다.
 * 생존자 동작: idle(가만히) · move(걷기, idle과 번갈아) · shoot(사격) · hurt(피격) · dead(쓰러짐)
 * 좀비 동작: idle · move · attack(할퀴기, idle과 번갈아) · hurt · dead(시체로 잠시 남음)
 */
type PoseName = 'idle' | 'move' | 'shoot' | 'hurt' | 'dead' | 'attack';

/** 그림 한 장(불러온 그림 또는 코드로 만든 캔버스) */
type Pic = HTMLImageElement | HTMLCanvasElement;

interface PoseFrame {
  img: Pic;
  /** 몸 중심(그림 px) */
  px: number;
  py: number;
  /** 두 손 가운데(그림 px). 생존자는 여기에 총을 쥐여 준다 */
  hx: number;
  hy: number;
}

type PoseMeta = Record<string, Partial<Record<PoseName, { px: number; py: number; hx?: number; hy?: number }>>>;

async function loadPoses(): Promise<Map<string, PoseFrame>> {
  const poses = new Map<string, PoseFrame>();
  let meta: PoseMeta = {};
  try {
    const res = await fetch('/assets/art/poses.json', { cache: 'no-cache' });
    if (res.ok) meta = (await res.json()) as PoseMeta;
  } catch {
    return poses; // 동작 그림이 없으면 기본 그림만 쓴다
  }
  const jobs: Promise<void>[] = [];
  for (const [key, frames] of Object.entries(meta)) {
    const dir = key.startsWith('z') ? ZOMBIE_BASE : SURVIVOR_BASE;
    for (const [pose, m] of Object.entries(frames ?? {})) {
      if (!m) continue;
      jobs.push(
        loadImage(`${dir}${key}_${pose}.png`)
          .then((img) => {
            poses.set(`${key}:${pose}`, { img, px: m.px, py: m.py, hx: m.hx ?? m.px, hy: m.hy ?? m.py });
          })
          .catch(() => {}),
      );
    }
  }
  await Promise.all(jobs);
  return poses;
}

interface Sprites {
  /** 동작별 그림. 키는 's1:move', 'z3:dead' */
  poses: Map<string, PoseFrame>;
  players: HTMLImageElement[];
  /** 좀비 종류별 기본 그림(서버 ZombieType 순서, 8종). 원피스(7)는 그림이 없으면 일반 좀비 그림을 색만 바꿔 만든다 */
  zombies: Pic[];
  floors: HTMLImageElement[];
  /** 맵에 놓인 화물 상자 */
  crate: HTMLImageElement;
  /** 사람이 세우는 바리케이드(드럼통) */
  barrel: HTMLImageElement;
}

function loadImage(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image();
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error(`이미지를 불러오지 못했습니다: ${src}`));
    img.src = src;
  });
}

async function loadSprites(): Promise<Sprites> {
  const [poses, players, zombies, floors, crate, barrel] = await Promise.all([
    loadPoses(),
    Promise.all([1, 2, 3, 4, 5, 6, 7, 8, 9].map((i) => loadImage(`${SURVIVOR_BASE}s${i}.png`))),
    Promise.all([1, 2, 3, 4, 5, 6, 7].map((i) => loadImage(`${ZOMBIE_BASE}z${i}.png`))).then(async (list): Promise<Pic[]> => {
      // 원피스 좀비(종류 7): z8.png. 못 불러오면 일반 좀비 그림을 밝고 누렇게 바꿔 쓴다
      const z8 = await loadImage(`${ZOMBIE_BASE}z8.png`).catch(() => null);
      return [...list, z8 ?? tintDress(list[0])];
    }),
    Promise.all(FLOOR_FILES.map((f) => loadImage(`${FLOOR_BASE}${f}`))),
    loadImage(`${PROP_BASE}crate.png`),
    loadImage(`${PROP_BASE}barrel.png`),
    // 총 그림(있는 총만). 못 불러오면 코드로 그린 총을 그대로 쓴다
    loadImage(`${GUN_BASE}rifle.png`).then((img) => void (GUN_IMAGES.RIFLE = img)).catch(() => undefined),
  ]);
  // 원피스 좀비의 동작 그림(z8:*)이 없으면 일반 좀비 동작 그림(z1:*)을 같은 색으로 바꿔 쓴다
  if (![...poses.keys()].some((k) => k.startsWith('z8:'))) {
    for (const [k, fr] of [...poses]) {
      if (k.startsWith('z1:')) poses.set(`z8:${k.slice(3)}`, { ...fr, img: tintDress(fr.img) });
    }
  }
  return { poses, players, zombies, floors, crate, barrel };
}

/** 원피스 좀비 임시 그림: 일반 좀비 그림을 밝고 누런 옷 색으로(한 번만 만든다) */
function tintDress(img: Pic): HTMLCanvasElement {
  const c = document.createElement('canvas');
  c.width = img.width;
  c.height = img.height;
  const g = c.getContext('2d')!;
  g.filter = 'sepia(0.85) saturate(0.9) hue-rotate(-12deg) brightness(1.25)';
  g.drawImage(img, 0, 0);
  return c;
}

/**
 * 좀비 종류별 모습(서버 ZombieType 순서). 종류마다 직접 만든 AI 그림 한 장(public/assets/art/zombies/z1~z8.png, 오른쪽을 봄).
 * 그림은 다리 없는 상체(머리·어깨·내민 팔)이고 다리는 코드로 그린다(upper).
 * px, py: 그림에서 몸 중심(px), span: 그림의 세로 폭(px, 어깨·팔 포함), scale: 화면 크기(일반 좀비 = 1 → 세로 폭 ZOMBIE_TILES).
 */
export const ZOMBIE_STYLES = [
  { px: 60, py: 62, span: 117, scale: 1.0, legs: { pants: '#5a4535', shoes: '#4a3b33' }, upper: true }, // 일반: 파란 셔츠
  { px: 51, py: 54, span: 97, scale: 0.9, legs: { pants: '#3a3a3e', shoes: '#3a3434' }, upper: true }, // 러너: 마른 몸, 운동화
  { px: 91, py: 96, span: 183, scale: 1.45, legs: { pants: '#2e2e33', shoes: '#4a3a30' }, upper: true }, // 탱커: 거대한 근육
  { px: 76, py: 81, span: 154, scale: 1.25, legs: { pants: '#3b3436', shoes: '#4a3a2c' }, upper: true }, // 부머: 초록 혹
  { px: 54, py: 56, span: 105, scale: 1.0, legs: { pants: '#3b3336', shoes: '#3a3234' }, upper: true }, // 스피터: 보라 독주머니 팔
  { px: 60, py: 63, span: 116, scale: 0.95, legs: { pants: '#2d2b2f', shoes: '#3b2c28' }, upper: true }, // 비명: 벌린 입
  { px: 68, py: 71, span: 134, scale: 1.15, legs: { pants: '#2c2c2f', shoes: '#3a2f2a' }, upper: true }, // 돌격: 어깨 보호대
  { px: 58, py: 64, span: 117, scale: 1.0, legs: { pants: '#a79f8b', shoes: '#968e7b' }, upper: true }, // 원피스: 찢어진 흰 옷, 맨다리·맨발
] as { px: number; py: number; span: number; scale: number; legs: { pants: string; shoes: string }; upper?: boolean }[];

/** 아이템 아이콘(서버 ItemType 순서) */
const ITEM_STYLES: { color: string; gun?: string; kind?: 'medkit' | 'ammo' | 'barricade' }[] = [
  { color: '#4fc3f7', gun: 'SMG' },
  { color: '#ffb74d', gun: 'RIFLE' },
  { color: '#f06292', gun: 'MINIGUN' },
  { color: '#ff7043', gun: 'BAZOOKA' },
  { color: '#e5484d', kind: 'medkit' },
  { color: '#e0b04c', kind: 'ammo' },
  { color: '#b08850', kind: 'barricade' },
];

/** 아이콘 안에 총을 맞춰 넣기 위한 총 그림의 가로 범위(drawGun 좌표, 앞뒤 끝) */
const GUN_SPAN: Record<string, [number, number]> = {
  SMG: [0.15, 0.66],
  RIFLE: [-0.31, 1.17],
  MINIGUN: [0.08, 0.87],
  BAZOOKA: [-0.27, 0.93],
};
interface Tracer {
  x1: number;
  y1: number;
  x2: number;
  y2: number;
  at: number;
}

/** 탄 궤적이 보이는 시간(ms) */
const TRACER_MS = 90;
/** 맞은 좀비가 하얗게 번쩍이는 시간(ms) */
const HIT_FLASH_MS = 120;
const MAX_BLOOD = 150;

export class Renderer {
  private readonly ctx: CanvasRenderingContext2D;
  private mapLayer: HTMLCanvasElement | null = null;
  /** 건물 지붕(위 겹 바닥) 그림. 지붕이 있는 맵에만 있다. 건물 안의 것을 그린 뒤에 덮는다 */
  private roofLayer: HTMLCanvasElement | null = null;
  /** 지붕을 얼마나 진하게 그리는가(내가 건물 안에 있으면 흐려진다) */
  private roofAlpha = 1;
  private map: MapView | null = null;
  /** 칸마다 높이(0 = 1층, 1 = 2층, 계단은 그 사이). 층이 없는 맵은 null */
  /** 바닥 높이(서버와 같은 계산). 사람·좀비를 높이에 맞춰 그리는 데 쓴다 */
  private heights: Heights | null = null;
  // 효과(서버 판정과 무관한 그림). event 메시지로 받아 잠깐 그린다.
  private tracers: Tracer[] = [];
  private guide: { x: number; y: number; label: string } | null = null;
  private roundTime = 0;
  /** 좀비탈출의 장치 칸 → 종류(닫힌 칸을 종류에 맞게 그린다) */
  private gateKinds = new Map<number, string>();
  /** 꾹 누르는 장치의 칸 → 다 누르는 데 걸리는 초(진행률을 그림으로 보여 줄 때 쓴다) */
  private gateHolds = new Map<number, number>();
  private readonly hitAt = new Map<number, number>();
  /** 걸음 상태: 'p'+플레이어 id, 'z'+좀비 id */
  private readonly motions = new Map<string, Motion>();
  private motionSweepAt = 0;
  /** 플레이어 id → 마지막으로 쏜 시각(반동) */
  private readonly recoilAt = new Map<number, number>();
  /** 플레이어 id → 마지막으로 맞은 시각(움찔·붉게 번쩍) */
  private readonly hurtAt = new Map<number, number>();
  private blood: { x: number; y: number; r: number; rot: number }[] = [];
  private rings: { x: number; y: number; at: number; color: string; radius: number }[] = [];
  /** 폭발(바주카포·부머): 섬광 → 불덩이 → 충격파 고리. scale 1 = 바주카포(범위 4×4) */
  private blasts: { x: number; y: number; at: number; scale: number }[] = [];
  /** 작은 입자: 불꽃·연기·파편·탄피·피 튐 */
  private particles: Particle[] = [];
  /** 바닥에 남는 그을음 */
  private scorches: { x: number; y: number; r: number; rot: number }[] = [];
  /** 잠깐 켜지는 빛(총구 화염·폭발). 어두운 조명 층에 구멍을 낸다 */
  private flashes: { x: number; y: number; at: number; dur: number; radius: number }[] = [];
  /** 화면 흔들림(폭발) */
  private shake = { until: 0, dur: 1, amp: 0 };
  private lastDrawAt = 0;
  /** 조명 층(화면 크기). 어둡게 칠한 뒤 빛이 닿는 곳만 지운다 */
  private readonly lightLayer = document.createElement('canvas');
  private readonly lastZombiePos = new Map<number, { x: number; y: number; a: number; type: number }>();
  /** 죽은 좀비의 시체(동작 그림 dead가 있을 때만). 잠시 남았다가 흐려진다 */
  private corpses: { x: number; y: number; a: number; type: number; at: number }[] = [];
  /** 돌진 준비(상태 비트 2)를 처음 본 시각(좀비 id → ms). 3초 동안 경고를 점점 키운다 */
  private readonly chargeSeen = new Map<number, number>();
  /** 원피스 좀비 id → 반투명한 정도(0 또렷 ~ 1 가장 흐림) */
  private readonly cloak = new Map<number, number>();
  private sprites: Sprites | null = null;
  private readonly ready: Promise<void>;
  private cssW = 0;
  private cssH = 0;

  constructor(private readonly canvas: HTMLCanvasElement) {
    this.ctx = canvas.getContext('2d')!;
    this.ready = loadSprites().then((s) => {
      this.sprites = s;
    });
  }

  /** 그림(동작 그림 포함)을 다 불러오면 끝나는 약속. 고르기 화면을 사격 자세로 다시 그릴 때 쓴다 */
  whenReady(): Promise<void> {
    return this.ready;
  }

  /**
   * 고르기 카드·대기실 프로필용 스킨 그림.
   * 서 있는 모습(stand, 정면 전신)이 있으면 그것(돌리지 않음), 없으면 사격 자세(게임 속 기본 모습), 그것도 없으면 기본 그림(위에서 본 모습이라 돌려서 보여 줌).
   */
  skinCard(skin: number): { url: string; stand: boolean } {
    const n = skin + 1;
    if (this.sprites?.poses.has(`s${n}:stand`)) return { url: `${SURVIVOR_BASE}s${n}_stand.png`, stand: true };
    const m = spriteSkin(skin) + 1;
    if (this.sprites?.poses.has(`s${m}:shoot`)) return { url: `${SURVIVOR_BASE}s${m}_shoot.png`, stand: false };
    return { url: skinUrl(skin), stand: false };
  }

  /** 맵은 바뀌지 않으므로 한 번만 별도 캔버스에 그려 두고 매 프레임 통째로 복사한다. */
  /** 라운드 시각(증기가 켜졌는지 그릴 때 쓴다) */
  setRoundTime(time: number): void {
    this.roundTime = time;
  }

  /** 좀비탈출: 화면 밖 유도 화살표가 가리킬 다음 장치(없으면 탈출구를 가리킨다) */
  setGuide(guide: { x: number; y: number; label: string } | null): void {
    this.guide = guide;
  }

  setMap(map: MapView): void {
    if (this.map === map) return;
    this.map = map;
    this.guide = null;
    this.gateKinds.clear();
    this.gateHolds.clear();
    for (const g of map.gates ?? []) {
      for (let y = g.y; y < g.y + g.h; y++) {
        for (let x = g.x; x < g.x + g.w; x++) {
          // 같은 칸에 장치가 둘이면(도개교: 무너지는 다리 + 권양기) 꾹 누르는 장치가 우선이다
          const cranks = g.kind === 'crank' || g.kind === 'winch' || g.kind === 'latch';
          if (cranks || !this.gateHolds.has(y * map.w + x)) this.gateKinds.set(y * map.w + x, g.kind ?? 'hold');
          if (cranks) this.gateHolds.set(y * map.w + x, g.hold);
        }
      }
    }
    this.mapLayer = null;
    this.roofLayer = null;
    const lift = buildLift(map);
    this.heights = new Heights(map);
    void this.ready.then(() => {
      if (this.map !== map) return;
      this.mapLayer = buildMapLayer(map, this.sprites!, lift);
      this.roofLayer = buildRoofLayer(map, this.heights!);
    });
  }


  /**
   * 그릴 때 쓰는 높이. 발 높이 z는 서버가 준 값(없으면 그 자리의 바닥).
   * lift: 1층 0 · 2층 1 기준의 발 높이(크기를 키우는 데 씀), ground: 발밑 바닥의 같은 기준 값(그림자), air: 바닥에서 뜬 높이(타일, 뛰는 중이면 0보다 큼)
   */
  private heightOf(e: { x: number; y: number; z?: number }): { lift: number; ground: number; air: number } {
    const hs = this.heights;
    if (!hs || (hs.flat && !e.z)) return { lift: 0, ground: 0, air: 0 };
    const z = e.z ?? hs.floorAt(e.x, e.y);
    // 발밑 바닥: 가운데와 네 모서리 중 올라설 수 있는(z + 0.35 이하) 가장 높은 바닥 — 상자·2층 가장자리에 걸쳐 서 있어도 뜬 것으로 보지 않게
    let floor = -Infinity;
    const r = 0.35;
    for (const [ox, oy] of FOOT_SAMPLES) {
      let fh = hs.floorAt(e.x + ox * r, e.y + oy * r);
      // 지붕이 있는 칸: 지붕에 닿을 높이면 지붕이 발밑 바닥이다
      const roof = hs.roofAt(Math.floor(e.x + ox * r), Math.floor(e.y + oy * r));
      if (roof > 0 && roof <= z + 0.35) fh = roof;
      if (fh <= z + 0.35 && fh > floor) floor = fh;
    }
    if (floor === -Infinity) floor = Math.min(z, hs.floorAt(e.x, e.y));
    return { lift: z / UPPER_H, ground: floor / UPPER_H, air: Math.max(0, z - floor) };
  }

  /** CSS 크기에 맞춰 캔버스 해상도를 정한다. 고해상도 화면(devicePixelRatio)에서 흐려지지 않게 실제 픽셀 수를 늘린다. */
  resize(): void {
    const rect = this.canvas.getBoundingClientRect();
    // 고해상도 화면에서도 실제 픽셀 수를 너무 키우지 않는다(배율 1.5, 가로 1920px까지): 4K·레티나에서 프레임이 떨어지지 않게
    const dpr = Math.min(window.devicePixelRatio || 1, 1.5, 1920 / Math.max(1, rect.width));
    this.cssW = rect.width;
    this.cssH = rect.height;
    this.canvas.width = Math.round(rect.width * dpr);
    this.canvas.height = Math.round(rect.height * dpr);
  }

  /** 내 캐릭터를 따라가되 맵 밖이 보이지 않게 가장자리에서 멈추는 카메라 */
  camera(focusX: number, focusY: number): Camera {
    const scale = this.cssW / VIEW_TILES_X;
    const map = this.map;
    if (!map) return { x: focusX, y: focusY, scale };
    const halfW = this.cssW / scale / 2;
    const halfH = this.cssH / scale / 2;
    const clamp = (v: number, half: number, size: number) =>
      size <= half * 2 ? size / 2 : Math.min(Math.max(v, half), size - half);
    return { x: clamp(focusX, halfW, map.w), y: clamp(focusY, halfH, map.h), scale };
  }

  // ---------------------------------------------------------------- 효과

  addShot(x1: number, y1: number, x2: number, y2: number, now: number): void {
    this.tracers.push({ x1, y1, x2, y2, at: now });
    const d = Math.hypot(x2 - x1, y2 - y1) || 1;
    const dx = (x2 - x1) / d;
    const dy = (y2 - y1) / d;
    // 총구 빛
    this.flashes.push({ x: x1 + dx * 0.6, y: y1 + dy * 0.6, at: now, dur: 70, radius: 2.6 });
    // 탄피: 오른쪽 옆으로 튕겨 나가 바닥에 잠깐 남는다
    const side = 2.2 + Math.random() * 1.4;
    this.addParticle({
      kind: 'casing', x: x1 + dx * 0.25 - dy * 0.15, y: y1 + dy * 0.25 + dx * 0.15,
      vx: -dy * side - dx * 0.8 + (Math.random() - 0.5), vy: dx * side - dy * 0.8 + (Math.random() - 0.5),
      life: 900, max: 900, size: 0.05, color: '#d9a441', rot: Math.random() * 6, vr: (Math.random() - 0.5) * 30,
    });
  }

  /** 이 플레이어가 방금 쐈다: 몸과 총이 뒤로 살짝 밀린다 */
  addRecoil(playerId: number, now: number): void {
    this.recoilAt.set(playerId, now);
  }

  /** 이 플레이어가 방금 맞았다: 뒤로 움찔하고 붉게 번쩍인다 */
  markHurt(playerId: number, now: number): void {
    this.hurtAt.set(playerId, now);
  }

  markHit(zombieId: number, now: number): void {
    this.hitAt.set(zombieId, now);
    // 피 튐: 맞은 좀비 자리에서 작은 핏방울이 사방으로
    const p = this.lastZombiePos.get(zombieId);
    if (!p) return;
    for (let i = 0; i < 7; i++) {
      const a = Math.random() * Math.PI * 2;
      const v = 1.5 + Math.random() * 3;
      this.addParticle({
        kind: 'blood', x: p.x, y: p.y, vx: Math.cos(a) * v, vy: Math.sin(a) * v,
        life: 380, max: 380, size: 0.05 + Math.random() * 0.05, color: '#b3121b', rot: 0, vr: 0,
      });
    }
  }

  private addParticle(pt: Particle): void {
    this.particles.push(pt);
    if (this.particles.length > MAX_PARTICLES) this.particles.splice(0, this.particles.length - MAX_PARTICLES);
  }

  /**
   * 큰 폭발(바주카포 scale 1, 부머 0.75): 섬광, 불덩이, 충격파 고리, 불꽃·파편, 연기, 바닥 그을음, 화면 흔들림, 주변을 밝히는 빛.
   */
  addBlast(x: number, y: number, now: number, scale = 1): void {
    this.blasts.push({ x, y, at: now, scale });
    this.flashes.push({ x, y, at: now, dur: 450, radius: 7 * scale });
    this.scorches.push({ x, y, r: 1.1 * scale, rot: Math.random() * Math.PI });
    if (this.scorches.length > 40) this.scorches.shift();
    this.shake = { until: now + 420, dur: 420, amp: 0.28 * scale };
    for (let i = 0; i < 34 * scale; i++) {
      const a = Math.random() * Math.PI * 2;
      const v = (5 + Math.random() * 9) * scale;
      this.addParticle({
        kind: 'spark', x, y, vx: Math.cos(a) * v, vy: Math.sin(a) * v,
        life: 380 + Math.random() * 300, max: 680, size: 0.05 + Math.random() * 0.06,
        color: Math.random() < 0.5 ? '#ffd166' : '#ff7b3a', rot: 0, vr: 0,
      });
    }
    for (let i = 0; i < 10 * scale; i++) {
      const a = Math.random() * Math.PI * 2;
      const v = 2 + Math.random() * 4;
      this.addParticle({
        kind: 'debris', x, y, vx: Math.cos(a) * v, vy: Math.sin(a) * v,
        life: 700, max: 700, size: 0.07 + Math.random() * 0.07, color: '#3a3330', rot: Math.random() * 6,
        vr: (Math.random() - 0.5) * 20,
      });
    }
    for (let i = 0; i < 12 * scale; i++) {
      const a = Math.random() * Math.PI * 2;
      const v = 0.4 + Math.random() * 1.4;
      this.addParticle({
        kind: 'smoke', x: x + Math.cos(a) * 0.4, y: y + Math.sin(a) * 0.4, vx: Math.cos(a) * v, vy: Math.sin(a) * v - 0.2,
        life: 1100 + Math.random() * 600, max: 1700, size: (0.5 + Math.random() * 0.5) * scale, color: '#3b3d42',
        rot: 0, vr: 0,
      });
    }
  }

  /** 죽은 좀비 자리에 핏자국을 남긴다(마지막으로 그린 위치 기준). */
  addKill(zombieId: number): void {
    const p = this.lastZombiePos.get(zombieId);
    if (!p) return;
    this.blood.push({ x: p.x, y: p.y, r: 0.3 + Math.random() * 0.2, rot: Math.random() * Math.PI });
    if (this.blood.length > MAX_BLOOD) this.blood.shift();
    // 쓰러진 모습 그림이 있으면 시체로 잠시 남긴다
    if (this.sprites?.poses.has(`z${p.type + 1}:dead`)) {
      this.corpses.push({ x: p.x, y: p.y, a: p.a, type: p.type, at: performance.now() });
      if (this.corpses.length > MAX_CORPSES) this.corpses.shift();
    }
  }

  /** 동작 그림 찾기: 'z3:dead' 같은 키. 없으면 undefined */
  private pose(key: string, pose: PoseName): PoseFrame | undefined {
    return this.sprites?.poses.get(`${key}:${pose}`);
  }

  /** 시체: CORPSE_MS 동안 남고 마지막 1.5초에 흐려진다 */
  private drawCorpses(now: number): void {
    const ctx = this.ctx;
    this.corpses = this.corpses.filter((c) => now - c.at < CORPSE_MS);
    for (const c of this.corpses) {
      const fr = this.pose(`z${c.type + 1}`, 'dead');
      if (!fr) continue;
      const style = ZOMBIE_STYLES[c.type] ?? ZOMBIE_STYLES[0];
      const k = (ZOMBIE_TILES * style.scale) / style.span;
      ctx.save();
      ctx.globalAlpha = Math.min(1, (CORPSE_MS - (now - c.at)) / 1500) * 0.95;
      ctx.translate(c.x, c.y);
      ctx.rotate(c.a);
      if (Math.cos(c.a) < 0) ctx.scale(1, -1); // 거꾸로 눕지 않게
      ctx.drawImage(fr.img, -fr.px * k, -fr.py * k, fr.img.width * k, fr.img.height * k);
      ctx.restore();
    }
  }

  /** 부머 폭발: 바주카포보다 조금 작은 폭발 + 핏자국 */
  addExplosion(x: number, y: number, now: number): void {
    this.addBlast(x, y, now, 0.75);
    this.blood.push({ x, y, r: 0.9, rot: 0 });
  }

  /** 퍼지는 고리(비명, 소생, 바리케이드 부서짐 등) */
  addRing(x: number, y: number, now: number, color: string, radius: number): void {
    this.rings.push({ x, y, at: now, color, radius });
  }

  /** 도감용: 좀비 종류 한 마리를 작은 캔버스에 그린다(스프라이트를 아직 못 불러왔으면 불러온 뒤 그린다). */
  drawZombieIcon(canvas: HTMLCanvasElement, type: number): void {
    void this.ready.then(() => {
      const img = this.sprites!.zombies[type] ?? this.sprites!.zombies[0];
      const g = canvas.getContext('2d')!;
      g.clearRect(0, 0, canvas.width, canvas.height);
      g.save();
      g.translate(canvas.width / 2, canvas.height / 2);
      g.rotate(-Math.PI / 2); // 위를 보게(돌린 뒤에는 그림 가로가 캔버스 세로)
      g.imageSmoothingQuality = 'high';
      const k = Math.min(canvas.height / img.width, canvas.width / img.height) * 0.92;
      g.drawImage(img, (-img.width / 2) * k, (-img.height / 2) * k, img.width * k, img.height * k);
      g.restore();
    });
  }

  /** 도감·HUD용: 아이템 아이콘을 작은 캔버스에 그린다. */
  drawItemIcon(canvas: HTMLCanvasElement, type: number): void {
    const g = canvas.getContext('2d')!;
    g.clearRect(0, 0, canvas.width, canvas.height);
    const s = Math.min(canvas.width, canvas.height);
    g.save();
    g.translate(canvas.width / 2, canvas.height / 2);
    g.scale(s, s);
    drawItemShape(g, type, 0.8);
    g.restore();
  }

  clearEffects(): void {
    this.corpses = [];
    this.motions.clear();
    this.recoilAt.clear();
    this.hurtAt.clear();
    this.blasts = [];
    this.particles = [];
    this.scorches = [];
    this.flashes = [];
    this.tracers = [];
    this.blood = [];
    this.rings = [];
    this.hitAt.clear();
    this.lastZombiePos.clear();
  }

  /** 화면(CSS px) → 월드(타일) 좌표 */
  screenToWorld(cam: Camera, sx: number, sy: number): { x: number; y: number } {
    return { x: (sx - this.cssW / 2) / cam.scale + cam.x, y: (sy - this.cssH / 2) / cam.scale + cam.y };
  }

  private toScreen(cam: Camera, x: number, y: number): { x: number; y: number } {
    return { x: (x - cam.x) * cam.scale + this.cssW / 2, y: (y - cam.y) * cam.scale + this.cssH / 2 };
  }

  draw(cam: Camera, f: Frame): void {
    const ctx = this.ctx;
    const now = f.now;
    const dpr = this.canvas.width / Math.max(1, this.cssW);
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.fillStyle = COLORS.background;
    ctx.fillRect(0, 0, this.canvas.width, this.canvas.height);

    const dt = this.lastDrawAt ? Math.min(50, Math.max(0, now - this.lastDrawAt)) : 0;
    this.lastDrawAt = now;
    // 폭발 화면 흔들림: 처음 세게, 금방 잦아든다
    let shx = 0;
    let shy = 0;
    if (now < this.shake.until) {
      const k = (this.shake.until - now) / this.shake.dur;
      const amp = this.shake.amp * k * k * cam.scale * dpr;
      shx = (Math.random() * 2 - 1) * amp;
      shy = (Math.random() * 2 - 1) * amp;
    }
    // 월드 → 화면 변환: 카메라 위치가 화면 중앙에 오도록
    const s = cam.scale * dpr;
    ctx.setTransform(s, 0, 0, s, (this.cssW / 2 - cam.x * cam.scale) * dpr + shx, (this.cssH / 2 - cam.y * cam.scale) * dpr + shy);
    ctx.imageSmoothingEnabled = true;
    ctx.imageSmoothingQuality = 'high';

    if (this.mapLayer && this.map) {
      ctx.drawImage(this.mapLayer, 0, 0, this.map.w, this.map.h);
    }
    const exit = this.map && f.exitIndex >= 0 ? this.map.exits[f.exitIndex] : undefined;
    if (exit) this.drawOpenExit(exit, now);
    this.drawZones();
    this.drawPads();

    // 핏자국·그을음(바닥에 남는 그림)
    ctx.fillStyle = 'rgba(120, 20, 20, 0.55)';
    for (const b of this.blood) {
      ctx.beginPath();
      ctx.ellipse(b.x, b.y, b.r, b.r * 0.7, b.rot, 0, Math.PI * 2);
      ctx.fill();
    }
    for (const sc of this.scorches) {
      const grad = ctx.createRadialGradient(sc.x, sc.y, 0, sc.x, sc.y, sc.r);
      grad.addColorStop(0, 'rgba(10, 8, 6, 0.75)');
      grad.addColorStop(0.6, 'rgba(25, 18, 12, 0.45)');
      grad.addColorStop(1, 'rgba(25, 18, 12, 0)');
      ctx.fillStyle = grad;
      ctx.beginPath();
      ctx.ellipse(sc.x, sc.y, sc.r, sc.r * 0.85, sc.rot, 0, Math.PI * 2);
      ctx.fill();
    }

    if (f.acid?.length) this.drawAcid(f.acid, now);
    this.drawBarricades(f.barricades);
    if (f.ghost) this.drawGhost(f.ghost, now);
    for (const it of f.items) this.drawItem(it, now);
    this.drawCorpses(now);

    // 화면 밖 좀비는 건너뛴다(수백 마리일 수 있으므로).
    const halfW = this.cssW / cam.scale / 2 + 1;
    const halfH = this.cssH / cam.scale / 2 + 1;
    this.lastZombiePos.clear();
    // 할퀴기 동작: 살아 있는 사람에게 붙어 있는 좀비
    const targets = f.players.filter((p) => p.s === 'A');
    const lit = this.litTest(f, exit, now);
    // 지붕이 있는 맵: 건물 안(지붕 아래)의 것을 먼저 그리고 → 지붕 → 나머지 순서. pass 0 = 지붕 아래, 1 = 나머지
    const hsRoof = this.roofLayer ? this.heights : null;
    const isUnder = (e: { x: number; y: number; z?: number }) => hsRoof !== null && hsRoof!.isUnder(e.x, e.y, e.z ?? 0);
    const me = f.players.find((p) => p.id === f.myId);
    const meUnder = me ? isUnder(me) : false;
    for (const z of f.zombies) this.lastZombiePos.set(z.id, { x: z.x, y: z.y, a: z.a, type: z.type });
    // 쓰러진 사람 → 산 사람 → 나 순서로 그려 살아 있는 캐릭터가 위에 보이게 한다. 탈출한 사람은 맵에서 빠진다.
    const rank = (p: ViewPlayer) => (p.s === 'I' ? 0 : p.id === f.myId ? 2 : 1);
    const ordered = [...f.players].filter((p) => p.s !== 'E').sort((a, b) => rank(a) - rank(b));
    for (let pass = hsRoof ? 0 : 1; pass < 2; pass++) {
    if (pass === 1 && this.roofLayer && this.map) {
      // 내가 건물 안에 있으면 지붕을 흐리게 해서 안이 보이게, 밖에 있으면 진하게 덮는다
      this.roofAlpha += ((meUnder ? 0.16 : 0.96) - this.roofAlpha) * 0.2;
      ctx.globalAlpha = this.roofAlpha;
      ctx.drawImage(this.roofLayer, 0, 0, this.map.w, this.map.h);
      ctx.globalAlpha = 1;
    }
    for (const z of f.zombies) {
      if (hsRoof && isUnder(z) !== (pass === 0)) continue;
      if (Math.abs(z.x - cam.x) > halfW || Math.abs(z.y - cam.y) > halfH) continue;
      // 빛이 닿지 않는 곳의 좀비는 어둠에 거의 가려지므로 몸 그림 한 장만 그린다(다리·그림자·동작 생략).
      // 좀비가 수백 마리일 때 화면에 보이는 대부분이 어둠 속이라, 여기서 그리기 비용이 크게 준다.
      if (!lit(z.x, z.y)) {
        this.drawZombieDim(z);
        continue;
      }
      const reach = 0.75 * (ZOMBIE_STYLES[z.type]?.scale ?? 1) + 0.35;
      const near = targets.some((p) => Math.abs(p.x - z.x) < reach && Math.abs(p.y - z.y) < reach && Math.hypot(p.x - z.x, p.y - z.y) < reach);
      this.drawZombie(z, now - (this.hitAt.get(z.id) ?? -1e9) < HIT_FLASH_MS, now, near);
    }

    for (const p of ordered) {
      if (hsRoof && isUnder(p) !== (pass === 0)) continue;
      const color = f.colors.get(p.id) ?? 0;
      this.drawPlayer(p, p.id === f.myId, f.radius, color, f.skins.get(p.id) ?? color, now);
    }
    }

    // 스피터 침: 초록 방울
    for (let i = 0; i + 1 < f.spits.length; i += 2) {
      ctx.fillStyle = 'rgba(140, 255, 90, 0.35)';
      ctx.beginPath();
      ctx.arc(f.spits[i], f.spits[i + 1], 0.32, 0, Math.PI * 2);
      ctx.fill();
      ctx.fillStyle = '#9cff5a';
      ctx.beginPath();
      ctx.arc(f.spits[i], f.spits[i + 1], 0.17, 0, Math.PI * 2);
      ctx.fill();
    }

    this.updateParticles(dt);
    this.drawParticles();
    this.drawEffects(now);

    // 조명: 화면 전체를 어둡게 하고 사람 주변·손전등·탈출구·폭발 빛이 닿는 곳만 밝게
    this.drawLighting(cam, f, exit, dpr, shx, shy, now);

    // 여기부터 화면 좌표계(글자 크기가 확대와 무관하게 일정)
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    this.drawLabels(cam, ordered, f);
    this.drawOffscreenMarkers(cam, f, exit);
  }

  // ---------------------------------------------------------------- 월드 좌표계 그림

  /** 열린 탈출구: 초록빛으로 깜빡이며 "EXIT" 표시. 열리기 전에는 그냥 바닥처럼 보인다. */
  private drawOpenExit(e: [number, number, number, number], now: number): void {
    const ctx = this.ctx;
    const [x, y, w, h] = e;
    const pulse = 0.35 + 0.25 * Math.sin(now / 200);
    ctx.fillStyle = `rgba(60, 220, 120, ${pulse})`;
    ctx.fillRect(x, y, w, h);
    ctx.strokeStyle = 'rgba(200, 255, 220, 0.9)';
    ctx.lineWidth = 0.08;
    ctx.strokeRect(x + 0.04, y + 0.04, w - 0.08, h - 0.08);
    ctx.save();
    ctx.translate(x + w / 2, y + h / 2);
    if (h > w) ctx.rotate(-Math.PI / 2);
    ctx.font = '700 0.7px system-ui, sans-serif';
    ctx.textAlign = 'center';
    ctx.textBaseline = 'middle';
    ctx.fillStyle = '#eafff0';
    ctx.fillText('EXIT', 0, 0);
    ctx.restore();
  }

  private drawBarricades(b: number[]): void {
    const barrel = this.sprites?.barrel;
    const ctx = this.ctx;
    for (let i = 0; i + 2 < b.length; i += 3) {
      const [tx, ty, hp] = [b[i], b[i + 1], b[i + 2]];
      if (hp >= 300) {
        // 곧 무너질 다리: 빨갛게 깜빡인다(아직 지나갈 수 있다)
        ctx.fillStyle = `rgba(255, 60, 40, ${0.25 + 0.3 * Math.abs(Math.sin(performance.now() / 120))})`;
        ctx.fillRect(tx, ty, 1, 1);
        continue;
      }
      const crankHold = this.gateHolds.get(ty * (this.map?.w ?? 0) + tx);
      if (hp >= 200 && crankHold !== undefined) {
        // 꾹 누르는 장치(셔터·도개교·출구): 진행률만큼 실제로 올라간다 — 위쪽은 아직 내려와 있는 셔터, 아래쪽은 열린 틈(밝은 바닥)
        const p = hp === 200 ? 0 : Math.max(0, Math.min(1, 1 - (hp - 200) / Math.max(1, crankHold)));
        ctx.save();
        ctx.beginPath();
        ctx.rect(tx, ty, 1, 1 - p * 0.92);
        ctx.clip();
        this.drawGateTile(tx, ty, hp > 200, 'hold');
        ctx.restore();
        if (p > 0) {
          ctx.fillStyle = `rgba(255, 236, 170, ${0.18 + 0.5 * p})`;
          ctx.fillRect(tx, ty + 1 - p * 0.92, 1, p * 0.92);
          ctx.fillStyle = '#ffd24a'; // 셔터 아랫단(올라가는 선)
          ctx.fillRect(tx, ty + 1 - p * 0.92 - 0.06, 1, 0.08);
        }
        // 체인: 진행 중이면 흔들린다
        ctx.strokeStyle = 'rgba(210, 215, 225, 0.85)';
        ctx.lineWidth = 0.05;
        const sway = hp > 200 ? Math.sin(performance.now() / 90 + tx) * 0.04 : 0;
        ctx.beginPath();
        ctx.moveTo(tx + 0.5, ty);
        ctx.lineTo(tx + 0.5 + sway, ty + (1 - p * 0.92) * 0.5);
        ctx.stroke();
        continue;
      }
      if (hp >= 200) {
        this.drawGateTile(tx, ty, hp > 200, this.gateKinds.get(ty * (this.map?.w ?? 0) + tx) ?? 'hold');
        continue;
      }
      // 드럼통(위에서 본 뚜껑) + 발밑 그림자. 많이 깎이면 살짝 찌그러진 듯 기울고 어두워진다
      drawShadow(ctx, tx + 0.5, ty + 0.52, 0.42);
      if (barrel) {
        const dent = hp < 50 ? (50 - hp) / 50 : 0;
        ctx.save();
        ctx.translate(tx + 0.5, ty + 0.5);
        ctx.rotate(dent * 0.18 * Math.sin(tx * 7 + ty));
        if (dent > 0) ctx.filter = `brightness(${1 - dent * 0.35})`;
        ctx.drawImage(barrel, -0.46, -0.46, 0.92, 0.92);
        ctx.restore();
      } else {
        ctx.fillStyle = '#4a5a74';
        ctx.beginPath();
        ctx.arc(tx + 0.5, ty + 0.5, 0.45, 0, Math.PI * 2);
        ctx.fill();
      }
      // 체력 막대(깎이면 빨갛게)
      if (hp < 100) {
        ctx.fillStyle = 'rgba(0,0,0,0.6)';
        ctx.fillRect(tx + 0.1, ty + 0.82, 0.8, 0.1);
        ctx.fillStyle = hp > 50 ? '#d9b36c' : hp > 25 ? '#e08a3c' : '#e5484d';
        ctx.fillRect(tx + 0.1, ty + 0.82, 0.8 * (hp / 100), 0.1);
      }
    }
  }

  /** 좀비탈출의 구역 효과를 바닥에 그린다(종류마다 색과 무늬가 다르다) */
  private drawZones(): void {
    const zones = this.map?.zones;
    if (!zones) return;
    const ctx = this.ctx;
    const t = performance.now() / 1000;
    for (const z of zones) {
      const cx = z.x + z.w / 2;
      const cy = z.y + z.h / 2;
      switch (z.kind) {
        case 'mud': {
          ctx.fillStyle = 'rgba(74, 50, 26, 0.6)';
          ctx.fillRect(z.x, z.y, z.w, z.h);
          ctx.fillStyle = 'rgba(40, 26, 12, 0.5)';
          for (let y = z.y; y < z.y + z.h; y++) for (let x = z.x; x < z.x + z.w; x++) {
            if ((x * 7 + y * 13) % 3 === 0) ctx.fillRect(x + 0.2, y + 0.3, 0.5, 0.25);
          }
          break;
        }
        case 'wire': {
          ctx.strokeStyle = 'rgba(190, 195, 205, 0.75)';
          ctx.lineWidth = 0.05;
          ctx.beginPath();
          for (let y = z.y; y < z.y + z.h; y++) for (let x = z.x; x < z.x + z.w; x++) {
            ctx.moveTo(x + 0.1, y + 0.1);
            ctx.lineTo(x + 0.9, y + 0.9);
            ctx.moveTo(x + 0.9, y + 0.1);
            ctx.lineTo(x + 0.1, y + 0.9);
          }
          ctx.stroke();
          break;
        }
        case 'boost': {
          ctx.fillStyle = 'rgba(60, 210, 255, 0.16)';
          ctx.fillRect(z.x, z.y, z.w, z.h);
          ctx.fillStyle = `rgba(120, 235, 255, ${0.45 + 0.3 * Math.sin(t * 6)})`;
          for (let y = z.y; y < z.y + z.h; y++) for (let x = z.x; x < z.x + z.w; x++) ctx.fillRect(x + 0.35, y + 0.35, 0.3, 0.3);
          break;
        }
        case 'steam': {
          const on = Math.floor(this.roundTime / Math.max(0.5, z.a)) % 2 === 0;
          ctx.strokeStyle = 'rgba(200, 205, 215, 0.6)';
          ctx.lineWidth = 0.05;
          ctx.strokeRect(z.x + 0.08, z.y + 0.08, z.w - 0.16, z.h - 0.16);
          if (on) {
            ctx.fillStyle = `rgba(235, 240, 245, ${0.4 + 0.2 * Math.sin(t * 14)})`;
            ctx.fillRect(z.x, z.y, z.w, z.h);
          }
          break;
        }
        case 'gas': {
          ctx.fillStyle = `rgba(110, 220, 70, ${0.22 + 0.08 * Math.sin(t * 2 + z.x)})`;
          ctx.fillRect(z.x, z.y, z.w, z.h);
          break;
        }
        case 'trap': {
          ctx.strokeStyle = `rgba(255, 225, 60, ${0.6 + 0.3 * Math.sin(t * 5)})`;
          ctx.lineWidth = 0.09;
          ctx.strokeRect(z.x + 0.1, z.y + 0.1, z.w - 0.2, z.h - 0.2);
          ctx.beginPath();
          ctx.moveTo(cx + 0.15, cy - 0.5);
          ctx.lineTo(cx - 0.2, cy + 0.05);
          ctx.lineTo(cx + 0.1, cy + 0.05);
          ctx.lineTo(cx - 0.15, cy + 0.5);
          ctx.stroke();
          break;
        }
        case 'ammo':
        case 'heal': {
          const heal = z.kind === 'heal';
          ctx.fillStyle = heal ? 'rgba(240, 240, 240, 0.9)' : 'rgba(90, 100, 60, 0.95)';
          ctx.fillRect(z.x + 0.15, z.y + 0.15, z.w - 0.3, z.h - 0.3);
          ctx.fillStyle = heal ? '#e5484d' : '#e0b84a';
          if (heal) {
            ctx.fillRect(cx - 0.12, cy - 0.45, 0.24, 0.9);
            ctx.fillRect(cx - 0.45, cy - 0.12, 0.9, 0.24);
          } else {
            for (let k = -1; k <= 1; k++) ctx.fillRect(cx - 0.08 + k * 0.3, cy - 0.35, 0.16, 0.7);
          }
          break;
        }
        case 'rail': {
          // 다리 난간: 다리 둘레에 밝은 줄(여기서는 옆으로 떨어지지 않는다)
          ctx.strokeStyle = 'rgba(235, 225, 190, 0.9)';
          ctx.lineWidth = 0.09;
          ctx.strokeRect(z.x + 0.05, z.y + 0.05, z.w - 0.1, z.h - 0.1);
          break;
        }
        case 'tele': {
          ctx.strokeStyle = `rgba(200, 130, 255, ${0.6 + 0.3 * Math.sin(t * 4)})`;
          ctx.lineWidth = 0.08;
          ctx.strokeRect(z.x + 0.08, z.y + 0.08, z.w - 0.16, z.h - 0.16);
          ctx.setLineDash([0.4, 0.3]);
          ctx.beginPath();
          ctx.moveTo(cx, cy);
          ctx.lineTo(Math.floor(z.a) + 0.5, Math.floor(z.b) + 0.5);
          ctx.stroke();
          ctx.setLineDash([]);
          ctx.beginPath();
          ctx.arc(Math.floor(z.a) + 0.5, Math.floor(z.b) + 0.5, 0.4, 0, Math.PI * 2);
          ctx.stroke();
          break;
        }
      }
    }
  }

  /** 좀비탈출의 장치 발판: 바닥에 색 테두리와 빗금(노랑 = 버티면 열리는 철문, 하늘색 = 뒤를 막는 셔터, 빨강 = 무너지는 다리) */
  private drawPads(): void {
    const gates = this.map?.gates;
    if (!gates) return;
    const ctx = this.ctx;
    for (const g of gates) {
      const rgb = g.kind === 'shut' ? '80, 200, 255' : g.kind === 'collapse' ? '255, 90, 70' : '255, 200, 60';
      ctx.fillStyle = `rgba(${rgb}, 0.1)`;
      ctx.fillRect(g.tx, g.ty, g.tw, g.th);
      ctx.strokeStyle = `rgba(${rgb}, 0.75)`;
      ctx.lineWidth = 0.08;
      ctx.setLineDash([0.35, 0.25]);
      ctx.strokeRect(g.tx + 0.06, g.ty + 0.06, g.tw - 0.12, g.th - 0.12);
      ctx.setLineDash([]);
      if (g.kind && g.kind !== 'hold') {
        // 셔터·다리 자리도 옅게 표시한다(열려 있을 때는 그냥 바닥이라 어디가 막힐지 알 수 없으므로)
        ctx.strokeStyle = `rgba(${rgb}, 0.45)`;
        ctx.strokeRect(g.x + 0.05, g.y + 0.05, g.w - 0.1, g.h - 0.1);
      }
    }
  }

  /** 좀비탈출의 닫힌 철문 한 칸: 강철판 + 세로 창살 + 노란 경고 띠. 버티는 중(counting)이면 테두리가 주황으로 깜빡인다 */
  private drawGateTile(tx: number, ty: number, counting: boolean, kind = 'hold'): void {
    const ctx = this.ctx;
    if (kind === 'collapse') {
      // 무너진 다리: 검은 구덩이와 부러진 널빤지
      ctx.fillStyle = '#06080b';
      ctx.fillRect(tx, ty, 1, 1);
      ctx.fillStyle = 'rgba(120, 86, 50, 0.55)';
      ctx.fillRect(tx + 0.1, ty + 0.15 + ((tx * 7 + ty * 3) % 5) * 0.12, 0.5, 0.09);
      return;
    }
    if (kind === 'break') {
      // 부서진 상자: 잔해 더미(지나갈 수 없다)
      ctx.fillStyle = '#3a2a1a';
      ctx.fillRect(tx, ty, 1, 1);
      ctx.fillStyle = '#8a6238';
      for (let k = 0; k < 4; k++) {
        const ox = ((tx * 13 + ty * 7 + k * 5) % 7) / 10;
        const oy = ((tx * 5 + ty * 11 + k * 3) % 7) / 10;
        ctx.fillRect(tx + ox, ty + oy, 0.32, 0.12);
        ctx.fillRect(tx + oy * 0.8, ty + ox * 0.9, 0.1, 0.3);
      }
      return;
    }
    if (kind === 'ladder') {
      // 아직 안 내려온 사다리: 접힌 채 위에 걸려 있다(어둡게) + 내려올 때가 가까우면 깜빡임
      ctx.fillStyle = 'rgba(10, 12, 16, 0.82)';
      ctx.fillRect(tx, ty, 1, 1);
      ctx.strokeStyle = `rgba(255, 200, 60, ${counting ? 0.45 + 0.4 * Math.abs(Math.sin(performance.now() / 200)) : 0.35})`;
      ctx.lineWidth = 0.06;
      ctx.beginPath();
      for (let k = 0; k < 3; k++) {
        ctx.moveTo(tx + 0.2, ty + 0.25 + k * 0.25);
        ctx.lineTo(tx + 0.8, ty + 0.25 + k * 0.25);
      }
      ctx.stroke();
      return;
    }
    ctx.fillStyle = '#1d222b';
    ctx.fillRect(tx, ty, 1, 1);
    ctx.fillStyle = '#4a5463';
    for (let k = 0; k < 4; k++) ctx.fillRect(tx + 0.08 + k * 0.24, ty + 0.06, 0.12, 0.88);
    ctx.fillStyle = '#e0b020';
    ctx.fillRect(tx, ty + 0.42, 1, 0.16);
    ctx.fillStyle = '#1d222b';
    for (let k = 0; k < 4; k++) ctx.fillRect(tx + 0.06 + k * 0.25, ty + 0.42, 0.1, 0.16);
    const pulse = counting ? 0.55 + 0.45 * Math.sin(performance.now() / 140) : 0.5;
    ctx.strokeStyle = counting ? `rgba(255, 150, 40, ${pulse})` : 'rgba(150, 165, 185, 0.7)';
    ctx.lineWidth = 0.06;
    ctx.strokeRect(tx + 0.03, ty + 0.03, 0.94, 0.94);
  }

  /** 설치 모드의 미리보기 바리케이드: 반투명 상자 + 초록(세울 수 있음)/빨강(없음) 테두리가 숨 쉬듯 깜빡인다 */
  private drawGhost(gh: { tx: number; ty: number; ok: boolean }, now: number): void {
    const ctx = this.ctx;
    const barrel = this.sprites?.barrel;
    const pulse = 0.55 + 0.25 * Math.sin(now / 160);
    ctx.save();
    ctx.globalAlpha = 0.5;
    if (barrel) ctx.drawImage(barrel, gh.tx + 0.04, gh.ty + 0.04, 0.92, 0.92);
    ctx.globalAlpha = 1;
    ctx.fillStyle = gh.ok ? `rgba(89, 214, 138, ${0.25 * pulse})` : `rgba(229, 72, 77, ${0.3 * pulse})`;
    ctx.fillRect(gh.tx, gh.ty, 1, 1);
    ctx.strokeStyle = gh.ok ? `rgba(120, 255, 170, ${pulse})` : `rgba(255, 90, 90, ${pulse})`;
    ctx.lineWidth = 0.07;
    ctx.setLineDash([0.18, 0.1]);
    ctx.strokeRect(gh.tx + 0.04, gh.ty + 0.04, 0.92, 0.92);
    ctx.restore();
  }

  private drawItem(it: ViewItem, now: number): void {
    const ctx = this.ctx;
    const bob = Math.sin(now / 300 + it.id) * 0.05;
    // 바닥에 빛나는 원(눈에 띄게)
    const style = ITEM_STYLES[it.type] ?? ITEM_STYLES[0];
    ctx.fillStyle = withAlpha(style.color, 0.18 + 0.1 * Math.sin(now / 250 + it.id));
    ctx.beginPath();
    ctx.arc(it.x, it.y, 0.45, 0, Math.PI * 2);
    ctx.fill();
    ctx.save();
    ctx.translate(it.x, it.y + bob);
    drawItemShape(ctx, it.type, 0.55);
    ctx.restore();
  }

  /**
   * 걸음 상태 갱신: 지난 프레임 위치와 비교해 움직인 거리만큼 걸음 위상을 늘리고 속도를 부드럽게 잰다.
   * 화면 밖에 있다 돌아오거나 순간이동하면(한 프레임에 0.6타일 넘게) 걸음으로 치지 않는다.
   */
  private motionOf(key: string, x: number, y: number, now: number): Motion {
    let mo = this.motions.get(key);
    if (!mo) {
      mo = { x, y, phase: Math.random() * Math.PI * 2, speed: 0, dir: 0, at: now, flip: 1 };
      this.motions.set(key, mo);
      return mo;
    }
    const dt = Math.max(1, now - mo.at) / 1000;
    const dx = x - mo.x;
    const dy = y - mo.y;
    const dist = Math.hypot(dx, dy);
    if (dt > 0.25 || dist > 0.6) {
      mo.speed = 0;
    } else {
      mo.phase += (dist / STRIDE_TILES) * Math.PI * 2;
      const v = dist / dt;
      mo.speed += (v - mo.speed) * Math.min(1, dt * 10);
      if (dist > 1e-4) mo.dir = Math.atan2(dy, dx);
    }
    mo.x = x;
    mo.y = y;
    mo.at = now;
    // 사라진 좀비·플레이어의 기록은 가끔 한꺼번에 지운다
    if (now - this.motionSweepAt > 2000) {
      this.motionSweepAt = now;
      for (const [k2, m2] of this.motions) if (now - m2.at > 1500) this.motions.delete(k2);
    }
    return mo;
  }

  /**
   * "이 자리에 빛이 닿는가"를 알려 주는 함수를 만든다(drawLighting과 같은 빛: 사람 주변·손전등·열린 탈출구·폭발 빛·쓰러진 사람).
   * 빛의 가장자리에서 좀비가 갑자기 바뀌어 보이지 않게 좀비 한 마리 크기(0.8타일)만큼 넉넉하게 본다.
   */
  private litTest(f: Frame, exit: [number, number, number, number] | undefined, now: number): (x: number, y: number) => boolean {
    const light = LIGHT_BY_DIFFICULTY[f.difficulty ?? 'NORMAL'] ?? LIGHT_BY_DIFFICULTY.NORMAL;
    const M = 0.8;
    const circles: number[] = []; // [x, y, 반지름², ...]
    const cones: number[] = []; // [x, y, 각도, ...]
    for (const p of f.players) {
      if (p.s === 'A' || p.s === 'D') {
        circles.push(p.x, p.y, (light.around + M) ** 2);
        cones.push(p.x, p.y, p.a);
      } else if (p.s === 'I') {
        circles.push(p.x, p.y, (1.6 + M) ** 2);
      }
    }
    if (exit) circles.push(exit[0] + exit[2] / 2, exit[1] + exit[3] / 2, (4.5 + M) ** 2);
    for (const fl of this.flashes) if (now - fl.at < fl.dur) circles.push(fl.x, fl.y, (fl.radius + M) ** 2);
    const len2 = (light.cone + M) ** 2;
    const spread = light.spread;
    return (x, y) => {
      for (let i = 0; i < circles.length; i += 3) {
        const dx = x - circles[i];
        const dy = y - circles[i + 1];
        if (dx * dx + dy * dy < circles[i + 2]) return true;
      }
      for (let i = 0; i < cones.length; i += 3) {
        const dx = x - cones[i];
        const dy = y - cones[i + 1];
        const d2 = dx * dx + dy * dy;
        if (d2 > len2) continue;
        let diff = Math.atan2(dy, dx) - cones[i + 2];
        diff = Math.abs(Math.atan2(Math.sin(diff), Math.cos(diff)));
        if (diff < spread + M / Math.sqrt(d2 + 1e-6)) return true;
      }
      return false;
    };
  }

  /** 어둠 속 좀비: 몸 그림 한 장만(어둠 레이어에 덮여 윤곽만 희미하게 보인다) */
  private drawZombieDim(z: ViewZombie): void {
    const style = ZOMBIE_STYLES[z.type] ?? ZOMBIE_STYLES[0];
    const fr = this.pose(`z${z.type + 1}`, 'idle');
    const img = fr?.img ?? this.sprites?.zombies[z.type] ?? this.sprites?.zombies[0];
    if (!img) return;
    const k = (ZOMBIE_TILES * style.scale) / style.span;
    const cos = Math.cos(z.a) * k;
    const sin = Math.sin(z.a) * k;
    const flip = Math.cos(z.a) < 0 ? -1 : 1; // 왼쪽을 볼 때는 뒤집어 거꾸로 서지 않게
    const ctx = this.ctx;
    ctx.save();
    ctx.globalAlpha = this.cloakAlpha(z);
    ctx.transform(cos, sin, -sin * flip, cos * flip, z.x, z.y);
    ctx.drawImage(img, -(fr?.px ?? style.px), -(fr?.py ?? style.py));
    ctx.restore();
  }

  /** 좀비 상태 표시(몸 아래에 깐다). 돌진 준비는 3초 동안 점점 강해지는 경고와 돌진할 방향 */
  private drawZombieStatus(z: ViewZombie, scale: number, now: number): void {
    const ctx = this.ctx;
    if (z.f & 1) {
      // 달리기: 뒤로 흩날리는 속도선
      ctx.strokeStyle = 'rgba(255, 210, 90, 0.55)';
      ctx.lineWidth = 0.05;
      ctx.lineCap = 'round';
      const bx = -Math.cos(z.a);
      const by = -Math.sin(z.a);
      ctx.beginPath();
      for (const side of [-0.22, 0, 0.22]) {
        const ox = -by * side * scale;
        const oy = bx * side * scale;
        const len = 0.35 + 0.15 * Math.sin(now / 60 + side * 9);
        ctx.moveTo(z.x + bx * 0.4 * scale + ox, z.y + by * 0.4 * scale + oy);
        ctx.lineTo(z.x + bx * (0.4 + len) * scale + ox, z.y + by * (0.4 + len) * scale + oy);
      }
      ctx.stroke();
    }
    if (z.f & 2) {
      if (!this.chargeSeen.has(z.id)) this.chargeSeen.set(z.id, now);
      const k = Math.min(1, (now - this.chargeSeen.get(z.id)!) / 3000); // 0 → 1 (3초)
      const pulse = 0.5 + 0.5 * Math.sin(now / (90 - 60 * k));
      ctx.strokeStyle = `rgba(255, ${Math.round(200 - 170 * k)}, 60, ${0.35 + 0.55 * k * pulse})`;
      ctx.lineWidth = 0.05 + 0.08 * k;
      ctx.beginPath();
      ctx.arc(z.x, z.y, (0.75 - 0.2 * k) * scale, 0, Math.PI * 2);
      ctx.stroke();
      // 돌진할 방향: 점점 길어지는 붉은 띠
      const len = 1.5 + 5.5 * k;
      ctx.fillStyle = `rgba(255, 40, 40, ${0.08 + 0.22 * k})`;
      ctx.save();
      ctx.translate(z.x, z.y);
      ctx.rotate(z.a);
      ctx.fillRect(0.3, -0.3 * scale, len, 0.6 * scale);
      ctx.restore();
    } else {
      this.chargeSeen.delete(z.id);
    }
    if (z.f & 8) {
      // 방어(탱커): 회색 막
      ctx.fillStyle = 'rgba(190, 200, 215, 0.22)';
      ctx.strokeStyle = `rgba(215, 225, 240, ${0.55 + 0.2 * Math.sin(now / 160)})`;
      ctx.lineWidth = 0.06;
      ctx.beginPath();
      ctx.arc(z.x, z.y, 0.62 * scale, 0, Math.PI * 2);
      ctx.fill();
      ctx.stroke();
    }
    if (z.f & 16) {
      // 비명: 밖으로 퍼지는 고리 두 개
      ctx.lineWidth = 0.07;
      for (const off of [0, 0.5]) {
        const p = (now / 600 + off) % 1;
        ctx.strokeStyle = `rgba(190, 120, 255, ${0.7 * (1 - p)})`;
        ctx.beginPath();
        ctx.arc(z.x, z.y, (0.5 + p * 3.5) * scale, 0, Math.PI * 2);
        ctx.stroke();
      }
    }
  }

  /** 산성액 웅덩이: 초록으로 일렁이고, 남은 시간이 1.5초 아래면 흐려진다(반지름 1.3) */
  private drawAcid(acid: number[], now: number): void {
    const ctx = this.ctx;
    for (let i = 0; i + 2 < acid.length; i += 3) {
      const x = acid[i];
      const y = acid[i + 1];
      const alpha = Math.max(0, Math.min(1, acid[i + 2] / 1.5));
      if (alpha <= 0) continue;
      const wob = Math.sin(now / 350 + x * 3 + y * 5) * 0.06;
      const r = ACID_RADIUS * (1 + wob);
      ctx.save();
      ctx.globalAlpha = alpha;
      const grad = ctx.createRadialGradient(x, y, 0, x, y, r);
      grad.addColorStop(0, 'rgba(170, 255, 70, 0.75)');
      grad.addColorStop(0.65, 'rgba(110, 210, 40, 0.55)');
      grad.addColorStop(1, 'rgba(60, 140, 20, 0)');
      ctx.fillStyle = grad;
      ctx.beginPath();
      ctx.ellipse(x, y, r, r * 0.88, (x + y) % 3, 0, Math.PI * 2);
      ctx.fill();
      // 거품: 위치를 시간에 따라 바꿔 가며 몇 개
      ctx.fillStyle = 'rgba(220, 255, 160, 0.7)';
      for (let b = 0; b < 4; b++) {
        const ph = (now / 900 + b * 0.37 + x) % 1;
        const ang = b * 1.7 + x;
        const d = r * 0.55 * ((b * 0.29 + y) % 1);
        ctx.globalAlpha = alpha * (1 - ph);
        ctx.beginPath();
        ctx.arc(x + Math.cos(ang) * d, y + Math.sin(ang) * d, 0.05 + 0.07 * ph, 0, Math.PI * 2);
        ctx.fill();
      }
      ctx.restore();
    }
  }

  private drawZombie(z: ViewZombie, flash: boolean, now: number, near = false): void {
    const img = this.sprites?.zombies[z.type] ?? this.sprites?.zombies[0];
    if (!img) return;
    const ctx = this.ctx;
    const style = ZOMBIE_STYLES[z.type] ?? ZOMBIE_STYLES[0];
    // 상태 표시(docs/stage-spec.md 3장): 1 달리기(러너), 2 돌진 준비, 4 돌진 중, 8 방어(탱커), 16 비명, 32 반투명(원피스)
    ctx.save();
    ctx.globalAlpha = this.cloakAlpha(z);
    this.drawZombieStatus(z, style.scale, now);
    if (z.f & 4) {
      ctx.fillStyle = 'rgba(255, 120, 60, 0.25)';
      for (let k = 1; k <= 3; k++) {
        ctx.beginPath();
        ctx.arc(z.x - Math.cos(z.a) * 0.3 * k, z.y - Math.sin(z.a) * 0.3 * k, 0.35 - k * 0.07, 0, Math.PI * 2);
        ctx.fill();
      }
    }
    // 발밑 그림자
    // 높이: 그림자는 발밑 바닥에 남고, 몸은 높이만큼 크게·뛴 만큼 위로 그려 뛰는 것이 보이게 한다
    const zh = this.heightOf(z);
    const zlift = zh.lift;
    const zair = Math.min(1, zh.air);
    drawShadow(ctx, z.x, z.y, 0.34 * style.scale * (1 + LIFT_SCALE * zh.ground) * (1 - 0.3 * zair), (0.45 + 0.2 * zh.ground) * (1 - 0.45 * zair));
    const mo = this.motionOf('z' + z.id, z.x, z.y, now);
    const walk = Math.min(1, mo.speed / 1.2);
    // 돌진 준비 중에는 떨린다
    const shake = z.f & 2 ? Math.sin(now / 25) * 0.04 : 0;
    // 맞으면 뒤로 움찔(맞은 순간 크게, 금방 돌아옴)하고 고개가 젖혀지듯 살짝 돈다
    const hitK = Math.max(0, 1 - (now - (this.hitAt.get(z.id) ?? -1e9)) / HURT_MS);
    const knock = -0.14 * hitK * hitK;
    // 비틀거림: 걸음에 맞춰 몸이 좌우로 기우뚱, 앞뒤로 출렁
    const sway = Math.sin(mo.phase) * 0.12 * walk + Math.sin(now / 900 + z.id) * 0.03;
    const lurch = Math.sin(mo.phase * 2) * 0.03 * walk;
    const k = (ZOMBIE_TILES * style.scale) / style.span;
    // 동작 그림 고르기: 맞음 > 할퀴기(가만히와 번갈아) > 걷기(가만히와 번갈아) > 가만히. 그림이 없으면 기본 그림
    const key = `z${z.type + 1}`;
    const want: PoseName =
      hitK > 0.35 ? 'hurt' : near ? (Math.floor(now / 200 + z.id) % 2 ? 'attack' : 'idle') : walk > 0.3 && Math.sin(mo.phase) > 0 ? 'move' : 'idle';
    const fr = this.pose(key, want) ?? this.pose(key, 'idle');
    ctx.save();
    ctx.translate(z.x + shake, z.y - zh.air * JUMP_RISE);
    if (zlift > 0) ctx.scale(1 + LIFT_SCALE * zlift, 1 + LIFT_SCALE * zlift); // 높이 있으면 가까이 있는 것처럼 조금 크게
    ctx.rotate(z.a);
    const zflip = updateFlip(mo, z.a);
    if (zflip < 0) ctx.scale(1, -1); // 왼쪽을 볼 때는 좌우로 뒤집어 거꾸로 서지 않게
    ctx.translate(knock + lurch, 0);
    if (style.upper) {
      // 다리: 미리 그려 둔 그림 한 장(zombieLegs)
      const sz = style.scale;
      ctx.drawImage(zombieLegs(z.type, style, mo.phase, Math.min(1, mo.speed / 0.9)), -LEG_BACK * sz, (-LEG_H / 2) * sz, LEG_W * sz, LEG_H * sz);
    }
    ctx.rotate(sway + 0.25 * hitK * Math.sin(z.id));
    // 번쩍임은 미리 만들어 둔 밝은 그림으로(필터를 프레임마다 걸지 않는다)
    if (fr) ctx.drawImage(flash ? flashSprite(fr.img) : fr.img, -fr.px * k, -fr.py * k, fr.img.width * k, fr.img.height * k);
    else ctx.drawImage(flash ? flashSprite(img) : img, -style.px * k, -style.py * k, img.width * k, img.height * k);
    ctx.restore();
    ctx.restore();
  }

  /**
   * 원피스 좀비의 반투명(상태 비트 32): 아예 사라지지는 않고 윤곽만 희미하게 남는다.
   * 켜지고 꺼질 때 0.3초쯤에 걸쳐 서서히 바뀐다(한 프레임에 한 번만 부른다).
   */
  private cloakAlpha(z: ViewZombie): number {
    const on = (z.f & 32) !== 0;
    let k = this.cloak.get(z.id) ?? 0;
    if (!on && k <= 0) return 1;
    k = Math.max(0, Math.min(1, k + (on ? 0.07 : -0.07)));
    if (k <= 0) this.cloak.delete(z.id);
    else this.cloak.set(z.id, k);
    return 1 - (1 - CLOAK_ALPHA) * k;
  }

  private drawPlayer(p: ViewPlayer, isMe: boolean, r: number, color: number, skin: number, now: number): void {
    const ctx = this.ctx;
    skin = spriteSkin(skin);
    const img = this.sprites?.players[skin];
    const c = playerColor(color);
    if (p.s !== 'I') {
      // 발밑에 플레이어 색 원(나는 조금 더 굵게)
      ctx.strokeStyle = withAlpha(c, isMe ? 0.95 : 0.7);
      ctx.lineWidth = isMe ? 0.07 : 0.05;
      ctx.beginPath();
      ctx.arc(p.x, p.y, r + 0.12, 0, Math.PI * 2);
      ctx.stroke();
    } else {
      // 쓰러진 사람: 색 고리 + 소생 진행(시계 방향으로 차오름)
      const pulse = 0.5 + 0.3 * Math.sin(now / 250);
      ctx.strokeStyle = withAlpha(c, pulse);
      ctx.lineWidth = 0.06;
      ctx.beginPath();
      ctx.arc(p.x, p.y, 0.75, 0, Math.PI * 2);
      ctx.stroke();
      if (p.rv > 0) {
        ctx.strokeStyle = '#7dffa8';
        ctx.lineWidth = 0.14;
        ctx.beginPath();
        ctx.arc(p.x, p.y, 0.75, -Math.PI / 2, -Math.PI / 2 + (Math.PI * 2 * p.rv) / 100);
        ctx.stroke();
      }
    }
    if (!img) return;
    const ph = this.heightOf(p);
    const plift = ph.lift;
    const pair = Math.min(1, ph.air);
    if (p.s !== 'I') drawShadow(ctx, p.x, p.y, 0.36 * (1 + LIFT_SCALE * ph.ground) * (1 - 0.3 * pair), (0.45 + 0.2 * ph.ground) * (1 - 0.45 * pair));
    // 쓰러진 사람: 쓰러진 모습 그림이 있으면 그걸 또렷하게, 없으면 기본 그림을 흐리고 회색으로
    const downFrame = p.s === 'I' ? this.pose(`s${skin + 1}`, 'dead') : undefined;
    ctx.globalAlpha = p.s === 'A' ? 1 : downFrame ? 0.9 : 0.55;
    if (p.s === 'I') ctx.filter = downFrame ? 'saturate(0.6) brightness(0.85)' : 'grayscale(1) brightness(0.7)';
    // 생존자 그림: 몸 중심(px, py)이 캐릭터 위치에 오게 돌려 그린다
    const m = SURVIVOR_META[skin];
    const k = 1 / SURVIVOR_PX_PER_TILE;
    const mo = this.motionOf('p' + p.id, p.x, p.y, now);
    const alive = p.s !== 'I';
    const walk = alive ? Math.min(1, mo.speed / 2) : 0;
    // 사격 반동: 쏜 순간 몸이 뒤로, 총은 조금 더 뒤로 튄다
    const rec = Math.max(0, 1 - (now - (this.recoilAt.get(p.id) ?? -1e9)) / RECOIL_MS);
    const recoil = rec * rec;
    // 맞으면 뒤로 움찔하고 붉게 번쩍인다
    const hurt = Math.max(0, 1 - (now - (this.hurtAt.get(p.id) ?? -1e9)) / HURT_MS);
    // 걸음: 어깨가 걸음에 맞춰 살짝 좌우로 돌고, 서 있을 때는 숨 쉬듯 아주 조금 커졌다 작아진다
    const sway = Math.sin(mo.phase) * 0.07 * walk;
    const breathe = alive ? 1 + (1 - walk) * 0.012 * Math.sin(now / 520 + p.id) : 1;
    ctx.save();
    ctx.translate(p.x, p.y - ph.air * JUMP_RISE);
    if (plift > 0) ctx.scale(1 + LIFT_SCALE * plift, 1 + LIFT_SCALE * plift); // 높이 있으면 조금 크게(뛰면 더)
    ctx.rotate(p.a);
    const pflip = updateFlip(mo, p.a);
    if (pflip < 0) ctx.scale(1, -1); // 왼쪽을 겨눌 때는 좌우로 뒤집어 머리가 거꾸로 서지 않게
    ctx.translate(-0.05 * recoil - 0.12 * hurt * hurt + Math.sin(mo.phase * 2) * 0.015 * walk, 0);
    if (m.upper && alive) drawLegs(ctx, mo, p.a, m.legs, 1, 1, pflip);
    ctx.rotate(sway);
    ctx.scale(breathe, breathe);
    if (hurt > 0 && alive) ctx.filter = `sepia(${hurt}) saturate(${1 + 4 * hurt}) hue-rotate(${-40 * hurt}deg) brightness(${1 + 0.25 * hurt})`;
    // 동작 그림 고르기: 쓰러지면 쓰러짐, 맞으면 피격, 그 밖에는 늘 총을 겨눈 사격 자세(기본 모습).
    // 사격 그림이 없으면 기본 그림(s1.png 등)을 쓴다. 걷기·사격 반동은 다리·흔들림·총 반동 코드로 표현한다.
    const key = `s${skin + 1}`;
    const want: PoseName = !alive ? 'dead' : hurt > 0.35 ? 'hurt' : 'shoot';
    const fr = this.pose(key, want) ?? (alive ? (this.pose(key, 'shoot') ?? this.pose(key, 'idle')) : undefined);
    const f0 = fr ?? { img, px: m.px, py: m.py, hx: m.hx, hy: m.hy };
    ctx.drawImage(f0.img, -f0.px * k, -f0.py * k, f0.img.width * k, f0.img.height * k);
    if (alive) ctx.filter = 'none';
    // 손에 든 총: 총마다 모양이 다르다(그림 위에 코드로 덧그림). drawGun의 손 자리(0.25, 0.18)를 그림의 두 손 가운데로 옮긴다
    if (alive) {
      ctx.translate((f0.hx - f0.px) * k - 0.25 - 0.06 * recoil, (f0.hy - f0.py) * k - 0.18);
      ctx.rotate(-0.12 * recoil); // 총구가 살짝 들린다
      drawGun(ctx, gunLook(p.g as GunId));
    }
    ctx.restore();
    ctx.filter = 'none';
    ctx.globalAlpha = 1;
  }

  private drawEffects(now: number): void {
    const ctx = this.ctx;
    // 탄 궤적: 쏜 지점에서 맞은 곳(또는 벽·사거리 끝)까지 짧게 번쩍인다.
    this.tracers = this.tracers.filter((t) => now - t.at < TRACER_MS);
    ctx.lineCap = 'round';
    ctx.save();
    ctx.globalCompositeOperation = 'lighter'; // 빛나는 것들은 더해서 밝게
    for (const t of this.tracers) {
      const k = 1 - (now - t.at) / TRACER_MS;
      const len = Math.hypot(t.x2 - t.x1, t.y2 - t.y1) || 1;
      const dx = (t.x2 - t.x1) / len;
      const dy = (t.y2 - t.y1) / len;
      // 탄 궤적: 바깥 번짐 + 밝은 심
      ctx.strokeStyle = `rgba(255, 170, 60, ${0.35 * k})`;
      ctx.lineWidth = 0.16;
      ctx.beginPath();
      ctx.moveTo(t.x1 + dx * 0.5, t.y1 + dy * 0.5);
      ctx.lineTo(t.x2, t.y2);
      ctx.stroke();
      ctx.strokeStyle = `rgba(255, 245, 210, ${0.95 * k})`;
      ctx.lineWidth = 0.05;
      ctx.stroke();
      // 총구 화염: 별 모양 + 둥근 빛
      const mx = t.x1 + dx * 0.62;
      const my = t.y1 + dy * 0.62;
      const glow = ctx.createRadialGradient(mx, my, 0, mx, my, 0.55 * k + 0.1);
      glow.addColorStop(0, `rgba(255, 250, 220, ${k})`);
      glow.addColorStop(0.4, `rgba(255, 190, 70, ${0.8 * k})`);
      glow.addColorStop(1, 'rgba(255, 120, 30, 0)');
      ctx.fillStyle = glow;
      ctx.beginPath();
      ctx.arc(mx, my, 0.55 * k + 0.1, 0, Math.PI * 2);
      ctx.fill();
      ctx.fillStyle = `rgba(255, 230, 150, ${k})`;
      ctx.beginPath();
      for (let i = 0; i < 8; i++) {
        const a = Math.atan2(dy, dx) + (i * Math.PI) / 4;
        const r = (i % 2 === 0 ? 0.42 : 0.14) * (0.6 + 0.4 * k) * (i === 0 ? 1.5 : 1);
        ctx.lineTo(mx + Math.cos(a) * r, my + Math.sin(a) * r);
      }
      ctx.closePath();
      ctx.fill();
    }
    // 폭발: 섬광 → 불덩이 → 충격파 고리
    this.blasts = this.blasts.filter((b) => now - b.at < 800);
    for (const b of this.blasts) {
      const t = now - b.at;
      if (t < 120) {
        ctx.fillStyle = `rgba(255, 250, 225, ${1 - t / 120})`;
        ctx.beginPath();
        ctx.arc(b.x, b.y, 3.2 * b.scale, 0, Math.PI * 2);
        ctx.fill();
      }
      if (t < 600) {
        const k = t / 600;
        const r = b.scale * (0.6 + 2.1 * (1 - (1 - k) * (1 - k)));
        const fire = ctx.createRadialGradient(b.x, b.y, 0, b.x, b.y, r);
        fire.addColorStop(0, `rgba(255, 255, 230, ${1 - k})`);
        fire.addColorStop(0.25, `rgba(255, 210, 90, ${0.95 * (1 - k)})`);
        fire.addColorStop(0.6, `rgba(255, 110, 30, ${0.75 * (1 - k)})`);
        fire.addColorStop(1, 'rgba(160, 30, 10, 0)');
        ctx.fillStyle = fire;
        ctx.beginPath();
        ctx.arc(b.x, b.y, r, 0, Math.PI * 2);
        ctx.fill();
      }
      if (t < 750) {
        const k = t / 750;
        ctx.strokeStyle = `rgba(255, 225, 170, ${0.85 * (1 - k)})`;
        ctx.lineWidth = 0.28 * (1 - k) + 0.03;
        ctx.beginPath();
        ctx.arc(b.x, b.y, b.scale * (0.5 + 3.3 * (1 - (1 - k) * (1 - k))), 0, Math.PI * 2);
        ctx.stroke();
      }
    }
    ctx.restore();
    for (const [id, at] of this.hitAt) if (now - at > HIT_FLASH_MS) this.hitAt.delete(id);

    // 퍼지는 고리: 0.6초
    this.rings = this.rings.filter((r) => now - r.at < 600);
    for (const r of this.rings) {
      const k = (now - r.at) / 600;
      ctx.strokeStyle = withAlpha(r.color, 0.9 * (1 - k));
      ctx.lineWidth = 0.12 * (1 - k) + 0.03;
      ctx.beginPath();
      ctx.arc(r.x, r.y, 0.3 + r.radius * k, 0, Math.PI * 2);
      ctx.stroke();
    }
  }

  private updateParticles(dt: number): void {
    const sec = dt / 1000;
    for (const pt of this.particles) {
      pt.life -= dt;
      pt.x += pt.vx * sec;
      pt.y += pt.vy * sec;
      pt.rot += pt.vr * sec;
      // 종류별로 느려지는 정도가 다르다(연기는 천천히 퍼지고, 탄피·파편은 바닥에서 금방 멈춘다)
      const drag = pt.kind === 'smoke' ? 0.9 : pt.kind === 'spark' ? 0.86 : 0.8;
      const f = Math.pow(drag, dt / 16);
      pt.vx *= f;
      pt.vy *= f;
      if (pt.kind === 'smoke') pt.size += 0.6 * sec;
    }
    this.particles = this.particles.filter((pt) => pt.life > 0);
  }

  private drawParticles(): void {
    const ctx = this.ctx;
    for (const pt of this.particles) {
      const k = Math.max(0, pt.life / pt.max);
      if (pt.kind === 'smoke') {
        ctx.fillStyle = withAlpha(pt.color, 0.45 * k);
        ctx.beginPath();
        ctx.arc(pt.x, pt.y, pt.size, 0, Math.PI * 2);
        ctx.fill();
      } else if (pt.kind === 'casing' || pt.kind === 'debris') {
        ctx.save();
        ctx.translate(pt.x, pt.y);
        ctx.rotate(pt.rot);
        ctx.globalAlpha = Math.min(1, k * 2);
        ctx.fillStyle = pt.color;
        ctx.fillRect(-pt.size, -pt.size / 2, pt.size * 2, pt.size);
        ctx.restore();
      } else if (pt.kind === 'blood') {
        ctx.fillStyle = withAlpha(pt.color, 0.9 * k);
        ctx.beginPath();
        ctx.arc(pt.x, pt.y, pt.size, 0, Math.PI * 2);
        ctx.fill();
      } else {
        // 불꽃: 움직이는 방향으로 늘어난 빛줄기
        ctx.save();
        ctx.globalCompositeOperation = 'lighter';
        ctx.strokeStyle = withAlpha(pt.color, k);
        ctx.lineWidth = pt.size;
        ctx.lineCap = 'round';
        ctx.beginPath();
        ctx.moveTo(pt.x, pt.y);
        ctx.lineTo(pt.x - pt.vx * 0.03, pt.y - pt.vy * 0.03);
        ctx.stroke();
        ctx.restore();
      }
    }
  }

  /**
   * 조명 층: 화면 크기 캔버스를 어둡게 칠하고, 빛이 닿는 곳(살아 있는 사람 주변, 바라보는 쪽 손전등 부채꼴,
   * 열린 탈출구, 총구 화염·폭발)만 지운 뒤 화면 위에 덮는다. 표지 그림처럼 어두운 창고에 빛 웅덩이가 생긴다.
   */
  private drawLighting(cam: Camera, f: Frame, exit: [number, number, number, number] | undefined, dpr: number, shx: number, shy: number, now: number): void {
    // 조명 층은 부드러운 번짐뿐이라 절반 해상도로 그려 늘려 덮는다(칠할 픽셀이 1/4)
    const LS = 0.5;
    const W = Math.ceil(this.canvas.width * LS);
    const H = Math.ceil(this.canvas.height * LS);
    if (W === 0 || H === 0) return;
    const L = this.lightLayer;
    if (L.width !== W || L.height !== H) {
      L.width = W;
      L.height = H;
    }
    const g = L.getContext('2d')!;
    const unit = cam.scale * dpr * LS;
    const px = (x: number) => (x - cam.x) * unit + ((this.cssW / 2) * dpr + shx) * LS;
    const py = (y: number) => (y - cam.y) * unit + ((this.cssH / 2) * dpr + shy) * LS;
    g.globalCompositeOperation = 'source-over';
    g.clearRect(0, 0, W, H);
    const light = LIGHT_BY_DIFFICULTY[f.difficulty ?? 'NORMAL'] ?? LIGHT_BY_DIFFICULTY.NORMAL;
    g.fillStyle = `rgba(3, 4, 8, ${light.dark})`;
    g.fillRect(0, 0, W, H);
    g.globalCompositeOperation = 'destination-out';
    const hole = (x: number, y: number, r: number, strength: number) => {
      const grad = g.createRadialGradient(px(x), py(y), 0, px(x), py(y), r * unit);
      grad.addColorStop(0, `rgba(0,0,0,${strength})`);
      grad.addColorStop(0.55, `rgba(0,0,0,${strength * 0.75})`);
      grad.addColorStop(1, 'rgba(0,0,0,0)');
      g.fillStyle = grad;
      g.beginPath();
      g.arc(px(x), py(y), r * unit, 0, Math.PI * 2);
      g.fill();
    };
    for (const p of f.players) {
      if (p.s !== 'A' && p.s !== 'D') continue;
      hole(p.x, p.y, light.around, 1);
      // 손전등: 바라보는 쪽으로 길게 뻗는 부채꼴(난이도가 오를수록 짧고 좁다)
      const len = light.cone * unit;
      const spread = light.spread;
      const cone = g.createRadialGradient(px(p.x), py(p.y), unit * 0.5, px(p.x), py(p.y), len);
      cone.addColorStop(0, 'rgba(0,0,0,1)');
      cone.addColorStop(0.75, 'rgba(0,0,0,0.85)');
      cone.addColorStop(1, 'rgba(0,0,0,0)');
      g.fillStyle = cone;
      g.beginPath();
      g.moveTo(px(p.x), py(p.y));
      g.arc(px(p.x), py(p.y), len, p.a - spread, p.a + spread);
      g.closePath();
      g.fill();
    }
    if (exit) hole(exit[0] + exit[2] / 2, exit[1] + exit[3] / 2, 4.5, 0.9);
    this.flashes = this.flashes.filter((fl) => now - fl.at < fl.dur);
    for (const fl of this.flashes) hole(fl.x, fl.y, fl.radius, 1 - (now - fl.at) / fl.dur);
    // 쓰러진 사람도 살짝 보이게
    for (const p of f.players) if (p.s === 'I') hole(p.x, p.y, 1.6, 0.6);
    // 산성액은 어둠 속에서도 희미하게 빛나 밟지 않게 보인다
    const acid = f.acid ?? [];
    for (let i = 0; i + 2 < acid.length; i += 3) hole(acid[i], acid[i + 1], ACID_RADIUS * 1.2, 0.45 * Math.min(1, acid[i + 2] / 1.5));
    this.ctx.save();
    this.ctx.setTransform(1, 0, 0, 1, 0, 0);
    this.ctx.drawImage(L, 0, 0, this.canvas.width, this.canvas.height);
    this.ctx.restore();
  }

  // ---------------------------------------------------------------- 화면 좌표계 그림

  private drawLabels(cam: Camera, ordered: ViewPlayer[], f: Frame): void {
    const ctx = this.ctx;
    ctx.font = '600 12px system-ui, sans-serif';
    ctx.textAlign = 'center';
    ctx.textBaseline = 'alphabetic';
    ctx.lineWidth = 3;
    ctx.strokeStyle = 'rgba(0,0,0,0.75)';
    for (const p of ordered) {
      const sp = this.toScreen(cam, p.x, p.y - SPRITE_TILES / 2);
      const sx = sp.x;
      const sy = sp.y - 10;
      const label = f.names.get(p.id) ?? `#${p.id}`;
      ctx.globalAlpha = p.s === 'A' ? 1 : 0.75;
      ctx.strokeText(label, sx, sy);
      ctx.fillStyle = playerColor(f.colors.get(p.id) ?? 0);
      ctx.fillText(label, sx, sy);
      if (p.s !== 'I') {
        // 체력: 빨간 막대 하나(왼쪽 아래 체력 막대와 같은 값 0~100)
        const fill = Math.max(0, Math.min(1, p.hp / PLAYER_HP));
        ctx.fillStyle = 'rgba(0, 0, 0, 0.55)';
        ctx.fillRect(sx - 14, sy + 2, 28, 5);
        ctx.fillStyle = '#e5484d';
        ctx.fillRect(sx - 13, sy + 3, 26 * fill, 3);
        // 체력 칸 바로 오른쪽: 탄창에 남은 탄 수(작게). 비면 빨강, 재장전 중이면 회색
        ctx.save();
        ctx.font = '700 9px system-ui, sans-serif';
        ctx.textAlign = 'left';
        ctx.textBaseline = 'middle';
        ctx.lineWidth = 2.5;
        ctx.strokeText(String(p.m), sx + 16, sy + 4.5);
        ctx.fillStyle = p.rl ? '#9aa0aa' : p.m === 0 ? '#e5484d' : '#f2f2f2';
        ctx.fillText(String(p.m), sx + 16, sy + 4.5);
        ctx.restore();
        // 재장전 중: 이름 위에 회색 막대가 차오른다
        const reload = f.reloads.get(p.id);
        if (reload !== undefined) this.drawReloadBar(sx, sy - 22, reload);
      } else {
        // 쓰러짐: 곁에 가면 살릴 수 있다는 표시
        const text = p.rv > 0 ? `소생 중 ${p.rv}%` : p.id === f.myId ? '동료를 기다리는 중' : '✚ 곁에 서서 살리기';
        ctx.font = '700 11px system-ui, sans-serif';
        ctx.strokeText(text, sx, sy + 14);
        ctx.fillStyle = p.rv > 0 ? '#7dffa8' : '#ffd166';
        ctx.fillText(text, sx, sy + 14);
        ctx.font = '600 12px system-ui, sans-serif';
      }
    }
    ctx.globalAlpha = 1;
  }

  /** 머리 위 재장전 표시: 회색 바탕에 밝은 회색이 왼쪽부터 차오른다(글자 없음) */
  private drawReloadBar(cx: number, cy: number, progress: number): void {
    const ctx = this.ctx;
    const w = 40;
    const h = 6;
    const x = cx - w / 2;
    const y = cy - h / 2;
    ctx.save();
    ctx.fillStyle = 'rgba(40, 42, 48, 0.85)';
    ctx.strokeStyle = 'rgba(0, 0, 0, 0.8)';
    ctx.lineWidth = 1;
    ctx.beginPath();
    ctx.roundRect(x, y, w, h, 3);
    ctx.fill();
    ctx.stroke();
    ctx.fillStyle = 'rgba(190, 194, 202, 0.9)';
    ctx.beginPath();
    ctx.roundRect(x + 1, y + 1, Math.max(0, (w - 2) * Math.min(1, progress)), h - 2, 2);
    ctx.fill();
    ctx.restore();
  }

  /**
   * 화면 밖 표시: 화면에 안 보이는 동료(색 화살표 + 이름 + 거리)와 열린 탈출구(초록 EXIT 화살표).
   * 쓰러진 동료는 ✚ 표시로 깜빡여서 살리러 갈 수 있게 한다.
   */
  private drawOffscreenMarkers(cam: Camera, f: Frame, exit: [number, number, number, number] | undefined): void {
    const me = f.players.find((p) => p.id === f.myId);
    const from = me && me.s !== 'E' ? me : { x: cam.x, y: cam.y };
    for (const p of f.players) {
      if (p.id === f.myId || p.s === 'E') continue;
      const dead = p.s === 'I';
      const color = playerColor(f.colors.get(p.id) ?? 0);
      const name = f.names.get(p.id) ?? `#${p.id}`;
      const dist = Math.round(Math.hypot(p.x - from.x, p.y - from.y));
      this.drawEdgeMarker(cam, p.x, p.y, color, dead ? `✚ ${name} ${dist}m` : `${name} ${dist}m`, dead, f.now);
    }
    if (this.guide) {
      // 좀비탈출: 탈출구가 아니라 다음에 밟을 장치를 가리킨다
      const dist = Math.round(Math.hypot(this.guide.x - from.x, this.guide.y - from.y));
      this.drawEdgeMarker(cam, this.guide.x, this.guide.y, '#ffc83c', `${this.guide.label} ${dist}m`, true, f.now);
    } else if (exit) {
      const ex = exit[0] + exit[2] / 2;
      const ey = exit[1] + exit[3] / 2;
      const dist = Math.round(Math.hypot(ex - from.x, ey - from.y));
      this.drawEdgeMarker(cam, ex, ey, '#3ddc84', `EXIT ${dist}m`, true, f.now);
    }
  }

  /** (wx, wy)가 화면 밖이면 그쪽 가장자리에 화살표와 글자를 그린다. 화면 안이면 아무것도 그리지 않는다. */
  private drawEdgeMarker(cam: Camera, wx: number, wy: number, color: string, text: string, blink: boolean, now: number): void {
    const p = this.toScreen(cam, wx, wy);
    const margin = 12;
    if (p.x >= margin && p.y >= margin && p.x <= this.cssW - margin && p.y <= this.cssH - margin) return;
    const cx = this.cssW / 2;
    const cy = this.cssH / 2;
    const dx = p.x - cx;
    const dy = p.y - cy;
    const k = Math.min((cx - EDGE_INSET) / Math.max(1e-6, Math.abs(dx)), (cy - EDGE_INSET) / Math.max(1e-6, Math.abs(dy)));
    const mx = cx + dx * k;
    const my = cy + dy * k;
    const angle = Math.atan2(dy, dx);
    const ctx = this.ctx;
    ctx.globalAlpha = blink ? 0.65 + 0.35 * Math.sin(now / 180) : 0.9;
    ctx.save();
    ctx.translate(mx, my);
    ctx.rotate(angle);
    ctx.fillStyle = color;
    ctx.strokeStyle = 'rgba(0,0,0,0.7)';
    ctx.lineWidth = 2;
    ctx.beginPath();
    ctx.moveTo(14, 0);
    ctx.lineTo(-8, -9);
    ctx.lineTo(-4, 0);
    ctx.lineTo(-8, 9);
    ctx.closePath();
    ctx.stroke();
    ctx.fill();
    ctx.restore();
    // 글자는 화살표 안쪽(화면 중앙 쪽)에 둔다.
    ctx.font = '700 11px system-ui, sans-serif';
    ctx.textAlign = 'center';
    ctx.textBaseline = 'middle';
    const tx = mx - Math.cos(angle) * 30;
    const ty = my - Math.sin(angle) * 20;
    ctx.lineWidth = 3;
    ctx.strokeStyle = 'rgba(0,0,0,0.8)';
    ctx.strokeText(text, tx, ty);
    ctx.fillStyle = color;
    ctx.fillText(text, tx, ty);
    ctx.globalAlpha = 1;
  }
}

// ---------------------------------------------------------------- 공용 도형

const MAX_PARTICLES = 400;

interface Particle {
  kind: 'spark' | 'smoke' | 'debris' | 'casing' | 'blood';
  x: number;
  y: number;
  vx: number;
  vy: number;
  life: number;
  max: number;
  size: number;
  color: string;
  rot: number;
  vr: number;
}

/**
 * 다리·발(상체 그림 아래에 깐다). 지금 좌표계는 몸 중심이 원점이고 +x가 바라보는 방향.
 * 발은 '움직이는 방향'으로 번갈아 내딛는다(옆으로 걸으면 옆으로, 뒤로 걸으면 뒤로).
 * 서 있으면 두 발을 모으고, 움직일수록 보폭이 커진다. size: 크기 배율, stride: 보폭 배율(좀비는 짧게 질질 끈다).
 */
function drawLegs(
  g: CanvasRenderingContext2D,
  mo: Motion,
  facing: number,
  legs: { pants: string; shoes: string },
  size: number,
  stride: number,
  flip = 1,
): void {
  const walk = Math.min(1, mo.speed / 0.9);
  const rel = mo.dir - facing; // 움직이는 방향(몸 기준)
  const ux = Math.cos(rel);
  // 몸 옆쪽(바라보는 방향과 직각)으로 걸을 때는 발이 어깨 밖으로 삐져나와 어색하므로
  // 옆으로 내딛는 폭을 크게 줄이고(0.3배), 전체 보폭도 앞뒤로 걸을 때보다 줄인다(옆걸음이면 0.45배)
  const uy = Math.sin(rel) * 0.3 * flip; // 뒤집어 그릴 때는 몸 기준 좌우도 뒤집힌다
  const amp = 0.46 * walk * stride * size * (0.45 + 0.55 * Math.abs(ux));
  const hip = 0.11 * size;
  // 두 다리를 한 경로에 담아 한꺼번에 그린다(좀비가 수백 마리일 때 그리기 호출 수가 절반으로 준다)
  const swingA = Math.sin(mo.phase + Math.PI) * amp; // 왼쪽(side -1)
  const swingB = Math.sin(mo.phase) * amp; // 오른쪽(side +1)
  const ax = 0.04 * size + ux * swingA;
  const ay = -hip * 1.15 + uy * swingA;
  const bx = 0.04 * size + ux * swingB;
  const by = hip * 1.15 + uy * swingB;
  // 다리(바지): 검은 외곽선 → 바지 색
  g.lineCap = 'round';
  g.strokeStyle = '#0b0b0d';
  g.lineWidth = 0.15 * size;
  g.beginPath();
  g.moveTo(0, -hip);
  g.lineTo(ax, ay);
  g.moveTo(0, hip);
  g.lineTo(bx, by);
  g.stroke();
  g.strokeStyle = legs.pants;
  g.lineWidth = 0.1 * size;
  g.stroke();
  // 신발: 내딛는 발이 앞쪽으로 길쭉한 타원
  g.fillStyle = legs.shoes;
  g.strokeStyle = '#0b0b0d';
  g.lineWidth = 0.025 * size;
  const rx = 0.09 * size;
  g.beginPath();
  g.moveTo(ax + 0.05 * size + rx, ay);
  g.ellipse(ax + 0.05 * size, ay, rx, 0.06 * size, 0, 0, Math.PI * 2);
  g.moveTo(bx + 0.05 * size + rx, by);
  g.ellipse(bx + 0.05 * size, by, rx, 0.06 * size, 0, 0, Math.PI * 2);
  g.fill();
  g.stroke();
}

/** 발밑 그림자(빛이 위에서 비치는 느낌으로 살짝 아래·오른쪽에) */
function drawShadow(g: CanvasRenderingContext2D, x: number, y: number, r: number, dark = 0.45): void {
  // 좀비가 수백 마리일 때 마리마다 그라데이션을 새로 만들면 느리다 → 한 번 그려 둔 그림자 그림을 늘려서 찍는다
  const prev = g.globalAlpha;
  g.globalAlpha = prev * dark;
  g.drawImage(shadowSprite(), x + 0.05 - r * 1.25, y + 0.1 - r, r * 2.5, r * 2);
  g.globalAlpha = prev;
}

/** 미리 그려 둔 캔버스를 비트맵으로 바꿔 둔다(비트맵은 GPU 텍스처라 같은 그림을 수백 번 찍을 때 캔버스보다 빠르다). 바뀌기 전에는 캔버스를 그대로 쓴다 */
function toBitmap(c: HTMLCanvasElement, set: (b: ImageBitmap) => void): void {
  if (typeof createImageBitmap !== 'function') return;
  createImageBitmap(c).then(set).catch(() => undefined);
}

let shadowCanvas: CanvasImageSource | null = null;
/** 가운데가 검고 가장자리로 갈수록 투명한 원(64px). drawShadow가 타원으로 늘려 쓴다 */
function shadowSprite(): CanvasImageSource {
  if (shadowCanvas) return shadowCanvas;
  const c = document.createElement('canvas');
  c.width = 64;
  c.height = 64;
  const cg = c.getContext('2d')!;
  const grad = cg.createRadialGradient(32, 32, 0, 32, 32, 32);
  grad.addColorStop(0, 'rgba(0, 0, 0, 1)');
  grad.addColorStop(1, 'rgba(0, 0, 0, 0)');
  cg.fillStyle = grad;
  cg.fillRect(0, 0, 64, 64);
  shadowCanvas = c;
  toBitmap(c, (b) => (shadowCanvas = b));
  return c;
}

const TAU = Math.PI * 2;
/** 좀비 다리 그림을 미리 만들어 둘 때: 걸음 한 바퀴를 몇 장으로 나누는가, 타일당 해상도(px), 그림이 덮는 범위(좀비 크기 1 기준, 타일) */
const LEG_PHASES = 12;
const LEG_PX = 80;
const LEG_BACK = 0.55;
const LEG_W = 1.3;
const LEG_H = 0.5;
const LEG_SPEEDS = [0, 0.45, 0.9]; // 서 있음 · 천천히 · 걷기
const legFrames = new Map<number, CanvasImageSource[]>();
/**
 * 좀비 다리 그림(종류 × 걸음 단계 × 걷는 정도). 좀비는 늘 걷는 쪽을 바라보므로 다리 모양이 걸음 단계와 속도만으로 정해진다.
 * drawLegs를 마리마다 부르면 선·타원 그리기가 4번씩 나가 수백 마리일 때 가장 큰 비용이 되므로, 처음 한 번만 그려 두고 그림 한 장으로 찍는다.
 */
function zombieLegs(type: number, style: { scale: number; legs: { pants: string; shoes: string } }, phase: number, walk: number): CanvasImageSource {
  let frames = legFrames.get(type);
  if (!frames) {
    frames = [];
    legFrames.set(type, frames);
  }
  const level = walk < 0.12 ? 0 : walk < 0.6 ? 1 : 2;
  const step = level === 0 ? 0 : Math.floor(((((phase % TAU) + TAU) % TAU) / TAU) * LEG_PHASES) % LEG_PHASES;
  const idx = level * LEG_PHASES + step;
  let fr = frames[idx];
  if (!fr) {
    const size = style.scale;
    const c = document.createElement('canvas');
    c.width = Math.ceil(LEG_W * size * LEG_PX);
    c.height = Math.ceil(LEG_H * size * LEG_PX);
    const cg = c.getContext('2d')!;
    cg.scale(LEG_PX, LEG_PX);
    cg.translate(LEG_BACK * size, (LEG_H / 2) * size);
    const mo: Motion = { x: 0, y: 0, phase: ((step + 0.5) / LEG_PHASES) * TAU, speed: LEG_SPEEDS[level], dir: 0, at: 0, flip: 1 };
    drawLegs(cg, mo, 0, style.legs, size, 1.0, 1);
    fr = c;
    frames[idx] = c;
    const list = frames;
    toBitmap(c, (b) => (list[idx] = b));
  }
  return fr;
}

const flashCache = new WeakMap<Pic, HTMLCanvasElement>();
/**
 * 맞았을 때 번쩍이는 그림(밝게 + 채도 낮게). 캔버스 필터는 그릴 때마다 걸면 매우 느리므로(연사 총으로 수십 마리가 동시에 번쩍임)
 * 그림마다 한 번만 필터를 걸어 만들어 두고 다시 쓴다.
 */
function flashSprite(img: Pic): HTMLCanvasElement {
  let c = flashCache.get(img);
  if (!c) {
    c = document.createElement('canvas');
    c.width = img.width;
    c.height = img.height;
    const cg = c.getContext('2d')!;
    cg.filter = 'brightness(2.2) saturate(0.4)';
    cg.drawImage(img, 0, 0);
    flashCache.set(img, c);
  }
  return c;
}

/**
 * 손에 든 총(캐릭터 기준 좌표, +x가 바라보는 방향, 단위 타일). 캐릭터 그림의 손은 몸 중심에서 앞으로 약 0.25, 오른쪽으로 약 0.18.
 * 권총은 짧고 검게, 기관단총은 탄창이 달린 중간 길이, 소총은 검은 몸통에 금색 장식·큰 조준경·굵은 총열의 저격소총,
 * MG3(프로토콜 id는 MINIGUN)는 굵은 몸통에 총열 셋.
 */
function drawGun(g: CanvasRenderingContext2D, gun: string): void {
  const hy = 0.18; // 손 위치(오른쪽으로)
  const part = (x: number, y: number, w: number, h: number, color: string) => {
    g.fillStyle = color;
    g.fillRect(x, y - h / 2, w, h);
    g.strokeRect(x, y - h / 2, w, h);
  };
  g.strokeStyle = 'rgba(0, 0, 0, 0.75)';
  g.lineWidth = 0.02;
  switch (gun) {
    case 'SMG':
      part(0.15, hy, 0.36, 0.11, '#3a3f47'); // 몸통
      part(0.51, hy, 0.15, 0.05, '#23262b'); // 총열
      part(0.29, hy + 0.1, 0.07, 0.12, '#2b2f35'); // 탄창(옆으로 튀어나옴)
      part(0.15, hy - 0.07, 0.1, 0.04, '#5a6270'); // 덮개
      break;
    case 'RIFLE': {
      const rifleImg = GUN_IMAGES.RIFLE;
      if (rifleImg) {
        g.drawImage(rifleImg, RIFLE_IMG.x, RIFLE_IMG.y, RIFLE_IMG.w, RIFLE_IMG.h);
        break;
      }
      // (그림을 못 불러왔을 때) 검정 + 금색 장식의 묵직한 저격소총(위에서 본 모습): 개머리판 → 몸통(옆으로 탄창) → 총열 덮개 → 굵은 총열 → 소염기, 몸통 위에 큰 조준경
      const gold = '#d6aa3a';
      const goldDark = '#9c7a22';
      const trim = (x: number, y: number, w: number, h: number, color: string) => {
        g.fillStyle = color;
        g.fillRect(x, y - h / 2, w, h);
      };
      part(-0.13, hy, 0.27, 0.1, '#1b1d21'); // 개머리판(손 뒤)
      part(-0.17, hy, 0.055, 0.125, gold); // 개머리판 끝 금색 판
      trim(-0.07, hy, 0.17, 0.024, goldDark); // 개머리판 가운데 금색 줄
      part(0.69, hy, 0.3, 0.06, '#0e0f12'); // 굵은 총열
      part(0.96, hy, 0.09, 0.095, '#1a1c20'); // 소염기
      trim(0.982, hy, 0.016, 0.075, '#07080a'); // 소염기 틈
      trim(1.01, hy, 0.016, 0.075, '#07080a');
      trim(1.035, hy, 0.028, 0.105, gold); // 총구 금색 링
      part(0.24, hy + 0.105, 0.11, 0.1, '#101215'); // 탄창(옆으로 튀어나옴)
      trim(0.25, hy + 0.135, 0.09, 0.022, gold); // 탄창 바닥 금색 줄
      part(0.12, hy, 0.37, 0.13, '#15171b'); // 몸통
      trim(0.135, hy - 0.047, 0.34, 0.02, gold); // 몸통 양옆 금색 줄
      trim(0.135, hy + 0.047, 0.34, 0.02, gold);
      part(0.49, hy, 0.2, 0.11, '#20232a'); // 총열 덮개
      for (const sx of [0.52, 0.565, 0.61]) trim(sx, hy, 0.022, 0.06, '#0b0c0e'); // 방열 구멍
      trim(0.66, hy, 0.032, 0.12, gold); // 덮개 앞 금색 링
      part(0.36, hy - 0.085, 0.05, 0.04, '#8b9099'); // 장전 손잡이
      // 조준경: 가는 통 + 앞뒤로 굵은 렌즈 통, 금색 고정 링 둘, 가운데 조절 손잡이
      part(0.19, hy, 0.24, 0.052, '#1c1f24');
      part(0.115, hy, 0.085, 0.078, '#0c0d10'); // 접안부
      part(0.42, hy, 0.11, 0.09, '#0c0d10'); // 대물부
      trim(0.512, hy, 0.016, 0.066, '#74bdf2'); // 렌즈에 비친 빛
      trim(0.232, hy, 0.028, 0.066, gold);
      trim(0.362, hy, 0.028, 0.066, gold);
      part(0.285, hy, 0.055, 0.066, '#2b2f36'); // 조절 손잡이
      trim(0.3, hy, 0.025, 0.03, goldDark);
      break;
    }
    case 'MINIGUN':
      part(0.08, hy, 0.38, 0.2, '#5d636c'); // 굵은 몸통
      part(0.14, hy + 0.15, 0.14, 0.1, '#7a6a2f'); // 탄약 상자
      for (const dy of [-0.055, 0, 0.055]) part(0.46, hy + dy, 0.4, 0.035, '#2a2d32'); // 총열 셋
      part(0.82, hy, 0.05, 0.17, '#43474e'); // 총구 고정 링
      break;
    case 'BAZOOKA':
      drawBazooka(g, hy);
      break;
    default: // PISTOL
      part(0.16, hy, 0.2, 0.09, '#2c2f34');
      part(0.36, hy, 0.09, 0.05, '#1c1e22');
      break;
  }
}

function withAlpha(hex: string, a: number): string {
  const n = parseInt(hex.slice(1), 16);
  return `rgba(${(n >> 16) & 255}, ${(n >> 8) & 255}, ${n & 255}, ${Math.max(0, Math.min(1, a))})`;
}

/** 아이템 아이콘(원점 중심, 한 변 size 타일) */
function drawItemShape(g: CanvasRenderingContext2D, type: number, size: number): void {
  const style = ITEM_STYLES[type] ?? ITEM_STYLES[0];
  const h = size / 2;
  // 테두리 상자(아이템 종류별 색). 글자는 쓰지 않고 그림만 그린다. 검은 총이 잘 보이게 바탕은 밝은 회색.
  g.fillStyle = 'rgba(150, 156, 166, 0.92)';
  g.strokeStyle = style.color;
  g.lineWidth = size * 0.1;
  g.beginPath();
  g.roundRect(-h, -h, size, size, size * 0.2);
  g.fill();
  g.stroke();
  g.lineWidth = size * 0.03;
  g.strokeStyle = 'rgba(0, 0, 0, 0.8)';
  if (style.gun) {
    // 총: 손에 든 모양과 같은 그림을 상자 안에 비스듬히 맞춰 넣는다.
    const [from, to] = GUN_SPAN[style.gun];
    const k = (size * 0.95) / (to - from);
    g.save();
    g.rotate(-Math.PI / 8);
    g.scale(k, k);
    g.translate(-(from + to) / 2, -0.18);
    drawGun(g, style.gun);
    g.restore();
    return;
  }
  if (style.kind === 'medkit') {
    // 구급상자: 흰 바탕에 빨간 십자
    g.fillStyle = '#f5f5f5';
    g.fillRect(-h * 0.7, -h * 0.7, size * 0.7, size * 0.7);
    g.fillStyle = '#e5484d';
    g.fillRect(-h * 0.15, -h * 0.55, size * 0.15, size * 0.55);
    g.fillRect(-h * 0.55, -h * 0.15, size * 0.55, size * 0.15);
    return;
  }
  if (style.kind === 'ammo') {
    // 탄창: 검은 탄창 위로 황동 탄 세 발
    const u = size / 10;
    g.fillStyle = '#2f3339';
    g.fillRect(-2.2 * u, -0.6 * u, 4.4 * u, 4.4 * u);
    g.strokeRect(-2.2 * u, -0.6 * u, 4.4 * u, 4.4 * u);
    for (const dx of [-1.4, 0, 1.4]) {
      g.fillStyle = '#d9a441';
      g.fillRect((dx - 0.55) * u, -3.2 * u, 1.1 * u, 2.6 * u);
      g.strokeRect((dx - 0.55) * u, -3.2 * u, 1.1 * u, 2.6 * u);
      g.fillStyle = '#b87333';
      g.beginPath();
      g.arc(dx * u, -3.2 * u, 0.55 * u, Math.PI, 0);
      g.fill();
    }
    return;
  }
  // 바리케이드: 나무 판자 세 장을 가로로 대고 대각선으로 받친 모양
  const u = size / 10;
  g.fillStyle = '#9a6b3a';
  for (const y of [-2.6, -0.6, 1.4]) {
    g.fillRect(-3.6 * u, y * u, 7.2 * u, 1.5 * u);
    g.strokeRect(-3.6 * u, y * u, 7.2 * u, 1.5 * u);
  }
  g.save();
  g.rotate(-Math.PI / 5);
  g.fillStyle = '#7a5230';
  g.fillRect(-3.6 * u, -0.6 * u, 7.2 * u, 1.2 * u);
  g.strokeRect(-3.6 * u, -0.6 * u, 7.2 * u, 1.2 * u);
  g.restore();
  g.fillStyle = '#c9c9c9';
  for (const [x, y] of [[-2.8, -1.85], [2.8, -1.85], [-2.8, 0.15], [2.8, 0.15], [-2.8, 2.15], [2.8, 2.15]]) {
    g.beginPath();
    g.arc(x * u, y * u, 0.3 * u, 0, Math.PI * 2);
    g.fill();
  }
}

/**
 * 바주카포: 원통 느낌의 올리브 발사관(위아래로 밝기가 바뀌는 그러데이션) + 노랑·검정 경고 띠 + 앞뒤로 벌어진 테 +
 * 빛나는 붉은 탄두 + 조준경의 빨간 점. 손 위치(hy)를 중심으로 앞으로 길게 뻗는다(drawGun 좌표).
 */
function drawBazooka(g: CanvasRenderingContext2D, hy: number): void {
  const r = 0.085; // 발사관 반지름(두께의 절반)
  const x0 = -0.22; // 뒤끝
  const x1 = 0.72; // 앞끝
  g.save();
  g.lineWidth = 0.018;
  g.strokeStyle = 'rgba(0, 0, 0, 0.8)';
  // 그림자 흐림(shadowBlur)은 확대·축소의 영향을 받지 않는 화면 픽셀 단위라, 지금 배율로 바꿔서 쓴다
  const t = g.getTransform();
  const px = Math.hypot(t.a, t.b);

  // 뒤쪽 배기구(나팔처럼 벌어짐, 안은 어둡다)
  g.fillStyle = '#2b3318';
  g.beginPath();
  g.moveTo(x0 + 0.06, hy - r);
  g.lineTo(x0 - 0.04, hy - r * 1.45);
  g.lineTo(x0 - 0.04, hy + r * 1.45);
  g.lineTo(x0 + 0.06, hy + r);
  g.closePath();
  g.fill();
  g.stroke();
  g.fillStyle = '#0d0f0a';
  g.fillRect(x0 - 0.04, hy - r * 0.9, 0.025, r * 1.8);

  // 발사관 몸통: 원통처럼 보이게 위아래 그러데이션
  const tube = g.createLinearGradient(0, hy - r, 0, hy + r);
  tube.addColorStop(0, '#3e4d22');
  tube.addColorStop(0.35, '#8fa65a');
  tube.addColorStop(0.55, '#6b8040');
  tube.addColorStop(1, '#2c3717');
  g.fillStyle = tube;
  g.fillRect(x0 + 0.06, hy - r, x1 - x0 - 0.06, r * 2);
  g.strokeRect(x0 + 0.06, hy - r, x1 - x0 - 0.06, r * 2);

  // 노랑·검정 경고 띠(앞쪽)
  g.save();
  g.beginPath();
  g.rect(0.42, hy - r, 0.12, r * 2);
  g.clip();
  g.fillStyle = '#f0b43c';
  g.fillRect(0.42, hy - r, 0.12, r * 2);
  g.fillStyle = '#16130b';
  for (let k = -0.2; k < 0.3; k += 0.06) {
    g.beginPath();
    g.moveTo(0.42 + k, hy - r);
    g.lineTo(0.42 + k + 0.03, hy - r);
    g.lineTo(0.42 + k + 0.03 + r * 2, hy + r);
    g.lineTo(0.42 + k + r * 2, hy + r);
    g.closePath();
    g.fill();
  }
  g.restore();

  // 앞쪽 테(살짝 굵게)
  g.fillStyle = '#2c3717';
  g.fillRect(x1 - 0.05, hy - r * 1.2, 0.07, r * 2.4);
  g.strokeRect(x1 - 0.05, hy - r * 1.2, 0.07, r * 2.4);

  // 탄두: 붉은 원뿔 + 금속 끝, 주황빛으로 은은하게 빛남
  g.shadowColor = 'rgba(255, 120, 40, 0.9)';
  g.shadowBlur = 0.12 * px;
  const head = g.createLinearGradient(0, hy - r, 0, hy + r);
  head.addColorStop(0, '#ff8a5c');
  head.addColorStop(0.5, '#d9361f');
  head.addColorStop(1, '#7a1a0e');
  g.fillStyle = head;
  g.beginPath();
  g.moveTo(x1 + 0.02, hy - r * 0.95);
  g.lineTo(x1 + 0.17, hy - r * 0.35);
  g.lineTo(x1 + 0.2, hy);
  g.lineTo(x1 + 0.17, hy + r * 0.35);
  g.lineTo(x1 + 0.02, hy + r * 0.95);
  g.closePath();
  g.fill();
  g.shadowBlur = 0;
  g.stroke();
  g.fillStyle = '#d7dce3';
  g.beginPath();
  g.arc(x1 + 0.19, hy, 0.022, 0, Math.PI * 2);
  g.fill();

  // 조준경(위쪽, 빨간 점이 빛남)
  g.fillStyle = '#1f2326';
  g.fillRect(0.12, hy - r - 0.07, 0.16, 0.06);
  g.strokeRect(0.12, hy - r - 0.07, 0.16, 0.06);
  g.fillStyle = '#ff3b30';
  g.shadowColor = 'rgba(255, 59, 48, 1)';
  g.shadowBlur = 0.08 * px;
  g.beginPath();
  g.arc(0.25, hy - r - 0.04, 0.014, 0, Math.PI * 2);
  g.fill();
  g.shadowBlur = 0;

  // 손잡이·방아쇠(아래쪽)
  g.fillStyle = '#23272c';
  g.fillRect(0.16, hy + r - 0.01, 0.07, 0.11);
  g.strokeRect(0.16, hy + r - 0.01, 0.07, 0.11);
  g.fillRect(0.34, hy + r - 0.01, 0.06, 0.08);
  g.strokeRect(0.34, hy + r - 0.01, 0.06, 0.08);
  g.restore();
}

// ---------------------------------------------------------------- 맵 미리 그리기

/** 화물로 그릴 덩어리의 최대 가로·세로(타일). 이보다 길면 벽(문 사이 벽 토막 등)으로 본다. */
const CRATE_MAX_SPAN = 4;

/**
 * 벽 타일을 이어진 덩어리로 묶어서 "벽"으로 그릴지 표시한다.
 * 바깥 테두리와 이어졌거나 한쪽 길이가 CRATE_MAX_SPAN보다 긴 덩어리는 벽, 나머지 작은 덩어리는 화물로 그린다.
 */
/** 2층에 있는 캐릭터를 얼마나 크게 그리는가(1층 대비). 위에서 내려다보는 화면에서 높은 곳이 가까워 보이게 */
const LIFT_SCALE = 0.08;
/** 뛴 높이 1타일에 그림을 화면 위쪽으로 올리는 정도(타일). 그림자는 제자리에 남는다 */
const JUMP_RISE = 0.35;
/** 발밑 바닥을 잴 때 보는 점: 가운데와 네 모서리(반지름 0.35 기준) */
const FOOT_SAMPLES: [number, number][] = [[0, 0], [-1, -1], [1, -1], [1, 1], [-1, 1]];

/** '#rrggbb' 색을 f배 밝게(1보다 크면)·어둡게(작으면) */
function shade(hex: string, f: number): string {
  const v = parseInt(hex.slice(1), 16);
  const c = (k: number) => Math.max(0, Math.min(255, Math.round(((v >> k) & 255) * f)));
  return `rgb(${c(16)}, ${c(8)}, ${c(0)})`;
}

/**
 * 높낮이를 맵 레이어에 그린다(2.5D). 타일 좌표는 평면 그대로 두고 그림만 솟아 보이게 한다.
 * - 2층 바닥: 밝은 톤 + 포석 줄눈.
 * - 계단: 오르는 방향에 수직인 단(디딤판은 위로 갈수록 밝게, 단 사이에 어두운 챌판 선).
 * - 2층이 1층 바닥과 벽 없이 맞닿은 가장자리: 난간(밝은 띠 + 모서리 기둥).
 *   남쪽 가장자리는 바로 아래 1층 칸의 위쪽에 2층의 '앞면'(세로 벽면)을 그리고 그 아래로 긴 그림자를 깐다.
 *   동쪽은 옆으로 그림자, 서쪽은 어두운 선, 북쪽은 난간만(벽 그림자와 같은 방향: 빛이 왼쪽 위에서 온다).
 */
function drawLevels(g: CanvasRenderingContext2D, map: MapView, lift: Float32Array, T: number): void {
  const w = map.w;
  const open = (x: number, y: number) => x >= 0 && y >= 0 && x < w && y < map.h && map.rows[y][x] !== '#';
  /** 높이. 벽·맵 밖은 -1 */
  const L = (x: number, y: number) => (open(x, y) ? lift[y * w + x] : -1);
  const isUp = (x: number, y: number) => L(x, y) === 1;
  // 낮은 상자('b')와 맞닿은 가장자리는 걸어서 내려설 수 있으므로(높이 차 0.8) 난간·▼를 그리지 않는다
  const isGround = (x: number, y: number) => L(x, y) === 0 && (map.levels?.[y]?.[x] ?? '0') === '0';
  const style = MAP_WALL[map.id];
  const faceTop = shade(style?.bottom ?? '#4a4e58', 0.8);
  const faceBottom = shade(style?.bottom ?? '#4a4e58', 0.45);
  const cap = shade(style?.top ?? '#7b8190', 1.15);
  const capDark = shade(style?.top ?? '#7b8190', 0.7);
  const px = Math.max(1, Math.round(T * 0.03)); // 가는 선
  const FH = Math.round(T * 0.42); // 앞면 높이
  const RW = Math.max(1, Math.round(T * 0.05)); // 가장자리 테두리 두께(난간은 없다: 걸어 나가면 떨어진다)
  const PS = Math.round(RW * 1.7); // 난간 기둥 한 변
  const DIRS: [number, number][] = [[0, -1], [0, 1], [1, 0], [-1, 0]];

  // a) 2층 바닥
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < w; x++) {
      if (!isUp(x, y)) continue;
      g.fillStyle = 'rgba(255, 226, 170, 0.36)'; // 1층보다 확실히 밝고 따뜻하게(높은 곳이 한눈에 보이게)
      g.fillRect(x * T, y * T, T, T);
      g.fillStyle = 'rgba(0, 0, 0, 0.14)'; // 포석 줄눈
      g.fillRect(x * T, y * T, T, px);
      g.fillRect(x * T, y * T, px, T);
    }
  }

  // b) 계단
  const STEPS = 4;
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < w; x++) {
      const v = L(x, y);
      if (!(v > 0 && v < 1)) continue;
      // 오르는 방향: 더 높은 이웃 쪽. 없으면 더 낮은 이웃의 반대쪽
      let ux = 0;
      let uy = -1;
      let best = v;
      let low = v;
      for (const [dx, dy] of DIRS) {
        const nv = L(x + dx, y + dy);
        if (nv > best) {
          best = nv;
          ux = dx;
          uy = dy;
        }
      }
      if (best === v) {
        for (const [dx, dy] of DIRS) {
          const nv = L(x + dx, y + dy);
          if (nv >= 0 && nv < low) {
            low = nv;
            ux = -dx;
            uy = -dy;
          }
        }
      }
      g.fillStyle = 'rgba(20, 16, 12, 0.22)'; // 계단 자리는 바닥보다 조금 어둡게 깔고 디딤판을 올린다
      g.fillRect(x * T, y * T, T, T);
      const d = T / STEPS;
      const riser = Math.max(1, Math.round(T * 0.07));
      for (let k = 0; k < STEPS; k++) {
        // k = 낮은 쪽에서부터 몇 번째 단. 디딤판은 위로 갈수록 밝게
        const bright = Math.max(0.04, 0.1 + 0.2 * (v + ((k + 0.5) / STEPS - 0.5) * 0.25));
        let bx = x * T;
        let by = y * T;
        let bw = T;
        let bh = T;
        if (uy === -1) {
          by = (y + 1) * T - (k + 1) * d;
          bh = d;
        } else if (uy === 1) {
          by = y * T + k * d;
          bh = d;
        } else if (ux === 1) {
          bx = x * T + k * d;
          bw = d;
        } else {
          bx = (x + 1) * T - (k + 1) * d;
          bw = d;
        }
        g.fillStyle = `rgba(255, 238, 205, ${bright})`;
        g.fillRect(bx, by, bw, bh);
        // 챌판: 단의 낮은 쪽 끝에 어두운 선, 그 바로 위쪽에 밝은 모서리 선
        g.fillStyle = 'rgba(0, 0, 0, 0.42)';
        if (uy === -1) g.fillRect(bx, by + bh - riser, bw, riser);
        else if (uy === 1) g.fillRect(bx, by, bw, riser);
        else if (ux === 1) g.fillRect(bx, by, riser, bh);
        else g.fillRect(bx + bw - riser, by, riser, bh);
        g.fillStyle = 'rgba(255, 255, 255, 0.12)';
        if (uy === -1) g.fillRect(bx, by + bh - riser - px, bw, px);
        else if (uy === 1) g.fillRect(bx, by + riser, bw, px);
        else if (ux === 1) g.fillRect(bx + riser, by, px, bh);
        else g.fillRect(bx + bw - riser - px, by, px, bh);
      }
    }
  }

  // c) 2층 가장자리: 그림자·앞면 먼저, 난간은 그 위에
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < w; x++) {
      if (!isUp(x, y)) continue;
      if (isGround(x, y + 1)) {
        // 앞면(세로 벽면): 아래 1층 칸의 위쪽
        const top = (y + 1) * T;
        const half = Math.round(FH / 2);
        const face = g.createLinearGradient(0, top, 0, top + FH);
        face.addColorStop(0, faceTop);
        face.addColorStop(1, faceBottom);
        g.fillStyle = face;
        g.fillRect(x * T, top, T, FH);
        g.fillStyle = 'rgba(0, 0, 0, 0.28)'; // 돌 줄눈(가로 한 줄 + 엇갈린 세로 줄)
        g.fillRect(x * T, top + half, T, px);
        g.fillRect(x * T + Math.round(T * (x % 2 ? 0.3 : 0.7)), top, px, half);
        g.fillRect(x * T + Math.round(T * (x % 2 ? 0.8 : 0.2)), top + half, px, FH - half);
        // 앞면 아래로 떨어지는 그림자
        const len = T * 0.6;
        const shadow = g.createLinearGradient(0, top + FH, 0, top + FH + len);
        shadow.addColorStop(0, 'rgba(0, 0, 0, 0.55)');
        shadow.addColorStop(1, 'rgba(0, 0, 0, 0)');
        g.fillStyle = shadow;
        g.fillRect(x * T, top + FH, T, len);
      }
      if (isGround(x + 1, y)) {
        const len = T * 0.5;
        const shadow = g.createLinearGradient((x + 1) * T, 0, (x + 1) * T + len, 0);
        shadow.addColorStop(0, 'rgba(0, 0, 0, 0.45)');
        shadow.addColorStop(1, 'rgba(0, 0, 0, 0)');
        g.fillStyle = shadow;
        g.fillRect((x + 1) * T, y * T, len, T);
      }
      if (isGround(x - 1, y)) {
        g.fillStyle = 'rgba(0, 0, 0, 0.4)';
        g.fillRect(x * T - px * 2, y * T, px * 2, T);
      }
    }
  }
  // 난간(뛰어서 넘을 수 있는 가장자리)은 끊기지 않은 밝은 흰색 띠로 그린다. 벽으로 막힌 가장자리에는 난간이 없다
  const DASH = 1;
  // (예전 난간 그리기. 지금은 drawLevelEdge가 층 경계 띠를 그린다)
  const rail = (rx: number, ry: number, rw: number, rh: number, inward: -1 | 1) => {
    const wide = rw >= rh;
    const len = (wide ? rw : rh) / DASH;
    for (let k = 0; k < DASH; k++) {
      const off = Math.round(k * len);
      const seg = Math.round(len);
      const sx = wide ? rx + off : rx;
      const sy = wide ? ry : ry + off;
      const sw = wide ? seg : rw;
      const sh = wide ? rh : seg;
      g.fillStyle = 'rgba(244, 241, 232, 0.6)';
      g.fillRect(sx, sy, sw, sh);
      g.fillStyle = 'rgba(255, 255, 255, 0)'; // (난간이 없어져 하이라이트는 그리지 않는다)
      if (wide) g.fillRect(sx, sy, sw, px);
      else g.fillRect(sx, sy, px, sh);
      g.fillStyle = 'rgba(0, 0, 0, 0.4)'; // 2층 바닥 쪽(안쪽)으로 드리운 가는 그림자
      if (wide) g.fillRect(sx, inward > 0 ? sy + sh : sy - px, sw, px);
      else g.fillRect(inward > 0 ? sx + sw : sx - px, sy, px, sh);
    }
  };
  void rail;
  void RW;
  const posts: [number, number][] = [];
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < w; x++) {
      if (!isUp(x, y)) continue;
      // 1층과 맞닿은 가장자리마다 주황 띠(2층 경계)
      for (const [dx, dy] of DIRS) if (isGround(x + dx, y + dy)) drawLevelEdge(g, x, y, dx, dy, T, EDGE_2F);
    }
  }
  posts.length = 0; // 난간이 없어져 기둥은 그리지 않는다
  // 난간 기둥: 칸 모서리마다(이웃 칸과 같은 자리에 겹쳐 그려져 하나로 보인다)
  for (const [cx, cy] of posts) {
    g.fillStyle = capDark;
    g.fillRect(Math.round(cx - PS / 2), Math.round(cy - PS / 2), PS, PS);
    g.fillStyle = cap;
    g.fillRect(Math.round(cx - PS / 2) + px, Math.round(cy - PS / 2) + px, PS - px * 2, PS - px * 2);
  }
}


/** 걸어서는 못 내려가는 높이 차(서버 Rules.LEDGE_DROP). 이보다 크게 낮은 곳과 맞닿은 가장자리에 흰 난간을 그린다 */
const RAIL_DROP = 1.2;
const WHITE = '#f4f1e8';
/** 층 경계 띠: 2층 가장자리는 주황, 3층 가장자리는 하늘색(층마다 색이 달라 어디까지가 몇 층인지 한눈에 보인다) */
const EDGE_2F = '#ffb347';
const EDGE_3F = '#5fd0ff';
/** 층 경계 띠의 두께(px) */
const edgeWidth = (T: number) => Math.max(2, Math.round(T * 0.12));
/** 칸 (x, y)의 (dx, dy)쪽 가장자리에 층 경계 띠를 그린다: 색 띠 + 안쪽의 짙은 선(바닥 색과 섞이지 않게) */
function drawLevelEdge(g: CanvasRenderingContext2D, x: number, y: number, dx: number, dy: number, T: number, color: string): void {
  const wd = edgeWidth(T);
  const ln = Math.max(1, Math.round(wd / 3));
  const X = x * T;
  const Y = y * T;
  g.fillStyle = 'rgba(0, 0, 0, 0.6)';
  if (dy === -1) g.fillRect(X, Y + wd, T, ln);
  else if (dy === 1) g.fillRect(X, Y + T - wd - ln, T, ln);
  else if (dx === 1) g.fillRect(X + T - wd - ln, Y, ln, T);
  else g.fillRect(X + wd, Y, ln, T);
  g.fillStyle = color;
  if (dy === -1) g.fillRect(X, Y, T, wd);
  else if (dy === 1) g.fillRect(X, Y + T - wd, T, wd);
  else if (dx === 1) g.fillRect(X + T - wd, Y, wd, T);
  else g.fillRect(X, Y, wd, T);
}

/**
 * 3층 바닥과 높이가 있는 구조물을 그린다(docs/heights-spec.md 1장). 뛰어서 오르내리는 곳은 흰색으로 표시하는 규칙을 그대로 따른다.
 * - 3층('2', 높이 3.2): 2층(따뜻한 색)과 구분되게 차갑고 더 밝은 바닥 + 굵은 줄눈(글자는 넣지 않는다). 낮은 곳과 맞닿은 가장자리는 흰 난간,
 *   남쪽은 높이 차만큼 긴 앞면과 그림자.
 * - 울타리('f', 0.8): 흰 가로대 두 줄과 기둥(이웃 울타리 쪽으로 이어진다).
 * - 상자는 drawBoxes가 그린다(1단 흰색·2단 빨강·3단 파랑, 2×2·3×3은 큰 상자 하나로). 울타리·문은 2층 바닥의 따뜻한 색.
 * - 문('d', 1.6): 문틀과 문짝. 큰 상자('B', 2.4): 칸을 꽉 채운 상자 + 긴 그림자. 둘 다 흰 테두리(숫자는 넣지 않는다).
 * - 사다리('l'): 가장 높은 이웃의 벽면에 기대 세우고 위 끝을 그 칸 가장자리에 걸친다(혼자 떠 보이지 않게).
 */
function drawStructures(g: CanvasRenderingContext2D, map: MapView, hs: Heights, T: number): void {
  const kind = (x: number, y: number) => hs.kindAt(x, y);
  const H = (x: number, y: number) => hs.tileCenter(x, y);
  const px = Math.max(1, Math.round(T * 0.03));
  const DIRS: [number, number][] = [[0, -1], [0, 1], [1, 0], [-1, 0]];

  // 0) 건물 안 바닥(지붕 아래): 나무 마루 느낌으로 어둡고 따뜻하게. 지붕은 buildRoofLayer가 따로 그린다
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      if (hs.roofAt(x, y) <= 0) continue;
      g.fillStyle = 'rgba(92, 62, 36, 0.55)';
      g.fillRect(x * T, y * T, T, T);
      g.fillStyle = 'rgba(0, 0, 0, 0.22)'; // 마루 널 사이의 줄
      for (let k = 0; k < 3; k++) g.fillRect(x * T, y * T + Math.round((k * T) / 3), T, px);
      if ((x + y) % 2 === 0) g.fillRect(x * T + Math.round(T / 2), y * T, px, Math.round(T / 3));
    }
  }

  // a) 3층 바닥
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      if (kind(x, y) !== KIND_THIRD) continue;
      g.fillStyle = 'rgba(180, 220, 255, 0.52)';
      g.fillRect(x * T, y * T, T, T);
      g.fillStyle = 'rgba(10, 20, 40, 0.3)';
      g.fillRect(x * T, y * T, T, px * 2);
      g.fillRect(x * T, y * T, px * 2, T);
    }
  }
  // 3층 가장자리: 앞면·그림자 먼저, 난간은 그 위에
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      if (kind(x, y) !== KIND_THIRD) continue;
      const h0 = H(x, y);
      for (const [dx, dy] of DIRS) {
        const nk = kind(x + dx, y + dy);
        if (nk === KIND_WALL) continue;
        const drop = h0 - H(x + dx, y + dy);
        if (drop <= 0.01) continue;
        if (dy === 1) {
          // 남쪽: 아래 칸 위쪽에 앞면(높이 차만큼 길게)과 그림자
          const fh = Math.round(T * Math.min(0.8, 0.26 * drop));
          const top = (y + 1) * T;
          const grad = g.createLinearGradient(0, top, 0, top + fh);
          grad.addColorStop(0, 'rgba(96, 108, 128, 0.95)');
          grad.addColorStop(1, 'rgba(40, 46, 58, 0.95)');
          g.fillStyle = grad;
          g.fillRect(x * T, top, T, fh);
          const sh = g.createLinearGradient(0, top + fh, 0, top + fh + T * 0.45);
          sh.addColorStop(0, 'rgba(0, 0, 0, 0.5)');
          sh.addColorStop(1, 'rgba(0, 0, 0, 0)');
          g.fillStyle = sh;
          g.fillRect(x * T, top + fh, T, T * 0.45);
        } else if (dx === 1) {
          const sh = g.createLinearGradient((x + 1) * T, 0, (x + 1) * T + T * 0.5, 0);
          sh.addColorStop(0, 'rgba(0, 0, 0, 0.45)');
          sh.addColorStop(1, 'rgba(0, 0, 0, 0)');
          g.fillStyle = sh;
          g.fillRect((x + 1) * T, y * T, T * 0.5, T);
        }
        if (drop > RAIL_DROP && nk !== KIND_LADDER) {
          // 더 낮은 층과 맞닿은 가장자리: 하늘색 띠(3층 경계)
          drawLevelEdge(g, x, y, dx, dy, T, EDGE_3F);
        } else {
          g.fillStyle = 'rgba(10, 20, 40, 0.55)';
          if (dy === -1) g.fillRect(x * T, y * T, T, px * 2);
          else if (dy === 1) g.fillRect(x * T, (y + 1) * T - px * 2, T, px * 2);
          else if (dx === 1) g.fillRect((x + 1) * T - px * 2, y * T, px * 2, T);
          else g.fillRect(x * T, y * T, px * 2, T);
        }
      }
    }
  }

  // b) 구조물
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      const k = kind(x, y);
      const X = x * T;
      const Y = y * T;
      if (k === KIND_FENCE) {
        const same = (dx: number, dy: number) => kind(x + dx, y + dy) === KIND_FENCE;
        const horiz = same(1, 0) || same(-1, 0);
        const vert = same(0, 1) || same(0, -1);
        const post = Math.max(3, Math.round(T * 0.16));
        const rail = Math.max(2, Math.round(T * 0.08));
        g.fillStyle = 'rgba(0, 0, 0, 0.3)'; // 그림자
        g.fillRect(X + T * 0.1, Y + T * 0.16, T * 0.9, T * 0.84);
        g.fillStyle = 'rgba(150, 128, 92, 0.85)'; // 울타리 밑판: 낮은 상자와 같은 따뜻한 색 계열
        g.fillRect(X + T * 0.06, Y + T * 0.06, T * 0.88, T * 0.88);
        g.fillStyle = WHITE;
        const drawRails = (h: boolean) => {
          for (const o of [0.3, 0.62]) {
            if (h) g.fillRect(X, Y + T * o, T, rail);
            else g.fillRect(X + T * o, Y, rail, T);
          }
        };
        if (horiz || !vert) drawRails(true);
        if (vert) drawRails(false);
        // 기둥: 네 귀퉁이
        for (const [ox, oy] of [[0.06, 0.06], [0.94, 0.06], [0.06, 0.94], [0.94, 0.94]]) {
          g.fillRect(Math.round(X + T * ox - post / 2), Math.round(Y + T * oy - post / 2), post, post);
        }
      } else if (k === KIND_DOOR) {
        g.fillStyle = 'rgba(0, 0, 0, 0.42)';
        g.fillRect(X + T * 0.1, Y + T * 0.14, T * 0.96, T * 1.05);
        const grad = g.createLinearGradient(0, Y, 0, Y + T);
        grad.addColorStop(0, '#c2ad88'); // 2층 바닥과 같은 따뜻한 색(문 위 = 2층 높이)
        grad.addColorStop(1, '#9a8565');
        g.fillStyle = grad;
        g.fillRect(X + T * 0.03, Y + T * 0.03, T * 0.94, T * 0.94);
        g.fillStyle = 'rgba(70, 48, 20, 0.3)'; // 문짝의 패널 두 장
        g.fillRect(X + T * 0.16, Y + T * 0.14, T * 0.3, T * 0.72);
        g.fillRect(X + T * 0.54, Y + T * 0.14, T * 0.3, T * 0.72);
        g.fillStyle = '#d8c27a'; // 손잡이
        g.beginPath();
        g.arc(X + T * 0.5, Y + T * 0.5, Math.max(2, T * 0.05), 0, Math.PI * 2);
        g.fill();
        g.strokeStyle = WHITE;
        g.lineWidth = Math.max(2, T * 0.06);
        g.strokeRect(X + T * 0.03 + g.lineWidth / 2, Y + T * 0.03 + g.lineWidth / 2, T * 0.94 - g.lineWidth, T * 0.94 - g.lineWidth);
      } else if (k === KIND_LADDER) {
        // 가장 높은 이웃 쪽으로 걸친다(없으면 위쪽)
        let ux = 0;
        let uy = -1;
        let best = -1;
        for (const [dx, dy] of DIRS) {
          if (kind(x + dx, y + dy) === KIND_WALL) continue;
          const nh = H(x + dx, y + dy);
          if (nh > best) {
            best = nh;
            ux = dx;
            uy = dy;
          }
        }
        g.save();
        g.translate(X + T / 2, Y + T / 2);
        g.rotate(Math.atan2(uy, ux) + Math.PI / 2); // 위쪽(−y)이 오르는 방향이 되게
        // 벽면에 기대 세운 사다리: 높은 칸의 가장자리를 넘어 걸치고(위 끝), 발은 칸 가운데쯤에 둔다 — 공중에 떠 보이지 않게
        const lw = T * 0.46; // 사다리 폭
        const top = -T * 0.5 - T * 0.16; // 높은 칸 안쪽으로 조금 넘어간다
        const bottom = T * 0.12;
        const side = Math.max(2, Math.round(T * 0.08));
        const rung = Math.max(2, Math.round(T * 0.05));
        // 벽면에 드리운 그림자(사다리 바로 옆)와 발밑 그림자
        g.fillStyle = 'rgba(0, 0, 0, 0.32)';
        g.fillRect(-lw / 2 + T * 0.07, -T * 0.5, lw, bottom + T * 0.5 + T * 0.08);
        // 세로대 두 줄
        g.fillStyle = WHITE;
        g.fillRect(-lw / 2, top, side, bottom - top);
        g.fillRect(lw / 2 - side, top, side, bottom - top);
        // 가로대: 위로 갈수록 촘촘하게(위에서 내려다본 원근)
        for (let i = 0; i < 6; i++) {
          const t = i / 5;
          g.fillRect(-lw / 2, bottom - rung - (bottom - top - rung) * (t * (2 - t)) * 0.92, lw, rung);
        }
        // 위 끝의 걸쇠: 높은 칸 가장자리를 물고 있다
        g.fillStyle = '#c9c4b4';
        g.fillRect(-lw / 2 - side * 0.4, top - side * 0.3, side * 1.8, side * 1.3);
        g.fillRect(lw / 2 - side * 1.4, top - side * 0.3, side * 1.8, side * 1.3);
        // 발: 바닥에 닿는 자리의 짙은 받침
        g.fillStyle = 'rgba(30, 28, 24, 0.75)';
        g.fillRect(-lw / 2 - side * 0.3, bottom - side * 0.2, side * 1.6, side);
        g.fillRect(lw / 2 - side * 1.3, bottom - side * 0.2, side * 1.6, side);
        g.restore();
      }
    }
  }
}

/**
 * 건물 지붕(위 겹 바닥)만 따로 그린 그림. 지붕이 없는 맵은 null.
 * 'u'(지붕 1.6)는 2층 바닥과 같은 따뜻한 색, 'w'(지붕 3.2)는 3층 바닥과 같은 차가운 색. 낮은 곳과 맞닿은 가장자리는 흰 난간,
 * 남쪽 가장자리 아래에는 건물 앞면(벽면)과 그림자를 그린다. 건물 안이 비쳐 보이지 않게 바닥은 불투명하게 칠한다.
 */
/** 미리 그리는 맵 그림의 타일 크기(px). 큰 맵일수록 낮춰 메모리를 아낀다(200×200이면 20px = 4000×4000) */
function mapTilePx(map: MapView): number {
  const tiles = map.w * map.h;
  return tiles > 12000 ? 20 : tiles > 2500 ? 32 : 48;
}

function buildRoofLayer(map: MapView, hs: Heights): HTMLCanvasElement | null {
  let any = false;
  for (let y = 0; y < map.h && !any; y++) for (let x = 0; x < map.w && !any; x++) any = hs.roofAt(x, y) > 0;
  if (!any) return null;
  const T = mapTilePx(map);
  const layer = document.createElement('canvas');
  layer.width = map.w * T;
  layer.height = map.h * T;
  const g = layer.getContext('2d')!;
  const px = Math.max(1, Math.round(T * 0.03));
  /** 위에서 본 겉면 높이: 지붕이 있으면 지붕, 없으면 바닥. 벽은 아주 높다고 본다 */
  const surface = (x: number, y: number) => {
    if (hs.kindAt(x, y) === KIND_WALL) return 99;
    const r = hs.roofAt(x, y);
    return r > 0 ? r : hs.tileCenter(x, y);
  };
  // 앞면·그림자 먼저(다른 지붕 칸 위에는 그리지 않는다)
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      const r = hs.roofAt(x, y);
      if (r <= 0) continue;
      const drop = r - surface(x, y + 1);
      if (drop > 0.01) {
        const fh = Math.round(T * Math.min(0.8, 0.26 * drop));
        const top = (y + 1) * T;
        const grad = g.createLinearGradient(0, top, 0, top + fh);
        grad.addColorStop(0, 'rgba(96, 88, 78, 0.95)');
        grad.addColorStop(1, 'rgba(44, 40, 36, 0.95)');
        g.fillStyle = grad;
        g.fillRect(x * T, top, T, fh);
        const sh = g.createLinearGradient(0, top + fh, 0, top + fh + T * 0.4);
        sh.addColorStop(0, 'rgba(0, 0, 0, 0.45)');
        sh.addColorStop(1, 'rgba(0, 0, 0, 0)');
        g.fillStyle = sh;
        g.fillRect(x * T, top + fh, T, T * 0.4);
      }
    }
  }
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      const r = hs.roofAt(x, y);
      if (r <= 0) continue;
      const second = hs.kindAt(x, y) === KIND_UNDER2;
      g.fillStyle = second ? '#7d7362' : '#7f8ea3';
      g.fillRect(x * T, y * T, T, T);
      g.fillStyle = second ? 'rgba(255, 214, 150, 0.24)' : 'rgba(170, 215, 255, 0.3)';
      g.fillRect(x * T, y * T, T, T);
      g.fillStyle = 'rgba(0, 0, 0, 0.2)'; // 줄눈
      g.fillRect(x * T, y * T, T, px);
      g.fillRect(x * T, y * T, px, T);
      for (const [dx, dy] of [[0, -1], [0, 1], [1, 0], [-1, 0]]) {
        const drop = r - surface(x + dx, y + dy);
        if (drop <= 0.01) continue;
        const rail = drop > RAIL_DROP && hs.kindAt(x + dx, y + dy) !== KIND_LADDER;
        if (rail) {
          // 지붕 가장자리도 층 색 띠: 2층 지붕은 주황, 3층 지붕은 하늘색
          drawLevelEdge(g, x, y, dx, dy, T, second ? EDGE_2F : EDGE_3F);
          continue;
        }
        const wd = px * 2;
        g.fillStyle = 'rgba(0, 0, 0, 0.5)';
        if (dy === -1) g.fillRect(x * T, y * T, T, wd);
        else if (dy === 1) g.fillRect(x * T, (y + 1) * T - wd, T, wd);
        else if (dx === 1) g.fillRect((x + 1) * T - wd, y * T, wd, T);
        else g.fillRect(x * T, y * T, wd, T);
      }
    }
  }
  return layer;
}

/** 상자의 단마다 옅은 색: 1단(0.8) 흰색, 2단(1.6) 빨강, 3단(2.4) 파랑 */
const BOX_TINT: Record<number, string> = {
  [KIND_BOX]: 'rgba(250, 248, 240, 0.66)',
  [KIND_BOX2]: 'rgba(255, 176, 170, 0.62)',
  [KIND_BIGBOX]: 'rgba(170, 205, 255, 0.62)',
};

/**
 * 올라설 수 있는 상자를 그린다. 단(높이)은 색으로 구분한다: 1단 흰색, 2단 빨강, 3단 파랑(모두 옅은 색 + 흰 테두리).
 * 같은 단의 칸이 3×3이나 2×2로 모여 있으면 큰 상자 하나로 그린다(왼쪽 위부터 3×3 → 2×2 → 한 칸 순서로 묶는다).
 * 단이 높을수록 그림자가 길다.
 */
function drawBoxes(g: CanvasRenderingContext2D, map: MapView, hs: Heights, T: number, sprites: Sprites): void {
  const used = new Uint8Array(map.w * map.h);
  const free = (x: number, y: number, k: number) => x < map.w && y < map.h && hs.kindAt(x, y) === k && !used[y * map.w + x];
  const block = (x: number, y: number, n: number, k: number) => {
    for (let dy = 0; dy < n; dy++) for (let dx = 0; dx < n; dx++) if (!free(x + dx, y + dy, k)) return false;
    return true;
  };
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      const k = hs.kindAt(x, y);
      const tint = BOX_TINT[k];
      if (!tint || used[y * map.w + x]) continue;
      const n = block(x, y, 3, k) ? 3 : block(x, y, 2, k) ? 2 : 1;
      for (let dy = 0; dy < n; dy++) for (let dx = 0; dx < n; dx++) used[(y + dy) * map.w + x + dx] = 1;
      const level = k === KIND_BOX ? 1 : k === KIND_BOX2 ? 2 : 3;
      const pad = T * (n === 1 ? 0.07 : 0.05);
      const X = x * T + pad;
      const Y = y * T + pad;
      const S = n * T - pad * 2;
      // 그림자: 단이 높을수록 길게
      g.fillStyle = `rgba(0, 0, 0, ${0.3 + 0.07 * level})`;
      g.fillRect(X + T * 0.06 * level, Y + T * 0.08 * level, S, S);
      g.drawImage(sprites.crate, X, Y, S, S);
      g.fillStyle = tint;
      g.fillRect(X, Y, S, S);
      g.strokeStyle = WHITE;
      g.lineWidth = Math.max(2, T * 0.07);
      g.strokeRect(X + g.lineWidth / 2, Y + g.lineWidth / 2, S - g.lineWidth, S - g.lineWidth);
      if (n > 1) {
        // 큰 상자: 뚜껑의 X자 띠와 가운데 띠로 한 덩어리임을 보인다
        g.strokeStyle = 'rgba(244, 241, 232, 0.55)';
        g.lineWidth = Math.max(2, T * 0.05);
        const m = S * 0.1;
        g.beginPath();
        g.moveTo(X + m, Y + m);
        g.lineTo(X + S - m, Y + S - m);
        g.moveTo(X + S - m, Y + m);
        g.lineTo(X + m, Y + S - m);
        g.stroke();
        g.strokeRect(X + m, Y + m, S - m * 2, S - m * 2);
      }
    }
  }
}

/** 위에서 본 나무 한 그루(화분 흙 + 겹친 잎 뭉치). seed로 모양이 조금씩 달라진다 */
function drawTree(g: CanvasRenderingContext2D, x: number, y: number, T: number, seed: number): void {
  const cx = x * T + T / 2;
  const cy = y * T + T / 2;
  g.fillStyle = 'rgba(0, 0, 0, 0.38)';
  g.beginPath();
  g.ellipse(cx + T * 0.1, cy + T * 0.12, T * 0.52, T * 0.48, 0, 0, Math.PI * 2);
  g.fill();
  g.fillStyle = '#4a3622';
  g.beginPath();
  g.arc(cx, cy, T * 0.2, 0, Math.PI * 2);
  g.fill();
  const greens = ['#2f6b3a', '#3d8447', '#2a5c34', '#4c9652'];
  for (let k = 0; k < 6; k++) {
    const a = ((seed * 37 + k * 61) % 360) * (Math.PI / 180);
    const r = T * (0.16 + ((seed + k * 7) % 5) * 0.02);
    g.fillStyle = greens[(seed + k) % greens.length];
    g.beginPath();
    g.arc(cx + Math.cos(a) * T * 0.22, cy + Math.sin(a) * T * 0.22, r + T * 0.12, 0, Math.PI * 2);
    g.fill();
  }
  g.fillStyle = 'rgba(190, 235, 170, 0.35)';
  g.beginPath();
  g.arc(cx - T * 0.12, cy - T * 0.14, T * 0.16, 0, Math.PI * 2);
  g.fill();
}

function findWallTiles(map: MapView): boolean[] {
  const wall = new Array<boolean>(map.w * map.h).fill(false);
  const seen = new Array<boolean>(map.w * map.h).fill(false);
  const isWall = (x: number, y: number) => x >= 0 && y >= 0 && x < map.w && y < map.h && map.rows[y][x] === '#';
  for (let sy = 0; sy < map.h; sy++) {
    for (let sx = 0; sx < map.w; sx++) {
      if (!isWall(sx, sy) || seen[sy * map.w + sx]) continue;
      const tiles: number[] = [];
      let minX = sx, maxX = sx, minY = sy, maxY = sy;
      const stack: [number, number][] = [[sx, sy]];
      seen[sy * map.w + sx] = true;
      while (stack.length) {
        const [x, y] = stack.pop()!;
        tiles.push(y * map.w + x);
        minX = Math.min(minX, x); maxX = Math.max(maxX, x);
        minY = Math.min(minY, y); maxY = Math.max(maxY, y);
        for (const [nx, ny] of [[x + 1, y], [x - 1, y], [x, y + 1], [x, y - 1]]) {
          if (isWall(nx, ny) && !seen[ny * map.w + nx]) {
            seen[ny * map.w + nx] = true;
            stack.push([nx, ny]);
          }
        }
      }
      const touchesBorder = minX === 0 || minY === 0 || maxX === map.w - 1 || maxY === map.h - 1;
      const long = maxX - minX + 1 > CRATE_MAX_SPAN || maxY - minY + 1 > CRATE_MAX_SPAN;
      // 계단 옆을 막은 짧은 벽과 건물 안('u', 'w')을 둘러싼 벽은 화물 상자가 아니라 벽으로 그린다
      const byStairs = tiles.some((t) => {
        const x = t % map.w;
        const y = (t - x) / map.w;
        return [[1, 0], [-1, 0], [0, 1], [0, -1]].some(([dx, dy]) => 'suw'.includes(map.levels?.[y + dy]?.[x + dx] ?? '0') && !isWall(x + dx, y + dy));
      });
      if (touchesBorder || long || byStairs) for (const t of tiles) wall[t] = true;
    }
  }
  return wall;
}

/**
 * 층을 오가는 길 표시(작은 초록 화살표): 채운 화살표 = 위층으로 오르는 곳(계단의 낮은 끝, 사다리),
 * 테두리만 있는 화살표 = 건물 1층 안으로 들어가는 문(양옆이 벽인 입구).
 */
function drawLevelArrows(g: CanvasRenderingContext2D, map: MapView, T: number): void {
  const lv = map.levels;
  if (!lv) return;
  const wall = (x: number, y: number) => x < 0 || y < 0 || x >= map.w || y >= map.h || map.rows[y][x] === '#';
  const at = (x: number, y: number) => (wall(x, y) ? '#' : lv[y][x]);
  const high = (c: string) => (c === '2' ? 3 : c === '1' || c === 'B' || c === 'c' || c === 'd' ? 2 : 0);
  const arrow = (cx: number, cy: number, dx: number, dy: number, filled: boolean) => {
    const s = T * 0.28;
    g.save();
    g.translate(cx * T, cy * T);
    g.rotate(Math.atan2(dy, dx));
    g.beginPath();
    g.moveTo(s, 0);
    g.lineTo(-s * 0.7, -s * 0.8);
    g.lineTo(-s * 0.25, 0);
    g.lineTo(-s * 0.7, s * 0.8);
    g.closePath();
    g.lineWidth = Math.max(1, T * 0.05);
    g.strokeStyle = 'rgba(10, 40, 20, 0.85)';
    g.stroke();
    if (filled) {
      g.fillStyle = '#4ee08a';
      g.fill();
    } else {
      g.strokeStyle = '#4ee08a';
      g.lineWidth = Math.max(1, T * 0.035);
      g.stroke();
    }
    g.restore();
  };
  const DIRS = [[1, 0], [-1, 0], [0, 1], [0, -1]];
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      const c = at(x, y);
      if (c === 's') {
        // 계단: 낮은 끝(뒤가 계단이 아닌 칸)에만, 오르는 방향으로
        for (const [dx, dy] of DIRS) {
          const ahead = at(x + dx, y + dy);
          const back = at(x - dx, y - dy);
          if ((ahead === 's' || ahead === '1') && back !== 's' && back !== '#' && back !== '1') arrow(x + 0.5, y + 0.5, dx, dy, true);
        }
      } else if (c === 'l') {
        let best = 0;
        let bd: number[] | null = null;
        for (const d of DIRS) {
          const hgt = high(at(x + d[0], y + d[1]));
          if (hgt > best) {
            best = hgt;
            bd = d;
          }
        }
        if (bd) arrow(x + 0.5, y + 0.5, bd[0], bd[1], true);
      } else if (c === 'u' || c === 'w') {
        // 건물 문: 바깥(지붕 없는 1층 바닥)과 맞닿았고 양옆이 벽인 칸. 바깥 칸에 안쪽을 가리키는 화살표
        for (const [dx, dy] of DIRS) {
          if (at(x - dx, y - dy) === '0' && wall(x + dy, y + dx) && wall(x - dy, y - dx)) arrow(x - dx + 0.5, y - dy + 0.5, dx, dy, false);
        }
      }
    }
  }
}

function buildMapLayer(map: MapView, sprites: Sprites, lift: Float32Array | null): HTMLCanvasElement {
  // 큰 맵은 미리 그리는 해상도를 낮춰 메모리를 아낀다(80×56 × 48px이면 약 4천만 화소).
  const T = mapTilePx(map);
  const layer = document.createElement('canvas');
  layer.width = map.w * T;
  layer.height = map.h * T;
  const g = layer.getContext('2d')!;
  g.imageSmoothingQuality = 'high';
  const at = (x: number, y: number) => (x >= 0 && y >= 0 && x < map.w && y < map.h ? map.rows[y][x] : '#');
  const wallTiles = findWallTiles(map);

  // 1) 바닥: 맵마다 정한 콘크리트 그림 한 장을 FLOOR_TILES 타일 크기로 깐다.
  //    그림의 가장자리가 이어지지 않아도 이음매가 안 보이게, 좌우·상하로 뒤집은 4장을 붙인 2×2 무늬를 반복한다.
  //    탈출구 후보(E)와 좀비 예비 출현 지점(Z)도 그냥 바닥으로 그린다 — 어디가 열릴지는 셔터가 열릴 때 공개된다.
  {
    const img = sprites.floors[MAP_FLOOR[map.id] ?? 0] ?? sprites.floors[0];
    const S = FLOOR_TILES * T;
    const tile = document.createElement('canvas');
    tile.width = S * 2;
    tile.height = S * 2;
    const tg = tile.getContext('2d')!;
    tg.imageSmoothingQuality = 'high';
    for (const [fx, fy] of [[1, 1], [-1, 1], [1, -1], [-1, -1]]) {
      tg.save();
      tg.translate(fx > 0 ? 0 : S * 2, fy > 0 ? 0 : S * 2);
      tg.scale(fx, fy);
      tg.drawImage(img, 0, 0, S, S);
      tg.restore();
    }
    g.fillStyle = g.createPattern(tile, 'repeat')!;
    g.fillRect(0, 0, layer.width, layer.height);
  }
  g.fillStyle = COLORS.floorShade; // 어두운 분위기
  g.fillRect(0, 0, layer.width, layer.height);

  // 1-1) 바닥 장식: 기름 얼룩, 흩어진 종이, 금(좌표 해시로 매번 같은 자리에)
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      if (at(x, y) === '#') continue;
      const v = ((x * 2654435761) ^ (y * 40503)) >>> 0;
      const cx = (x + 0.2 + ((v >> 4) % 60) / 100) * T;
      const cy = (y + 0.2 + ((v >> 10) % 60) / 100) * T;
      if (v % 23 === 0) {
        g.fillStyle = 'rgba(8, 8, 10, 0.32)';
        g.beginPath();
        g.ellipse(cx, cy, T * 0.45, T * 0.3, (v % 7) * 0.5, 0, Math.PI * 2);
        g.fill();
      } else if (v % 29 === 1) {
        g.save();
        g.translate(cx, cy);
        g.rotate((v % 13) * 0.4);
        g.fillStyle = 'rgba(225, 222, 210, 0.55)';
        g.fillRect(-T * 0.16, -T * 0.21, T * 0.32, T * 0.42);
        g.fillStyle = 'rgba(120, 120, 120, 0.4)';
        for (let k = 0; k < 4; k++) g.fillRect(-T * 0.11, -T * 0.14 + k * T * 0.08, T * 0.22, T * 0.02);
        g.restore();
      } else if (v % 37 === 2) {
        g.strokeStyle = 'rgba(10, 10, 12, 0.4)';
        g.lineWidth = Math.max(1, T * 0.02);
        g.beginPath();
        g.moveTo(cx - T * 0.3, cy - T * 0.1);
        g.lineTo(cx - T * 0.05, cy + T * 0.05);
        g.lineTo(cx + T * 0.1, cy - T * 0.05);
        g.lineTo(cx + T * 0.35, cy + T * 0.15);
        g.stroke();
      }
    }
  }

  // 1-2) 벽 그림자: 벽 바로 아래·오른쪽 바닥을 어둡게(벽에 높이가 있는 것처럼)
  const sh = T * 0.42;
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      if (at(x, y) === '#') continue;
      if (at(x, y - 1) === '#') {
        const grad = g.createLinearGradient(0, y * T, 0, y * T + sh);
        grad.addColorStop(0, 'rgba(0, 0, 0, 0.5)');
        grad.addColorStop(1, 'rgba(0, 0, 0, 0)');
        g.fillStyle = grad;
        g.fillRect(x * T, y * T, T, sh);
      }
      if (at(x - 1, y) === '#') {
        const grad = g.createLinearGradient(x * T, 0, x * T + sh * 0.7, 0);
        grad.addColorStop(0, 'rgba(0, 0, 0, 0.38)');
        grad.addColorStop(1, 'rgba(0, 0, 0, 0)');
        g.fillStyle = grad;
        g.fillRect(x * T, y * T, sh * 0.7, T);
      }
    }
  }

  // 1-3) 높낮이(2.5D): 2층 바닥은 밝게, 계단은 단 무늬, 1층과 맞닿은 가장자리에는 난간·앞면·그림자
  if (lift) drawLevels(g, map, lift, T);

  // 1-3b) 3층 바닥, 울타리·문·큰 상자, 사다리
  if (map.levels) drawStructures(g, map, new Heights(map), T);

  // 1-4) 상자(1단 흰색·2단 빨강·3단 파랑). 같은 단이 2×2·3×3으로 모여 있으면 큰 상자 하나로 그린다
  if (map.levels) drawBoxes(g, map, new Heights(map), T, sprites);

  // 2) 시작 지점
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      if (at(x, y) === 'S') {
        g.fillStyle = COLORS.spawn;
        g.fillRect(x * T, y * T, T, T);
      }
    }
  }

  // 3) 벽과 화물
  const edge = T * 0.12;
  const wallStyle = MAP_WALL[map.id];
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      if (at(x, y) !== '#') continue;
      if (!wallTiles[y * map.w + x]) {
        // 화물: 아래·오른쪽으로 그림자를 깔고 상자
        // 홀로 놓인 한 칸(둘레 8칸에 벽이 없다)은 조경이다: 자리마다 드럼통·나무·상자 가운데 하나
        let lone = true;
        for (let dy = -1; dy <= 1 && lone; dy++) for (let dx = -1; dx <= 1; dx++) if ((dx || dy) && at(x + dx, y + dy) === '#') lone = false;
        const pick = lone ? (x * 73 + y * 151 + map.w) % 5 : 4;
        if (pick <= 1) {
          g.fillStyle = 'rgba(0, 0, 0, 0.4)';
          g.beginPath();
          g.ellipse(x * T + T * 0.58, y * T + T * 0.6, T * 0.42, T * 0.4, 0, 0, Math.PI * 2);
          g.fill();
          g.drawImage(sprites.barrel, x * T + T * 0.04, y * T + T * 0.04, T * 0.92, T * 0.92);
          continue;
        }
        if (pick <= 3) {
          drawTree(g, x, y, T, x * 31 + y * 17);
          continue;
        }
        g.fillStyle = 'rgba(0, 0, 0, 0.4)';
        g.fillRect(x * T + T * 0.12, y * T + T * 0.14, T, T);
        g.drawImage(sprites.crate, x * T + T * 0.02, y * T + T * 0.02, T * 0.96, T * 0.96);
        continue;
      }
      // 벽: 위가 밝고 아래가 어두운 철판(입체감) + 가는 이음매
      const wall = g.createLinearGradient(0, y * T, 0, (y + 1) * T);
      wall.addColorStop(0, wallStyle?.top ?? '#565b66');
      wall.addColorStop(1, wallStyle?.bottom ?? '#33363e');
      g.fillStyle = wall;
      g.fillRect(x * T, y * T, T, T);
      g.fillStyle = 'rgba(255, 255, 255, 0.06)';
      g.fillRect(x * T, y * T, T, Math.max(1, T * 0.06));
      g.fillStyle = 'rgba(0, 0, 0, 0.25)';
      g.fillRect(x * T + T * 0.49, y * T, Math.max(1, T * 0.03), T);
      // 바닥과 맞닿은 면에만 주황 테두리
      g.fillStyle = wallStyle?.edge ?? COLORS.wallEdge;
      if (at(x, y - 1) !== '#') g.fillRect(x * T, y * T, T, edge);
      if (at(x, y + 1) !== '#') g.fillRect(x * T, (y + 1) * T - edge, T, edge);
      if (at(x - 1, y) !== '#') g.fillRect(x * T, y * T, edge, T);
      if (at(x + 1, y) !== '#') g.fillRect((x + 1) * T - edge, y * T, edge, T);
    }
  }
  drawLevelArrows(g, map, T);
  return layer;
}
