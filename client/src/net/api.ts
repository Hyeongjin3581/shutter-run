import type { GunId, ItemId } from './protocol';

export interface RoomInfo {
  roomId: string;
  players: number;
  maxPlayers: number;
  phase: string;
  solo: boolean;
}

export interface CodexZombie {
  id: string;
  /** 스냅숏의 좀비 종류 코드 */
  code: number;
  label: string;
  description: string;
  /** 체력(보통 난이도 기준. 어려울수록 배수를 곱한다) */
  hp: number;
  speed?: number;
  /** 한 번 맞으면 줄어드는 사람 체력(생존 모드 33) */
  damage?: number;
  knockbackTaken?: number;
  credits?: number;
  /** (예전 웨이브 모드) 처음 나오는 웨이브 */
  firstWave?: number;
  /** 아이템 드롭 확률 배율 */
  dropFactor?: number;
}

export interface CodexMap {
  id: string;
  name: string;
  description: string;
  w: number;
  h: number;
  rows: string[];
  /** 층(없거나 null이면 전부 1층): '0' = 1층, '1' = 2층, 's' = 계단. MapView.levels와 같은 형식 */
  levels?: string[] | null;
  /** 'escape'면 탈출맵(좀비탈출 모드), 없으면 생존맵 */
  mode?: string;
  zombieSpawns: number;
  /** 탈출구 후보 [x, y, w, h] */
  exits: [number, number, number, number][];
}

export interface CodexGun {
  id: GunId;
  label: string;
  price: number;
  damage: number;
  interval: number;
  range: number;
  magazine: number;
  reserve: number;
  reload: number;
  pierce: boolean;
  /** 일반 좀비 한 마리가 이 총을 떨어뜨릴 확률(권총 0 = 기본 지급) */
  drop: number;
}

export interface CodexItem {
  id: ItemId;
  code: number;
  label: string;
  description: string;
  chance: number;
}

export interface Codex {
  zombies: CodexZombie[];
  maps: CodexMap[];
  guns: CodexGun[];
  items: CodexItem[];
}

export class ApiError extends Error {
  constructor(
    readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

async function readError(res: Response): Promise<ApiError> {
  try {
    const body = (await res.json()) as { code?: string; msg?: string };
    return new ApiError(body.code ?? `HTTP_${res.status}`, body.msg ?? '요청에 실패했습니다');
  } catch {
    return new ApiError(`HTTP_${res.status}`, '요청에 실패했습니다');
  }
}

/** solo=true면 싱글플레이용 혼자 방(정원 1명) */
export async function createRoom(solo = false): Promise<string> {
  const res = await fetch(`/api/rooms${solo ? '?solo=true' : ''}`, { method: 'POST' });
  if (!res.ok) throw await readError(res);
  const body = (await res.json()) as { roomId: string };
  return body.roomId;
}

/** 방이 없으면 null */
export async function getRoom(code: string): Promise<RoomInfo | null> {
  const res = await fetch(`/api/rooms/${encodeURIComponent(code)}`);
  if (res.status === 404) return null;
  if (!res.ok) throw await readError(res);
  return (await res.json()) as RoomInfo;
}

let codexCache: Promise<Codex> | null = null;

/** 도감(좀비 종류·맵·총). 서버의 실제 규칙 값이라 한 번 받아 두고 계속 쓴다. */
export function getCodex(): Promise<Codex> {
  if (!codexCache) {
    codexCache = fetch('/api/codex').then(async (res) => {
      if (!res.ok) throw await readError(res);
      return (await res.json()) as Codex;
    });
    codexCache.catch(() => (codexCache = null)); // 실패하면 다음에 다시 시도
  }
  return codexCache;
}
