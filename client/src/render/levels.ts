/**
 * 높낮이(1층·2층·계단)를 그림에 쓰기 위한 계산. 판정(이동·사격)은 서버와 predictor.ts가 하고, 여기는 "얼마나 높아 보이게 그릴까"만 다룬다.
 * 맵의 levels: '0' = 1층(땅), '1' = 2층, 's' = 계단. 없거나 null이면 전부 1층. 벽 칸의 값은 무시한다.
 */

export interface LevelMap {
  w: number;
  h: number;
  rows: string[];
  levels?: string[] | null;
}

/**
 * 칸마다 높이를 구한다: 0 = 1층(땅)·벽, 1 = 2층, 계단은 0과 1 사이(1층 쪽 끝에서 2층 쪽 끝으로 갈수록 커진다).
 * 계단 값은 "1층까지 몇 칸, 2층까지 몇 칸"(계단 칸끼리의 BFS)으로 정한다. 예: 4칸짜리 계단은 0.125 · 0.375 · 0.625 · 0.875.
 * 층이 없는 맵(levels가 없거나 전부 1층)은 null.
 */
export function buildLift(map: LevelMap): Float32Array | null {
  const lv = map.levels;
  if (!lv) return null;
  const w = map.w;
  const n = map.w * map.h;
  const lift = new Float32Array(n);
  const kind = new Uint8Array(n); // 0 = 벽, 1 = 1층, 2 = 2층, 3 = 계단
  let any = false;
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < w; x++) {
      if (map.rows[y][x] === '#') continue;
      const c = lv[y]?.[x];
      kind[y * w + x] = c === '1' ? 2 : c === 's' ? 3 : 1;
      if (c === '1') lift[y * w + x] = 1;
      if (c === '1' || c === 's') any = true;
    }
  }
  if (!any) return null;
  const neighbors = (i: number): number[] => {
    const x = i % w;
    const out: number[] = [];
    if (x > 0) out.push(i - 1);
    if (x < w - 1) out.push(i + 1);
    if (i >= w) out.push(i - w);
    if (i + w < n) out.push(i + w);
    return out;
  };
  // target 층(1 = 1층, 2 = 2층)에 닿은 계단 칸을 1로 두고 계단 칸을 따라 퍼져 나간 걸음 수
  const steps = (target: number): Int32Array => {
    const d = new Int32Array(n);
    const queue: number[] = [];
    for (let i = 0; i < n; i++) {
      if (kind[i] === 3 && neighbors(i).some((j) => kind[j] === target)) {
        d[i] = 1;
        queue.push(i);
      }
    }
    for (let head = 0; head < queue.length; head++) {
      const cur = queue[head];
      for (const j of neighbors(cur)) {
        if (kind[j] === 3 && d[j] === 0) {
          d[j] = d[cur] + 1;
          queue.push(j);
        }
      }
    }
    return d;
  };
  const down = steps(1);
  const up = steps(2);
  for (let i = 0; i < n; i++) {
    if (kind[i] !== 3) continue;
    const a = down[i];
    const b = up[i];
    // 한쪽 층에만 닿은 계단(잘못 그린 맵)은 그쪽에 가까운 값으로 둔다
    lift[i] = a > 0 && b > 0 ? (a - 0.5) / (a + b - 1) : a > 0 ? 0.25 : b > 0 ? 0.75 : 0.5;
  }
  return lift;
}

/**
 * (x, y)에 서 있는 것의 높이(0 = 1층, 1 = 2층). 층은 서버가 보내지 않으므로 위치와 buildLift 결과로 계산한다.
 * 계단에서는 칸 중심 사이를 부드럽게 잇는다(오르내릴 때 크기가 뚝뚝 끊기지 않게).
 * 난간 너머의 다른 층 칸과는 섞지 않는다(1층에서 2층 가장자리에 다가가도 그대로 0).
 */
export function sampleLift(lift: Float32Array, map: LevelMap, x: number, y: number): number {
  const tx = Math.floor(x);
  const ty = Math.floor(y);
  if (tx < 0 || ty < 0 || tx >= map.w || ty >= map.h) return 0;
  const own = lift[ty * map.w + tx];
  const ownStairs = own > 0 && own < 1;
  const sample = (sx: number, sy: number): number => {
    if (sx < 0 || sy < 0 || sx >= map.w || sy >= map.h || map.rows[sy][sx] === '#') return own;
    const v = lift[sy * map.w + sx];
    return ownStairs || (v > 0 && v < 1) ? v : own;
  };
  const fx = x - 0.5;
  const fy = y - 0.5;
  const x0 = Math.floor(fx);
  const y0 = Math.floor(fy);
  const ax = fx - x0;
  const ay = fy - y0;
  const top = sample(x0, y0) * (1 - ax) + sample(x0 + 1, y0) * ax;
  const bottom = sample(x0, y0 + 1) * (1 - ax) + sample(x0 + 1, y0 + 1) * ax;
  return top * (1 - ay) + bottom * ay;
}
