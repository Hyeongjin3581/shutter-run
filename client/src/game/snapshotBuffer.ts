import type { Phase, Snap, SnapPlayer } from '../net/protocol';

/**
 * 스냅숏 보간(설계 문서 4.5).
 * 서버는 초당 20번(50ms마다)만 위치를 보내므로 받은 그대로 그리면 화면이 끊겨 보인다.
 * 받은 스냅숏을 쌓아 두고 "추정한 현재 서버 시각 - 100ms" 시점을 그린다. 그 시점 앞뒤 두 스냅숏 사이를 선형 보간한다.
 * 100ms(2틱) 늦게 그리는 이유: 네트워크 지연이 들쭉날쭉해 다음 스냅숏이 조금 늦어도 보간할 두 점이 남아 있게 하려고.
 */

const INTERP_DELAY_MS = 100;
const KEEP_MS = 1000;

export interface ViewPlayer {
  id: number;
  x: number;
  y: number;
  a: number;
  s: string;
}

export interface ViewState {
  phase: Phase;
  time: number;
  players: ViewPlayer[];
}

interface Entry {
  serverMs: number;
  snap: Snap;
}

export class SnapshotBuffer {
  private entries: Entry[] = [];
  /** 서버 시각 - 로컬 시각(ms). 스냅숏이 올 때마다 부드럽게 갱신한다. */
  private offset: number | null = null;

  constructor(private readonly tickMs: number) {}

  push(snap: Snap, now: number): void {
    const serverMs = snap.tick * this.tickMs;
    const sample = serverMs - now;
    // 첫 값이거나 차이가 크면(탭이 백그라운드였다 돌아온 경우 등) 바로 맞추고, 아니면 조금씩 따라간다(지터 완화).
    if (this.offset === null || Math.abs(sample - this.offset) > 250) {
      this.offset = sample;
    } else {
      this.offset += (sample - this.offset) * 0.05;
    }
    this.entries.push({ serverMs, snap });
    const oldest = serverMs - KEEP_MS;
    while (this.entries.length > 2 && this.entries[0].serverMs < oldest) this.entries.shift();
  }

  clear(): void {
    this.entries = [];
    this.offset = null;
  }

  /** 지금 그릴 상태. 스냅숏이 없으면 null */
  sample(now: number): ViewState | null {
    const n = this.entries.length;
    if (n === 0 || this.offset === null) return null;

    const renderMs = now + this.offset - INTERP_DELAY_MS;
    const first = this.entries[0];
    const last = this.entries[n - 1];
    // 버퍼 범위를 벗어나면 끝 값을 그대로 쓴다. 앞으로 외삽하지 않는 이유: 벽을 뚫고 지나가 보이는 문제를 피하려고.
    if (renderMs <= first.serverMs) return toView(first.snap);
    if (renderMs >= last.serverMs) return toView(last.snap);

    let i = n - 2;
    while (i > 0 && this.entries[i].serverMs > renderMs) i--;
    const a = this.entries[i];
    const b = this.entries[i + 1];
    const t = (renderMs - a.serverMs) / (b.serverMs - a.serverMs);
    return lerpView(a.snap, b.snap, t);
  }
}

function toView(s: Snap): ViewState {
  return { phase: s.phase, time: s.time, players: s.p.map((p) => ({ ...p })) };
}

function lerpView(a: Snap, b: Snap, t: number): ViewState {
  const prev = new Map<number, SnapPlayer>(a.p.map((p) => [p.id, p]));
  return {
    phase: a.phase,
    time: a.time + (b.time - a.time) * t,
    // b에 있는 플레이어 기준. a에 없으면(새로 생김) b 값을 그대로 쓴다.
    players: b.p.map((pb) => {
      const pa = prev.get(pb.id);
      if (!pa) return { ...pb };
      return {
        id: pb.id,
        x: pa.x + (pb.x - pa.x) * t,
        y: pa.y + (pb.y - pa.y) * t,
        a: lerpAngle(pa.a, pb.a, t),
        s: pb.s,
      };
    }),
  };
}

/** 각도는 -π와 π 경계를 넘을 때 반대쪽으로 크게 돌지 않도록 짧은 쪽으로 보간한다. */
function lerpAngle(a: number, b: number, t: number): number {
  let d = b - a;
  while (d > Math.PI) d -= 2 * Math.PI;
  while (d < -Math.PI) d += 2 * Math.PI;
  return a + d * t;
}
