/**
 * 내 캐릭터 예측(클라이언트 측 예측 + 서버 보정).
 *
 * 판정은 여전히 서버가 한다. 화면은 키를 누른 순간 서버와 "같은 규칙"(속도, 축 분리 벽 충돌)으로 내 캐릭터를 먼저 움직여 그리고,
 * 서버 스냅숏이 오면 거기 적힌 q(서버가 반영한 마지막 입력 번호)까지는 서버 위치를 믿고, q 뒤의 입력만 다시 계산한다.
 * 어긋난 만큼은 그림 위치에서 짧게 미끄러지듯 따라가게 해서(시각 보정) 캐릭터가 순간이동해 보이지 않게 한다.
 *
 * 서버 쪽 코드: TileCollider.move / overlapsWall, World.setInput(정규화), World.moveHumans(속도 × DT, 바리케이드도 벽).
 * 같은 double 연산 순서를 따르므로 같은 입력이면 같은 결과가 나온다(차이는 스냅숏의 소수 둘째 자리 반올림뿐).
 */

const EPS = 1e-6;
/** 이보다 크게 어긋나면(재접속, 서버만 아는 이동 등) 미끄러지지 않고 바로 맞춘다. 타일 단위 */
const SNAP_DISTANCE = 2;
/** 시각 보정이 줄어드는 시간 상수(ms). 클수록 부드럽지만 서버 위치와 오래 어긋나 보인다. */
const SMOOTH_MS = 80;
/** 서버 응답이 오지 않을 때 쌓아 둘 입력 수의 상한(20Hz × 5초) */
const MAX_PENDING = 100;

export interface WallMap {
  w: number;
  h: number;
  rows: string[];
}

/**
 * 맵 문자열의 벽('#') + 스냅숏으로 받은 바리케이드 격자. 맵 밖은 벽으로 본다(서버 Terrain.isWall과 같음).
 */
export class WallGrid {
  private readonly walls: Uint8Array;
  private readonly barricades: Uint8Array;

  constructor(readonly map: WallMap) {
    this.walls = new Uint8Array(map.w * map.h);
    this.barricades = new Uint8Array(map.w * map.h);
    for (let y = 0; y < map.h; y++) {
      const row = map.rows[y] ?? '';
      for (let x = 0; x < map.w; x++) if (row[x] === '#') this.walls[y * map.w + x] = 1;
    }
  }

  /** 스냅숏의 b([tx, ty, 체력%, ...])로 바리케이드를 다시 채운다. */
  setBarricades(flat: number[]): void {
    this.barricades.fill(0);
    for (let i = 0; i + 2 < flat.length; i += 3) {
      const tx = flat[i];
      const ty = flat[i + 1];
      if (tx >= 0 && ty >= 0 && tx < this.map.w && ty < this.map.h) this.barricades[ty * this.map.w + tx] = 1;
    }
  }

  isWall(tx: number, ty: number): boolean {
    if (tx < 0 || ty < 0 || tx >= this.map.w || ty >= this.map.h) return true;
    const i = ty * this.map.w + tx;
    return this.walls[i] === 1 || this.barricades[i] === 1;
  }
}

/** 중심 (x, y), 반지름 r인 정사각형이 벽 타일과 겹치는가(서버 TileCollider.overlapsWall) */
export function overlapsWall(grid: WallGrid, x: number, y: number, r: number): boolean {
  const x0 = Math.floor(x - r);
  const x1 = Math.floor(x + r);
  const y0 = Math.floor(y - r);
  const y1 = Math.floor(y + r);
  for (let ty = y0; ty <= y1; ty++) {
    for (let tx = x0; tx <= x1; tx++) if (grid.isWall(tx, ty)) return true;
  }
  return false;
}

/** (x, y)에서 (dx, dy)만큼 움직인 결과. x 먼저, 그다음 y(축 분리, 서버 TileCollider.move) */
export function moveCircle(grid: WallGrid, x: number, y: number, r: number, dx: number, dy: number): [number, number] {
  let nx = x + dx;
  if (dx !== 0 && overlapsWall(grid, nx, y, r)) {
    nx = dx > 0 ? Math.floor(nx + r) - r - EPS : Math.floor(nx - r) + 1 + r + EPS;
  }
  let ny = y + dy;
  if (dy !== 0 && overlapsWall(grid, nx, ny, r)) {
    ny = dy > 0 ? Math.floor(ny + r) - r - EPS : Math.floor(ny - r) + 1 + r + EPS;
  }
  return [nx, ny];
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
  /** 이 입력으로 한 틱에 움직이는 거리(속도 × 총 배율 × DT). 카운트다운 중이면 0 */
  step: number;
}

export class Predictor {
  /** 예측한 현재 위치(마지막 입력까지 반영) */
  x = 0;
  y = 0;
  /** 한 입력 전 위치. 입력은 50ms마다라서 화면 프레임 사이에는 prev → 현재를 보간해서 그린다. */
  private prevX = 0;
  private prevY = 0;
  /** 그림에만 더하는 보정값. 서버와 어긋난 만큼을 여기에 넣고 시간이 지나며 0으로 줄인다. */
  private offX = 0;
  private offY = 0;
  private pending: PendingInput[] = [];
  /** 직전 보정에서 어긋난 거리(타일). 화면 표시·테스트용 */
  lastCorrection = 0;
  active = false;

  constructor(
    private readonly grid: WallGrid,
    private readonly radius: number,
  ) {}

  /** 서버 위치에서 새로 시작한다(판 시작, 재접속, 부활 등). */
  reset(x: number, y: number): void {
    [x, y] = this.unround(x, y);
    this.x = this.prevX = x;
    this.y = this.prevY = y;
    this.offX = this.offY = 0;
    this.pending = [];
    this.lastCorrection = 0;
    this.active = true;
  }

  deactivate(): void {
    this.active = false;
    this.pending = [];
  }

  /** 입력 하나를 보내면서 같은 입력으로 한 틱만큼 미리 움직인다. */
  apply(seq: number, mx: number, my: number, step: number): void {
    [mx, my] = normalize(mx, my);
    this.pending.push({ seq, mx, my, step });
    if (this.pending.length > MAX_PENDING) this.pending.shift();
    this.prevX = this.x;
    this.prevY = this.y;
    [this.x, this.y] = this.simulate(this.x, this.y, this.pending[this.pending.length - 1]);
  }

  /**
   * 서버 스냅숏으로 보정. (sx, sy)는 서버가 입력 ack까지 반영한 위치.
   * ack 이하의 입력은 버리고, 서버 위치에서 남은 입력을 다시 계산한 곳을 새 예측 위치로 삼는다.
   */
  reconcile(sx: number, sy: number, ack: number): void {
    if (!this.active) return;
    while (this.pending.length > 0 && this.pending[0].seq <= ack) this.pending.shift();
    let [x, y] = this.unround(sx, sy);
    for (const p of this.pending) [x, y] = this.simulate(x, y, p);

    const dx = x - this.x;
    const dy = y - this.y;
    const err = Math.hypot(dx, dy);
    this.lastCorrection = err;
    if (err === 0) return;
    if (err > SNAP_DISTANCE) {
      this.x = this.prevX = x;
      this.y = this.prevY = y;
      this.offX = this.offY = 0;
      return;
    }
    // 위치는 바로 고치되, 그림이 튀지 않게 고친 만큼을 보정값으로 빼 두었다가 서서히 줄인다.
    this.x = x;
    this.y = y;
    this.prevX += dx;
    this.prevY += dy;
    this.offX -= dx;
    this.offY -= dy;
  }

  /** 프레임마다 보정값을 줄인다. */
  decay(dtMs: number): void {
    const k = Math.exp(-Math.max(0, dtMs) / SMOOTH_MS);
    this.offX *= k;
    this.offY *= k;
    if (Math.abs(this.offX) < 1e-4) this.offX = 0;
    if (Math.abs(this.offY) < 1e-4) this.offY = 0;
  }

  /** 그릴 위치. alpha는 다음 입력까지 지난 비율(0~1) */
  renderPos(alpha: number): { x: number; y: number } {
    const t = Math.min(1, Math.max(0, alpha));
    return {
      x: this.prevX + (this.x - this.prevX) * t + this.offX,
      y: this.prevY + (this.y - this.prevY) * t + this.offY,
    };
  }

  get pendingCount(): number {
    return this.pending.length;
  }

  private simulate(x: number, y: number, p: PendingInput): [number, number] {
    if (p.step === 0 || (p.mx === 0 && p.my === 0)) return [x, y];
    return moveCircle(this.grid, x, y, this.radius, p.mx * p.step, p.my * p.step);
  }

  /**
   * 스냅숏 좌표는 소수 둘째 자리로 반올림돼 오므로, 벽에 붙어 있던 위치가 반올림 때문에 벽과 살짝 겹칠 수 있다.
   * 겹친 채로 다시 계산하면 벽을 따라 미끄러지는 이동이 막히므로, 0.01 안쪽에서 겹치지 않는 가장 가까운 점으로 옮긴다.
   */
  private unround(x: number, y: number): [number, number] {
    if (!overlapsWall(this.grid, x, y, this.radius)) return [x, y];
    const d = 0.01;
    for (const [ox, oy] of [[-d, 0], [d, 0], [0, -d], [0, d], [-d, -d], [d, -d], [-d, d], [d, d]]) {
      if (!overlapsWall(this.grid, x + ox, y + oy, this.radius)) return [x + ox, y + oy];
    }
    return [x, y];
  }
}
