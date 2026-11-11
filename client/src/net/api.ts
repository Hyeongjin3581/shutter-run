export interface RoomInfo {
  roomId: string;
  players: number;
  maxPlayers: number;
  phase: string;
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

export async function createRoom(): Promise<string> {
  const res = await fetch('/api/rooms', { method: 'POST' });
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
