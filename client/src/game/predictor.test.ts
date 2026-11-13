import { describe, expect, it } from 'vitest';
import { moveCircle, normalize, overlapsWall, Predictor, WallGrid } from './predictor';

const R = 0.35;
const STEP = 4.0 / 20; // 서버 PLAYER_SPEED × DT

/**
 * 8×6 맵. x=5 열에 세로 벽이 있고(y 1~3), 나머지는 바닥.
 * ########
 * #....#.#
 * #....#.#
 * #....#.#
 * #......#
 * ########
 */
const grid = new WallGrid({
  w: 8,
  h: 6,
  rows: ['########', '#....#.#', '#....#.#', '#....#.#', '#......#', '########'],
});

describe('벽 충돌(서버 TileCollider와 같은 규칙)', () => {
  it('맵 밖은 벽이다', () => {
    expect(grid.isWall(-1, 2)).toBe(true);
    expect(grid.isWall(8, 2)).toBe(true);
    expect(grid.isWall(2, 2)).toBe(false);
  });

  it('왼쪽 벽에 부딪히면 벽 면에 붙는다', () => {
    const [x, y] = moveCircle(grid, 1.5, 2.5, R, -0.5, 0);
    expect(x).toBeCloseTo(1 + R, 5);
    expect(x).toBeGreaterThan(1 + R);
    expect(y).toBe(2.5);
  });

  it('벽에 비스듬히 부딪히면 벽을 따라 미끄러진다(축 분리)', () => {
    const [x, y] = moveCircle(grid, 4.6, 2.5, R, 0.2, 0.2);
    expect(x).toBeLessThan(5 - R);
    expect(x).toBeCloseTo(5 - R, 5);
    expect(y).toBeCloseTo(2.7, 10);
    expect(overlapsWall(grid, x, y, R)).toBe(false);
  });

  it('대각선 입력은 서버처럼 길이 1 이하로 맞춘다', () => {
    const d = Math.SQRT1_2;
    const [mx, my] = normalize(d, d);
    expect(Math.hypot(mx, my)).toBeLessThanOrEqual(1);
    expect(normalize(3, 4)).toEqual([0.6, 0.8]);
    expect(normalize(Number.NaN, 1)).toEqual([0, 0]);
  });
});

describe('Predictor', () => {
  it('입력을 넣으면 서버 응답을 기다리지 않고 바로 움직인다', () => {
    const p = new Predictor(grid, R);
    p.reset(2, 2.5);
    p.apply(1, 1, 0, STEP);
    p.apply(2, 1, 0, STEP);
    expect(p.x).toBeCloseTo(2.4, 10);
    expect(p.renderPos(1).x).toBeCloseTo(2.4, 10);
    expect(p.renderPos(0).x).toBeCloseTo(2.2, 10); // 직전 입력 위치에서 보간
  });

  it('서버가 같은 결과를 보내면 보정이 없다(남은 입력만 다시 계산)', () => {
    const p = new Predictor(grid, R);
    p.reset(2, 2.5);
    for (let seq = 1; seq <= 3; seq++) p.apply(seq, 1, 0, STEP);
    p.reconcile(2.2, 2.5, 1); // 서버는 1번 입력까지 반영
    expect(p.lastCorrection).toBeLessThan(1e-9);
    expect(p.x).toBeCloseTo(2.6, 10);
    expect(p.pendingCount).toBe(2);
  });

  it('서버와 어긋나면 위치는 바로 고치고 그림은 서서히 따라간다', () => {
    const p = new Predictor(grid, R);
    p.reset(2, 2.5);
    for (let seq = 1; seq <= 3; seq++) p.apply(seq, 1, 0, STEP);
    const before = p.renderPos(1).x;
    p.reconcile(2.0, 2.5, 1); // 서버에서는 1번 입력 때 움직이지 못했다(예: 좀비에 막힘 등 서버만 아는 사정)
    expect(p.x).toBeCloseTo(2.4, 10);
    expect(p.lastCorrection).toBeCloseTo(0.2, 10);
    expect(p.renderPos(1).x).toBeCloseTo(before, 10); // 그 순간에는 튀지 않는다
    p.decay(1000);
    expect(p.renderPos(1).x).toBeCloseTo(2.4, 10); // 시간이 지나면 서버 기준 위치로 모인다
  });

  it('크게 어긋나면 바로 맞춘다', () => {
    const p = new Predictor(grid, R);
    p.reset(2, 2.5);
    p.apply(1, 1, 0, STEP);
    p.reconcile(6.5, 4.5, 1);
    expect(p.renderPos(0)).toEqual({ x: 6.5, y: 4.5 });
  });

  it('반올림 때문에 벽과 살짝 겹친 서버 좌표에서도 벽을 따라 미끄러진다', () => {
    const p = new Predictor(grid, R);
    // 서버의 실제 위치는 5 - 0.35 - 1e-6 = 4.649999.. 인데 스냅숏에는 4.65로 온다(벽과 겹침).
    expect(overlapsWall(grid, 4.65, 2.5, R)).toBe(true);
    p.reset(4.65, 2.5);
    p.apply(1, 0, 1, STEP); // 벽을 따라 아래로
    expect(p.y).toBeCloseTo(2.7, 10);
    expect(overlapsWall(grid, p.x, p.y, R)).toBe(false);
  });

  it('카운트다운 중(step 0)에는 제자리', () => {
    const p = new Predictor(grid, R);
    p.reset(2, 2.5);
    p.apply(1, 1, 0, 0);
    expect(p.x).toBe(2);
  });

  it('응답이 없을 때 쌓아 두는 입력 수에는 상한이 있다', () => {
    const p = new Predictor(grid, R);
    p.reset(2, 2.5);
    for (let seq = 1; seq <= 500; seq++) p.apply(seq, 0, 0, STEP);
    expect(p.pendingCount).toBe(100);
  });

  it('바리케이드도 벽처럼 막는다', () => {
    const g = new WallGrid({ w: 8, h: 6, rows: ['########', '#......#', '#......#', '#......#', '#......#', '########'] });
    g.setBarricades([3, 2, 100]);
    const p = new Predictor(g, R);
    p.reset(2.5, 2.5);
    p.apply(1, 1, 0, STEP);
    p.apply(2, 1, 0, STEP);
    expect(p.x).toBeCloseTo(3 - R, 5);
    g.setBarricades([]);
    p.apply(3, 1, 0, STEP);
    expect(p.x).toBeGreaterThan(3 - R + 0.1);
  });
});
