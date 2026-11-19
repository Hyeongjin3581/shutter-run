/**
 * 1인칭 화면에서 좀비·생존자 그림의 방향(정면·옆·뒤) 고르기. three.js와 상관없는 계산이라 따로 두고 테스트한다.
 */

/** 정면·옆·뒤를 바꾸는 경계(라디안)에 두는 여유. 경계에서 그림이 깜빡이지 않게 */
const VIEW_HYSTERESIS = 0.15;

/** 그림 방향: 정면(나를 봄), 옆(오른쪽을 봄 / 왼쪽을 봄 = 뒤집기), 뒤 */
export type FacingView = 'front' | 'side' | 'sideFlip' | 'back';

/**
 * 대상이 향한 방향 facing과, 보는 사람(카메라)에서 대상까지의 방향 toTarget(둘 다 맵 각도, 시계 방향 +)으로 어떤 그림을 쓸지 고른다.
 * 대상이 나를 보면(차이 ≈ π) 정면, 나와 같은 쪽을 보면(≈ 0) 뒤, 내 화면의 오른쪽을 보면(≈ +π/2) 옆, 왼쪽이면 뒤집은 옆.
 * prev: 지난번 고른 그림(경계 근처에서 VIEW_HYSTERESIS만큼 그대로 둔다)
 */
export function pickFacingView(facing: number, toTarget: number, prev?: FacingView): FacingView {
  let d = facing - toTarget;
  d = Math.atan2(Math.sin(d), Math.cos(d)); // -π ~ π
  const a = Math.abs(d);
  const h = VIEW_HYSTERESIS;
  const frontEdge = (3 * Math.PI) / 4 + (prev === 'front' ? -h : prev ? h : 0);
  const backEdge = Math.PI / 4 + (prev === 'back' ? h : prev ? -h : 0);
  if (a >= frontEdge) return 'front';
  if (a <= backEdge) return 'back';
  if (prev === 'side' || prev === 'sideFlip') {
    // 옆끼리 바뀔 때도(정면이나 뒤를 거치지 않고는 거의 없지만) 0을 기준으로 여유를 둔다
    if (prev === 'side' && d > -h) return 'side';
    if (prev === 'sideFlip' && d < h) return 'sideFlip';
  }
  return d > 0 ? 'side' : 'sideFlip';
}
