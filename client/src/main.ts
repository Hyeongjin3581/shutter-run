import { ApiError, createRoom, getRoom } from './net/api';
import { GameConnection, type ConnectionStatus } from './net/connection';
import { MAX_PLAYERS, type LobbyPlayer, type ServerMsg } from './net/protocol';

// 화면 흐름: 처음 화면(닉네임) → 방 만들기 또는 링크로 입장 → 대기실.
// 방 링크는 /?room=K7QX2M 형태. 쿼리 파라미터라서 서버에 "모든 경로를 index.html로" 설정이 필요 없다(설계 문서 3.1).
// 사람이 입력한 문자열(닉네임 등)은 항상 textContent로 넣는다(스크립트 삽입 방지).

const $ = <T extends HTMLElement>(sel: string) => document.querySelector<T>(sel)!;

const els = {
  notice: $<HTMLParagraphElement>('#notice'),
  home: $<HTMLElement>('#home'),
  homeForm: $<HTMLFormElement>('#home-form'),
  name: $<HTMLInputElement>('#name'),
  roomInfo: $<HTMLParagraphElement>('#room-info'),
  joinBtn: $<HTMLButtonElement>('#join-btn'),
  createBtn: $<HTMLButtonElement>('#create-btn'),
  lobby: $<HTMLElement>('#lobby'),
  roomCode: $<HTMLSpanElement>('#room-code'),
  status: $<HTMLSpanElement>('#status'),
  rtt: $<HTMLSpanElement>('#rtt'),
  invite: $<HTMLInputElement>('#invite'),
  copyBtn: $<HTMLButtonElement>('#copy-btn'),
  count: $<HTMLSpanElement>('#count'),
  players: $<HTMLUListElement>('#players'),
  startBtn: $<HTMLButtonElement>('#start-btn'),
  waitHost: $<HTMLParagraphElement>('#wait-host'),
};

let connection: GameConnection | null = null;
let myId = 0;

// ---------------------------------------------------------------- 닉네임
// 닉네임은 들어올 때마다 본인이 직접 입력한다(미리 채우지 않음).
// 브라우저에 저장된 이름을 미리 채우면, 같은 PC로 다른 사람이 들어오거나 탭을 여러 개 열 때 남의 이름으로 입장하게 된다.
// 단, 이미 입장한 탭을 새로고침하는 경우에는 같은 사람이므로 그 탭에만(sessionStorage) 이름을 기억해 두고 바로 재접속한다.

const tabNameKey = (room: string) => `shutter-run:name:${room}`;

function loadTabName(room: string): string | null {
  try {
    return sessionStorage.getItem(tabNameKey(room));
  } catch {
    return null;
  }
}

function saveTabName(room: string, name: string): void {
  try {
    sessionStorage.setItem(tabNameKey(room), name);
  } catch {
    // 저장할 수 없으면 새로고침 때 닉네임을 다시 입력하게 된다.
  }
}

// ---------------------------------------------------------------- 공통

function roomFromUrl(): string | null {
  const room = new URLSearchParams(location.search).get('room');
  return room ? room.trim().toUpperCase() : null;
}

function inviteLink(room: string): string {
  return `${location.origin}/?room=${room}`;
}

function showNotice(text: string | null): void {
  els.notice.hidden = !text;
  els.notice.textContent = text ?? '';
}

function show(view: 'home' | 'lobby'): void {
  els.home.hidden = view !== 'home';
  els.lobby.hidden = view !== 'lobby';
}

// ---------------------------------------------------------------- 처음 화면

async function showHome(): Promise<void> {
  show('home');
  els.name.value = '';
  const room = roomFromUrl();

  els.joinBtn.hidden = true;
  els.roomInfo.hidden = true;
  if (!room) {
    els.name.focus();
    return;
  }

  // 링크로 들어온 경우: WebSocket을 열기 전에 방이 있는지 먼저 확인한다.
  // 서버가 자고 있으면(Render 무료 플랜) 이 요청이 깨어날 때까지 1분 가까이 걸릴 수 있다.
  els.roomInfo.hidden = false;
  els.roomInfo.textContent = `방 ${room} 확인 중…`;
  try {
    const info = await getRoom(room);
    if (!info) {
      els.roomInfo.textContent = `방 ${room}을(를) 찾을 수 없습니다. 새 방을 만들 수 있어요.`;
      return;
    }
    els.roomInfo.textContent = `방 ${info.roomId} · ${info.players}/${info.maxPlayers}명`;
    els.joinBtn.hidden = false;
    els.joinBtn.disabled = info.players >= info.maxPlayers;
    els.name.focus();
  } catch {
    els.roomInfo.textContent = '서버에 연결하지 못했습니다. 잠시 뒤 새로고침해 주세요.';
  }
}

function readName(): string | null {
  const name = els.name.value.trim();
  if (!name) {
    showNotice('닉네임을 입력해 주세요');
    els.name.focus();
    return null;
  }
  return name;
}

els.homeForm.addEventListener('submit', (e) => {
  e.preventDefault();
  const room = roomFromUrl();
  const name = readName();
  if (room && name && !els.joinBtn.hidden) enterRoom(room, name);
});

els.createBtn.addEventListener('click', async () => {
  const name = readName();
  if (!name) return;
  els.createBtn.disabled = true;
  try {
    const room = await createRoom();
    // 주소를 방 링크로 바꿔 둔다. 새로고침해도 같은 방으로 돌아오고, 주소창을 그대로 복사해도 된다.
    history.replaceState(null, '', `/?room=${room}`);
    enterRoom(room, name);
  } catch (err) {
    showNotice(err instanceof ApiError ? err.message : '방을 만들지 못했습니다');
  } finally {
    els.createBtn.disabled = false;
  }
});

// ---------------------------------------------------------------- 대기실

function enterRoom(room: string, name: string): void {
  showNotice(null);
  connection?.close();
  myId = 0;
  saveTabName(room, name);

  els.roomCode.textContent = room;
  els.invite.value = inviteLink(room);
  els.players.replaceChildren();
  els.count.textContent = '';
  show('lobby');

  connection = new GameConnection(room, name, {
    onMessage: handleMessage,
    onStatus: handleStatus,
    onRtt: (ms) => {
      els.rtt.textContent = `· 왕복 ${Math.round(ms)}ms`;
    },
  });
  connection.connect();
}

function handleMessage(msg: ServerMsg): void {
  switch (msg.t) {
    case 'welcome':
      myId = msg.you;
      break;
    case 'lobby':
      renderLobby(msg.host, msg.players);
      break;
    case 'error':
      showNotice(msg.msg);
      break;
    case 'pong':
      break;
  }
}

const STATUS_TEXT: Record<ConnectionStatus, string> = {
  connecting: '연결 중…',
  open: '연결됨',
  reconnecting: '다시 연결 중…',
  closed: '연결 끊김',
};

function handleStatus(status: ConnectionStatus, detail?: string): void {
  els.status.textContent = STATUS_TEXT[status];
  if (status === 'open') showNotice(null);
  if (detail) showNotice(detail);
  if (status === 'closed') {
    els.rtt.textContent = '';
    // 방에 한 번도 못 들어갔으면(방 없음, 가득 참 등) 처음 화면으로 돌아간다.
    if (myId === 0) void showHome();
  }
}

function renderLobby(hostId: number, players: LobbyPlayer[]): void {
  els.count.textContent = `${players.length}/${MAX_PLAYERS}`;
  els.players.replaceChildren(
    ...players.map((p) => {
      const li = document.createElement('li');
      li.className = p.conn ? '' : 'off';
      const name = document.createElement('span');
      name.textContent = p.name;
      li.append(name);
      if (p.id === hostId) li.append(tag('방장', 'host'));
      if (p.id === myId) li.append(tag('나'));
      if (!p.conn) li.append(tag('연결 끊김'));
      return li;
    }),
  );
  const iAmHost = hostId === myId;
  els.startBtn.hidden = !iAmHost;
  els.waitHost.hidden = iAmHost;
}

function tag(text: string, cls = ''): HTMLSpanElement {
  const span = document.createElement('span');
  span.className = `tag ${cls}`;
  span.textContent = text;
  return span;
}

els.copyBtn.addEventListener('click', async () => {
  try {
    await navigator.clipboard.writeText(els.invite.value);
    els.copyBtn.textContent = '복사됨';
  } catch {
    // 클립보드 권한이 없으면 직접 복사할 수 있게 선택만 해 둔다.
    els.invite.select();
    els.copyBtn.textContent = '직접 복사해 주세요';
  }
  window.setTimeout(() => (els.copyBtn.textContent = '복사'), 1500);
});

// ---------------------------------------------------------------- 시작

const initialRoom = roomFromUrl();
const tabName = initialRoom ? loadTabName(initialRoom) : null;
// 이 탭에서 이미 입장했던 방을 새로고침한 경우(이름과 재접속 토큰이 이 탭에 있음)에는 처음 화면 없이 바로 대기실로 돌아간다.
if (initialRoom && tabName && sessionStorage.getItem(`shutter-run:token:${initialRoom}`)) {
  enterRoom(initialRoom, tabName);
} else {
  void showHome();
}
