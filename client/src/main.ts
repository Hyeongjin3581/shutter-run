import { InputController } from './game/input';
import { SnapshotBuffer } from './game/snapshotBuffer';
import { ApiError, createRoom, getCodex, getRoom, type Codex, type CodexZombie } from './net/api';
import { GameConnection, type ConnectionStatus } from './net/connection';
import {
  MAX_PLAYERS,
  type DifficultyId,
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
  soloBtn: $<HTMLButtonElement>('#solo-btn'),
  mapsBtn: $<HTMLButtonElement>('#maps-btn'),
  zombiesBtn: $<HTMLButtonElement>('#zombies-btn'),
  codex: $<HTMLElement>('#codex'),
  codexTitle: $<HTMLHeadingElement>('#codex-title'),
  codexBody: $<HTMLDivElement>('#codex-body'),
  codexBack: $<HTMLButtonElement>('#codex-back'),
  leaveBtn: $<HTMLButtonElement>('#leave-btn'),
  inviteBlock: $<HTMLDivElement>('#invite-block'),
  roomKind: $<HTMLSpanElement>('#room-kind'),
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
  hudAmmo: $<HTMLSpanElement>('#hud-ammo'),
  difficulty: $<HTMLDivElement>('#difficulty'),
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
let difficulty: DifficultyId = 'NORMAL';
let hostId = 0;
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

function show(view: 'home' | 'codex' | 'lobby' | 'game'): void {
  els.home.hidden = view !== 'home';
  els.codex.hidden = view !== 'codex';
  els.lobby.hidden = view !== 'lobby';
  els.game.hidden = view !== 'game';
  document.body.classList.toggle('in-game', view === 'game');
  if (view === 'game') renderer.resize();
}

// ---------------------------------------------------------------- 처음 화면

/** 메인 화면. 도감에서 돌아올 때는 입력해 둔 닉네임을 지우지 않는다. */
async function showHome(clearName = true): Promise<void> {
  show('home');
  if (clearName) els.name.value = '';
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

/** 방을 만들고 바로 들어간다. solo=true면 싱글플레이(혼자용 방). */
async function createAndEnter(solo: boolean, button: HTMLButtonElement): Promise<void> {
  const name = readName();
  if (!name) return;
  button.disabled = true;
  try {
    const room = await createRoom(solo);
    // 주소를 방 링크로 바꿔 둔다. 새로고침해도 같은 방으로 돌아오고, 주소창을 그대로 복사해도 된다.
    history.replaceState(null, '', `/?room=${room}`);
    enterRoom(room, name);
  } catch (err) {
    showNotice(err instanceof ApiError ? err.message : '방을 만들지 못했습니다');
  } finally {
    button.disabled = false;
  }
}

els.createBtn.addEventListener('click', () => void createAndEnter(false, els.createBtn));
els.soloBtn.addEventListener('click', () => void createAndEnter(true, els.soloBtn));

// ---------------------------------------------------------------- 도감

let codex: Codex | null = null;
void getCodex()
  .then((c) => (codex = c))
  .catch(() => {});

function codexZombie(type: string | undefined): CodexZombie | undefined {
  return codex?.zombies.find((z) => z.id === type);
}

async function openCodex(kind: 'maps' | 'zombies'): Promise<void> {
  showNotice(null);
  show('codex');
  els.codexTitle.textContent = kind === 'maps' ? '맵 도감' : '특수좀비 도감';
  els.codexBody.textContent = '불러오는 중…';
  try {
    const c = await getCodex();
    codex = c;
    els.codexBody.replaceChildren(kind === 'maps' ? renderMapCodex(c) : renderZombieCodex(c));
  } catch {
    els.codexBody.textContent = '도감을 불러오지 못했습니다. 잠시 뒤 다시 시도해 주세요.';
  }
}

const TILE_COLORS: Record<string, [string, string]> = {
  '#': ['#454c5c', '벽·화물'],
  '.': ['#2a2e36', '바닥'],
  S: ['#3f8f5a', '시작 지점'],
  Z: ['#a33a3a', '좀비 출현 지점'],
  E: ['#e0b04c', '탈출 셔터'],
};

function renderMapCodex(c: Codex): HTMLElement {
  const wrap = document.createElement('div');
  wrap.className = 'codex-map';
  for (const m of c.maps) {
    const title = document.createElement('h3');
    title.textContent = m.name;
    const desc = document.createElement('p');
    desc.textContent = m.description;
    // 맵 파일의 타일을 그대로 작은 그림으로 그린다(서버가 쓰는 맵과 같다).
    const canvas = document.createElement('canvas');
    const px = 10;
    canvas.width = m.w * px;
    canvas.height = m.h * px;
    const g = canvas.getContext('2d')!;
    m.rows.forEach((row, y) =>
      [...row].forEach((ch, x) => {
        g.fillStyle = (TILE_COLORS[ch] ?? TILE_COLORS['.'])[0];
        g.fillRect(x * px, y * px, px, px);
      }),
    );
    const legend = document.createElement('div');
    legend.className = 'legend';
    for (const [color, label] of Object.values(TILE_COLORS)) {
      const item = document.createElement('span');
      const swatch = document.createElement('i');
      swatch.style.background = color;
      item.append(swatch, label);
      legend.append(item);
    }
    const stats = document.createElement('div');
    stats.className = 'stats';
    for (const text of [`크기 ${m.w}×${m.h}`, `좀비 출현 지점 ${m.zombieSpawns}곳`, `셔터는 2:30에 열림`]) {
      const s = document.createElement('span');
      s.textContent = text;
      stats.append(s);
    }
    wrap.append(title, desc, canvas, legend, stats);
  }
  const more = document.createElement('p');
  more.className = 'muted small';
  more.textContent = '맵은 앞으로 더 추가됩니다.';
  wrap.append(more);
  return wrap;
}

function renderZombieCodex(c: Codex): HTMLElement {
  const wrap = document.createElement('div');
  wrap.className = 'zombie-cards';
  const pistol = c.guns.find((g) => g.id === 'PISTOL');
  for (const z of c.zombies) {
    const card = document.createElement('div');
    card.className = 'zombie-card';
    const icon = document.createElement('canvas');
    icon.width = 192;
    icon.height = 192;
    renderer.drawZombieIcon(icon, z.code);
    const body = document.createElement('div');
    const h = document.createElement('h3');
    h.textContent = z.label;
    const p = document.createElement('p');
    p.textContent = z.description;
    const stats = document.createElement('div');
    stats.className = 'stats';
    const shots = pistol ? Math.ceil(z.hp / pistol.damage) : 0;
    const items = [
      `체력 ${z.hp} (권총 ${shots}발)`,
      `속도 ×${z.speed}`,
      `피해 ${z.damage}칸`,
      z.knockbackTaken < 1 ? `넉백 ${Math.round(z.knockbackTaken * 100)}%만 받음` : '',
      `처치 보상 ${z.credits} 크레딧`,
      z.firstWave > 0 ? `${z.firstWave}웨이브부터 등장` : '처음부터 등장',
    ];
    for (const text of items.filter(Boolean)) {
      const s = document.createElement('span');
      s.textContent = text;
      stats.append(s);
    }
    body.append(h, p, stats);
    card.append(icon, body);
    wrap.append(card);
  }
  const note = document.createElement('p');
  note.className = 'muted small';
  note.textContent = '어려움·매우 어려움에서는 특수좀비가 1.5배·2배 자주 나옵니다.';
  wrap.append(note);
  return wrap;
}

els.mapsBtn.addEventListener('click', () => void openCodex('maps'));
els.zombiesBtn.addEventListener('click', () => void openCodex('zombies'));
els.codexBack.addEventListener('click', () => void showHome(false));

// 대기실에서 메인으로: 연결을 닫고 이 탭의 재접속 정보를 지운다(다시 들어오면 새 플레이어).
els.leaveBtn.addEventListener('click', () => {
  const room = roomFromUrl();
  connection?.close();
  connection = null;
  myId = 0;
  if (room) {
    try {
      sessionStorage.removeItem(`shutter-run:token:${room}`);
      sessionStorage.removeItem(`shutter-run:name:${room}`);
    } catch {
      // 무시
    }
  }
  history.replaceState(null, '', '/');
  void showHome(false);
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
      // 싱글플레이 방은 초대 링크를 숨긴다(정원 1명).
      els.inviteBlock.hidden = msg.solo;
      els.roomKind.textContent = msg.solo ? '싱글플레이' : '방';
      renderer.setMap(msg.map);
      buffer = new SnapshotBuffer(1000 / msg.rules.tickRate);
      renderGuns();
      renderDifficulty();
      break;
    case 'lobby':
      names.clear();
      for (const p of msg.players) names.set(p.id, p.name);
      difficulty = msg.difficulty;
      hostId = msg.host;
      renderLobby(msg.host, msg.players);
      renderDifficulty();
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
    case 'killed': {
      renderer.addKill(e.zombie!);
      const z = codexZombie(e.type);
      if (e.player === myId) pushFeed(`${z?.label ?? '좀비'} 처치 +${z?.credits ?? 10} 크레딧`, 'wave');
      break;
    }
    case 'exploded':
      renderer.addExplosion(e.x1!, e.y1!, now);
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

input.onReload = () => connection?.reload();

/** 난이도 버튼. 방장만 누를 수 있고, 나머지는 현재 난이도만 본다. */
function renderDifficulty(): void {
  if (!rules) return;
  const iAmHost = hostId === myId;
  els.difficulty.replaceChildren(
    ...rules.difficulties.map((d) => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.textContent = d.label;
      btn.className = d.id === difficulty ? 'selected' : '';
      btn.disabled = !iAmHost;
      btn.addEventListener('click', () => connection?.setDifficulty(d.id));
      return btn;
    }),
  );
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
        if (g.move < 1) btn.title = `이동속도 ${Math.round(g.move * 100)}%`;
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
  // 탄약: 탄창 / 예비 탄(무한이면 ∞). 재장전 중이면 표시
  if (mine) {
    const reserve = mine.r < 0 ? '∞' : `${mine.r}`;
    const empty = mine.m === 0 && mine.r === 0;
    els.hudAmmo.textContent = mine.rl ? `재장전 중… / ${reserve}` : empty ? '탄약 없음 — 다른 총으로 바꾸세요' : `${mine.m} / ${reserve}`;
    els.hudAmmo.className = `ammo${mine.m === 0 ? ' empty' : ''}`;
  } else {
    els.hudAmmo.textContent = '';
  }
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
