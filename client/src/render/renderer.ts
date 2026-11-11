import type { ViewPlayer } from '../game/snapshotBuffer';
import type { MapView } from '../net/protocol';

/**
 * Canvas 그리기는 이 파일에 모은다(설계 문서 9-(c)). 나중에 PixiJS 등으로 바꿀 때 이 파일만 바꾸면 된다.
 * 월드 좌표 단위는 타일이고, 1타일 = TILE px로 그린 뒤 화면 크기에 맞게 확대·축소한다.
 */

export const TILE = 32;
/** 화면 가로에 보이는 타일 수. 맵 전체(48칸)가 아니라 주변만 보여 주고 카메라가 따라간다. */
const VIEW_TILES_X = 26;

const COLORS = {
  background: '#0e1014',
  floor: '#1f232b',
  floorAlt: '#22262f',
  wall: '#454c5c',
  wallTop: '#5a6274',
  spawn: '#24392c',
  zombieSpawn: '#3a2224',
  exit: '#5a4718',
  exitStripe: '#8a6d22',
  name: '#e6e6e6',
};

/** 플레이어 id별 색 (8명) */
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

export class Renderer {
  private readonly ctx: CanvasRenderingContext2D;
  private mapLayer: HTMLCanvasElement | null = null;
  private map: MapView | null = null;
  private cssW = 0;
  private cssH = 0;

  constructor(private readonly canvas: HTMLCanvasElement) {
    this.ctx = canvas.getContext('2d')!;
  }

  /** 맵은 바뀌지 않으므로 한 번만 별도 캔버스에 그려 두고 매 프레임 통째로 복사한다(타일 1,536개를 매번 그리지 않음). */
  setMap(map: MapView): void {
    this.map = map;
    const layer = document.createElement('canvas');
    layer.width = map.w * TILE;
    layer.height = map.h * TILE;
    const g = layer.getContext('2d')!;
    for (let y = 0; y < map.h; y++) {
      for (let x = 0; x < map.w; x++) {
        const c = map.rows[y][x];
        const px = x * TILE;
        const py = y * TILE;
        g.fillStyle = (x + y) % 2 === 0 ? COLORS.floor : COLORS.floorAlt;
        if (c === 'S') g.fillStyle = COLORS.spawn;
        if (c === 'Z') g.fillStyle = COLORS.zombieSpawn;
        g.fillRect(px, py, TILE, TILE);
        if (c === '#') {
          g.fillStyle = COLORS.wall;
          g.fillRect(px, py, TILE, TILE);
          g.fillStyle = COLORS.wallTop;
          g.fillRect(px, py, TILE, 6);
        } else if (c === 'E') {
          // 닫힌 셔터: 줄무늬. 5일 차에 열림 상태를 따로 그린다.
          g.fillStyle = COLORS.exit;
          g.fillRect(px, py, TILE, TILE);
          g.fillStyle = COLORS.exitStripe;
          for (let s = 4; s < TILE; s += 8) g.fillRect(px, py + s, TILE, 3);
        }
      }
    }
    this.mapLayer = layer;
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

  /** 화면(CSS px) → 월드(타일) 좌표 */
  screenToWorld(cam: Camera, sx: number, sy: number): { x: number; y: number } {
    return { x: (sx - this.cssW / 2) / cam.scale + cam.x, y: (sy - this.cssH / 2) / cam.scale + cam.y };
  }

  draw(cam: Camera, players: ViewPlayer[], names: Map<number, string>, myId: number, radius: number): void {
    const ctx = this.ctx;
    const dpr = this.canvas.width / Math.max(1, this.cssW);
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.fillStyle = COLORS.background;
    ctx.fillRect(0, 0, this.canvas.width, this.canvas.height);

    // 월드 → 화면 변환: 카메라 위치가 화면 중앙에 오도록
    const s = cam.scale * dpr;
    ctx.setTransform(s, 0, 0, s, (this.cssW / 2 - cam.x * cam.scale) * dpr, (this.cssH / 2 - cam.y * cam.scale) * dpr);

    if (this.mapLayer && this.map) {
      ctx.imageSmoothingEnabled = false;
      ctx.drawImage(this.mapLayer, 0, 0, this.map.w, this.map.h);
    }

    // 내 캐릭터를 마지막에 그려 항상 위에 보이게 한다.
    const ordered = [...players].sort((a, b) => (a.id === myId ? 1 : 0) - (b.id === myId ? 1 : 0));
    for (const p of ordered) this.drawPlayer(p, p.id === myId, radius);

    // 이름표는 확대 영향 없이 일정한 글자 크기로 그리기 위해 화면 좌표계에서 그린다.
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.font = '12px system-ui, sans-serif';
    ctx.textAlign = 'center';
    for (const p of ordered) {
      const sx = (p.x - cam.x) * cam.scale + this.cssW / 2;
      const sy = (p.y - cam.y - radius) * cam.scale + this.cssH / 2 - 6;
      ctx.globalAlpha = p.s === 'D' ? 0.5 : 1;
      ctx.fillStyle = COLORS.name;
      ctx.fillText(names.get(p.id) ?? `#${p.id}`, sx, sy);
    }
    ctx.globalAlpha = 1;
  }

  private drawPlayer(p: ViewPlayer, isMe: boolean, r: number): void {
    const ctx = this.ctx;
    ctx.globalAlpha = p.s === 'D' ? 0.45 : 1;
    // 조준 방향 표시
    ctx.strokeStyle = 'rgba(255,255,255,0.55)';
    ctx.lineWidth = 0.08;
    ctx.beginPath();
    ctx.moveTo(p.x, p.y);
    ctx.lineTo(p.x + Math.cos(p.a) * r * 2.2, p.y + Math.sin(p.a) * r * 2.2);
    ctx.stroke();
    // 몸
    ctx.fillStyle = playerColor(p.id);
    ctx.beginPath();
    ctx.arc(p.x, p.y, r, 0, Math.PI * 2);
    ctx.fill();
    if (isMe) {
      ctx.strokeStyle = '#ffffff';
      ctx.lineWidth = 0.07;
      ctx.stroke();
    }
    ctx.globalAlpha = 1;
  }
}
