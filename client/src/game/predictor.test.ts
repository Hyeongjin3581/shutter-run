import { describe, expect, it } from 'vitest';
import { groundUnder, moveCircle, normalize, overlapsWall, Predictor, stepBody, WallGrid, type Body } from './predictor';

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
    expect(p.renderPos(0)).toEqual({ x: 6.5, y: 4.5, z: 0 });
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
 * 높낮이 맵(11×6). 규칙서 docs/heights-spec.md 3장.
 * 1층 → 계단 (3~4, 1) → 2층 (5~8, 1~2). (9, 1~2)는 2층 옆의 1층(턱 높이 1.6). (8, 3)은 낮은 상자(0.8), 그 아래 (8, 4)는 1층.
 * ###########      00000000000
 * #.........#      000ss111100
 * #..##.....#      00000111100
 * #.........#      00000000b00
 * #.........#      00000000000
 * ###########      00000000000
 */
const H_ROWS = ['###########', '#.........#', '#..##.....#', '#.........#', '#.........#', '###########'];
const H_LEVELS = ['00000000000', '000ss111100', '00000111100', '00000000b00', '00000000000', '00000000000'];
const heightGrid = () => new WallGrid({ w: 11, h: 6, rows: H_ROWS, levels: H_LEVELS });

/** (x, y)의 바닥에 서 있는 예측기 */
function standing(g: WallGrid, x: number, y: number): Predictor {
  const p = new Predictor(g, R);
  p.reset(x, y);
  return p;
}

describe('높이·점프(규칙서 3장, 서버와 같은 계산 순서)', () => {
  it('바닥 높이를 읽는다', () => {
    const g = heightGrid();
    expect(g.heights.floorAt(1.5, 1.5)).toBe(0);
    expect(g.heights.floorAt(6.5, 2.5)).toBe(1.6);
    expect(g.heights.floorAt(8.5, 3.5)).toBe(0.8);
    expect(g.heights.floorAt(4, 1.5)).toBeCloseTo(0.8, 10); // 2칸 계단의 가운데
    expect(g.isWall(6, 2)).toBe(false); // 2층 바닥은 벽이 아니다(바리케이드를 세울 수 있는 칸)
    expect(g.isMapWall(3, 2)).toBe(true);
    expect(standing(g, 6.5, 2.5).z).toBe(1.6);
  });

  it('계단으로 1층에서 2층으로 올라가고 다시 내려온다', () => {
    const g = heightGrid();
    const p = standing(g, 1.5, 1.5);
    let seq = 0;
    const zs: number[] = [];
    for (let i = 0; i < 25; i++) {
      p.apply(++seq, 1, 0, STEP); // 오른쪽으로 5타일
      zs.push(p.z);
    }
    expect(p.x).toBeGreaterThan(6);
    expect(p.z).toBe(1.6);
    expect(p.grounded).toBe(true);
    for (let i = 1; i < zs.length; i++) expect(zs[i]).toBeGreaterThanOrEqual(zs[i - 1]); // 오르는 동안 높이는 줄지 않는다
    for (let i = 0; i < 30; i++) p.apply(++seq, -1, 0, STEP); // 다시 왼쪽으로
    expect(p.x).toBeCloseTo(1 + R, 5);
    expect(p.z).toBe(0);
    expect(p.grounded).toBe(true);
  });

  it('2층 가장자리에는 난간이 없어서 걸어 나가면 떨어진다', () => {
    const g = heightGrid();
    const p = standing(g, 6.5, 2.5);
    let seq = 0;
    for (let i = 0; i < 3; i++) p.apply(++seq, 0, 1, STEP); // 아래 1층 쪽으로: 몸이 걸쳐 있는 동안은 2층
    expect(p.z).toBe(1.6);
    expect(p.grounded).toBe(true);
    for (let i = 0; i < 20; i++) p.apply(++seq, 0, 1, STEP);
    expect(p.y).toBeGreaterThan(3 + R);
    expect(p.z).toBe(0);
    expect(p.grounded).toBe(true);
  });

  it('가장자리에서 뛰어도 1층으로 떨어진다', () => {
    const g = heightGrid();
    const p = standing(g, 6.5, 2.6);
    let seq = 0;
    p.apply(++seq, 0, 1, STEP, true); // 점프
    expect(p.grounded).toBe(false);
    expect(p.z).toBeGreaterThan(1.6);
    for (let i = 0; i < 25; i++) p.apply(++seq, 0, 1, STEP);
    expect(p.y).toBeGreaterThan(3 + R);
    expect(p.z).toBe(0);
    expect(p.grounded).toBe(true);
  });

  it('낮은 상자는 걸어서는 못 오르고 뛰어서 오른다', () => {
    const g = heightGrid();
    const p = standing(g, 8.5, 4.5);
    let seq = 0;
    for (let i = 0; i < 6; i++) p.apply(++seq, 0, -1, STEP); // 위쪽 상자로 걸어가면 막힌다
    expect(p.y).toBeCloseTo(4 + R, 5);
    expect(p.z).toBe(0);
    for (let i = 0; i < 12; i++) p.apply(++seq, 0, -1, STEP, i < 3); // 뛰어서
    expect(p.y).toBeLessThan(4);
    expect(p.z).toBe(0.8);
    expect(p.grounded).toBe(true);
  });

  it('상자에서 2층으로 뛰어오른다', () => {
    const g = heightGrid();
    const p = standing(g, 8.5, 3.5);
    expect(p.z).toBe(0.8);
    let seq = 0;
    for (let i = 0; i < 4; i++) p.apply(++seq, 0, -1, STEP); // 걸어서는 2층(1.6)에 못 오른다
    expect(p.y).toBeCloseTo(3 + R, 5);
    expect(p.z).toBe(0.8);
    for (let i = 0; i < 12; i++) p.apply(++seq, 0, -1, STEP, i < 3);
    expect(p.y).toBeLessThan(3);
    expect(p.z).toBe(1.6);
    expect(p.grounded).toBe(true);
  });

  it('땅에서 2층으로 바로는 못 뛰어오른다', () => {
    const g = heightGrid();
    const p = standing(g, 9.5, 1.5);
    let seq = 0;
    let top = 0;
    for (let i = 0; i < 40; i++) {
      p.apply(++seq, -1, 0, STEP, true); // 스페이스를 누른 채 2층 쪽으로
      top = Math.max(top, p.z);
    }
    expect(p.x).toBeCloseTo(9 + R, 5);
    expect(top).toBeLessThan(1.25); // 2층(1.6)에 닿으려면 1.25는 넘어야 한다
    expect(top).toBeGreaterThan(0.7);
  });

  it('스페이스를 누르고 있으면 땅에 닿을 때마다 다시 뛴다', () => {
    const g = heightGrid();
    const p = standing(g, 1.5, 4.5);
    let jumps = 0;
    let wasGrounded = true;
    for (let seq = 1; seq <= 40; seq++) {
      p.apply(seq, 0, 0, STEP, true);
      if (wasGrounded && !p.grounded) jumps++;
      wasGrounded = p.grounded;
    }
    expect(jumps).toBeGreaterThanOrEqual(3);
  });

  it('카운트다운 중(step 0)에는 뛰지도 않는다', () => {
    const p = standing(heightGrid(), 1.5, 4.5);
    p.apply(1, 0, 0, 0, true);
    expect(p.z).toBe(0);
    expect(p.grounded).toBe(true);
  });

  it('한 틱의 계산 순서: 점프 → 수평 이동 → 수직', () => {
    const g = heightGrid();
    const b: Body = { x: 1.5, y: 4.5, z: 0, vz: 0, grounded: true };
    stepBody(g, b, R, 0.2, 0, true);
    expect(b.x).toBeCloseTo(1.7, 10);
    expect(b.vz).toBeCloseTo(6.5 - 22 * 0.05, 10);
    expect(b.z).toBeCloseTo((6.5 - 22 * 0.05) * 0.05, 10);
    expect(b.grounded).toBe(false);
    // 발밑 바닥: 가운데와 네 모서리 중 z + 0.35 이하인 가장 높은 바닥
    expect(groundUnder(g, 8.5, 3.9, 0.8, R)).toBe(0.8); // 상자 위
    expect(groundUnder(g, 8.5, 4.2, 0, R)).toBe(0); // 상자에 걸쳐 있어도 못 오를 높이는 치지 않는다
    expect(groundUnder(g, 8.5, 4.2, 0.5, R)).toBe(0.8);
  });

  it('서버 보정: 공중 상태(z, vz, gr)에서 남은 입력을 다시 계산한다', () => {
    const g = heightGrid();
    const p = standing(g, 1.5, 4.5);
    p.apply(1, 1, 0, STEP, true);
    p.apply(2, 1, 0, STEP, true);
    p.apply(3, 1, 0, STEP, true);
    // 서버가 입력 1까지 반영한 상태를 그대로 돌려주면(반올림 없이) 어긋남이 없다
    const b: Body = { x: 1.5, y: 4.5, z: 0, vz: 0, grounded: true };
    stepBody(g, b, R, STEP, 0, true);
    const before = { x: p.x, z: p.z };
    p.reconcile(b.x, b.y, 1, b.z, b.vz, b.grounded);
    expect(p.lastCorrection).toBeLessThan(1e-9);
    expect(p.x).toBeCloseTo(before.x, 10);
    expect(p.z).toBeCloseTo(before.z, 10);
    expect(p.pendingCount).toBe(2);
    // 서버가 "뛰지 않았다"고 하면 그 상태에서 다시 계산한다
    p.reconcile(1.7, 4.5, 1, 0, 0, true);
    expect(p.grounded).toBe(false); // 남은 입력 2·3에서 다시 뛴다
    expect(p.renderPos(1).z).toBeGreaterThan(0);
  });

  it('서버 보정: 2층 가장자리에 걸친 위치에서도 그대로 이어서 움직인다', () => {
    const g = heightGrid();
    const p = new Predictor(g, R);
    p.reset(6.5, 2.8, 1.6, 0, true); // 몸의 아래쪽이 1층 칸 위에 걸쳐 있다(난간이 없으므로 막힌 곳이 아니다)
    expect(p.y).toBe(2.8);
    p.apply(1, 1, 0, STEP);
    expect(p.x).toBeCloseTo(6.7, 10);
    expect(p.z).toBe(1.6);
  });

  it('높이를 받지 못하면 그 자리의 바닥에 선 것으로 본다', () => {
    const p = new Predictor(heightGrid(), R);
    p.reset(6.5, 1.5);
    expect(p.z).toBe(1.6);
    p.apply(1, 0, 0, STEP);
    p.reconcile(6.5, 1.5, 1);
    expect(p.z).toBe(1.6);
    expect(p.grounded).toBe(true);
  });

  it('층이 없는 맵과 전부 1층인 맵은 예전과 똑같이 움직인다(뛰어도 수평 이동은 같다)', () => {
    const rows = ['########', '#....#.#', '#....#.#', '#....#.#', '#......#', '########'];
    const flat = new WallGrid({ w: 8, h: 6, rows, levels: rows.map((r) => '0'.repeat(r.length)) });
    const none = new WallGrid({ w: 8, h: 6, rows, levels: null });
    expect(flat.heights.flat).toBe(true);
    for (const [x, y, dx, dy] of [[4.6, 2.5, 0.2, 0.2], [1.5, 2.5, -0.5, 0], [2.5, 4.5, 0.2, 0.2], [6.5, 1.5, -0.2, -0.2]]) {
      const want = moveCircle(grid, x, y, R, dx, dy);
      for (const g of [flat, none, grid]) {
        for (const jump of [false, true]) {
          const b: Body = { x, y, z: 0, vz: 0, grounded: true };
          stepBody(g, b, R, dx, dy, jump);
          expect([b.x, b.y]).toEqual(want);
          expect(b.grounded).toBe(!jump);
          if (!jump) expect(b.z).toBe(0);
        }
      }
    }
    // 평지에서 뛰면 올라갔다가 제자리(높이 0)로 돌아온다
    const p = standing(grid, 2, 2.5);
    p.apply(1, 0, 0, STEP, true);
    let top = p.z;
    for (let seq = 2; seq <= 14; seq++) {
      p.apply(seq, 0, 0, STEP);
      top = Math.max(top, p.z);
    }
    expect(top).toBeGreaterThan(0.7);
    expect(p.z).toBe(0);
    expect(p.grounded).toBe(true);
  });
});

/**
 * 3층·구조물·사다리(규칙서 1·3장). 서버 LevelsTest의 TOWER와 같은 맵:
 * 울타리 (3,1) 0.8 → 문 (4,1) 1.6 → 큰 상자 (5,1) 2.4 → 3층 (6~7,1) 3.2 → 사다리 (8,1) → 1층
 */
const T_ROWS = ['##############', '#S...........#', '#............#', '#Z..........E#', '##############'];
const T_LEVELS = ['00000000000000', '000fdB22l00000', '00000000000000', '00000000000000', '00000000000000'];
const towerGrid = () => new WallGrid({ w: 14, h: 5, rows: T_ROWS, levels: T_LEVELS });

describe('3층·구조물·사다리(서버와 같은 규칙)', () => {
  it('높이가 한 단씩 오른다', () => {
    const hs = towerGrid().heights;
    expect([3.5, 4.5, 5.5, 6.5, 8.5].map((x) => hs.floorAt(x, 1.5))).toEqual([0.8, 1.6, 2.4, 3.2, 0]);
    expect(hs.isLadder(8, 1)).toBe(true);
    // 2단 상자('c')는 문과 같은 높이이고 지붕이 있는 칸이 아니다
    const boxes = new WallGrid({ w: 8, h: 3, rows: ['########', '#S...ZE#', '########'], levels: ['00000000', '00bcB000', '00000000'] }).heights;
    expect([2.5, 3.5, 4.5].map((x) => boxes.floorAt(x, 1.5))).toEqual([0.8, 1.6, 2.4]);
    expect(boxes.roofAt(3, 1)).toBe(0);
  });

  it('한 단씩 차례로 뛰어 3층까지 오른다', () => {
    const g = towerGrid();
    const p = standing(g, 2.5, 1.5);
    let seq = 0;
    const seen = new Set<number>();
    for (let i = 0; i < 200 && p.z < 3.2; i++) {
      p.apply(++seq, 1, 0, STEP, true);
      if (p.grounded) seen.add(p.z);
    }
    expect(p.z).toBe(3.2);
    expect([0.8, 1.6, 2.4].every((h) => seen.has(h))).toBe(true);
  });

  it('땅에서 문(1.6)으로 바로는 못 오른다', () => {
    const g = towerGrid();
    const p = standing(g, 4.5, 2.5);
    let seq = 0;
    for (let i = 0; i < 30; i++) p.apply(++seq, 0, -1, STEP, true);
    expect(p.y).toBeGreaterThanOrEqual(2 + R - 1e-3);
  });

  it('3층에서 걸어 나가면 1층까지 떨어진다', () => {
    const g = towerGrid();
    const p = standing(g, 6.5, 1.5);
    let seq = 0;
    for (let i = 0; i < 30; i++) p.apply(++seq, 0, 1, STEP);
    expect(p.y).toBeGreaterThan(2);
    expect(p.z).toBe(0);
    expect(p.grounded).toBe(true);
  });

  it('사다리에서는 옆 칸이 아무리 높아도 오르고, 벽은 못 오른다', () => {
    const g = towerGrid();
    const p = standing(g, 9.5, 1.5);
    let seq = 0;
    for (let i = 0; i < 9; i++) p.apply(++seq, -1, 0, STEP);
    expect(p.z).toBeGreaterThan(0);
    expect(p.z).toBeLessThan(3.2);
    for (let i = 0; i < 18; i++) p.apply(++seq, -1, 0, STEP);
    expect(p.z).toBe(3.2);
    expect(p.x).toBeLessThan(8);

    const q = standing(g, 8.5, 1.5);
    for (let i = 0; i < 20; i++) q.apply(++seq, 0, -1, STEP);
    expect(q.z).toBe(0);
  });

  it('사다리를 오르다 멈추면 떨어지고, 3층에서 사다리 칸으로는 난간 없이 걸어 나간다', () => {
    const g = towerGrid();
    const p = standing(g, 8.5, 1.5);
    let seq = 0;
    for (let i = 0; i < 10; i++) p.apply(++seq, -1, 0, STEP);
    expect(p.z).toBeGreaterThan(1);
    for (let i = 0; i < 20; i++) p.apply(++seq, 0, 0, STEP);
    expect(p.z).toBe(0);

    const q = standing(g, 7.5, 1.5);
    for (let i = 0; i < 30; i++) q.apply(++seq, 1, 0, STEP);
    expect(q.x).toBeGreaterThan(8);
    expect(q.z).toBe(0);
  });
});

/** 건물 안과 지붕(두 겹 바닥). 서버 LevelsTest의 HOUSE와 같은 맵 */
const HO_ROWS = ['############', '#S.........#', '#..........#', '#..........#', '#..........#', '#Z........E#', '############'];
const HO_LEVELS = ['000000000000', '000000000000', '0000uuuu0000', '000buuuu1l00', '0000uuuu0000', '000000000000', '000000000000'];
const houseGrid = () => new WallGrid({ w: 12, h: 7, rows: HO_ROWS, levels: HO_LEVELS });

describe('건물 안과 지붕(서버와 같은 규칙)', () => {
  it('건물 칸은 바닥과 지붕 두 겹이다', () => {
    const hs = houseGrid().heights;
    expect(hs.floorAt(5.5, 3.5)).toBe(0);
    expect(hs.roofAt(5, 3)).toBe(1.6);
    expect(hs.roofAt(3, 3)).toBe(0);
    expect(hs.isUnder(5.5, 3.5, 0)).toBe(true);
    expect(hs.isUnder(5.5, 3.5, 1.6)).toBe(false);
  });

  it('땅에서 건물 안으로 걸어 들어가고, 안에서 뛰어도 지붕을 뚫지 못한다', () => {
    const g = houseGrid();
    const p = standing(g, 2.5, 2.5);
    let seq = 0;
    for (let i = 0; i < 15; i++) p.apply(++seq, 1, 0, STEP);
    expect(p.x).toBeGreaterThan(5);
    expect(p.z).toBe(0);
    let top = 0;
    for (let i = 0; i < 20; i++) {
      p.apply(++seq, 0, 0, STEP, i === 0);
      top = Math.max(top, p.z);
    }
    expect(top).toBeLessThan(1.6 - 0.35);
    expect(p.z).toBe(0);
  });

  it('상자에서 걸어가면 건물 안으로 내려서고, 뛰면 지붕 위에 올라선다', () => {
    const g = houseGrid();
    const p = standing(g, 3.5, 3.5);
    let seq = 0;
    for (let i = 0; i < 10; i++) p.apply(++seq, 1, 0, STEP);
    expect(p.x).toBeGreaterThan(4.3);
    expect(p.z).toBe(0);

    const q = standing(g, 3.5, 3.5);
    for (let i = 0; i < 15; i++) q.apply(++seq, 1, 0, STEP, i === 0);
    expect(q.z).toBe(1.6);
    expect(q.grounded).toBe(true);
    expect(q.x).toBeGreaterThan(4.3);
  });

  it('지붕 가장자리에서 걸어 나가면 땅으로 떨어진다', () => {
    const g = houseGrid();
    const p = new Predictor(g, R);
    p.reset(5.5, 2.5, 1.6);
    let seq = 0;
    for (let i = 0; i < 3; i++) p.apply(++seq, 0, -1, STEP);
    expect(p.z).toBe(1.6);
    for (let i = 0; i < 25; i++) p.apply(++seq, 0, -1, STEP);
    expect(p.y).toBeLessThan(2);
    expect(p.z).toBe(0);
  });

  it('사다리로 기둥에 올라 지붕 위를 걷는다', () => {
    const g = houseGrid();
    const p = standing(g, 10.5, 3.5);
    let seq = 0;
    for (let i = 0; i < 40; i++) p.apply(++seq, -1, 0, STEP);
    expect(p.z).toBe(1.6);
    expect(p.x).toBeLessThan(8);
  });
});
