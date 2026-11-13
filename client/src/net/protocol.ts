// 서버와 주고받는 메시지 형식(설계 문서 5장). 서버의 ClientMessage/ServerMessage record와 같은 모양이어야 한다.
// 판별 유니온이라서 switch (msg.t)로 나누면 각 분기에서 필드 타입이 자동으로 좁혀진다.

export type GunId = 'PISTOL' | 'SMG' | 'RIFLE' | 'MINIGUN';
export type DifficultyId = 'NORMAL' | 'HARD' | 'VERY_HARD';

export type ClientMsg =
  | { t: 'join'; room: string; name: string; token: string | null; profile: string | null }
  | { t: 'ping'; c: number }
  | { t: 'start' }
  | { t: 'in'; seq: number; mx: number; my: number; aim: number; fire: boolean }
  | { t: 'gun'; gun: GunId }
  | { t: 'reload' }
  | { t: 'difficulty'; level: DifficultyId };

export interface LobbyPlayer {
  id: number;
  name: string;
  conn: boolean;
}

export interface MapView {
  id: string;
  name: string;
  w: number;
  h: number;
  rows: string[];
}

export interface GunInfo {
  id: GunId;
  label: string;
  price: number;
  damage: number;
  interval: number;
  range: number;
  magazine: number;
  /** -1이면 예비 탄 무한 */
  reserve: number;
  reload: number;
  /** 들고 있을 때 이동속도 배율 */
  move: number;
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
  guns: GunInfo[];
  difficulties: DifficultyInfo[];
}

export type Phase = 'LOBBY' | 'COUNTDOWN' | 'PLAYING' | 'RESULT';

/** s: A(살아 있음), D(연결 끊김), I(탈락), E(탈출) */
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
}

export interface Snap {
  t: 'snap';
  tick: number;
  phase: Phase;
  time: number;
  wave: number;
  exit: boolean;
  p: SnapPlayer[];
  /** 좀비: [id, x, y, 종류, id, x, y, 종류, ...] (종류: 0 일반, 1 러너, 2 탱커, 3 부머) */
  z: number[];
}

export interface GameEventMsg {
  t: 'event';
  tick: number;
  kind: 'shot' | 'killed' | 'hurt' | 'died' | 'escaped' | 'exploded' | 'wave' | 'exitOpened';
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
      map: MapView;
      rules: Rules;
    }
  | { t: 'lobby'; phase: Phase; host: number; difficulty: DifficultyId; players: LobbyPlayer[] }
  | { t: 'me'; credits: number; owned: GunId[]; gun: GunId }
  | Snap
  | GameEventMsg
  | { t: 'result'; winner: 'HUMANS' | 'ZOMBIES'; players: ResultPlayer[] }
  | { t: 'error'; code: string; msg: string }
  | { t: 'pong'; c: number; s: number };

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
