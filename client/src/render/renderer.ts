import type { ViewItem, ViewPlayer, ViewZombie } from '../game/snapshotBuffer';
import type { MapView } from '../net/protocol';

/**
 * Canvas 그리기는 이 파일에 모은다(설계 문서 9-(c)). 서버와 무관하게 이 파일만 바꾸면 화면이 바뀐다.
 * 월드 좌표 단위는 타일이고, 맵은 1타일 = mapTilePx 해상도로 미리 그려 둔 뒤 화면 크기에 맞게 확대·축소한다.
 *
 * 그래픽: Kenney "Top-down Shooter" 팩(CC0, public/assets/kenney/LICENSE.txt)의 캐릭터·좀비·바닥 타일·상자.
 * 벽, 탈출 셔터, 아이템 아이콘, 화면 밖 표시는 코드로 직접 그린다.
 */

/** 화면 가로에 보이는 타일 수. 맵 전체가 아니라 주변만 보여 주고 카메라가 따라간다(서버 Rules.VIEW_HALF_WIDTH와 맞춤). */
const VIEW_TILES_X = 20;
/** 캐릭터 그림 높이(타일). 충돌 원(지름 0.7)보다 조금 크게 그려야 팔·총까지 자연스럽게 보인다. */
const SPRITE_TILES = 0.85;
/** 화면 밖 표시(화살표)를 화면 가장자리에서 얼마나 안쪽에 그릴지(CSS px) */
const EDGE_INSET = 30;

const ASSET_BASE = '/assets/kenney/';

const COLORS = {
  background: '#0e1014',
  floorShade: 'rgba(10, 12, 18, 0.45)',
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
  myId: number;
  radius: number;
  now: number;
  /** 재장전 중인 플레이어 id → 진행(0~1). 머리 위 회색 막대로 보여 준다 */
  reloads: Map<number, number>;
}

interface Sprites {
  players: HTMLImageElement[];
  zombie: HTMLImageElement;
  floors: HTMLImageElement[];
  crate: HTMLImageElement;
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
  const [players, zombie, floors, crate] = await Promise.all([
    Promise.all([1, 2, 3, 4, 5, 6, 7, 8].map((i) => loadImage(`${ASSET_BASE}player${i}.png`))),
    loadImage(`${ASSET_BASE}zombie.png`),
    Promise.all(['07', '08', '09', '10'].map((n) => loadImage(`${ASSET_BASE}floor_${n}.png`))),
    loadImage(`${ASSET_BASE}crate.png`),
  ]);
  return { players, zombie, floors, crate };
}

/**
 * 좀비 종류별 모습(서버 ZombieType 순서). 그림은 Kenney 좀비 한 장을 쓰고 색 필터와 크기로 구분한다.
 */
export const ZOMBIE_STYLES = [
  { filter: 'none', scale: 1.0 }, // 일반
  { filter: 'hue-rotate(-75deg) saturate(1.8)', scale: 0.85 }, // 러너: 붉고 작음
  { filter: 'brightness(0.6) saturate(0.7) contrast(1.2)', scale: 1.5 }, // 탱커: 어둡고 큼
  { filter: 'hue-rotate(35deg) saturate(2.2) brightness(1.15)', scale: 1.2 }, // 부머: 누렇고 부풂
  { filter: 'hue-rotate(85deg) saturate(2.6) brightness(1.1)', scale: 1.0 }, // 스피터: 형광 초록
  { filter: 'hue-rotate(200deg) saturate(1.8) brightness(1.05)', scale: 0.95 }, // 비명: 보라
  { filter: 'sepia(1) hue-rotate(-35deg) saturate(3) brightness(0.85)', scale: 1.3 }, // 돌격: 적갈색, 큼
];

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
  RIFLE: [-0.03, 0.95],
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
  private map: MapView | null = null;
  // 효과(서버 판정과 무관한 그림). event 메시지로 받아 잠깐 그린다.
  private tracers: Tracer[] = [];
  private readonly hitAt = new Map<number, number>();
  private blood: { x: number; y: number; r: number; rot: number }[] = [];
  private explosions: { x: number; y: number; at: number }[] = [];
  private rings: { x: number; y: number; at: number; color: string; radius: number }[] = [];
  private readonly lastZombiePos = new Map<number, { x: number; y: number }>();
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

  /** 맵은 바뀌지 않으므로 한 번만 별도 캔버스에 그려 두고 매 프레임 통째로 복사한다. */
  setMap(map: MapView): void {
    if (this.map === map) return;
    this.map = map;
    this.mapLayer = null;
    void this.ready.then(() => {
      if (this.map === map) this.mapLayer = buildMapLayer(map, this.sprites!);
    });
  }

  /** CSS 크기에 맞춰 캔버스 해상도를 정한다. 고해상도 화면(devicePixelRatio)에서 흐려지지 않게 실제 픽셀 수를 늘린다. */
  resize(): void {
    const rect = this.canvas.getBoundingClientRect();
    const dpr = window.devicePixelRatio || 1;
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
  }

  markHit(zombieId: number, now: number): void {
    this.hitAt.set(zombieId, now);
  }

  /** 죽은 좀비 자리에 핏자국을 남긴다(마지막으로 그린 위치 기준). */
  addKill(zombieId: number): void {
    const p = this.lastZombiePos.get(zombieId);
    if (!p) return;
    this.blood.push({ x: p.x, y: p.y, r: 0.3 + Math.random() * 0.2, rot: Math.random() * Math.PI });
    if (this.blood.length > MAX_BLOOD) this.blood.shift();
  }

  /** 부머 폭발: 반경 2타일 원이 퍼지며 사라진다. */
  addExplosion(x: number, y: number, now: number): void {
    this.explosions.push({ x, y, at: now });
    this.blood.push({ x, y, r: 0.9, rot: 0 });
  }

  /** 퍼지는 고리(비명, 소생, 바리케이드 부서짐 등) */
  addRing(x: number, y: number, now: number, color: string, radius: number): void {
    this.rings.push({ x, y, at: now, color, radius });
  }

  /** 도감용: 좀비 종류 한 마리를 작은 캔버스에 그린다(스프라이트를 아직 못 불러왔으면 불러온 뒤 그린다). */
  drawZombieIcon(canvas: HTMLCanvasElement, type: number): void {
    void this.ready.then(() => {
      const img = this.sprites!.zombie;
      const g = canvas.getContext('2d')!;
      const style = ZOMBIE_STYLES[type] ?? ZOMBIE_STYLES[0];
      const size = Math.min(canvas.width, canvas.height) * 0.5 * Math.min(style.scale, 1.3);
      g.clearRect(0, 0, canvas.width, canvas.height);
      g.save();
      g.translate(canvas.width / 2, canvas.height / 2);
      g.rotate(-Math.PI / 2); // 위를 보게
      g.filter = style.filter;
      g.imageSmoothingQuality = 'high';
      const k = size / img.height;
      g.drawImage(img, -(img.height / 2 - 4) * k, -size / 2, img.width * k, size);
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
    this.explosions = [];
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

    // 월드 → 화면 변환: 카메라 위치가 화면 중앙에 오도록
    const s = cam.scale * dpr;
    ctx.setTransform(s, 0, 0, s, (this.cssW / 2 - cam.x * cam.scale) * dpr, (this.cssH / 2 - cam.y * cam.scale) * dpr);
    ctx.imageSmoothingEnabled = true;
    ctx.imageSmoothingQuality = 'high';

    if (this.mapLayer && this.map) {
      ctx.drawImage(this.mapLayer, 0, 0, this.map.w, this.map.h);
    }
    const exit = this.map && f.exitIndex >= 0 ? this.map.exits[f.exitIndex] : undefined;
    if (exit) this.drawOpenExit(exit, now);

    // 핏자국(바닥에 남는 그림)
    ctx.fillStyle = 'rgba(120, 20, 20, 0.55)';
    for (const b of this.blood) {
      ctx.beginPath();
      ctx.ellipse(b.x, b.y, b.r, b.r * 0.7, b.rot, 0, Math.PI * 2);
      ctx.fill();
    }

    this.drawBarricades(f.barricades);
    for (const it of f.items) this.drawItem(it, now);

    // 화면 밖 좀비는 건너뛴다(수백 마리일 수 있으므로).
    const halfW = this.cssW / cam.scale / 2 + 1;
    const halfH = this.cssH / cam.scale / 2 + 1;
    this.lastZombiePos.clear();
    for (const z of f.zombies) {
      this.lastZombiePos.set(z.id, { x: z.x, y: z.y });
      if (Math.abs(z.x - cam.x) > halfW || Math.abs(z.y - cam.y) > halfH) continue;
      this.drawZombie(z, now - (this.hitAt.get(z.id) ?? -1e9) < HIT_FLASH_MS, now);
    }

    // 쓰러진 사람 → 산 사람 → 나 순서로 그려 살아 있는 캐릭터가 위에 보이게 한다. 탈출한 사람은 맵에서 빠진다.
    const rank = (p: ViewPlayer) => (p.s === 'I' ? 0 : p.id === f.myId ? 2 : 1);
    const ordered = [...f.players].filter((p) => p.s !== 'E').sort((a, b) => rank(a) - rank(b));
    for (const p of ordered) this.drawPlayer(p, p.id === f.myId, f.radius, f.colors.get(p.id) ?? 0, now);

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

    this.drawEffects(now);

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
    const crate = this.sprites?.crate;
    const ctx = this.ctx;
    for (let i = 0; i + 2 < b.length; i += 3) {
      const [tx, ty, hp] = [b[i], b[i + 1], b[i + 2]];
      if (crate) ctx.drawImage(crate, tx + 0.04, ty + 0.04, 0.92, 0.92);
      else {
        ctx.fillStyle = '#8a6a3a';
        ctx.fillRect(tx, ty, 1, 1);
      }
      // 판자 테두리 + 체력 막대(깎이면 빨갛게)
      ctx.strokeStyle = '#3b2a14';
      ctx.lineWidth = 0.06;
      ctx.strokeRect(tx + 0.05, ty + 0.05, 0.9, 0.9);
      if (hp < 100) {
        ctx.fillStyle = 'rgba(0,0,0,0.6)';
        ctx.fillRect(tx + 0.1, ty + 0.82, 0.8, 0.1);
        ctx.fillStyle = hp > 50 ? '#d9b36c' : hp > 25 ? '#e08a3c' : '#e5484d';
        ctx.fillRect(tx + 0.1, ty + 0.82, 0.8 * (hp / 100), 0.1);
      }
    }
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

  /** 오른쪽(+x)을 보는 그림을 방향 각도만큼 돌려 그린다. pivotX: 그림에서 몸 중심의 가로 위치(px) */
  private drawSprite(img: HTMLImageElement, x: number, y: number, angle: number, pivotX: number, scale = 1): void {
    const ctx = this.ctx;
    const k = (SPRITE_TILES * scale) / img.height; // 그림 px → 타일
    ctx.save();
    ctx.translate(x, y);
    ctx.rotate(angle);
    ctx.drawImage(img, -pivotX * k, -img.height * k / 2, img.width * k, img.height * k);
    ctx.restore();
  }

  private drawZombie(z: ViewZombie, flash: boolean, now: number): void {
    const img = this.sprites?.zombie;
    if (!img) return;
    const ctx = this.ctx;
    const style = ZOMBIE_STYLES[z.type] ?? ZOMBIE_STYLES[0];
    // 상태 표시: 비명으로 빨라짐(붉은 기운), 돌진 준비(흰 고리가 깜빡임), 돌진 중(잔상)
    if (z.f & 1) {
      ctx.fillStyle = 'rgba(255, 60, 60, 0.28)';
      ctx.beginPath();
      ctx.arc(z.x, z.y, 0.48 * style.scale, 0, Math.PI * 2);
      ctx.fill();
    }
    if (z.f & 2) {
      ctx.strokeStyle = `rgba(255, 255, 255, ${0.5 + 0.5 * Math.sin(now / 40)})`;
      ctx.lineWidth = 0.08;
      ctx.beginPath();
      ctx.arc(z.x, z.y, 0.6 * style.scale, 0, Math.PI * 2);
      ctx.stroke();
    }
    if (z.f & 4) {
      ctx.fillStyle = 'rgba(255, 120, 60, 0.25)';
      for (let k = 1; k <= 3; k++) {
        ctx.beginPath();
        ctx.arc(z.x - Math.cos(z.a) * 0.3 * k, z.y - Math.sin(z.a) * 0.3 * k, 0.35 - k * 0.07, 0, Math.PI * 2);
        ctx.fill();
      }
    }
    // 맞은 직후에는 밝게 번쩍인다. 돌진 준비 중에는 떨린다.
    const shake = z.f & 2 ? Math.sin(now / 25) * 0.04 : 0;
    ctx.filter = flash ? 'brightness(2.2) saturate(0.4)' : style.filter;
    // 좀비 그림은 몸이 왼쪽, 내민 팔이 오른쪽이라 몸 중심은 그림 높이의 절반 지점쯤이다.
    this.drawSprite(img, z.x + shake, z.y, z.a, img.height / 2 - 4, style.scale);
    ctx.filter = 'none';
  }

  private drawPlayer(p: ViewPlayer, isMe: boolean, r: number, color: number, now: number): void {
    const ctx = this.ctx;
    const img = this.sprites?.players[color % 8];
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
    ctx.globalAlpha = p.s === 'A' ? 1 : 0.55;
    if (p.s === 'I') ctx.filter = 'grayscale(1) brightness(0.7)';
    // 캐릭터 그림은 머리(몸)가 왼쪽, 총이 오른쪽으로 나와 있어 몸 중심 = 그림 높이의 절반 지점
    this.drawSprite(img, p.x, p.y, p.a, img.height / 2);
    // 손에 든 총: 총마다 모양이 다르다(그림 위에 코드로 덧그림)
    if (p.s !== 'I') {
      ctx.save();
      ctx.translate(p.x, p.y);
      ctx.rotate(p.a);
      drawGun(ctx, p.g);
      ctx.restore();
    }
    ctx.filter = 'none';
    ctx.globalAlpha = 1;
  }

  private drawEffects(now: number): void {
    const ctx = this.ctx;
    // 탄 궤적: 쏜 지점에서 맞은 곳(또는 벽·사거리 끝)까지 짧게 번쩍인다.
    this.tracers = this.tracers.filter((t) => now - t.at < TRACER_MS);
    ctx.lineCap = 'round';
    for (const t of this.tracers) {
      const k = 1 - (now - t.at) / TRACER_MS;
      ctx.strokeStyle = `rgba(255, 230, 150, ${0.85 * k})`;
      ctx.lineWidth = 0.06;
      ctx.beginPath();
      ctx.moveTo(t.x1, t.y1);
      ctx.lineTo(t.x2, t.y2);
      ctx.stroke();
      ctx.fillStyle = `rgba(255, 210, 90, ${k})`;
      ctx.beginPath();
      ctx.arc(t.x1 + (t.x2 - t.x1) * 0.04, t.y1 + (t.y2 - t.y1) * 0.04, 0.12 * k + 0.04, 0, Math.PI * 2);
      ctx.fill();
    }
    for (const [id, at] of this.hitAt) if (now - at > HIT_FLASH_MS) this.hitAt.delete(id);

    // 부머 폭발: 0.4초 동안 반경 2타일까지 퍼지는 원
    this.explosions = this.explosions.filter((e) => now - e.at < 400);
    for (const e of this.explosions) {
      const k = (now - e.at) / 400;
      ctx.fillStyle = `rgba(255, 170, 60, ${0.55 * (1 - k)})`;
      ctx.beginPath();
      ctx.arc(e.x, e.y, 0.4 + 1.6 * k, 0, Math.PI * 2);
      ctx.fill();
      ctx.strokeStyle = `rgba(255, 240, 200, ${0.8 * (1 - k)})`;
      ctx.lineWidth = 0.08;
      ctx.stroke();
    }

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
        // 체력 칸
        for (let i = 0; i < 3; i++) {
          ctx.fillStyle = i < p.hp ? '#e5484d' : 'rgba(255,255,255,0.18)';
          ctx.fillRect(sx - 13 + i * 9, sy + 3, 8, 3);
        }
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
    if (exit) {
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

/**
 * 손에 든 총(캐릭터 기준 좌표, +x가 바라보는 방향, 단위 타일). 캐릭터 그림의 손은 몸 중심에서 앞으로 약 0.25, 오른쪽으로 약 0.18.
 * 권총은 짧고 검게, 기관단총은 탄창이 달린 중간 길이, 소총은 개머리판·조준경이 있는 긴 총, 미니건은 굵은 몸통에 총열 셋.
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
    case 'RIFLE':
      part(-0.03, hy, 0.2, 0.09, '#7a5230'); // 나무 개머리판(손 뒤)
      part(0.17, hy, 0.34, 0.08, '#3b3f45'); // 몸통
      part(0.51, hy, 0.44, 0.035, '#202327'); // 긴 총열
      part(0.25, hy - 0.08, 0.16, 0.05, '#15171a'); // 조준경
      break;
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
      if (touchesBorder || long) for (const t of tiles) wall[t] = true;
    }
  }
  return wall;
}

function buildMapLayer(map: MapView, sprites: Sprites): HTMLCanvasElement {
  // 큰 맵은 미리 그리는 해상도를 낮춰 메모리를 아낀다(80×56 × 48px이면 약 4천만 화소).
  const T = map.w * map.h > 2500 ? 32 : 48;
  const layer = document.createElement('canvas');
  layer.width = map.w * T;
  layer.height = map.h * T;
  const g = layer.getContext('2d')!;
  g.imageSmoothingQuality = 'high';
  const at = (x: number, y: number) => (x >= 0 && y >= 0 && x < map.w && y < map.h ? map.rows[y][x] : '#');
  const wallTiles = findWallTiles(map);

  // 1) 바닥: 콘크리트 타일 4종을 위치에 따라 섞어 반복 무늬가 덜 보이게 한다(매번 같은 결과가 나오도록 좌표 해시 사용).
  //    탈출구 후보(E)와 좀비 예비 출현 지점(Z)도 그냥 바닥으로 그린다 — 어디가 열릴지는 셔터가 열릴 때 공개된다.
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      const v = ((x * 73856093) ^ (y * 19349663)) >>> 0;
      g.drawImage(sprites.floors[v % sprites.floors.length], x * T, y * T, T, T);
    }
  }
  g.fillStyle = COLORS.floorShade; // 어두운 분위기
  g.fillRect(0, 0, layer.width, layer.height);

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
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      if (at(x, y) !== '#') continue;
      if (!wallTiles[y * map.w + x]) {
        g.drawImage(sprites.crate, x * T, y * T, T, T);
        continue;
      }
      g.fillStyle = COLORS.wall;
      g.fillRect(x * T, y * T, T, T);
      // 바닥과 맞닿은 면에만 주황 테두리
      g.fillStyle = COLORS.wallEdge;
      if (at(x, y - 1) !== '#') g.fillRect(x * T, y * T, T, edge);
      if (at(x, y + 1) !== '#') g.fillRect(x * T, (y + 1) * T - edge, T, edge);
      if (at(x - 1, y) !== '#') g.fillRect(x * T, y * T, edge, T);
      if (at(x + 1, y) !== '#') g.fillRect((x + 1) * T - edge, y * T, edge, T);
    }
  }
  return layer;
}
