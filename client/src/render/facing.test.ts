import { describe, expect, it } from 'vitest';
import { pickFacingView } from './facing';

// 맵 각도: 0 = +x(동쪽), 시계 방향이 +(y가 아래로 커지므로 π/2 = 남쪽)
const E = 0;
const S = Math.PI / 2;
const W = Math.PI;
const N = -Math.PI / 2;

describe('1인칭 그림 방향 고르기', () => {
  it('대상이 나를 보면 정면, 나와 같은 쪽을 보면 뒤', () => {
    // 나는 동쪽을 보고(대상까지 방향 = 동쪽) 대상은 서쪽(나)을 본다
    expect(pickFacingView(W, E)).toBe('front');
    expect(pickFacingView(E, E)).toBe('back');
  });

  it('내 화면의 오른쪽을 보면 옆, 왼쪽이면 뒤집은 옆', () => {
    // 동쪽을 볼 때 오른쪽은 남쪽
    expect(pickFacingView(S, E)).toBe('side');
    expect(pickFacingView(N, E)).toBe('sideFlip');
  });

  it('각도가 한 바퀴 넘어가도 같다', () => {
    expect(pickFacingView(W + 2 * Math.PI, E)).toBe('front');
    expect(pickFacingView(S - 2 * Math.PI, E + 2 * Math.PI)).toBe('side');
  });

  it('경계(45°) 근처에서는 지난번 그림을 조금 더 유지한다', () => {
    const edge = Math.PI / 4; // 뒤와 옆의 경계
    expect(pickFacingView(edge + 0.05, E)).toBe('side');
    expect(pickFacingView(edge + 0.05, E, 'back')).toBe('back');
    expect(pickFacingView(edge + 0.3, E, 'back')).toBe('side');
    const frontEdge = (3 * Math.PI) / 4;
    expect(pickFacingView(frontEdge - 0.05, E)).toBe('side');
    expect(pickFacingView(frontEdge - 0.05, E, 'front')).toBe('front');
  });
});
