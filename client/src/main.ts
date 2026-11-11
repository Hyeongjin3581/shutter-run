import { InputController } from './game/input';
import { SnapshotBuffer } from './game/snapshotBuffer';
import { ApiError, createRoom, getRoom } from './net/api';
import { GameConnection, type ConnectionStatus } from './net/connection';
import {
  MAX_PLAYERS,
  type GameEventMsg,
  type GunId,
  type LobbyPlayer,
  type Phase,
  type ResultPlayer,
  type Rules,
  type ServerMsg,
} from './net/protocol';
import { Renderer } from './render/renderer';

// 화면 흐름: 처음 화면(닉네임) → 방 만들기 또는 링크로 입장 → 대기실 → 게임.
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
  game: $<HTMLElement>('#game'),
  canvas: $<HTMLCanvasElement>('#canvas'),
  hudTime: $<HTMLSpanElement>('#hud-time'),
  hudStatus: $<HTMLSpanElement>('#hud-status'),
  hudRtt: $<HTMLSpanElement>('#hud-rtt'),
  hudWave: $<HTMLSpanElement>('#hud-wave'),
  feed: $<HTMLUListElement>('#feed'),
  countdown: $<HTMLDivElement>('#countdown'),
  spectate: $<HTMLDivElement>('#spectate'),
  hurt: $<HTMLDivElement>('#hurt'),
  centerMsg: $<HTMLDivElement>('#center-msg'),
  hudHp: $<HTMLSpanElement>('#hud-hp'),
  hudCredits: $<HTMLSpanElement>('#hud-credits'),
  gameGuns: $<HTMLDivElement>('#game-guns'),
  lobbyGuns: $<HTMLDivElement>('#lobby-guns'),
  lobbyCredits: $<HTMLSpanElement>('#lobby-credits'),
  result: $<HTMLDivElement>('#result'),
  resultTitle: $<HTMLHeadingElement>('#result-title'),
  resultRows: $<HTMLTableSectionElement>('#result-rows'),
};

/** 내 프로필(서버의 me 메시지). 크레딧 숫자는 서버에만 있고 여기서는 보여 주기만 한다. */
const me = { credits: 0, owned: ['PISTOL'] as GunId[], gun: 'PISTOL' as GunId };

let connection: GameConnection | null = null;
let myId = 0;

// 게임 상태(화면 쪽). 판정은 모두 서버가 하고, 화면은 받은 스냅숏을 보간해서 그리기만 한다.
const renderer = new Renderer(els.canvas);
const input = new InputController(els.canvas);
let rules: Rules | null = null;
let buffer: SnapshotBuffer | null = null;
let phase: Phase = 'LOBBY';
const names = new Map<number, string>();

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

function show(view: 'home' | 'lobby' | 'game'): void {
  els.home.hidden = view !== 'home';
  els.lobby.hidden = view !== 'lobby';
  els.game.hidden = view !== 'game';
  document.body.classList.toggle('in-game', view === 'game');
  if (view === 'game') renderer.resize();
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
      els.hudRtt.textContent = `왕복 ${Math.round(ms)}ms`;
    },
  });
  connection.connect();
}

function handleMessage(msg: ServerMsg): void {
  switch (msg.t) {
    case 'welcome':
      myId = msg.you;
      rules = msg.rules;
      renderer.setMap(msg.map);
      buffer = new SnapshotBuffer(1000 / msg.rules.tickRate);
      renderGuns();
      break;
    case 'lobby':
      names.clear();
      for (const p of msg.players) names.set(p.id, p.name);
      renderLobby(msg.host, msg.players);
      setPhase(msg.phase);
      break;
    case 'me':
      Object.assign(me, { credits: msg.credits, owned: msg.owned, gun: msg.gun });
      renderGuns();
      break;
    case 'snap':
      buffer?.push(msg, performance.now());
      setPhase(msg.phase);
      break;
    case 'event':
      handleEvent(msg);
      break;
    case 'result':
      showResult(msg.winner, msg.players);
      break;
    case 'error':
      if (phase === 'LOBBY' || msg.code !== 'NOT_ENOUGH_CREDITS') showNotice(msg.msg);
      else pushFeed(msg.msg, 'bad');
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
  els.hudStatus.textContent = status === 'open' ? '' : STATUS_TEXT[status];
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

els.startBtn.addEventListener('click', () => connection?.start());

// ---------------------------------------------------------------- 게임 화면

/** 서버가 알려 준 단계에 따라 대기실/게임 화면을 바꾼다. */
function setPhase(next: Phase): void {
  if (next === phase && !(next !== 'LOBBY' && els.game.hidden)) return;
  const prev = phase;
  phase = next;
  if (phase === 'LOBBY') {
    input.enabled = false;
    buffer?.clear();
    renderer.clearEffects();
    els.result.hidden = true;
    if (myId !== 0) show('lobby');
  } else {
    if (phase === 'COUNTDOWN' && prev !== 'COUNTDOWN') {
      renderer.clearEffects();
      els.result.hidden = true;
    }
    if (phase === 'RESULT') input.enabled = false;
    show('game');
  }
}

// ---------------------------------------------------------------- 게임 이벤트(효과·알림)

function nameOf(id: number | undefined): string {
  return id === myId ? '나' : (names.get(id ?? -1) ?? '누군가');
}

function handleEvent(e: GameEventMsg): void {
  const now = performance.now();
  switch (e.kind) {
    case 'shot':
      renderer.addShot(e.x1!, e.y1!, e.x2!, e.y2!, now);
      if (e.zombie !== undefined) renderer.markHit(e.zombie, now);
      break;
    case 'killed':
      renderer.addKill(e.zombie!);
      if (e.player === myId) pushFeed('좀비 처치 +10 크레딧', 'wave');
      break;
    case 'hurt':
      if (e.player === myId) {
        els.hurt.classList.add('on');
        window.setTimeout(() => els.hurt.classList.remove('on'), 60);
      }
      break;
    case 'died':
      pushFeed(e.player === myId ? '탈락했습니다 — 산 총을 잃었습니다' : `${nameOf(e.player)}님이 탈락했습니다`, 'bad');
      break;
    case 'escaped':
      pushFeed(e.player === myId ? '탈출 성공! +50 크레딧' : `${nameOf(e.player)}님이 탈출했습니다`, 'wave');
      break;
    case 'wave':
      pushFeed(`웨이브 ${e.wave} — 좀비 ${e.count}마리`, 'wave');
      break;
    case 'exitOpened':
      showCenter('셔터가 열렸습니다! 오른쪽 끝 EXIT로 탈출하세요', 4000);
      break;
  }
}

function showCenter(text: string, ms: number): void {
  els.centerMsg.textContent = text;
  els.centerMsg.hidden = false;
  window.setTimeout(() => (els.centerMsg.hidden = true), ms);
}

const OUTCOME_TEXT: Record<ResultPlayer['outcome'], string> = {
  ESCAPED: '탈출',
  DEAD: '탈락',
  TRAPPED: '시간 초과',
};

function showResult(winner: 'HUMANS' | 'ZOMBIES', rows: ResultPlayer[]): void {
  els.resultTitle.textContent = winner === 'HUMANS' ? '탈출 성공 — 인간 팀 승리' : '전멸 — 좀비 승리';
  els.resultRows.replaceChildren(
    ...rows.map((r) => {
      const tr = document.createElement('tr');
      for (const text of [r.name, OUTCOME_TEXT[r.outcome], `${r.kills}`, `+${r.earned}`]) {
        const td = document.createElement('td');
        td.textContent = text;
        tr.append(td);
      }
      return tr;
    }),
  );
  els.result.hidden = false;
}

// ---------------------------------------------------------------- 총 슬롯(대기실·게임 공통)

function selectGun(gun: GunId): void {
  connection?.selectGun(gun);
}

input.onGunKey = (index) => {
  const gun = rules?.guns[index];
  if (gun) selectGun(gun.id);
};

/** 보유 여부·가격·선택 상태를 버튼으로 그린다. 구매 판단(크레딧 충분한지)은 서버가 다시 한다. */
function renderGuns(): void {
  els.lobbyCredits.textContent = `크레딧 ${me.credits}`;
  els.hudCredits.textContent = `${me.credits} 크레딧`;
  if (!rules) return;
  for (const container of [els.lobbyGuns, els.gameGuns]) {
    container.replaceChildren(
      ...rules.guns.map((g, i) => {
        const owned = me.owned.includes(g.id);
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = `gun${owned ? ' owned' : ''}${me.gun === g.id ? ' selected' : ''}${
          !owned && me.credits < g.price ? ' locked' : ''
        }`;
        const key = document.createElement('span');
        key.className = 'key';
        key.textContent = `${i + 1}`;
        const label = document.createElement('span');
        label.textContent = g.label;
        const price = document.createElement('span');
        price.className = 'price';
        price.textContent = owned ? (me.gun === g.id ? '사용 중' : '보유') : `${g.price} 크레딧`;
        btn.append(key, label, price);
        btn.addEventListener('click', () => selectGun(g.id));
        return btn;
      }),
    );
  }
}

window.addEventListener('resize', () => {
  if (!els.game.hidden) renderer.resize();
});

// 입력 전송 규칙: 방향이나 방아쇠가 바뀌면 바로, 조준만 바뀌면 50ms(1틱)에 한 번, 아무 변화가 없어도 200ms마다 한 번.
// 마우스를 움직일 때마다 보내면 초당 수백 개가 되므로 틱 간격에 맞춰 줄인다.
// 연사는 "방아쇠를 당기고 있다"는 상태만 보내고, 실제 발사 간격은 서버가 총마다 지킨다.
const lastSent = { mx: 0, my: 0, aim: 0, fire: false, at: 0 };

function sendInput(now: number, aim: number): void {
  const { mx, my } = input.direction();
  const fire = input.firing();
  const since = now - lastSent.at;
  const changed = mx !== lastSent.mx || my !== lastSent.my || fire !== lastSent.fire;
  const aimChanged = Math.abs(Math.atan2(Math.sin(aim - lastSent.aim), Math.cos(aim - lastSent.aim))) > 0.05;
  if (changed || (aimChanged && since >= 50) || since >= 200) {
    connection?.input(mx, my, aim, fire);
    Object.assign(lastSent, { mx, my, aim, fire, at: now });
  }
}

/** 화면 왼쪽 위 알림. 4초 뒤 사라지고 최대 5줄만 남긴다. */
function pushFeed(text: string, cls: string): void {
  const li = document.createElement('li');
  li.className = cls;
  li.textContent = text;
  els.feed.append(li);
  while (els.feed.children.length > 5) els.feed.firstElementChild?.remove();
  window.setTimeout(() => li.remove(), 4000);
}

function formatTime(seconds: number): string {
  const s = Math.max(0, Math.ceil(seconds));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}

function frame(now: number): void {
  requestAnimationFrame(frame);
  if (els.game.hidden || !buffer || !rules) return;
  const view = buffer.sample(now);
  if (!view) return;

  const mineAny = view.players.find((p) => p.id === myId);
  // 내가 조종할 수 있는 상태: 살아 있고 탈출하지 않음
  const mine = mineAny && (mineAny.s === 'A' || mineAny.s === 'D') ? mineAny : undefined;
  // 관전자(게임 중에 들어온 사람, 탈락·탈출한 사람)는 남아 있는 첫 번째 플레이어를 따라간다.
  const alive = view.players.find((p) => p.s === 'A' || p.s === 'D');
  const focus = mine ?? alive ?? mineAny ?? { x: 24, y: 16 };
  const cam = renderer.camera(focus.x, focus.y);
  renderer.draw(cam, view.players, view.zombies, names, myId, rules.playerRadius, view.exit, now);

  els.countdown.hidden = view.time >= 0;
  els.countdown.textContent = view.time < 0 ? String(Math.ceil(-view.time)) : '';
  // 셔터가 열리기 전에는 셔터까지 남은 시간, 열린 뒤에는 라운드 끝까지 남은 시간
  const t = Math.max(0, view.time);
  els.hudTime.textContent = view.exit
    ? `탈출 ${formatTime(rules.roundSeconds - t)}`
    : `셔터 ${formatTime(rules.exitOpenAt - t)}`;
  els.hudWave.textContent = view.wave > 0 ? `웨이브 ${view.wave} · 좀비 ${view.zombies.length}` : '';
  els.hudHp.textContent = mineAny ? '♥'.repeat(Math.max(0, mineAny.hp)) + '♡'.repeat(rules.playerHp - Math.max(0, mineAny.hp)) : '';
  els.spectate.hidden = !!mine || phase === 'RESULT';
  if (!mine) {
    const watching = alive ? ` — ${names.get(alive.id) ?? ''}님을 보는 중` : '';
    const state = mineAny?.s === 'E' ? '탈출했습니다' : mineAny ? '탈락했습니다' : '관전 중 — 다음 판부터 참여합니다';
    els.spectate.textContent = state + (mineAny ? watching : '');
  }

  input.enabled = !!mine && phase !== 'RESULT';
  if (mine) {
    // 조준: 마우스가 가리키는 월드 좌표와 내 캐릭터 사이의 각도
    const aim = input.mouse
      ? (() => {
          const w = renderer.screenToWorld(cam, input.mouse.x, input.mouse.y);
          return Math.atan2(w.y - mine.y, w.x - mine.x);
        })()
      : mine.a;
    sendInput(now, aim);
  }
}
requestAnimationFrame(frame);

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
