import { FATAL_ERRORS, type ClientMsg, type DifficultyId, type GunId, type ServerMsg } from './protocol';
import { wsUrl } from './socket';

export type ConnectionStatus = 'connecting' | 'open' | 'reconnecting' | 'closed';

export interface ConnectionEvents {
  onMessage(msg: ServerMsg): void;
  onStatus(status: ConnectionStatus, detail?: string): void;
  onRtt(ms: number): void;
}

/** 서버가 연결이 끊긴 플레이어를 기다려 주는 시간(15초)보다 조금 짧게 재접속을 시도한다. */
const RECONNECT_WINDOW_MS = 14_000;
const PING_INTERVAL_MS = 2_000;

// 재접속 토큰은 sessionStorage(탭마다 따로)에 둔다.
// localStorage에 두면 같은 브라우저의 두 번째 탭이 첫 번째 탭의 플레이어로 재접속해 버려서,
// 탭 두 개로 2인 테스트를 할 수 없고 첫 탭이 끊긴다. sessionStorage는 새로고침해도 남아 있어 재접속에는 충분하다.
const tokenKey = (room: string) => `shutter-run:token:${room}`;

// 프로필 토큰(크레딧·보유 총을 찾는 열쇠)은 localStorage에 둔다. 브라우저를 껐다 켜도 남아야 하기 때문이다.
// 값(크레딧 숫자)은 서버에만 있으므로 이 토큰을 고쳐도 크레딧이 늘지 않는다.
const PROFILE_KEY = 'shutter-run:profile';
/** 서버가 받아 주는 프로필 토큰 모양(소문자 UUID, 서버 ProfileService.TOKEN과 같은 규칙) */
const PROFILE_TOKEN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

function loadProfileToken(): string | null {
  try {
    return localStorage.getItem(PROFILE_KEY);
  } catch {
    return null;
  }
}

/**
 * 서버가 welcome으로 알려 준 프로필 토큰을 브라우저에 남길지 정한다(크레딧이 사라지지 않게 하는 핵심).
 * - 남긴 토큰이 없으면: 남긴다(첫 접속).
 * - 남긴 토큰이 깨져 있으면(형식이 틀림): 서버는 그런 토큰을 매번 새 프로필로 바꿔 주므로, 그대로 두면 접속할 때마다
 *   다른 프로필이 돼 번 크레딧을 다시 찾지 못한다. 서버가 준 토큰으로 바꿔 남긴다.
 * - 남긴 토큰이 멀쩡하면: 건드리지 않는다. 서버는 형식이 맞는 토큰을 (저장소에 없어도) 그대로 써 주므로 보통은 같은 값이 돌아온다.
 *   다른 값이 왔다면 임시 프로필(같은 브라우저의 다른 탭이 이미 같은 방에서 그 프로필을 쓰는 중)이나 서버 저장소 장애 때의
 *   임시 값이라, 남기면 원래 프로필(크레딧)을 잃는다.
 */
export function shouldStoreProfileToken(stored: string | null): boolean {
  return !stored || !PROFILE_TOKEN.test(stored);
}

// 고른 캐릭터 그림(스킨)도 브라우저에 기억한다. 그림만 바뀌므로 서버에 따로 저장하지 않는다.
const SKIN_KEY = 'shutter-run:skin';

/** 고른 스킨 번호(0~8). 고른 적이 없으면 null(서버가 색 번호와 같은 그림을 준다) */
export function loadSkin(): number | null {
  try {
    const v = Number(localStorage.getItem(SKIN_KEY));
    return localStorage.getItem(SKIN_KEY) !== null && Number.isInteger(v) && v >= 0 && v < 9 ? v : null;
  } catch {
    return null;
  }
}

// 산 스킨 목록도 화면 표시용으로만 기억한다(진짜 보유 기록은 서버 프로필). 메인 화면에서 안 산 스킨이 선택된 것처럼 보이지 않게.
const OWNED_SKINS_KEY = 'shutter-run:owned-skins';

export function loadOwnedSkins(): number[] {
  try {
    const v = JSON.parse(localStorage.getItem(OWNED_SKINS_KEY) ?? '[]') as unknown;
    return Array.isArray(v) ? v.filter((n): n is number => Number.isInteger(n) && n >= 0 && n < 9) : [];
  } catch {
    return [];
  }
}

export function saveOwnedSkins(skins: number[]): void {
  try {
    localStorage.setItem(OWNED_SKINS_KEY, JSON.stringify(skins));
  } catch {
    // 저장할 수 없으면 다음에 방에 들어갈 때 서버가 다시 알려 준다.
  }
}

export function saveSkin(skin: number): void {
  try {
    localStorage.setItem(SKIN_KEY, String(skin));
  } catch {
    // 저장할 수 없으면 이번 접속에서만 쓴다.
  }
}

function saveProfileToken(token: string): void {
  try {
    localStorage.setItem(PROFILE_KEY, token);
  } catch {
    // 저장할 수 없으면 다음 접속 때 새 프로필이 된다.
  }
}

/**
 * 방 하나에 대한 WebSocket 연결. 예상치 못하게 끊기면 토큰을 들고 같은 플레이어로 다시 붙는다.
 * 서버가 거절한 경우(방 없음, 가득 참 등)와 다른 탭이 자리를 가져간 경우에는 다시 붙지 않는다.
 */
export class GameConnection {
  private ws: WebSocket | null = null;
  private stopped = false;
  private fatal = false;
  private joined = false;
  private disconnectedAt = 0;
  private attempt = 0;
  private pingTimer: number | undefined;
  private inputSeq = 0;
  private profileToken: string | null = null;

  constructor(
    private readonly room: string,
    private readonly name: string,
    private readonly events: ConnectionEvents,
  ) {}

  connect(): void {
    this.events.onStatus(this.joined ? 'reconnecting' : 'connecting');
    const ws = new WebSocket(wsUrl());
    this.ws = ws;

    ws.addEventListener('open', () => {
      this.send({
        t: 'join',
        room: this.room,
        name: this.name,
        token: sessionStorage.getItem(tokenKey(this.room)),
        profile: this.profileToken ?? loadProfileToken(),
        skin: loadSkin(),
      });
      this.ping();
      this.pingTimer = window.setInterval(() => this.ping(), PING_INTERVAL_MS);
    });

    ws.addEventListener('message', (e: MessageEvent<string>) => {
      let msg: ServerMsg;
      try {
        msg = JSON.parse(e.data) as ServerMsg;
      } catch {
        return;
      }
      if (msg.t === 'welcome') {
        sessionStorage.setItem(tokenKey(this.room), msg.token);
        // 이 연결이 쓰는 프로필 토큰. 브라우저에 남긴 토큰이 없거나 깨져 있을 때만 남긴다(shouldStoreProfileToken 참고).
        // (같은 브라우저의 다른 탭이 이미 같은 방에서 그 프로필을 쓰고 있으면 서버가 임시 프로필을 주는데, 그건 저장하지 않는다)
        this.profileToken = msg.profile;
        if (shouldStoreProfileToken(loadProfileToken())) saveProfileToken(msg.profile);
        this.joined = true;
        this.attempt = 0;
        this.disconnectedAt = 0;
        this.events.onStatus('open');
      } else if (msg.t === 'pong') {
        this.events.onRtt(performance.now() - msg.c);
        return;
      } else if (msg.t === 'error' && FATAL_ERRORS.has(msg.code)) {
        this.fatal = true;
      }
      this.events.onMessage(msg);
    });

    ws.addEventListener('close', (e) => {
      window.clearInterval(this.pingTimer);
      if (this.stopped || this.fatal) {
        this.events.onStatus('closed');
        return;
      }
      if (e.reason === 'replaced') {
        this.events.onStatus('closed', '다른 탭에서 같은 자리로 다시 들어왔습니다');
        return;
      }
      this.scheduleReconnect();
    });
  }

  close(): void {
    this.stopped = true;
    this.ws?.close();
  }

  start(): void {
    this.send({ t: 'start' });
  }

  /** 입력. 위치가 아니라 누르고 있는 방향과 방아쇠 상태만 보낸다(위치·명중은 서버가 계산). */
  /** 입력 보내기. 보낸 입력 번호를 돌려준다(예측기가 서버 응답 q와 맞춰 보는 데 씀). */
  input(mx: number, my: number, aim: number, fire: boolean, vt?: number, ad?: number, jump = false): number {
    const seq = ++this.inputSeq;
    this.send({ t: 'in', seq, mx, my, aim, fire, vt, ad, j: jump });
    return seq;
  }

  /** 총 바꾸기(이번 판에 주운 총만) */
  selectGun(gun: GunId): void {
    this.send({ t: 'gun', gun });
  }

  reload(): void {
    this.send({ t: 'reload' });
  }

  /** 난이도(방장만, 대기실에서) */
  setDifficulty(level: DifficultyId): void {
    this.send({ t: 'difficulty', level });
  }

  /** 맵 고르기(방장, 대기실) */
  selectMap(map: string): void {
    this.send({ t: 'map', map });
  }

  /** 바리케이드 세우기: 고른 칸(tx, ty). 없으면 바라보는 칸 바로 앞 */
  build(tx?: number, ty?: number): void {
    this.send({ t: 'build', tx, ty });
  }

  /** 일시정지·재개(방장) */
  pause(on: boolean): void {
    this.send({ t: 'pause', on });
  }

  /** 이번 판 그만두기(방장) */
  abort(): void {
    this.send({ t: 'abort' });
  }

  /** 방 채팅 한 줄 */
  chat(text: string): void {
    this.send({ t: 'chat', text });
  }

  /** 캐릭터 그림(스킨) 바꾸기 */
  skin(skin: number): void {
    this.send({ t: 'skin', skin });
  }

  private scheduleReconnect(): void {
    if (!this.joined) {
      this.events.onStatus('closed', '서버에 연결하지 못했습니다');
      return;
    }
    const now = performance.now();
    if (this.disconnectedAt === 0) this.disconnectedAt = now;
    if (now - this.disconnectedAt > RECONNECT_WINDOW_MS) {
      this.events.onStatus('closed', '연결이 끊겼습니다. 새로고침하면 다시 들어갑니다');
      return;
    }
    // 1초, 2초, 4초... 간격을 늘려 서버가 재시작 중일 때 요청을 몰아 보내지 않는다.
    const delay = Math.min(4000, 1000 * 2 ** this.attempt++);
    this.events.onStatus('reconnecting');
    window.setTimeout(() => this.connect(), delay);
  }

  private ping(): void {
    this.send({ t: 'ping', c: performance.now() });
  }

  private send(msg: ClientMsg): void {
    if (this.ws?.readyState === WebSocket.OPEN) {
      this.ws.send(JSON.stringify(msg));
    }
  }
}
