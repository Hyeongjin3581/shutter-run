import { describe, expect, it } from 'vitest';
import { BOX_H, Heights, type HeightSource, KIND_BOX, KIND_STAIRS, KIND_WALL, UPPER_H } from './heights';

// 서버의 맵 파일과 기준 구현(tools/heights_ref.py)이 만든 검사용 표를 그대로 읽는다 — 서버(Java)도 같은 표로 검사한다.
const mapFiles = import.meta.glob('../../../server/src/main/resources/maps/*.json', { eager: true }) as Record<
  string,
  { default: HeightSource & { id: string } }
>;
const vectorFiles = import.meta.glob('../../../docs/heights-vectors.json', { eager: true }) as Record<
  string,
  { default: Record<string, [number, number, number][]> }
>;
const maps = new Map(Object.values(mapFiles).map((m) => [m.default.id, m.default]));
const vectors = Object.values(vectorFiles)[0].default;

describe('바닥 높이(규칙서 2장)', () => {
  it('검사용 표를 읽었다', () => {
    expect(Object.keys(vectors)).toEqual(expect.arrayContaining(['villa', 'italy', 'warehouse']));
    expect(vectors.villa.length).toBeGreaterThan(20);
  });

  for (const id of ['villa', 'italy', 'warehouse', 'rooftops', 'yard']) {
    it(`${id}: 기준 구현과 같은 값(오차 1e-6 이내)`, () => {
      const map = maps.get(id);
      expect(map).toBeDefined();
      const hs = new Heights(map!);
      for (const [x, y, expected] of vectors[id]) {
        expect(Math.abs(hs.floorAt(x, y) - expected), `${id} (${x}, ${y})`).toBeLessThan(1e-6);
      }
    });
  }

  it('층이 없는 맵은 어디든 0', () => {
    const hs = new Heights({ w: 4, h: 3, rows: ['####', '#..#', '####'] });
    expect(hs.flat).toBe(true);
    expect(hs.floorAt(1.5, 1.5)).toBe(0);
    expect(hs.kindAt(0, 0)).toBe(KIND_WALL);
    expect(hs.kindAt(-1, 5)).toBe(KIND_WALL);
  });

  it('2층·낮은 상자·계단', () => {
    // 1층 (1,1) → 계단 (2,1)(3,1) → 2층 (4,1), 상자 (1,2)
    const hs = new Heights({
      w: 6,
      h: 4,
      rows: ['######', '#....#', '#.####', '######'],
      levels: ['000000', '00ss10', '0b0000', '000000'],
    });
    expect(hs.flat).toBe(false);
    expect(hs.floorAt(4.5, 1.5)).toBe(UPPER_H);
    expect(hs.floorAt(1.5, 2.5)).toBe(BOX_H);
    expect(hs.kindAt(1, 2)).toBe(KIND_BOX);
    expect(hs.kindAt(2, 1)).toBe(KIND_STAIRS);
    // 2칸짜리 계단: 왼쪽 끝 0, 가운데 0.8, 오른쪽 끝 1.6
    expect(hs.floorAt(2, 1.5)).toBeCloseTo(0, 10);
    expect(hs.floorAt(3, 1.5)).toBeCloseTo(0.8, 10);
    expect(hs.floorInTile(3, 1, 4, 1.5)).toBeCloseTo(1.6, 10);
    expect(hs.floorAt(2.5, 1.5)).toBeCloseTo(0.4, 10);
    // 칸 밖 좌표는 그 칸 안으로 잘라서 잰다
    expect(hs.floorInTile(2, 1, 9, 1.5)).toBeCloseTo(0.8, 10);
    expect(hs.corner(2, 1, 0)).toBeCloseTo(0, 10);
    expect(hs.corner(2, 1, 1)).toBeCloseTo(0.8, 10);
  });
});
