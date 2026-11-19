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

/**
 * 네트워크 멈칫 숨기기(설계 문서 4.5).
 * TCP라서 패킷 하나가 늦으면 뒤의 스냅숏까지 함께 늦게(0.3~1초) 오고, 그 뒤 한꺼번에 도착한다.
 * - 이어 그리기: 다음 스냅숏이 아직 안 왔으면 마지막 두 스냅숏의 움직임대로 최대 MAX_EXTRAPOLATE_MS까지 계속 움직여 그린다.
 * - 따라잡기: 그린 위치에서 한 프레임에 JUMP보다 크게 튀면, 순간이동하지 않고 SMOOTH_MS 시간 상수로 미끄러지듯 따라간다.
 *   SNAP_DISTANCE보다 멀면(새로 나타남 등) 바로 옮긴다.
 */
const MAX_EXTRAPOLATE_MS = 350;
const SMOOTH_MS = 90;
/**
 * 지난 프레임의 움직임(속도)대로라면 있어야 할 곳에서 이만큼(타일) 넘게 벗어나면 "튐"으로 본다.
 * 속도를 함께 보므로 빠르게 걷는 것(돌진 등)은 튐이 아니고, 멈췄다가 갑자기 앞으로 가는 것만 잡는다.
 */
const JUMP_MIN = 0.1;
const SETTLE = 0.02;
const SNAP_DISTANCE = 3;
/** 스냅숏의 좀비 배열에서 한 마리가 차지하는 칸 수: [id, x, y, 종류, 상태, z] (docs/heights-spec.md 4장) */
export const ZOMBIE_STRIDE = 6;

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
  /** 발 높이(타일). 서버가 보내지 않으면 없음(그리는 쪽이 바닥 높이로 대신한다) */
  z?: number;
}

export interface ViewZombie {
  id: number;
  x: number;
  y: number;
  /** 이동 방향(라디안). 스프라이트 회전용. 직전 스냅숏과의 위치 차이로 구한다. */
  a: number;
  /** 서버 ZombieType 순서(0 일반, 1 러너, 2 탱커, 3 부머, 4 스피터, 5 비명, 6 돌격, 7 원피스) */
  type: number;
  /** 상태 비트: 1 달리기(러너), 2 돌진 준비, 4 돌진 중, 8 방어(탱커), 16 비명 중 */
  f: number;
  /** 발 높이(타일) */
  z?: number;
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
  /** 산성액 [x, y, 남은 초, ...] (보간하지 않고 나중 스냅숏 값) */
  acid: number[];
}

interface Entry {
  serverMs: number;
  snap: Snap;
  /** z 배열을 id → [x, y, 종류, 상태, 높이]로 풀어 둔 것(보간할 때 같은 좀비를 찾기 위해) */
  zombies: Map<number, [number, number, number, number, number]>;
}

/** 마지막으로 그린 위치와 그때의 속도(타일/ms) */
interface Shown {
  x: number;
  y: number;
  vx: number;
  vy: number;
  gliding: boolean;
}

export class SnapshotBuffer {
  private entries: Entry[] = [];
  /** 서버 시각 - 로컬 시각(ms). 스냅숏이 올 때마다 부드럽게 갱신한다. */
  private offset: number | null = null;
  /** 좀비별 마지막 이동 방향. 멈춰 있을 때 방향이 0으로 튀지 않게 기억해 둔다. */
  private readonly zombieAngles = new Map<number, number>();
  /** 마지막으로 그린 위치('p'+id, 'z'+id). 튐을 미끄러지듯 따라잡을 때 쓴다 */
  private shown = new Map<string, Shown>();
  private lastSampleAt = 0;
  /** 최근 스냅숏이 평균보다 늦게 도착한 정도의 최고값(ms) */
  private jitter = 0;
  private delay = INITIAL_DELAY_MS;
  /** 지터로 정한 목표 지연. 지연은 시간에 따라 천천히 이쪽으로 옮긴다(한꺼번에 바꾸면 그리는 시각이 뒤로 튐) */
  private targetDelay = INITIAL_DELAY_MS;
  private lastAdvance = 0;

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
    // 시계 맞추기. 바로 다시 맞추는 경우는 둘뿐이다:
    // - 예상보다 250ms 넘게 일찍 왔다(우리 시계가 뒤처짐 — 탭이 백그라운드였다 돌아온 경우 등)
    // - 2초 넘게 늦었다(연결이 거의 끊겼다 돌아옴)
    // 0.3~1초쯤 늦게 온 것은 TCP 재전송 같은 네트워크 멈칫이다. 이때 시계를 다시 맞추면 그리는 시각이 통째로 튀어
    // 좀비가 순간이동해 보이므로, 지터로만 기록하고 시계는 거의 그대로 둔다(늦게 온 쪽으로는 아주 천천히 따라감).
    const diff = this.offset === null ? 0 : sample - this.offset;
    if (this.offset === null || diff > 250 || diff < -2000) {
      this.offset = sample;
    } else {
      // 평균 도착 시각보다 늦게 온 만큼이 지터. 계산은 offset을 고치기 전 값으로 한다.
      this.jitter = Math.max(-diff, this.jitter * JITTER_DECAY);
      this.offset += diff * (diff > 0 ? 0.05 : 0.01);
      this.targetDelay = Math.min(MAX_DELAY_MS, this.tickMs + this.jitter + DELAY_MARGIN_MS);
    }
    this.advanceDelay(now);
    const zombies = new Map<number, [number, number, number, number, number]>();
    for (let i = 0; i + ZOMBIE_STRIDE - 1 < snap.z.length; i += ZOMBIE_STRIDE) {
      zombies.set(snap.z[i], [snap.z[i + 1], snap.z[i + 2], snap.z[i + 3], snap.z[i + 4], snap.z[i + 5]]);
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

  /** 최신 스냅숏에서 좀비 위치(효과음 거리 계산용). 없으면 undefined */
  latestZombie(id: number): { x: number; y: number } | undefined {
    const z = this.entries[this.entries.length - 1]?.snap.z;
    if (!z) return undefined;
    for (let i = 0; i + ZOMBIE_STRIDE - 1 < z.length; i += ZOMBIE_STRIDE) {
      if (z[i] === id) return { x: z[i + 1], y: z[i + 2] };
    }
    return undefined;
  }

  clear(): void {
    this.entries = [];
    this.offset = null;
    this.zombieAngles.clear();
    this.shown.clear();
    this.lastSampleAt = 0;
    this.jitter = 0;
    this.delay = INITIAL_DELAY_MS;
    this.targetDelay = INITIAL_DELAY_MS;
    this.lastAdvance = 0;
  }

  /** 지금 그릴 상태. 스냅숏이 없으면 null */
  sample(now: number): ViewState | null {
    const n = this.entries.length;
    if (n === 0 || this.offset === null) return null;

    this.advanceDelay(now);
    const renderMs = now + this.offset - this.delay;
    const first = this.entries[0];
    const last = this.entries[n - 1];
    if (renderMs <= first.serverMs) return this.smooth(this.lerp(first, first, 0), now);
    if (renderMs >= last.serverMs) {
      // 다음 스냅숏이 늦다: 마지막 두 스냅숏의 움직임대로 잠깐 이어 그린다(최대 MAX_EXTRAPOLATE_MS, 벽을 뚫어 보일 수 있어 짧게).
      if (n < 2) return this.smooth(this.lerp(last, last, 0), now);
      const prev = this.entries[n - 2];
      const ahead = Math.min(renderMs - last.serverMs, MAX_EXTRAPOLATE_MS);
      return this.smooth(this.lerp(prev, last, 1 + ahead / (last.serverMs - prev.serverMs)), now);
    }

    let i = n - 2;
    while (i > 0 && this.entries[i].serverMs > renderMs) i--;
    const a = this.entries[i];
    const b = this.entries[i + 1];
    return this.smooth(this.lerp(a, b, (renderMs - a.serverMs) / (b.serverMs - a.serverMs)), now);
  }

  /**
   * 지연을 목표 쪽으로 시간에 비례해 옮긴다. 늘릴 때는 실제 1ms에 0.3ms(그리는 시계가 70% 속도로 느려짐),
   * 줄일 때는 0.05ms(5% 빨라짐). 멈칫 뒤 지연을 한 번에 키우면 그리는 시각이 뒤로 튀어 좀비가 뒷걸음질쳐 보인다.
   */
  private advanceDelay(now: number): void {
    const dt = this.lastAdvance ? Math.max(0, now - this.lastAdvance) : 0;
    this.lastAdvance = now;
    if (this.targetDelay > this.delay) this.delay = Math.min(this.targetDelay, this.delay + dt * 0.3);
    else this.delay = Math.max(this.targetDelay, this.delay - dt * 0.05);
  }

  /** 지난 프레임에 그린 위치에서 크게 튀는 엔티티는 미끄러지듯 따라가게 한다(이어 그리기가 빗나갔을 때, 멈칫 뒤 몰려온 스냅숏). */
  private smooth(view: ViewState, now: number): ViewState {
    const dt = this.lastSampleAt ? Math.min(100, Math.max(0, now - this.lastSampleAt)) : 0;
    this.lastSampleAt = now;
    const k = 1 - Math.exp(-dt / SMOOTH_MS);
    const next = new Map<string, Shown>();
    const apply = (key: string, e: { x: number; y: number }) => {
      const prev = this.shown.get(key);
      let gliding = false;
      let vx = 0;
      let vy = 0;
      if (prev && dt > 0) {
        const d = Math.hypot(e.x - prev.x, e.y - prev.y);
        // 지난 프레임 속도대로 갔다면 있을 곳에서 얼마나 벗어났나
        const off = Math.hypot(e.x - (prev.x + prev.vx * dt), e.y - (prev.y + prev.vy * dt));
        if (d < SNAP_DISTANCE && (prev.gliding || off > JUMP_MIN)) {
          const tx = e.x;
          const ty = e.y;
          e.x = prev.x + (tx - prev.x) * k;
          e.y = prev.y + (ty - prev.y) * k;
          gliding = Math.hypot(tx - e.x, ty - e.y) > SETTLE;
        }
        vx = (e.x - prev.x) / dt;
        vy = (e.y - prev.y) / dt;
      }
      next.set(key, { x: e.x, y: e.y, vx, vy, gliding });
    };
    for (const p of view.players) apply(`p${p.id}`, p);
    for (const z of view.zombies) apply(`z${z.id}`, z);
    this.shown = next;
    return view;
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
        a: lerpAngle(pa.a, pb.a, Math.min(1, t)), // 이어 그릴 때(t > 1) 방향은 마지막 값에서 멈춘다
        s: pb.s,
        hp: pb.hp,
        g: pb.g,
        m: pb.m,
        r: pb.r,
        rl: pb.rl,
        o: pb.o,
        w: pb.w,
        rv: pb.rv,
        z: pb.z === undefined ? undefined : pa.z === undefined ? pb.z : pa.z + (pb.z - pa.z) * t,
      };
    });
    const zombies: ViewZombie[] = [];
    for (const [id, [bx, by, type, f, bz]] of b.zombies) {
      const pa = a.zombies.get(id);
      const x = pa ? pa[0] + (bx - pa[0]) * t : bx;
      const y = pa ? pa[1] + (by - pa[1]) * t : by;
      // 높이는 이어 그릴 때(t > 1) 더 나아가지 않는다(뛰어오르던 좀비가 계속 솟구쳐 보이지 않게)
      const z = pa ? pa[4] + (bz - pa[4]) * Math.min(1, t) : bz;
      zombies.push({ id, x, y, a: this.zombieAngles.get(id) ?? Math.PI / 2, type, f, z });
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
      acid: b.snap.ac ?? [],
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
