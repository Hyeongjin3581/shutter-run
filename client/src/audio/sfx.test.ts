import { describe, expect, it } from 'vitest';
import { distanceCutoff, distanceGain } from './sfx';

describe('효과음 거리 감쇠', () => {
  it('가까우면 그대로, 멀수록 작아지고 22타일부터는 소리가 없다', () => {
    expect(distanceGain(0)).toBe(1);
    expect(distanceGain(2)).toBe(1);
    expect(distanceGain(10)).toBeLessThan(1);
    expect(distanceGain(10)).toBeGreaterThan(distanceGain(15));
    expect(distanceGain(22)).toBe(0);
    expect(distanceGain(40)).toBe(0);
    expect(distanceGain(Number.NaN)).toBe(1);
  });

  it('멀수록 먹먹하게(저역 통과 주파수가 낮아진다)', () => {
    expect(distanceCutoff(0)).toBe(16000);
    expect(distanceCutoff(10)).toBeLessThan(distanceCutoff(2));
    expect(distanceCutoff(100)).toBe(700);
  });
});
