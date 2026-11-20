/**
 * 내 캐릭터 예측(클라이언트 측 예측 + 서버 보정).
 *
 * 판정은 여전히 서버가 한다. 화면은 키를 누른 순간 서버와 "같은 규칙"(속도, 축 분리 벽 충돌, 높이·점프)으로 내 캐릭터를 먼저 움직여 그리고,
 * 서버 스냅숏이 오면 거기 적힌 q(서버가 반영한 마지막 입력 번호)까지는 서버 상태를 믿고, q 뒤의 입력만 다시 계산한다.
 * 어긋난 만큼은 그림 위치에서 짧게 미끄러지듯 따라가게 해서(시각 보정) 캐릭터가 순간이동해 보이지 않게 한다.
 *
 * 움직임 규칙은 docs/heights-spec.md 3장을 계산 순서까지 그대로 따른다(서버 World의 사람 이동과 같은 double 연산 순서).
 * 한 틱: ① 점프(땅에 서 있을 때만) → ② 수평 이동(벽·바리케이드·너무 높은 턱·난간에 막힘) → ③ 수직(바닥에 붙기 또는 중력).
 * 같은 입력이면 같은 결과가 나온다(차이는 스냅숏의 소수 둘째 자리 반올림뿐).
 */
import { Heights } from './heights';

const EPS = 1e-6;
/** 이보다 크게 어긋나면(재접속, 서버만 아는 이동 등) 미끄러지지 않고 바로 맞춘다. 타일 단위 */
const SNAP_DISTANCE = 2;
/** 시각 보정이 줄어드는 시간 상수(ms). 클수록 부드럽지만 서버 위치와 오래 어긋나 보인다. */
const SMOOTH_MS = 80;
/** 서버 응답이 오지 않을 때 쌓아 둘 입력 수의 상한(20Hz × 5초) */
const MAX_PENDING = 100;

/** 규칙서 3장의 상수 */
export const STEP_UP = 0.35;
/** 난간이 있는 다리 위에서 이보다 낮은 곳으로는 못 나간다(서버 World.RAIL_DROP) */
export const RAIL_DROP = 0.5;
export const LEDGE_DROP = 1.2;
export const STICK_DOWN = 0.4;
export const GRAVITY = 22;
export const JUMP_V = 6.5;
/** 사다리를 오르는 속도(타일/초)와, 오를 칸을 찾을 때 가려는 방향으로 내다보는 거리 */
export const CLIMB_V = 3.0;
export const CLIMB_REACH = 0.55;
/** 건물 안에서 뛰었을 때 지붕 아래에 남기는 틈 */
const CEILING_GAP = 0.01;
/** 한 틱(초). 서버 Rules.DT */
export const DT = 0.05;

export interface WallMap {
  w: number;
  h: number;
  rows: string[];
  /** 층: '0' = 1층(땅), '1' = 2층, 's' = 계단, 'b' = 낮은 상자. 없으면 전부 1층. 벽 칸의 값은 무시한다 */
  levels?: string[] | null;
  /** 구역 효과(여기서는 난간 'rail'만 쓴다) */
  zones?: { x: number; y: number; w: number; h: number; kind: string }[];
}

/**
 * 맵 문자열의 벽('#') + 스냅숏으로 받은 바리케이드 격자 + 바닥 높이. 맵 밖은 벽으로 본다(서버 Terrain.isWall과 같음).
 */
export class WallGrid {
  private readonly walls: Uint8Array;
  private readonly barricades: Uint8Array;
  /** 바닥 높이(규칙서 2장). 층이 없는 맵은 어디든 0 */
  readonly heights: Heights;
  private readonly railed: Uint8Array;

  constructor(readonly map: WallMap) {
    this.walls = new Uint8Array(map.w * map.h);
    this.barricades = new Uint8Array(map.w * map.h);
    for (let y = 0; y < map.h; y++) {
      const row = map.rows[y] ?? '';
      for (let x = 0; x < map.w; x++) if (row[x] === '#') this.walls[y * map.w + x] = 1;
    }
    this.heights = new Heights(map);
    // 난간이 있는 다리 칸(rail 구역): 그 지붕 위에서는 낮은 곳으로 못 나간다(서버 GameMap.isRailed)
    this.railed = new Uint8Array(map.w * map.h);
    for (const z of map.zones ?? []) {
      if (z.kind !== 'rail') continue;
      for (let y = z.y; y < z.y + z.h; y++) for (let x = z.x; x < z.x + z.w; x++) this.railed[y * map.w + x] = 1;
    }
  }

  isRailed(tx: number, ty: number): boolean {
    return tx >= 0 && ty >= 0 && tx < this.map.w && ty < this.map.h && this.railed[ty * this.map.w + tx] === 1;
  }

  /** 스냅숏의 b([tx, ty, 체력%, ...])로 바리케이드를 다시 채운다. */
  setBarricades(flat: number[]): void {
    this.barricades.fill(0);
    for (let i = 0; i + 2 < flat.length; i += 3) {
      const tx = flat[i];
      const ty = flat[i + 1];
      if (flat[i + 2] >= 300) continue; // 곧 무너질 다리(아직 지나갈 수 있다)
      if (tx >= 0 && ty >= 0 && tx < this.map.w && ty < this.map.h) this.barricades[ty * this.map.w + tx] = 1;
    }
  }

  /** 벽이거나 바리케이드인가(맵 밖은 벽) */
  isWall(tx: number, ty: number): boolean {
    if (tx < 0 || ty < 0 || tx >= this.map.w || ty >= this.map.h) return true;
    const i = ty * this.map.w + tx;
    return this.walls[i] === 1 || this.barricades[i] === 1;
  }

  /** 맵의 고정 벽인가(바리케이드는 빼고. 맵 밖은 벽) */
  isMapWall(tx: number, ty: number): boolean {
    if (tx < 0 || ty < 0 || tx >= this.map.w || ty >= this.map.h) return true;
    return this.walls[ty * this.map.w + tx] === 1;
  }
}

/** 몸의 상태: 위치, 발 높이, 수직 속도, 땅에 서 있는가 */
export interface Body {
  x: number;
  y: number;
  z: number;
  vz: number;
  grounded: boolean;
}

type Solid = (tx: number, ty: number) => boolean;

/**
 * (x, y, z, grounded)인 것에게 막힌 칸(규칙서 3장 2번):
 * 벽·바리케이드이거나, 그 칸에서 나와 가장 가까운 점의 바닥이 너무 높거나(z + STEP_UP 초과),
 * 땅에 서 있을 때 너무 낮은 곳(z - LEDGE_DROP 미만 = 난간).
 */
function solidFor(grid: WallGrid, x: number, y: number, z: number, grounded: boolean, vz = 0): Solid {
  const hs = grid.heights;
  // 층이 없는 맵은 바닥이 어디든 0이라 높이로 막히는 칸이 없다(뛰어올라도 같다) → 벽·바리케이드만 본다(예전과 같은 경로)
  if (hs.flat) return (tx, ty) => grid.isWall(tx, ty);
  // 지붕이 있는 칸(서버 World.tileFloorFor): 지붕 아래에 있으면 건물 안 바닥, 지붕에 닿을 높이면 지붕 위,
  // 그 사이에서 뛰어오르는 중이면 막힘, 그 밖에는 건물 안 바닥(걸어 들어간다)
  const under = hs.isUnder(x, y, z, STEP_UP);
  const rising = !grounded && vz > 0;
  const bx = Math.floor(x);
  const by = Math.floor(y);
  const railTop = hs.roofAt(bx, by);
  const onRail = grid.isRailed(bx, by) && !under && z >= railTop - STEP_UP;
  return (tx, ty) => {
    if (grid.isWall(tx, ty)) return true;
    let fh = hs.floorInTile(tx, ty, Math.min(tx + 1, Math.max(tx, x)), Math.min(ty + 1, Math.max(ty, y)));
    const roof = hs.roofAt(tx, ty);
    if (roof > 0 && !under) {
      if (z + STEP_UP >= roof) fh = roof;
      else if (rising && z > fh + STEP_UP) return true;
    }
    if (onRail && fh < railTop - RAIL_DROP) return true; // 난간: 다리 옆으로는 못 나간다(서버 World.MoverSolid와 같은 규칙)
    return fh > z + STEP_UP; // 낮은 쪽은 막지 않는다(난간 없음: 가장자리에서 걸어 나가면 떨어진다)
  };
}

function overlaps(solid: Solid, x: number, y: number, r: number): boolean {
  const x0 = Math.floor(x - r);
  const x1 = Math.floor(x + r);
  const y0 = Math.floor(y - r);
  const y1 = Math.floor(y + r);
  for (let ty = y0; ty <= y1; ty++) {
    for (let tx = x0; tx <= x1; tx++) if (solid(tx, ty)) return true;
  }
  return false;
}

/** x 먼저, 그다음 y(축 분리, 서버 TileCollider.move) */
function moveWith(solid: Solid, x: number, y: number, r: number, dx: number, dy: number): [number, number] {
  let nx = x + dx;
  if (dx !== 0 && overlaps(solid, nx, y, r)) {
    nx = dx > 0 ? Math.floor(nx + r) - r - EPS : Math.floor(nx - r) + 1 + r + EPS;
  }
  let ny = y + dy;
  if (dy !== 0 && overlaps(solid, nx, ny, r)) {
    ny = dy > 0 ? Math.floor(ny + r) - r - EPS : Math.floor(ny - r) + 1 + r + EPS;
  }
  return [nx, ny];
}

/** 중심 (x, y), 반지름 r인 정사각형이 벽·바리케이드 타일과 겹치는가(서버 TileCollider.overlapsWall). 높이는 보지 않는다 */
export function overlapsWall(grid: WallGrid, x: number, y: number, r: number): boolean {
  return overlaps((tx, ty) => grid.isWall(tx, ty), x, y, r);
}

/** (x, y)에서 (dx, dy)만큼 움직인 결과(벽·바리케이드만 보는 평면 이동). x 먼저, 그다음 y */
export function moveCircle(grid: WallGrid, x: number, y: number, r: number, dx: number, dy: number): [number, number] {
  return moveWith((tx, ty) => grid.isWall(tx, ty), x, y, r, dx, dy);
}

/**
 * 발밑 바닥 높이(규칙서 3장 4번): 가운데와 네 모서리 가운데 벽 칸이 아닌 점의 바닥 중 z + STEP_UP 이하인 것의 최댓값.
 * 하나도 없으면 가운데의 바닥 높이.
 */
export function groundUnder(grid: WallGrid, x: number, y: number, z: number, r: number, under = false, before = z): number {
  const hs = grid.heights;
  if (hs.flat) return 0;
  let best = -Infinity;
  const limit = z + STEP_UP;
  const at = (px: number, py: number) => {
    if (grid.isMapWall(Math.floor(px), Math.floor(py))) return;
    if (!under) {
      // 지붕 위: 지붕에 닿을 높이이거나 방금까지 지붕보다 위에 있었으면 지붕이 바닥이다
      const roof = hs.roofAt(Math.floor(px), Math.floor(py));
      if (roof > 0 && (roof <= limit || before >= roof)) {
        if (roof > best) best = roof;
        return;
      }
    }
    const fh = hs.floorAt(px, py);
    if (fh <= limit && fh > best) best = fh;
  };
  at(x, y);
  at(x - r, y - r);
  at(x + r, y - r);
  at(x + r, y + r);
  at(x - r, y + r);
  return best === -Infinity ? hs.floorAt(x, y) : best;
}

/**
 * 한 틱(규칙서 3장). b를 직접 바꾼다. dx, dy는 이번 틱의 수평 이동량, jump는 점프 입력.
 */
export function stepBody(grid: WallGrid, b: Body, r: number, dx: number, dy: number, jump: boolean): void {
  // 1. 점프
  if (jump && b.grounded) {
    b.vz = JUMP_V;
    b.grounded = false;
  }
  // 2. 수평 이동: 막힌 칸은 이동 전의 (x, y, z, grounded)로 정한다
  if (dx !== 0 || dy !== 0) {
    const solid = solidFor(grid, b.x, b.y, b.z, b.grounded, b.vz);
    [b.x, b.y] = moveWith(solid, b.x, b.y, r, dx, dy);
  }
  // 3. 수직. 먼저 사다리: 사다리 칸에서 가려는 쪽의 칸이 너무 높아 막혀 있으면 그 높이까지 오른다(서버 World.climb)
  if ((dx !== 0 || dy !== 0) && !grid.heights.flat) {
    const hs = grid.heights;
    const cx = Math.floor(b.x);
    const cy = Math.floor(b.y);
    if (hs.isLadder(cx, cy)) {
      const len = Math.hypot(dx, dy);
      const tx = Math.floor(b.x + (dx / len) * CLIMB_REACH);
      const ty = Math.floor(b.y + (dy / len) * CLIMB_REACH);
      if ((tx !== cx || ty !== cy) && !grid.isWall(tx, ty) && hs.roofAt(tx, ty) <= 0) {
        const fh = hs.floorInTile(tx, ty, b.x, b.y);
        if (fh > b.z + STEP_UP) {
          b.z = Math.min(b.z + CLIMB_V * DT, fh);
          b.vz = 0;
          b.grounded = true;
          return;
        }
      }
    }
  }
  const under = grid.heights.isUnder(b.x, b.y, b.z, STEP_UP);
  if (b.grounded) {
    const g = groundUnder(grid, b.x, b.y, b.z, r, under, b.z);
    if (g < b.z - STICK_DOWN) {
      b.grounded = false; // 떨어지기 시작
      b.vz = 0;
    } else {
      b.z = g;
    }
  }
  if (!b.grounded) {
    const before = b.z;
    b.vz -= GRAVITY * DT;
    b.z += b.vz * DT;
    if (under && b.vz > 0) {
      // 건물 안에서 뛰면 머리 위 지붕에 막힌다
      const cap = grid.heights.roofAt(Math.floor(b.x), Math.floor(b.y)) - STEP_UP - CEILING_GAP;
      if (b.z > cap) {
        b.z = cap;
        b.vz = 0;
      }
    }
    const g = groundUnder(grid, b.x, b.y, b.z, r, under, before);
    if (b.z <= g) {
      b.z = g;
      b.vz = 0;
      b.grounded = true;
    }
  }
}

/** 서버 World.setInput과 같은 정규화: 길이가 1보다 크면 1로 줄인다. */
export function normalize(mx: number, my: number): [number, number] {
  if (!Number.isFinite(mx) || !Number.isFinite(my)) return [0, 0];
  const len = Math.hypot(mx, my);
  return len > 1 ? [mx / len, my / len] : [mx, my];
}

interface PendingInput {
  seq: number;
  mx: number;
  my: number;
  /** 이 입력으로 한 틱에 움직이는 거리(속도 × DT). 카운트다운 중이면 0(그때는 서버가 움직이지 않으므로 점프도 예측하지 않는다) */
  step: number;
  jump: boolean;
}

export class Predictor {
  /** 예측한 현재 상태(마지막 입력까지 반영) */
  x = 0;
  y = 0;
  z = 0;
  vz = 0;
  grounded = true;
  /** 한 입력 전 위치. 입력은 50ms마다라서 화면 프레임 사이에는 prev → 현재를 보간해서 그린다. */
  private prevX = 0;
  private prevY = 0;
  private prevZ = 0;
  /** 그림에만 더하는 보정값. 서버와 어긋난 만큼을 여기에 넣고 시간이 지나며 0으로 줄인다. */
  private offX = 0;
  private offY = 0;
  private offZ = 0;
  private pending: PendingInput[] = [];
  /** 직전 보정에서 어긋난 거리(타일, 수평). 화면 표시·테스트용 */
  lastCorrection = 0;
  active = false;

  constructor(
    private readonly grid: WallGrid,
    private readonly radius: number,
  ) {}

  /**
   * 서버 상태에서 새로 시작한다(판 시작, 재접속, 부활 등).
   * z를 주지 않으면 그 자리의 바닥에 서 있는 것으로 본다.
   */
  reset(x: number, y: number, z?: number, vz = 0, grounded = true): void {
    const b = this.fromServer(x, y, z, vz, grounded);
    this.x = this.prevX = b.x;
    this.y = this.prevY = b.y;
    this.z = this.prevZ = b.z;
    this.vz = b.vz;
    this.grounded = b.grounded;
    this.offX = this.offY = this.offZ = 0;
    this.pending = [];
    this.lastCorrection = 0;
    this.active = true;
  }

  deactivate(): void {
    this.active = false;
    this.pending = [];
  }

  /** 입력 하나를 보내면서 같은 입력으로 한 틱만큼 미리 움직인다. jump: 스페이스를 누르고 있는가 */
  apply(seq: number, mx: number, my: number, step: number, jump = false): void {
    [mx, my] = normalize(mx, my);
    const p: PendingInput = { seq, mx, my, step, jump };
    this.pending.push(p);
    if (this.pending.length > MAX_PENDING) this.pending.shift();
    this.prevX = this.x;
    this.prevY = this.y;
    this.prevZ = this.z;
    this.simulate(this, p);
  }

  /**
   * 서버 스냅숏으로 보정. (sx, sy, sz, svz, sgr)는 서버가 입력 ack까지 반영한 상태.
   * ack 이하의 입력은 버리고, 서버 상태에서 남은 입력을 다시 계산한 곳을 새 예측으로 삼는다.
   */
  reconcile(sx: number, sy: number, ack: number, sz?: number, svz = 0, sgr = true): void {
    if (!this.active) return;
    while (this.pending.length > 0 && this.pending[0].seq <= ack) this.pending.shift();
    const b = this.fromServer(sx, sy, sz, svz, sgr);
    for (const p of this.pending) this.simulate(b, p);

    const dx = b.x - this.x;
    const dy = b.y - this.y;
    const dz = b.z - this.z;
    const err = Math.hypot(dx, dy);
    this.lastCorrection = err;
    this.vz = b.vz;
    this.grounded = b.grounded;
    if (err === 0 && dz === 0) return;
    if (err > SNAP_DISTANCE) {
      this.x = this.prevX = b.x;
      this.y = this.prevY = b.y;
      this.z = this.prevZ = b.z;
      this.offX = this.offY = this.offZ = 0;
      return;
    }
    // 위치는 바로 고치되, 그림이 튀지 않게 고친 만큼을 보정값으로 빼 두었다가 서서히 줄인다.
    this.x = b.x;
    this.y = b.y;
    this.z = b.z;
    this.prevX += dx;
    this.prevY += dy;
    this.prevZ += dz;
    this.offX -= dx;
    this.offY -= dy;
    this.offZ -= dz;
  }

  /** 프레임마다 보정값을 줄인다. */
  decay(dtMs: number): void {
    const k = Math.exp(-Math.max(0, dtMs) / SMOOTH_MS);
    this.offX *= k;
    this.offY *= k;
    this.offZ *= k;
    if (Math.abs(this.offX) < 1e-4) this.offX = 0;
    if (Math.abs(this.offY) < 1e-4) this.offY = 0;
    if (Math.abs(this.offZ) < 1e-4) this.offZ = 0;
  }

  /** 그릴 위치(z = 발 높이). alpha는 다음 입력까지 지난 비율(0~1) */
  renderPos(alpha: number): { x: number; y: number; z: number } {
    const t = Math.min(1, Math.max(0, alpha));
    return {
      x: this.prevX + (this.x - this.prevX) * t + this.offX,
      y: this.prevY + (this.y - this.prevY) * t + this.offY,
      z: this.prevZ + (this.z - this.prevZ) * t + this.offZ,
    };
  }

  get pendingCount(): number {
    return this.pending.length;
  }

  /** 입력 하나를 b에 적용한다. 카운트다운 중(step 0)에는 서버가 움직이지 않으므로 아무것도 하지 않는다 */
  private simulate(b: Body, p: PendingInput): void {
    if (p.step === 0) return;
    stepBody(this.grid, b, this.radius, p.mx * p.step, p.my * p.step, p.jump);
  }

  /** 스냅숏으로 받은 값을 계산에 쓸 상태로 */
  private fromServer(x: number, y: number, z: number | undefined, vz: number, grounded: boolean): Body {
    if (z === undefined) {
      // 높이를 받지 못했으면 그 자리의 바닥에 서 있는 것으로 본다
      const floor = this.grid.heights.floorAt(x, y);
      const [ux, uy] = this.unround(x, y, floor, true);
      return { x: ux, y: uy, z: groundUnder(this.grid, ux, uy, floor, this.radius), vz: 0, grounded: true };
    }
    const [ux, uy] = this.unround(x, y, z, grounded);
    return { x: ux, y: uy, z, vz, grounded };
  }

  /**
   * 스냅숏 좌표는 소수 둘째 자리로 반올림돼 오므로, 벽(또는 높은 턱·난간)에 붙어 있던 위치가 반올림 때문에 살짝 겹칠 수 있다.
   * 겹친 채로 다시 계산하면 벽을 따라 미끄러지는 이동이 막히므로, 0.01 안쪽에서 겹치지 않는 가장 가까운 점으로 옮긴다.
   */
  private unround(x: number, y: number, z: number, grounded: boolean): [number, number] {
    // 막힌 칸은 받은 위치 기준으로 정한다(0.01 옮기는 동안 바뀌지 않게)
    const solid = solidFor(this.grid, x, y, z, grounded);
    if (!overlaps(solid, x, y, this.radius)) return [x, y];
    const d = 0.01;
    for (const [ox, oy] of [[-d, 0], [d, 0], [0, -d], [0, d], [-d, -d], [d, -d], [-d, d], [d, d]]) {
      if (!overlaps(solid, x + ox, y + oy, this.radius)) return [x + ox, y + oy];
    }
    return [x, y];
  }
}
