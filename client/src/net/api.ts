import type { GunInfo } from './protocol';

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
  hp: number;
  speed: number;
  damage: number;
  knockbackTaken: number;
  credits: number;
  firstWave: number;
}

export interface CodexMap {
  id: string;
  name: string;
  description: string;
  w: number;
  h: number;
  rows: string[];
  zombieSpawns: number;
  exits: number;
}

export interface Codex {
  zombies: CodexZombie[];
  maps: CodexMap[];
  guns: GunInfo[];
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
