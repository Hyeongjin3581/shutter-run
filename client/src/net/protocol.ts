// 서버와 주고받는 메시지 형식(설계 문서 5장). 서버의 ClientMessage/ServerMessage record와 같은 모양이어야 한다.
// 판별 유니온이라서 switch (msg.t)로 나누면 각 분기에서 필드 타입이 자동으로 좁혀진다.

export type ClientMsg =
  | { t: 'join'; room: string; name: string; token: string | null }
  | { t: 'ping'; c: number }
  | { t: 'start' }
  | { t: 'in'; seq: number; mx: number; my: number; aim: number };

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

export interface Rules {
  tickRate: number;
  playerRadius: number;
  playerSpeed: number;
  roundSeconds: number;
}

export type Phase = 'LOBBY' | 'COUNTDOWN' | 'PLAYING' | 'RESULT';

/** s: A(살아 있음), D(연결 끊김), I(감염) */
export interface SnapPlayer {
  id: number;
  x: number;
  y: number;
  a: number;
  s: string;
}

export interface Snap {
  t: 'snap';
  tick: number;
  phase: Phase;
  time: number;
  wave: number;
  p: SnapPlayer[];
  /** 좀비: [id, x, y, id, x, y, ...] */
  z: number[];
}

export type GameEventMsg =
  | { t: 'event'; tick: number; kind: 'infected'; player: number; by: number }
  | { t: 'event'; tick: number; kind: 'wave'; wave: number; count: number };

export type ServerMsg =
  | { t: 'welcome'; you: number; token: string; room: string; host: number; map: MapView; rules: Rules }
  | { t: 'lobby'; phase: Phase; host: number; players: LobbyPlayer[] }
  | Snap
  | GameEventMsg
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
