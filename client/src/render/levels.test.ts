import { describe, expect, it } from 'vitest';
import { buildLift, sampleLift, type LevelMap } from './levels';

/**
 * 7×9 맵. 위쪽 두 줄의 x 1~4가 2층이고 x 5는 1층(난간으로 맞닿음), 가운데 4칸짜리 계단(x 2~3, 양옆은 벽), 맨 아래 줄이 1층.
 */
const map: LevelMap = {
  w: 7,
  h: 9,
  rows: ['#######', '#.....#', '#.....#', '##..###', '##..###', '##..###', '##..###', '#.....#', '#######'],
  levels: ['0000000', '0111100', '0111100', '00ss000', '00ss000', '00ss000', '00ss000', '0000000', '0000000'],
};
const lift = buildLift(map)!;
const at = (x: number, y: number) => lift[y * map.w + x];

describe('그림용 높이 계산(2.5D)', () => {
  it('1층은 0, 2층은 1, 계단은 1층 쪽에서 2층 쪽으로 고르게 올라간다', () => {
    expect(at(1, 7)).toBe(0);
    expect(at(1, 1)).toBe(1);
    expect(at(5, 1)).toBe(0); // 2층 옆의 1층
    expect(at(0, 0)).toBe(0); // 벽
    expect([at(2, 6), at(2, 5), at(2, 4), at(2, 3)]).toEqual([0.125, 0.375, 0.625, 0.875]);
    expect(at(3, 4)).toBe(at(2, 4)); // 같은 단
  });

  it('층이 없거나 전부 1층이면 null(예전 맵은 아무것도 달라지지 않는다)', () => {
    expect(buildLift({ ...map, levels: null })).toBeNull();
    expect(buildLift({ ...map, levels: undefined })).toBeNull();
    expect(buildLift({ ...map, levels: map.rows.map((r) => '0'.repeat(r.length)) })).toBeNull();
  });

  it('벽 칸의 층 값은 무시한다', () => {
    const l = buildLift({ ...map, levels: map.levels!.map((r) => r.replace(/0/g, '1')) })!;
    expect(l[0]).toBe(0);
    expect(l[3 * map.w + 1]).toBe(0); // (1, 3)은 벽
  });

  it('계단을 오르는 동안 높이가 끊기지 않고 올라간다', () => {
    let prev = sampleLift(lift, map, 2.5, 7.5);
    expect(prev).toBe(0);
    for (let y = 7.45; y >= 1.5; y -= 0.05) {
      const v = sampleLift(lift, map, 2.5, y);
      expect(v).toBeGreaterThanOrEqual(prev - 1e-9);
      expect(v - prev).toBeLessThan(0.03); // 0.05타일에 최대 0.0125쯤
      prev = v;
    }
    expect(prev).toBeCloseTo(1, 6);
  });

  it('난간 너머의 다른 층과는 섞지 않는다', () => {
    expect(sampleLift(lift, map, 4.95, 1.5)).toBe(1); // 2층 가장자리
    expect(sampleLift(lift, map, 5.05, 1.5)).toBe(0); // 바로 옆 1층
    expect(sampleLift(lift, map, 1.2, 7.2)).toBe(0);
    expect(sampleLift(lift, map, -3, 99)).toBe(0); // 맵 밖
  });
});
