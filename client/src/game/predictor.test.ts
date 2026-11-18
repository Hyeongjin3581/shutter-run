import { describe, expect, it } from 'vitest';
import { LEVEL_GROUND, LEVEL_STAIRS, LEVEL_UPPER, moveCircle, normalize, overlapsWall, Predictor, WallGrid } from './predictor';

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

/**
 * 높낮이 맵(9×5). 2층 = (4~6, 1~2), 계단 = (3, 1) — 왼쪽 (2, 1)은 1층, 오른쪽 (4, 1)은 2층. (3, 2)는 벽.
 * #########        000000000
 * #.......#        000s11100
 * #..#....#        000011100
 * #.......#        000000000
 * #########        000000000
 */
const LEVEL_ROWS = ['#########', '#.......#', '#..#....#', '#.......#', '#########'];
const LEVELS = ['000000000', '000s11100', '000011100', '000000000', '000000000'];
const levelGrid = () => new WallGrid({ w: 9, h: 5, rows: LEVEL_ROWS, levels: LEVELS });

describe('높낮이(1층·2층·계단, 서버와 같은 규칙)', () => {
  it('칸의 층을 읽는다(벽·맵 밖은 1층)', () => {
    const g = levelGrid();
    expect(g.levelAt(1.5, 1.5)).toBe(LEVEL_GROUND);
    expect(g.levelAt(3.5, 1.5)).toBe(LEVEL_STAIRS);
    expect(g.levelAt(5.5, 2.5)).toBe(LEVEL_UPPER);
    expect(g.levelAt(3.5, 2.5)).toBe(LEVEL_GROUND); // 벽
    expect(g.levelAt(-1, 99)).toBe(LEVEL_GROUND);
    expect(g.isWall(5, 2)).toBe(false); // 2층 바닥은 벽이 아니다(바리케이드를 세울 수 있는 칸)
  });

  it('1층에서는 2층 칸이 벽처럼 막는다', () => {
    const g = levelGrid();
    const [x, y] = moveCircle(g, 5.5, 3.5, R, 0, -0.5); // 아래에서 2층 쪽으로
    expect(x).toBe(5.5);
    expect(y).toBeCloseTo(3 + R, 5);
    const [x2] = moveCircle(g, 7.5, 1.5, R, -0.5, 0); // 오른쪽에서 2층 쪽으로
    expect(x2).toBeCloseTo(7 + R, 5);
  });

  it('2층에서는 1층 칸이 막는다(난간에서 떨어지지 않는다)', () => {
    const g = levelGrid();
    const [, y] = moveCircle(g, 5.5, 2.5, R, 0, 0.5);
    expect(y).toBeCloseTo(3 - R, 5);
    const [x] = moveCircle(g, 6.5, 1.5, R, 0.5, 0);
    expect(x).toBeCloseTo(7 - R, 5);
    // 난간을 따라 미끄러진다(축 분리)
    const [sx, sy] = moveCircle(g, 5.0, 2.6, R, 0.2, 0.2);
    expect(sx).toBeCloseTo(5.2, 10);
    expect(sy).toBeCloseTo(3 - R, 5);
  });

  it('계단으로 1층에서 2층으로 올라가고 다시 내려온다', () => {
    const g = levelGrid();
    const p = new Predictor(g, R);
    p.reset(1.5, 1.5);
    let seq = 0;
    for (let i = 0; i < 20; i++) p.apply(++seq, 1, 0, STEP); // 오른쪽으로 4타일
    expect(p.x).toBeGreaterThan(5);
    expect(g.levelAt(p.x, p.y)).toBe(LEVEL_UPPER);
    for (let i = 0; i < 10; i++) p.apply(++seq, 0, 1, STEP); // 2층에서 아래로: 난간에 막힌다
    expect(p.y).toBeCloseTo(3 - R, 5);
    for (let i = 0; i < 30; i++) p.apply(++seq, -1, -1, STEP); // 왼쪽 위로: 계단을 지나 1층으로
    expect(p.x).toBeCloseTo(1 + R, 5);
    expect(g.levelAt(p.x, p.y)).toBe(LEVEL_GROUND);
  });

  it('계단 위에서는 진짜 벽만 막는다', () => {
    const g = levelGrid();
    const [, y] = moveCircle(g, 3.5, 1.5, R, 0, 0.5); // 계단 아래 (3, 2)는 벽
    expect(y).toBeCloseTo(2 - R, 5);
    expect(overlapsWall(g, 3.5, 1.5, 0.6)).toBe(true); // 위아래 벽과 겹친다(양옆 1층·2층 칸은 막지 않는다)
    expect(overlapsWall(g, 3.5, 1.5, R)).toBe(false);
    expect(overlapsWall(g, 3.5, 1.5, R, LEVEL_GROUND)).toBe(false);
    expect(overlapsWall(g, 3.9, 1.5, R, LEVEL_GROUND)).toBe(true); // 1층 기준이면 오른쪽 2층 칸에 걸린다
    expect(overlapsWall(g, 3.9, 1.5, R)).toBe(false); // 계단 위 기준이면 걸리지 않는다
  });

  it('서버 보정: 2층 난간에 붙은 위치가 반올림으로 겹쳐도 2층 기준으로 푼다', () => {
    const g = levelGrid();
    const p = new Predictor(g, R);
    p.reset(5.5, 2.65); // 서버 위치 3 - R - EPS가 2.65로 반올림돼 오면 아래 1층 칸과 닿는다
    expect(overlapsWall(g, p.x, p.y, R, LEVEL_UPPER)).toBe(false);
    expect(Math.abs(p.y - 2.65)).toBeLessThanOrEqual(0.0100001);
    p.apply(1, 1, 0, STEP); // 겹침이 풀렸으니 난간을 따라 움직일 수 있다
    expect(p.x).toBeCloseTo(5.7, 10);
  });

  it('층이 없는 맵과 전부 1층인 맵은 예전과 똑같이 움직인다', () => {
    const rows = ['########', '#....#.#', '#....#.#', '#....#.#', '#......#', '########'];
    const flat = new WallGrid({ w: 8, h: 6, rows, levels: rows.map((r) => '0'.repeat(r.length)) });
    const none = new WallGrid({ w: 8, h: 6, rows, levels: null });
    for (const [x, y, dx, dy] of [[4.6, 2.5, 0.2, 0.2], [1.5, 2.5, -0.5, 0], [2.5, 4.5, 0.2, 0.2], [6.5, 1.5, -0.2, -0.2]]) {
      expect(moveCircle(flat, x, y, R, dx, dy)).toEqual(moveCircle(grid, x, y, R, dx, dy));
      expect(moveCircle(none, x, y, R, dx, dy)).toEqual(moveCircle(grid, x, y, R, dx, dy));
    }
  });
});
