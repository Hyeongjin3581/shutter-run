import type { ViewPlayer, ViewZombie } from '../game/snapshotBuffer';
import type { MapView } from '../net/protocol';

/**
 * Canvas 그리기는 이 파일에 모은다(설계 문서 9-(c)). 서버와 무관하게 이 파일만 바꾸면 화면이 바뀐다.
 * 월드 좌표 단위는 타일이고, 맵은 1타일 = MAP_TILE_PX 해상도로 미리 그려 둔 뒤 화면 크기에 맞게 확대·축소한다.
 *
 * 그래픽: Kenney "Top-down Shooter" 팩(CC0, public/assets/kenney/LICENSE.txt)의 캐릭터·좀비·바닥 타일.
 * 벽은 같은 팩의 스타일(진한 회색 + 주황 테두리)을 코드로 그린다. 바깥 벽과 이어졌거나 길쭉한 벽은 벽으로,
 * 홀 안에 따로 떨어진 작은 덩어리는 화물(나무 상자)로 그린다.
 */

const MAP_TILE_PX = 48;
/** 화면 가로에 보이는 타일 수. 맵 전체(48칸)가 아니라 주변만 보여 주고 카메라가 따라간다. */
const VIEW_TILES_X = 20;
/** 캐릭터 그림 높이(타일). 충돌 원(지름 0.7)보다 조금 크게 그려야 팔·총까지 자연스럽게 보인다. */
const SPRITE_TILES = 0.85;

const ASSET_BASE = '/assets/kenney/';

const COLORS = {
  background: '#0e1014',
  floorShade: 'rgba(10, 12, 18, 0.45)',
  wall: '#3d3f45',
  wallEdge: '#d4782f',
  spawn: 'rgba(80, 180, 110, 0.22)',
  zombieSpawn: 'rgba(150, 30, 30, 0.35)',
  exitDark: '#26221a',
  exitStripe: '#e0b04c',
};

/** 플레이어 id별 이름표 색 (8명). 캐릭터 그림도 id별로 다르다. */
const PLAYER_COLORS = ['#4fc3f7', '#ffb74d', '#aed581', '#f06292', '#ba68c8', '#4db6ac', '#fff176', '#90a4ae'];

export function playerColor(id: number): string {
  return PLAYER_COLORS[(id - 1) % PLAYER_COLORS.length];
}

export interface Camera {
  /** 화면 중앙에 오는 월드 좌표(타일) */
  x: number;
  y: number;
  /** 1타일이 화면에서 몇 CSS px인지 */
  scale: number;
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
 * 좀비 종류별 모습. 그림은 Kenney 좀비 한 장을 쓰고 색 필터와 크기로 구분한다.
 * 0 일반, 1 러너(붉고 작음), 2 탱커(어둡고 큼), 3 부머(누렇고 부풀어 있음)
 */
export const ZOMBIE_STYLES = [
  { filter: 'none', scale: 1.0 },
  { filter: 'hue-rotate(-75deg) saturate(1.8)', scale: 0.85 },
  { filter: 'brightness(0.6) saturate(0.7) contrast(1.2)', scale: 1.5 },
  { filter: 'hue-rotate(35deg) saturate(2.2) brightness(1.15)', scale: 1.2 },
];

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
  private exits: { x: number; y: number }[] = [];
  // 효과(서버 판정과 무관한 그림). event 메시지로 받아 잠깐 그린다.
  private tracers: Tracer[] = [];
  private readonly hitAt = new Map<number, number>();
  private blood: { x: number; y: number; r: number; rot: number }[] = [];
  private explosions: { x: number; y: number; at: number }[] = [];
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

  /** 맵은 바뀌지 않으므로 한 번만 별도 캔버스에 그려 두고 매 프레임 통째로 복사한다(타일 1,536개를 매번 그리지 않음). */
  setMap(map: MapView): void {
    this.map = map;
    this.exits = [];
    map.rows.forEach((row, y) => [...row].forEach((c, x) => c === 'E' && this.exits.push({ x, y })));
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

  /** 도감용: 좀비 종류 한 마리를 작은 캔버스에 그린다(스프라이트를 아직 못 불러왔으면 불러온 뒤 그린다). */
  drawZombieIcon(canvas: HTMLCanvasElement, type: number): void {
    void this.ready.then(() => {
      const img = this.sprites!.zombie;
      const g = canvas.getContext('2d')!;
      const style = ZOMBIE_STYLES[type] ?? ZOMBIE_STYLES[0];
      const size = Math.min(canvas.width, canvas.height) * 0.5 * style.scale;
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

  clearEffects(): void {
    this.explosions = [];
    this.tracers = [];
    this.blood = [];
    this.hitAt.clear();
    this.lastZombiePos.clear();
  }

  /** 화면(CSS px) → 월드(타일) 좌표 */
  screenToWorld(cam: Camera, sx: number, sy: number): { x: number; y: number } {
    return { x: (sx - this.cssW / 2) / cam.scale + cam.x, y: (sy - this.cssH / 2) / cam.scale + cam.y };
  }

  draw(
    cam: Camera,
    players: ViewPlayer[],
    zombies: ViewZombie[],
    names: Map<number, string>,
    myId: number,
    radius: number,
    exitOpen: boolean,
    now: number,
  ): void {
    const ctx = this.ctx;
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
    if (exitOpen) this.drawOpenExit(now);

    // 핏자국(바닥에 남는 그림)
    ctx.fillStyle = 'rgba(120, 20, 20, 0.55)';
    for (const b of this.blood) {
      ctx.beginPath();
      ctx.ellipse(b.x, b.y, b.r, b.r * 0.7, b.rot, 0, Math.PI * 2);
      ctx.fill();
    }

    // 화면 밖 좀비는 건너뛴다(수백 마리일 수 있으므로).
    const halfW = this.cssW / cam.scale / 2 + 1;
    const halfH = this.cssH / cam.scale / 2 + 1;
    this.lastZombiePos.clear();
    for (const z of zombies) {
      this.lastZombiePos.set(z.id, { x: z.x, y: z.y });
      if (Math.abs(z.x - cam.x) > halfW || Math.abs(z.y - cam.y) > halfH) continue;
      this.drawZombie(z, now - (this.hitAt.get(z.id) ?? -1e9) < HIT_FLASH_MS);
    }

    // 탈락한 사람 → 산 사람 → 나 순서로 그려 살아 있는 캐릭터가 위에 보이게 한다. 탈출한 사람은 맵에서 빠진다.
    const rank = (p: ViewPlayer) => (p.s === 'I' ? 0 : p.id === myId ? 2 : 1);
    const ordered = [...players].filter((p) => p.s !== 'E').sort((a, b) => rank(a) - rank(b));
    for (const p of ordered) this.drawPlayer(p, p.id === myId, radius);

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
      // 총구 화염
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

    // 이름표는 확대 영향 없이 일정한 글자 크기로 그리기 위해 화면 좌표계에서 그린다.
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.font = '600 12px system-ui, sans-serif';
    ctx.textAlign = 'center';
    ctx.lineWidth = 3;
    ctx.strokeStyle = 'rgba(0,0,0,0.75)';
    for (const p of ordered) {
      const sx = (p.x - cam.x) * cam.scale + this.cssW / 2;
      const sy = (p.y - cam.y - SPRITE_TILES / 2) * cam.scale + this.cssH / 2 - 10;
      const label = names.get(p.id) ?? `#${p.id}`;
      ctx.globalAlpha = p.s === 'A' ? 1 : 0.55;
      ctx.strokeText(label, sx, sy);
      ctx.fillStyle = playerColor(p.id);
      ctx.fillText(label, sx, sy);
      // 체력 칸(살아 있을 때만)
      if (p.s !== 'I') {
        for (let i = 0; i < 3; i++) {
          ctx.fillStyle = i < p.hp ? '#e5484d' : 'rgba(255,255,255,0.18)';
          ctx.fillRect(sx - 13 + i * 9, sy + 3, 8, 3);
        }
      }
    }
    ctx.globalAlpha = 1;
  }

  /** 열린 셔터: 초록빛으로 깜빡이며 "EXIT" 표시 */
  private drawOpenExit(now: number): void {
    if (this.exits.length === 0) return;
    const ctx = this.ctx;
    const pulse = 0.35 + 0.25 * Math.sin(now / 200);
    ctx.fillStyle = `rgba(60, 220, 120, ${pulse})`;
    for (const e of this.exits) ctx.fillRect(e.x, e.y, 1, 1);
    const cx = this.exits.reduce((s, e) => s + e.x + 0.5, 0) / this.exits.length;
    const cy = this.exits.reduce((s, e) => s + e.y + 0.5, 0) / this.exits.length;
    ctx.save();
    ctx.translate(cx, cy);
    ctx.rotate(-Math.PI / 2);
    ctx.font = '700 0.7px system-ui, sans-serif';
    ctx.textAlign = 'center';
    ctx.textBaseline = 'middle';
    ctx.fillStyle = '#eafff0';
    ctx.fillText('EXIT', 0, 0);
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

  private drawZombie(z: ViewZombie, flash: boolean): void {
    const img = this.sprites?.zombie;
    if (!img) return;
    const style = ZOMBIE_STYLES[z.type] ?? ZOMBIE_STYLES[0];
    // 맞은 직후에는 밝게 번쩍인다.
    this.ctx.filter = flash ? 'brightness(2.2) saturate(0.4)' : style.filter;
    // 좀비 그림은 몸이 왼쪽, 내민 팔이 오른쪽이라 몸 중심은 그림 높이의 절반 지점쯤이다.
    this.drawSprite(img, z.x, z.y, z.a, img.height / 2 - 4, style.scale);
    this.ctx.filter = 'none';
  }

  private drawPlayer(p: ViewPlayer, isMe: boolean, r: number): void {
    const ctx = this.ctx;
    const img = this.sprites?.players[(p.id - 1) % 8];
    if (isMe && p.s !== 'I') {
      // 내 캐릭터 발밑 표시
      ctx.strokeStyle = 'rgba(255,255,255,0.8)';
      ctx.lineWidth = 0.05;
      ctx.beginPath();
      ctx.arc(p.x, p.y, r + 0.12, 0, Math.PI * 2);
      ctx.stroke();
    }
    if (!img) return;
    ctx.globalAlpha = p.s === 'A' ? 1 : 0.5;
    if (p.s === 'I') ctx.filter = 'grayscale(1) brightness(0.7)'; // 감염(탈락): 흑백
    // 캐릭터 그림은 머리(몸)가 왼쪽, 총이 오른쪽으로 나와 있어 몸 중심 = 그림 높이의 절반 지점
    this.drawSprite(img, p.x, p.y, p.a, img.height / 2);
    ctx.filter = 'none';
    ctx.globalAlpha = 1;
  }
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
  const T = MAP_TILE_PX;
  const layer = document.createElement('canvas');
  layer.width = map.w * T;
  layer.height = map.h * T;
  const g = layer.getContext('2d')!;
  g.imageSmoothingQuality = 'high';
  const at = (x: number, y: number) => (x >= 0 && y >= 0 && x < map.w && y < map.h ? map.rows[y][x] : '#');
  const wallTiles = findWallTiles(map);

  // 1) 바닥: 콘크리트 타일 4종을 위치에 따라 섞어 반복 무늬가 덜 보이게 한다(매번 같은 결과가 나오도록 좌표 해시 사용).
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      const v = ((x * 73856093) ^ (y * 19349663)) >>> 0;
      g.drawImage(sprites.floors[v % sprites.floors.length], x * T, y * T, T, T);
    }
  }
  g.fillStyle = COLORS.floorShade; // 어두운 창고 분위기
  g.fillRect(0, 0, layer.width, layer.height);

  // 2) 특수 바닥: 시작 지점, 좀비 출현 지점, 탈출 셔터
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      const c = at(x, y);
      if (c === 'S') {
        g.fillStyle = COLORS.spawn;
        g.fillRect(x * T, y * T, T, T);
      } else if (c === 'Z') {
        g.fillStyle = COLORS.zombieSpawn;
        g.beginPath();
        g.arc((x + 0.5) * T, (y + 0.5) * T, T * 0.45, 0, Math.PI * 2);
        g.fill();
      } else if (c === 'E') {
        // 닫힌 셔터: 노랑·검정 경고 줄무늬. 5일 차에 열림 상태를 따로 그린다.
        g.save();
        g.beginPath();
        g.rect(x * T, y * T, T, T);
        g.clip();
        g.fillStyle = COLORS.exitDark;
        g.fillRect(x * T, y * T, T, T);
        g.strokeStyle = COLORS.exitStripe;
        g.lineWidth = T * 0.14;
        for (let k = -T; k < T * 2; k += T * 0.35) {
          g.beginPath();
          g.moveTo(x * T + k, y * T);
          g.lineTo(x * T + k - T, y * T + T);
          g.stroke();
        }
        g.restore();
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
