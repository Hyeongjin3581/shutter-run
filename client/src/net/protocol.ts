// 서버와 주고받는 메시지 형식(설계 문서 5장). 서버의 ClientMessage/ServerMessage record와 같은 모양이어야 한다.
// 판별 유니온이라서 switch (msg.t)로 나누면 각 분기에서 필드 타입이 자동으로 좁혀진다.

export type GunId = 'PISTOL' | 'SMG' | 'RIFLE' | 'MINIGUN' | 'BAZOOKA';
export type DifficultyId = 'NORMAL' | 'HARD' | 'VERY_HARD';
export type ItemId = 'SMG' | 'RIFLE' | 'MINIGUN' | 'BAZOOKA' | 'MEDKIT' | 'AMMO' | 'BARRICADE';

/** 서버 Gun enum 순서. 스냅숏의 o(가진 총 비트)를 풀 때 쓴다. */
export const GUN_ORDER: GunId[] = ['PISTOL', 'SMG', 'RIFLE', 'MINIGUN', 'BAZOOKA'];

export type ClientMsg =
  | { t: 'join'; room: string; name: string; token: string | null; profile: string | null; skin: number | null }
  | { t: 'skin'; skin: number }
  | { t: 'ping'; c: number }
  | { t: 'start' }
  /** vt: 이 입력을 보낼 때 화면이 그리던 라운드 시각. 서버가 이 시각의 좀비 위치로 명중을 판정한다(지연 보정) */
  /** ad: 조준점까지 거리(타일). 바리케이드 칸을 직접 겨누고 쏘면 그 바리케이드가 깎인다 */
  /** j: 스페이스를 누르고 있는가(없으면 false). 누르고 있으면 땅에 닿을 때마다 뛴다(docs/heights-spec.md 4장) */
  | { t: 'in'; seq: number; mx: number; my: number; aim: number; fire: boolean; vt?: number; ad?: number; j?: boolean }
  | { t: 'gun'; gun: GunId }
  | { t: 'reload' }
  | { t: 'difficulty'; level: DifficultyId }
  | { t: 'map'; map: string }
  | { t: 'build'; tx?: number; ty?: number }
  | { t: 'pause'; on: boolean }
  | { t: 'abort' }
  | { t: 'chat'; text: string };

/** color: 플레이어 색 번호(0~7). 방 안에서 겹치지 않는다. */
export interface LobbyPlayer {
  id: number;
  name: string;
  conn: boolean;
  color: number;
  /** 캐릭터 그림 번호(0~7) */
  skin: number;
}

export interface MapView {
  id: string;
  name: string;
  w: number;
  h: number;
  rows: string[];
  /**
   * 층(없거나 null이면 전부 1층). rows와 같은 크기의 문자열 배열:
   * '0' = 1층(높이 0), '1' = 2층(1.6), 's' = 계단(경사면), 'b' = 낮은 상자(0.8, 올라설 수 있음). 벽 칸의 값은 무시.
   * 높이·점프 규칙은 docs/heights-spec.md(화면은 game/heights.ts·predictor.ts가 서버와 같은 계산을 한다).
   */
  levels?: string[] | null;
  /** 탈출구 후보 [x, y, w, h]. 셔터가 열릴 때 이 중 하나(snap.ex)가 공개된다. */
  exits: [number, number, number, number][];
}

export interface GunInfo {
  id: GunId;
  label: string;
  /** 크레딧 가격(권총 0) */
  price: number;
  damage: number;
  interval: number;
  range: number;
  magazine: number;
  /** -1이면 예비 탄 무한 */
  reserve: number;
  reload: number;
  /** 관통(줄지어 선 좀비를 최대 2회 뚫는다 = 한 발에 최대 3마리) */
  pierce: boolean;
}

export interface ItemInfo {
  id: ItemId;
  label: string;
  description: string;
  /** 일반 좀비 한 마리가 떨어뜨릴 확률 */
  chance: number;
}

export interface DifficultyInfo {
  id: DifficultyId;
  label: string;
}

export interface Rules {
  tickRate: number;
  playerRadius: number;
  playerSpeed: number;
  roundSeconds: number;
  playerHp: number;
  zombieHp: number;
  exitOpenAt: number;
  reviveRadius: number;
  reviveSeconds: number;
  maxBarricades: number;
  guns: GunInfo[];
  /** 서버 ItemType 순서 = 스냅숏 it의 아이템 코드 */
  items: ItemInfo[];
  difficulties: DifficultyInfo[];
}

export type Phase = 'LOBBY' | 'COUNTDOWN' | 'PLAYING' | 'RESULT';

/** s: A(살아 있음), D(연결 끊김), I(쓰러짐 — 동료가 살릴 수 있음), E(탈출) */
export interface SnapPlayer {
  id: number;
  x: number;
  y: number;
  a: number;
  s: string;
  hp: number;
  g: GunId;
  /** 탄창 안의 탄 */
  m: number;
  /** 예비 탄(-1이면 무한) */
  r: number;
  /** 재장전 중이면 1 */
  rl: number;
  /** 서버가 이 위치까지 반영한 이 플레이어의 마지막 입력 번호(-1이면 아직 없음). 내 캐릭터 예측 보정에 쓴다. */
  q: number;
  /** 가진 총 비트(bit i = GUN_ORDER[i]) */
  o: number;
  /** 들고 있는 바리케이드 수 */
  w: number;
  /** 쓰러진 사람의 소생 진행(0~100) */
  rv: number;
  /** 발 높이(타일, 소수 둘째 자리). 뛰거나 2층·상자 위에 있으면 0보다 크다 */
  z?: number;
  /** 수직 속도(위가 +) */
  vz?: number;
  /** 땅에 서 있으면 1, 공중이면 0 */
  gr?: number;
}

export interface Snap {
  t: 'snap';
  tick: number;
  phase: Phase;
  time: number;
  wave: number;
  exit: boolean;
  /** 열린 탈출구 후보 번호(열리기 전 -1) */
  ex: number;
  /** 방장이 일시정지했으면 true */
  pa: boolean;
  p: SnapPlayer[];
  /** 좀비: 한 마리에 6개 [id, x, y, 종류, 상태, z, ...] (상태 비트: 1 비명으로 빨라짐, 2 돌진 준비, 4 돌진 중. z = 발 높이) */
  z: number[];
  /** 아이템: [id, x, y, 종류, ...] (종류 = rules.items 순서) */
  it: number[];
  /** 바리케이드: [tx, ty, 체력%, ...] */
  b: number[];
  /** 스피터 침: [x, y, ...] */
  sp: number[];
}

export interface GameEventMsg {
  t: 'event';
  tick: number;
  kind:
    | 'shot'
    | 'hit'
    | 'blast'
    | 'barricadeHit'
    | 'killed'
    | 'hurt'
    | 'died'
    | 'escaped'
    | 'revived'
    | 'exploded'
    | 'scream'
    | 'wave'
    | 'exitOpened'
    | 'pickup'
    | 'built'
    | 'broken';
  type?: string;
  player?: number;
  zombie?: number;
  hp?: number;
  wave?: number;
  count?: number;
  x1?: number;
  y1?: number;
  x2?: number;
  y2?: number;
  /** revived: 살려 준 사람 */
  by?: number;
}

export interface ResultPlayer {
  id: number;
  name: string;
  outcome: 'ESCAPED' | 'DEAD' | 'TRAPPED';
  kills: number;
  earned: number;
}

export type ServerMsg =
  | {
      t: 'welcome';
      you: number;
      token: string;
      profile: string;
      room: string;
      solo: boolean;
      host: number;
      maps: MapView[];
      rules: Rules;
    }
  | { t: 'lobby'; phase: Phase; host: number; difficulty: DifficultyId; map: string; players: LobbyPlayer[] }
  /** loadout: 대기실·관전 중에 사서 다음 판 시작 때 들고 갈 총 */
  | { t: 'me'; credits: number; loadout: GunId[]; skins?: number[] }
  | Snap
  | GameEventMsg
  | { t: 'result'; winner: 'HUMANS' | 'ZOMBIES'; players: ResultPlayer[] }
  | { t: 'error'; code: string; msg: string }
  | { t: 'pong'; c: number; s: number }
  /** 방 채팅. from 0이면 방 알림(들어옴·나감). color: 보낸 사람 색 번호 */
  | { t: 'chat'; from: number; name: string; color: number; text: string };

/** 받으면 재접속을 시도하지 않고 처음 화면으로 돌아가는 에러 */
export const FATAL_ERRORS = new Set([
  'ROOM_NOT_FOUND',
  'ROOM_FULL',
  'NAME_INVALID',
  'ROOM_CLOSED',
  'ROOM_ERROR',
  'SERVER_RESTART',
]);

export const MAX_PLAYERS = 8;
export const MAX_NAME_LENGTH = 12;
