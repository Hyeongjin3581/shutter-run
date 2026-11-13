import type { GunId, Phase, Snap, SnapPlayer } from '../net/protocol';

/**
 * 스냅숏 보간(설계 문서 4.5).
 * 서버는 초당 20번(50ms마다)만 위치를 보내므로 받은 그대로 그리면 화면이 끊겨 보인다.
 * 받은 스냅숏을 쌓아 두고 "추정한 현재 서버 시각 - 보간 지연" 시점을 그린다. 그 시점 앞뒤 두 스냅숏 사이를 선형 보간한다.
 * 늦게 그리는 이유: 네트워크 지연이 들쭉날쭉해 다음 스냅숏이 조금 늦어도 보간할 두 점이 남아 있게 하려고.
 *
 * 보간 지연은 자동으로 조절한다. 스냅숏이 평소보다 얼마나 늦게 도착했는지(지터)를 재서
 * 지연 = 틱 간격 + 지터 + 여유 로 맞춘다. 서울 서버처럼 도착 간격이 고르면 60ms대까지 줄어 다른 사람·좀비가 덜 늦게 보이고,
 * 와이파이가 흔들리면 늘어나서 멈칫거림을 막는다. 늘릴 때는 빨리, 줄일 때는 천천히 바꾼다(줄였다가 바로 끊기는 것 방지).
 * (내 캐릭터는 이 지연과 상관없이 predictor.ts의 예측 위치로 그린다.)
 */

const INITIAL_DELAY_MS = 100;
const MAX_DELAY_MS = 250;
/** 지터 외에 더 두는 여유(ms) */
const DELAY_MARGIN_MS = 10;
/** 지터 최고값을 스냅숏마다 이 비율로 줄인다(20Hz에서 약 7초에 절반). 한 번 튄 뒤 잠깐은 넉넉하게 유지하려고. */
const JITTER_DECAY = 0.995;
const KEEP_MS = 1000;

export interface ViewPlayer {
  id: number;
  x: number;
  y: number;
  a: number;
  s: string;
  hp: number;
  g: GunId;
  m: number;
  r: number;
  rl: number;
  /** 가진 총 비트, 바리케이드 수, 소생 진행(0~100) */
  o: number;
  w: number;
  rv: number;
}

export interface ViewZombie {
  id: number;
  x: number;
  y: number;
  /** 이동 방향(라디안). 스프라이트 회전용. 직전 스냅숏과의 위치 차이로 구한다. */
  a: number;
  /** 서버 ZombieType 순서(0 일반, 1 러너, 2 탱커, 3 부머, 4 스피터, 5 비명, 6 돌격) */
  type: number;
  /** 상태 비트: 1 비명으로 빨라짐, 2 돌진 준비, 4 돌진 중 */
  f: number;
}

export interface ViewItem {
  id: number;
  x: number;
  y: number;
  /** rules.items 순서 */
  type: number;
}

export interface ViewState {
  phase: Phase;
  time: number;
  wave: number;
  exit: boolean;
  /** 열린 탈출구 후보 번호(-1 닫힘) */
  ex: number;
  players: ViewPlayer[];
  zombies: ViewZombie[];
  /** 아이템·바리케이드·침은 위치를 보간하지 않고 둘 중 나중 스냅숏 값을 그대로 쓴다. */
  items: ViewItem[];
  /** [tx, ty, 체력%, ...] */
  barricades: number[];
  /** [x, y, ...] */
  spits: number[];
}

interface Entry {
  serverMs: number;
  snap: Snap;
  /** z 배열을 id → [x, y, 종류, 상태]로 풀어 둔 것(보간할 때 같은 좀비를 찾기 위해) */
  zombies: Map<number, [number, number, number, number]>;
}

export class SnapshotBuffer {
  private entries: Entry[] = [];
  /** 서버 시각 - 로컬 시각(ms). 스냅숏이 올 때마다 부드럽게 갱신한다. */
  private offset: number | null = null;
  /** 좀비별 마지막 이동 방향. 멈춰 있을 때 방향이 0으로 튀지 않게 기억해 둔다. */
  private readonly zombieAngles = new Map<number, number>();
  /** 최근 스냅숏이 평균보다 늦게 도착한 정도의 최고값(ms) */
  private jitter = 0;
  private delay = INITIAL_DELAY_MS;

  constructor(private readonly tickMs: number) {}

  /** 지금 쓰는 보간 지연(ms) */
  get delayMs(): number {
    return this.delay;
  }

  get jitterMs(): number {
    return this.jitter;
  }

  push(snap: Snap, now: number): void {
    const serverMs = snap.tick * this.tickMs;
    const sample = serverMs - now;
    // 첫 값이거나 차이가 크면(탭이 백그라운드였다 돌아온 경우 등) 바로 맞추고, 아니면 조금씩 따라간다(지터 완화).
    if (this.offset === null || Math.abs(sample - this.offset) > 250) {
      this.offset = sample;
    } else {
      // 평균 도착 시각보다 늦게 온 만큼이 지터. 계산은 offset을 고치기 전 값으로 한다.
      const late = this.offset - sample;
      this.jitter = Math.max(late, this.jitter * JITTER_DECAY);
      this.offset += (sample - this.offset) * 0.05;
      const target = Math.min(MAX_DELAY_MS, this.tickMs + this.jitter + DELAY_MARGIN_MS);
      this.delay += (target - this.delay) * (target > this.delay ? 0.3 : 0.02);
    }
    const zombies = new Map<number, [number, number, number, number]>();
    for (let i = 0; i + 4 < snap.z.length; i += 5) {
      zombies.set(snap.z[i], [snap.z[i + 1], snap.z[i + 2], snap.z[i + 3], snap.z[i + 4]]);
    }

    const prev = this.entries[this.entries.length - 1];
    if (prev) {
      for (const [id, [x, y]] of zombies) {
        const p = prev.zombies.get(id);
        if (p && (Math.abs(x - p[0]) > 1e-3 || Math.abs(y - p[1]) > 1e-3)) {
          this.zombieAngles.set(id, Math.atan2(y - p[1], x - p[0]));
        }
      }
    }

    this.entries.push({ serverMs, snap, zombies });
    const oldest = serverMs - KEEP_MS;
    while (this.entries.length > 2 && this.entries[0].serverMs < oldest) this.entries.shift();
  }

  /** 가장 최근 스냅숏의 플레이어(보간 전). 효과를 그릴 위치를 찾을 때 쓴다. */
  latestPlayer(id: number): SnapPlayer | undefined {
    return this.entries[this.entries.length - 1]?.snap.p.find((p) => p.id === id);
  }

  clear(): void {
    this.entries = [];
    this.offset = null;
    this.zombieAngles.clear();
    this.jitter = 0;
    this.delay = INITIAL_DELAY_MS;
  }

  /** 지금 그릴 상태. 스냅숏이 없으면 null */
  sample(now: number): ViewState | null {
    const n = this.entries.length;
    if (n === 0 || this.offset === null) return null;

    const renderMs = now + this.offset - this.delay;
    const first = this.entries[0];
    const last = this.entries[n - 1];
    // 버퍼 범위를 벗어나면 끝 값을 그대로 쓴다. 앞으로 외삽하지 않는 이유: 벽을 뚫고 지나가 보이는 문제를 피하려고.
    if (renderMs <= first.serverMs) return this.lerp(first, first, 0);
    if (renderMs >= last.serverMs) return this.lerp(last, last, 0);

    let i = n - 2;
    while (i > 0 && this.entries[i].serverMs > renderMs) i--;
    const a = this.entries[i];
    const b = this.entries[i + 1];
    return this.lerp(a, b, (renderMs - a.serverMs) / (b.serverMs - a.serverMs));
  }

  private lerp(a: Entry, b: Entry, t: number): ViewState {
    const prev = new Map<number, SnapPlayer>(a.snap.p.map((p) => [p.id, p]));
    const players = b.snap.p.map((pb) => {
      const pa = prev.get(pb.id);
      if (!pa) return { ...pb };
      return {
        id: pb.id,
        x: pa.x + (pb.x - pa.x) * t,
        y: pa.y + (pb.y - pa.y) * t,
        a: lerpAngle(pa.a, pb.a, t),
        s: pb.s,
        hp: pb.hp,
        g: pb.g,
        m: pb.m,
        r: pb.r,
        rl: pb.rl,
        o: pb.o,
        w: pb.w,
        rv: pb.rv,
      };
    });
    const zombies: ViewZombie[] = [];
    for (const [id, [bx, by, type, f]] of b.zombies) {
      const pa = a.zombies.get(id);
      const x = pa ? pa[0] + (bx - pa[0]) * t : bx;
      const y = pa ? pa[1] + (by - pa[1]) * t : by;
      zombies.push({ id, x, y, a: this.zombieAngles.get(id) ?? Math.PI / 2, type, f });
    }
    const items: ViewItem[] = [];
    const it = b.snap.it ?? [];
    for (let i = 0; i + 3 < it.length; i += 4) items.push({ id: it[i], x: it[i + 1], y: it[i + 2], type: it[i + 3] });
    return {
      phase: a.snap.phase,
      time: a.snap.time + (b.snap.time - a.snap.time) * t,
      wave: b.snap.wave,
      exit: b.snap.exit,
      ex: b.snap.ex ?? -1,
      players,
      zombies,
      items,
      barricades: b.snap.b ?? [],
      spits: b.snap.sp ?? [],
    };
  }
}

/** 각도는 -π와 π 경계를 넘을 때 반대쪽으로 크게 돌지 않도록 짧은 쪽으로 보간한다. */
function lerpAngle(a: number, b: number, t: number): number {
  let d = b - a;
  while (d > Math.PI) d -= 2 * Math.PI;
  while (d < -Math.PI) d += 2 * Math.PI;
  return a + d * t;
}
