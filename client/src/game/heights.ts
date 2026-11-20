/**
 * 바닥 높이(규칙서 docs/heights-spec.md 1·2장). 서버(Java)와 똑같은 순서로 배정밀도(Float64)로 계산한다.
 * 기준 구현: tools/heights_ref.py, 검사용 표: docs/heights-vectors.json.
 *
 * levels의 글자: '0' = 1층(높이 0), '1' = 2층(1.6), '2' = 3층(3.2), 's' = 계단(낮은 끝에서 높은 끝으로 기운 경사면),
 * 'b' = 낮은 상자(0.8), 'f' = 울타리(0.8), 'd' = 문(1.6), 'B' = 큰 상자(2.4), 'l' = 사다리(맞닿은 칸 가운데 가장 낮은 바닥),
 * 'u' = 2층 건물의 1층 안(바닥 0, 위에 지붕 1.6), 'w' = 3층 높이 건물의 1층 안(바닥 0, 지붕 3.2), 'c' = 2단 상자(1.6).
 * 벽 칸의 값은 무시한다. levels가 없으면 전부 1층.
 */

/** 2층 바닥 높이, 낮은 상자 높이(타일) */
export const UPPER_H = 1.6;
export const BOX_H = 0.8;
export const DOOR_H = 1.6;
export const BIGBOX_H = 2.4;
export const THIRD_H = 3.2;

/** 칸 종류 */
export const KIND_WALL = 0;
export const KIND_GROUND = 1;
export const KIND_UPPER = 2;
export const KIND_STAIRS = 3;
export const KIND_BOX = 4;
export const KIND_FENCE = 5;
export const KIND_DOOR = 6;
export const KIND_BIGBOX = 7;
export const KIND_THIRD = 8;
export const KIND_LADDER = 9;
/** 건물 안: 바닥은 1층이고 그 위에 2층(1.6)·3층(3.2) 바닥이 지붕처럼 한 겹 더 있다 */
export const KIND_UNDER2 = 10;
export const KIND_UNDER3 = 11;
/** 2단 상자(높이 1.6) */
export const KIND_BOX2 = 12;
/** levels 줄의 글자(위치 + 1 = 칸 종류). 서버 GameMap.LEVEL_CHARS */
export const LEVEL_CHARS = '01sbfdB2luwc';
/** 평평한 칸의 바닥 높이(칸 종류로 찾는다. 계단·사다리는 따로 계산) */
const FLAT_H = [0, 0, UPPER_H, 0, BOX_H, BOX_H, DOOR_H, BIGBOX_H, THIRD_H, 0, 0, 0, DOOR_H];

export interface HeightSource {
  w: number;
  h: number;
  rows: string[];
  levels?: string[] | null;
}

/** 이웃을 보는 순서(규칙서 2장 3번): (1,0), (-1,0), (0,1), (0,-1) */
const DX = [1, -1, 0, 0];
const DY = [0, 0, 1, -1];

export class Heights {
  readonly w: number;
  readonly h: number;
  /** 칸 종류(KIND_*). 벽·맵 밖은 KIND_WALL */
  private readonly kind: Uint8Array;
  /** 계단 칸의 오르는 방향과 양 끝 높이(계단이 아닌 칸은 0) */
  private readonly ux: Int8Array;
  private readonly uy: Int8Array;
  private readonly low: Float64Array;
  private readonly high: Float64Array;
  /** 2층·계단·상자가 하나도 없는 맵(모든 바닥이 높이 0) */
  readonly flat: boolean;

  constructor(map: HeightSource) {
    const w = (this.w = map.w);
    const h = (this.h = map.h);
    const n = w * h;
    const kind = (this.kind = new Uint8Array(n));
    this.ux = new Int8Array(n);
    this.uy = new Int8Array(n);
    this.low = new Float64Array(n);
    this.high = new Float64Array(n);
    let flat = true;
    for (let y = 0; y < h; y++) {
      const row = map.rows[y] ?? '';
      const lrow = map.levels?.[y] ?? '';
      for (let x = 0; x < w; x++) {
        if (row[x] === '#' || row[x] === undefined) continue; // 벽(0)
        const c = lrow[x];
        const found = c === undefined ? -1 : LEVEL_CHARS.indexOf(c);
        const k = found < 0 ? KIND_GROUND : found + 1;
        kind[y * w + x] = k;
        if (k !== KIND_GROUND) flat = false;
      }
    }
    this.flat = flat;
    if (flat) return;

    // lift: 2층 1, 계단은 0~1 사이, 나머지(1층·상자) 0
    const lift = new Float64Array(n);
    for (let i = 0; i < n; i++) if (kind[i] === KIND_UPPER) lift[i] = 1;
    /** target 종류 칸과 맞닿은 계단 칸을 1로 두고 계단 칸끼리 퍼져 나간 걸음 수 */
    const steps = (target: number): Int32Array => {
      const d = new Int32Array(n);
      const queue: number[] = [];
      for (let y = 0; y < h; y++) {
        for (let x = 0; x < w; x++) {
          if (kind[y * w + x] !== KIND_STAIRS) continue;
          for (let k = 0; k < 4; k++) {
            const nx = x + DX[k];
            const ny = y + DY[k];
            const nk = nx >= 0 && nx < w && ny >= 0 && ny < h ? kind[ny * w + nx] : KIND_WALL;
            // 건물 안의 바닥도 1층으로 센다
            if (nk === target || (target === KIND_GROUND && (nk === KIND_UNDER2 || nk === KIND_UNDER3))) {
              d[y * w + x] = 1;
              queue.push(y * w + x);
              break;
            }
          }
        }
      }
      for (let head = 0; head < queue.length; head++) {
        const cur = queue[head];
        const x = cur % w;
        const y = (cur - x) / w;
        for (let k = 0; k < 4; k++) {
          const nx = x + DX[k];
          const ny = y + DY[k];
          if (nx >= 0 && nx < w && ny >= 0 && ny < h && kind[ny * w + nx] === KIND_STAIRS && d[ny * w + nx] === 0) {
            d[ny * w + nx] = d[cur] + 1;
            queue.push(ny * w + nx);
          }
        }
      }
      return d;
    };
    const down = steps(KIND_GROUND);
    const up = steps(KIND_UPPER);
    for (let i = 0; i < n; i++) {
      if (kind[i] !== KIND_STAIRS) continue;
      const a = down[i];
      const b = up[i];
      lift[i] = a > 0 && b > 0 ? (a - 0.5) / (a + b - 1) : a > 0 ? 0.25 : b > 0 ? 0.75 : 0.5;
    }

    // 계단 칸마다 오르는 방향과 양 끝 높이
    for (let y = 0; y < h; y++) {
      for (let x = 0; x < w; x++) {
        const i = y * w + x;
        if (kind[i] !== KIND_STAIRS) continue;
        const v = lift[i];
        let ux = 0;
        let uy = -1;
        let hi = -1;
        let lux = 0;
        let luy = 1;
        let lo = 2;
        for (let k = 0; k < 4; k++) {
          const nx = x + DX[k];
          const ny = y + DY[k];
          if (this.kindAt(nx, ny) === KIND_WALL) continue;
          const nv = lift[ny * w + nx];
          if (nv > v && nv > hi) {
            hi = nv;
            ux = DX[k];
            uy = DY[k];
          }
          if (nv < v && nv < lo) {
            lo = nv;
            lux = DX[k];
            luy = DY[k];
          }
        }
        if (hi < 0) {
          ux = -lux;
          uy = -luy;
        }
        const hiKind = hi >= 0 ? this.kindAt(x + ux, y + uy) : KIND_WALL;
        const back = this.kindAt(x - ux, y - uy);
        const loKind = lo <= 1 ? back : KIND_WALL;
        const high = (hi < 0 ? v : hiKind === KIND_STAIRS ? (v + hi) / 2 : hi) * UPPER_H;
        const lowN = back !== KIND_WALL ? lift[(y - uy) * w + (x - ux)] : v;
        const low = (loKind === KIND_STAIRS ? (v + lowN) / 2 : loKind === KIND_WALL ? v : lowN) * UPPER_H;
        this.ux[i] = ux;
        this.uy[i] = uy;
        this.low[i] = low;
        this.high[i] = high;
      }
    }
    // 사다리 칸의 바닥: 상하좌우로 맞닿은 칸(벽·사다리 제외) 중심 높이의 최솟값. 없으면 0 (low에 둔다)
    for (let y = 0; y < h; y++) {
      for (let x = 0; x < w; x++) {
        const i = y * w + x;
        if (kind[i] !== KIND_LADDER) continue;
        let base = Infinity;
        for (let k = 0; k < 4; k++) {
          const nx = x + DX[k];
          const ny = y + DY[k];
          const nk = this.kindAt(nx, ny);
          if (nk === KIND_WALL || nk === KIND_LADDER) continue;
          base = Math.min(base, this.floorInTile(nx, ny, nx + 0.5, ny + 0.5));
        }
        this.low[i] = base === Infinity ? 0 : base;
      }
    }
  }

  /** 칸 위에 한 겹 더 있는 바닥(지붕)의 높이. 없으면 0 */
  roofAt(tx: number, ty: number): number {
    const k = this.kindAt(tx, ty);
    return k === KIND_UNDER2 ? UPPER_H : k === KIND_UNDER3 ? THIRD_H : 0;
  }

  /** 높이 z에 있는 것이 (x, y)에서 지붕 아래(건물 안)에 있는가. stepUp = 걸어 오르는 턱(0.35) */
  isUnder(x: number, y: number, z: number, stepUp = 0.35): boolean {
    const roof = this.roofAt(Math.floor(x), Math.floor(y));
    return roof > 0 && z + stepUp < roof;
  }

  isLadder(tx: number, ty: number): boolean {
    return !this.flat && this.kindAt(tx, ty) === KIND_LADDER;
  }

  /** 칸 종류. 맵 밖은 벽 */
  kindAt(tx: number, ty: number): number {
    if (tx < 0 || ty < 0 || tx >= this.w || ty >= this.h) return KIND_WALL;
    return this.kind[ty * this.w + tx];
  }

  isStairs(tx: number, ty: number): boolean {
    return this.kindAt(tx, ty) === KIND_STAIRS;
  }

  /** 칸 (tx, ty)의 바닥 높이를 (x, y)에서 잰 값. (x, y)는 그 칸 안으로 잘라서 쓴다. 벽·맵 밖은 0 */
  floorInTile(tx: number, ty: number, x: number, y: number): number {
    const k = this.kindAt(tx, ty);
    if (k === KIND_LADDER) return this.low[ty * this.w + tx];
    if (k !== KIND_STAIRS) return FLAT_H[k];
    const i = ty * this.w + tx;
    const fx = Math.min(1, Math.max(0, x - tx));
    const fy = Math.min(1, Math.max(0, y - ty));
    const ux = this.ux[i];
    const t = ux !== 0 ? (ux > 0 ? fx : 1 - fx) : this.uy[i] > 0 ? fy : 1 - fy;
    return this.low[i] + (this.high[i] - this.low[i]) * t;
  }

  /** (x, y)의 바닥 높이 */
  floorAt(x: number, y: number): number {
    return this.flat ? 0 : this.floorInTile(Math.floor(x), Math.floor(y), x, y);
  }

  /** 칸 가운데의 바닥 높이 */
  tileCenter(tx: number, ty: number): number {
    return this.floorInTile(tx, ty, tx + 0.5, ty + 0.5);
  }

  /** 칸의 네 모서리 높이: 왼위(0), 오른위(1), 오른아래(2), 왼아래(3). 도형을 만들 때 쓴다 */
  corner(tx: number, ty: number, k: number): number {
    return this.floorInTile(tx, ty, tx + (k === 1 || k === 2 ? 1 : 0), ty + (k >= 2 ? 1 : 0));
  }
}
