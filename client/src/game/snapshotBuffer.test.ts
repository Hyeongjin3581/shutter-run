import { describe, expect, it } from 'vitest';
import type { Snap } from '../net/protocol';
import { SnapshotBuffer } from './snapshotBuffer';

const TICK_MS = 50;

function snap(tick: number): Snap {
  return { t: 'snap', tick, phase: 'PLAYING', time: tick / 20, wave: 0, exit: false, ex: -1, p: [], z: [], it: [], b: [], sp: [] };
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
