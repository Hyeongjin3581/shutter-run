import { describe, expect, it } from 'vitest';
import type { Snap } from '../net/protocol';
import { SnapshotBuffer } from './snapshotBuffer';

const TICK_MS = 50;

function snap(tick: number): Snap {
  return { t: 'snap', tick, phase: 'PLAYING', time: tick / 20, wave: 0, exit: false, ex: -1, pa: false, p: [], z: [], it: [], b: [], sp: [] };
}

/** tick 1..count 스냅숏을 arrival(tick)ms에 도착시킨다. */
function feed(buffer: SnapshotBuffer, count: number, arrival: (tick: number) => number): void {
  for (let tick = 1; tick <= count; tick++) buffer.push(snap(tick), arrival(tick));
}

describe('보간 지연 자동 조절', () => {
  it('도착 간격이 고르면 지연이 틱 간격 근처까지 줄어든다', () => {
    const buffer = new SnapshotBuffer(TICK_MS);
    expect(buffer.delayMs).toBe(100);
    feed(buffer, 20 * 60, (t) => 1000 + t * TICK_MS); // 1분, 지터 없음
    expect(buffer.delayMs).toBeGreaterThanOrEqual(TICK_MS);
    expect(buffer.delayMs).toBeLessThan(TICK_MS + 20);
  });

  it('도착이 들쭉날쭉하면 지연을 늘린다', () => {
    const buffer = new SnapshotBuffer(TICK_MS);
    // 다섯 번에 한 번씩 80ms 늦게 도착
    feed(buffer, 20 * 10, (t) => 1000 + t * TICK_MS + (t % 5 === 0 ? 80 : 0));
    expect(buffer.delayMs).toBeGreaterThan(120);
    expect(buffer.delayMs).toBeLessThanOrEqual(250);
  });

  it('지연이 줄어든 뒤에도 보간할 두 스냅숏 사이를 그린다', () => {
    const buffer = new SnapshotBuffer(TICK_MS);
    feed(buffer, 200, (t) => 1000 + t * TICK_MS);
    const view = buffer.sample(1000 + 200 * TICK_MS);
    // 마지막 스냅숏(200틱 = 10초)보다 지연만큼 이전 시점
    expect(view?.time).toBeLessThan(10);
    expect(view?.time).toBeGreaterThan(10 - 0.1);
  });

  it('clear하면 처음 값으로 돌아간다', () => {
    const buffer = new SnapshotBuffer(TICK_MS);
    feed(buffer, 100, (t) => 1000 + t * TICK_MS + (t % 3 === 0 ? 100 : 0));
    buffer.clear();
    expect(buffer.delayMs).toBe(100);
    expect(buffer.jitterMs).toBe(0);
  });
});

describe('네트워크 멈칫 숨기기', () => {
  /** 좀비 한 마리가 틱마다 0.1타일씩 오른쪽으로 걷는다 */
  function walking(tick: number): Snap {
    return { ...snap(tick), z: [1, tick * 0.1, 5, 0, 0] };
  }

  /**
   * 스냅숏 tick 1..count를 arrival(tick)에 도착시키며 16ms마다 그린다. 그린 좀비 x를 [시각, x]로 돌려준다.
   */
  function play(count: number, arrival: (tick: number) => number): [number, number][] {
    const buffer = new SnapshotBuffer(TICK_MS);
    const out: [number, number][] = [];
    let next = 1;
    for (let now = 1000; now < arrival(count) + 300; now += 16) {
      while (next <= count && arrival(next) <= now) buffer.push(walking(next), arrival(next++));
      const z = buffer.sample(now)?.zombies[0];
      if (z) out.push([now, z.x]);
    }
    return out;
  }

  /** 프레임 사이 가장 큰 이동(타일). 경험상 걷기만 하면 한 프레임에 0.032타일 */
  function maxStep(frames: [number, number][], from: number): number {
    let max = 0;
    for (let i = 1; i < frames.length; i++) {
      if (frames[i][0] >= from) max = Math.max(max, Math.abs(frames[i][1] - frames[i - 1][1]));
    }
    return max;
  }

  // 201~208틱이 0.4초 동안 오지 않다가 한꺼번에 온다(TCP 재전송 같은 멈칫)
  const stalled = (tick: number) => 1000 + tick * TICK_MS + (tick > 200 && tick <= 208 ? (208 - tick) * TICK_MS + 50 : 0);

  it('멈칫 뒤 몰려온 스냅숏에도 순간이동하지 않는다', () => {
    const frames = play(300, stalled);
    expect(maxStep(frames, 1000 + 100 * TICK_MS)).toBeLessThan(0.08); // 걷기만 하면 0.032, 고치기 전에는 0.27(시계가 튀면 그 이상)
  });

  it('스냅숏이 늦는 동안에도 멈추지 않고 이어서 움직인다', () => {
    const frames = play(300, stalled);
    // 멈칫 구간(201틱이 와야 했던 때부터 0.25초)에도 x가 계속 늘어난다
    const start = 1000 + 201 * TICK_MS;
    const during = frames.filter(([t]) => t >= start && t < start + 250);
    expect(during.length).toBeGreaterThan(10);
    expect(during[during.length - 1][1]).toBeGreaterThan(during[0][1] + 0.3);
  });

  it('멈칫이 없으면 이어 그리기·따라잡기가 끼어들지 않는다', () => {
    const frames = play(300, (t) => 1000 + t * TICK_MS);
    expect(maxStep(frames, 1000 + 100 * TICK_MS)).toBeLessThan(0.05);
  });
});
