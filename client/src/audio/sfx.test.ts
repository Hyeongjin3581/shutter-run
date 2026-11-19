import { describe, expect, it } from 'vitest';
import {
  DEAF_RELEASE_SECONDS,
  OTHER_PLAYER_GAIN,
  clampVolume,
  deafAmount,
  deafCutoff,
  deafVolume,
  distanceCutoff,
  distanceGain,
  parseVolume,
  shooterGain,
  shotJitter,
} from './sfx';

describe('쏜 사람에 따른 총소리 크기', () => {
  it('내 총소리는 그대로, 다른 플레이어 총소리는 65%', () => {
    expect(shooterGain(true)).toBe(1);
    expect(shooterGain(false)).toBe(OTHER_PLAYER_GAIN);
    expect(OTHER_PLAYER_GAIN).toBe(0.65);
  });

  it('한 발마다 피치는 ±5%, 음량은 90~100% 안에서 흔들린다', () => {
    expect(shotJitter(() => 0)).toEqual({ rate: 0.95, gain: 0.9 });
    const hi = shotJitter(() => 0.999999);
    expect(hi.rate).toBeCloseTo(1.05, 5);
    expect(hi.gain).toBeCloseTo(1.0, 5);
    const mid = shotJitter(() => 0.5);
    expect(mid.rate).toBeCloseTo(1, 5);
    expect(mid.gain).toBeCloseTo(0.95, 5);
  });
});

describe('소리 크기 저장값', () => {
  it('저장된 값이 없거나 이상하면 기본값, 범위 밖이면 0~1로 자른다', () => {
    expect(parseVolume(null)).toBe(0.8);
    expect(parseVolume('')).toBe(0.8);
    expect(parseVolume('abc')).toBe(0.8);
    expect(parseVolume('0.25')).toBe(0.25);
    expect(parseVolume('0')).toBe(0);
    expect(parseVolume('3')).toBe(1);
    expect(parseVolume('-1')).toBe(0);
    expect(clampVolume(Number.NaN)).toBe(0.8);
  });
});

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

describe('소리 차단(비명 좀비)', () => {
  it('막힌 동안은 1, 끝난 뒤 서서히 0으로 돌아온다', () => {
    const until = 10_000;
    expect(deafAmount(5_000, 0)).toBe(0); // 막힌 적 없음
    expect(deafAmount(5_000, until)).toBe(1);
    expect(deafAmount(until, until)).toBe(1);
    const half = until + (DEAF_RELEASE_SECONDS * 1000) / 2;
    expect(deafAmount(half, until)).toBeCloseTo(0.5, 5);
    expect(deafAmount(until + DEAF_RELEASE_SECONDS * 1000, until)).toBe(0);
    expect(deafAmount(until + 60_000, until)).toBe(0);
  });

  it('막힐수록 높은 소리가 깎이고(저역 통과) 작아진다', () => {
    expect(deafCutoff(0)).toBeCloseTo(20000, 3);
    expect(deafCutoff(1)).toBeCloseTo(380, 3);
    expect(deafCutoff(0.5)).toBeLessThan(deafCutoff(0.2));
    expect(deafCutoff(0.5)).toBeGreaterThan(deafCutoff(0.8));
    expect(deafCutoff(2)).toBeCloseTo(380, 3); // 범위 밖은 자른다
    expect(deafVolume(0)).toBe(1);
    expect(deafVolume(1)).toBeCloseTo(0.3, 5);
    expect(deafVolume(0.5)).toBeCloseTo(0.65, 5);
  });
});
