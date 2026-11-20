// 서버와 주고받는 메시지 형식(설계 문서 5장). 서버의 ClientMessage/ServerMessage record와 같은 모양이어야 한다.
// 판별 유니온이라서 switch (msg.t)로 나누면 각 분기에서 필드 타입이 자동으로 좁혀진다.

export type BaseGunId = 'PISTOL' | 'SMG' | 'RIFLE' | 'MINIGUN' | 'BAZOOKA';
/** 좀비탈출 모드에서 시작할 때 고르는 총(docs/escape-spec.md 3장). 살 수 없고(price -1) 하나만 든다 */
export type EscapeGunId = 'E_MARSHAL' | 'E_SMG' | 'E_PISTOL' | 'E_MINIGUN';
export type GunId = BaseGunId | EscapeGunId;
export type DifficultyId = 'NORMAL' | 'HARD' | 'VERY_HARD';
export type ItemId = 'SMG' | 'RIFLE' | 'MINIGUN' | 'BAZOOKA' | 'MEDKIT' | 'AMMO' | 'BARRICADE';

/** 서버 Gun enum 순서. 스냅숏의 o(가진 총 비트)를 풀 때 쓴다. */
export const GUN_ORDER: GunId[] = ['PISTOL', 'SMG', 'RIFLE', 'MINIGUN', 'BAZOOKA', 'E_MARSHAL', 'E_SMG', 'E_PISTOL', 'E_MINIGUN'];
/** 좀비탈출 모드의 총(고르는 화면과 1~5 키 순서) */
export const ESCAPE_GUNS: EscapeGunId[] = ['E_MARSHAL', 'E_SMG', 'E_PISTOL', 'E_MINIGUN'];
const GUN_LOOK: Record<EscapeGunId, BaseGunId> = { E_MARSHAL: 'RIFLE', E_SMG: 'SMG', E_PISTOL: 'PISTOL', E_MINIGUN: 'MINIGUN' };
/** 그림·소리에 쓰는 총: 좀비탈출의 총은 닮은 기본 총의 그림과 소리를 쓴다 */
export function gunLook(g: GunId): BaseGunId {
  return (GUN_LOOK as Record<string, BaseGunId>)[g] ?? (g as BaseGunId);
}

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
  /** 좀비탈출 모드에서 들고 시작할 총 */
  kit?: EscapeGunId;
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
  /** 'escape'면 좀비탈출 모드 맵(없으면 웨이브 + 탈출 셔터) */
  mode?: string;
  /** 한 판의 길이(초). 없으면 rules.roundSeconds */
  round?: number;
  /**
   * 좀비탈출의 구역 효과(발을 딛고 있을 때만, 높이 0.5 미만). kind: mud(모두 느림) · wire(좀비가 크게 느림) · boost(사람이 빠름)
   * · steam(a초마다 켜졌다 꺼짐, 피해 b) · gas(늘 피해 b) · trap(좀비를 멈추는 덫) · ammo · heal · tele(칸 (a, b)로 옮김)
   */
  zones?: { x: number; y: number; w: number; h: number; kind: string; a: number; b: number }[];
  /** 좀비탈출의 장치들. kind: hold(버티면 열리는 철문) · shut(밟으면 잠깐 닫히는 셔터) · collapse(밟고 나면 무너지는 다리)
   * · break(밟고 나면 부서지는 상자 앞) · ladder(한참 뒤 내려오는 사다리) · cycle(발판 없이 열렸다 닫혔다 하는 문) · start(시작 철창: hold초 뒤에 저절로 열린다) */
  gates?: { x: number; y: number; w: number; h: number; tx: number; ty: number; tw: number; th: number; hold: number; kind?: string }[];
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
  /** 이 총을 들었을 때의 이동 속도 배수(없으면 1) */
  speed?: number;
  /** 한 발이 맞힐 수 있는 좀비 수 */
  hits?: number;
  /** 맞은 좀비가 밀려나는 거리(타일) */
  knockback?: number;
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
  /** 라운드 전체(준비 + 버티기, 초). docs/survival-spec.md 1장 */
  roundSeconds: number;
  /** 준비 구간(좀비 없음, 초). 0 ≤ t < prepSeconds */
  prepSeconds?: number;
  /** 버티기 구간(초). prepSeconds ≤ t < prepSeconds + surviveSeconds */
  surviveSeconds?: number;
  /** 사람 최대 체력(100) */
  playerHp: number;
  /** 좀비가 쓰러진 뒤 다시 나오기까지(초) */
  respawnSeconds?: number;
  /** 동시에 맵에 있는 좀비 수 = 사람 수 × 이 값 */
  zombiesPerPlayer?: number;
  zombieHp?: number;
  /** (예전 탈출 모드) 셔터가 열리는 시각. 생존 모드에서는 쓰지 않는다 */
  exitOpenAt?: number;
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
  /**
   * (바리케이드 b의 체력이 200 이상이면 좀비탈출의 닫힌 철문 칸이다: 200 = 닫힘, 200 + n = n초 뒤 열림)
   * 좀비: 한 마리에 6개 [id, x, y, 종류, 상태, z, ...]. 종류 0 일반 · 1 러너 · 2 탱커 · 3 부머 · 4 스피터 · 5 비명 · 6 돌격 · 7 원피스.
   * 상태 비트(docs/survival-spec.md 3장): 1 달리기(러너), 2 돌진 준비, 4 돌진 중, 8 방어(탱커), 16 비명 중. z = 발 높이
   */
  z: number[];
  /** 아이템: [id, x, y, 종류, ...] (종류 = rules.items 순서) */
  it: number[];
  /** 바리케이드: [tx, ty, 체력%, ...] */
  b: number[];
  /** 스피터 좀비 폭탄: [x, y, ...] */
  sp: number[];
  /** 산성액(부머가 쓰러진 자리): [x, y, 남은 초, ...] */
  ac?: number[];
  /** 좀비탈출의 장치 상태(맵의 gates 순서): 0 아직 안 밟음 · 1 세는 중 · 2 끝남 · 3 무너짐 */
  gs?: number[];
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
    | 'broken'
    /** 비명 좀비의 소리에 그 사람(player)이 sec초 동안 소리를 제대로 못 듣는다 */
    | 'deaf'
    /** 산성액이 생겼다(x1, y1) */
    | 'acid'
    /** 좀비탈출: 철문 앞 버티기 시작(count = 철문 번호, sec = 열릴 때까지 초) */
    | 'gate'
    /** 좀비탈출: 철문 열림 */
    | 'gateOpen'
    /** 좀비탈출: 좀비가 풀려남(count = 마릿수) */
    | 'released'
    /** 좀비탈출: 구역 효과가 일어남(type = 구역 종류, player = 밟은 사람, x1·y1 = 구역 가운데) */
    | 'zone';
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
  /** deaf: 소리가 막히는 시간(초) */
  sec?: number;
}

export interface ResultPlayer {
  id: number;
  name: string;
  /** 생존 모드에서는 끝까지 버틴 사람이 SURVIVED(서버에 따라 ESCAPED·TRAPPED로 올 수도 있어 모두 '버팀'으로 보여 준다) */
  outcome: 'ESCAPED' | 'DEAD' | 'TRAPPED' | 'SURVIVED' | string;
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
