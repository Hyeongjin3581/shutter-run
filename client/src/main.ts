import { acidSplash, clearDeaf, deafRemaining, deafen, explosion, getVolume, gunshot, installAudioUnlock, isMuted, setVolume, toggleMute, zombieDeath, zombieHit } from './audio/sfx';
import { InputController } from './game/input';
import { Predictor, WallGrid } from './game/predictor';
import { SnapshotBuffer } from './game/snapshotBuffer';
import { ApiError, createRoom, getCodex, getRoom, type Codex } from './net/api';
import { GameConnection, loadOwnedSkins, loadSkin, saveOwnedSkins, saveSkin, type ConnectionStatus } from './net/connection';
import {
  ESCAPE_GUNS,
  GUN_ORDER,
  MAX_PLAYERS,
  gunLook,
  type DifficultyId,
  type GameEventMsg,
  type GunId,
  type LobbyPlayer,
  type MapView,
  type Phase,
  type ResultPlayer,
  type Rules,
  type ServerMsg,
  type Snap,
  type SnapPlayer,
} from './net/protocol';
import { playerColor, Renderer, SKIN_NAMES, SKIN_ORDER, SKIN_PRICES, SKIN_RELEASED } from './render/renderer';

// 화면 흐름: 처음 화면(닉네임) → 방 만들기 또는 링크로 입장 → 대기실 → 게임.
// 방 링크는 /?room=K7QX2M 형태. 쿼리 파라미터라서 서버에 "모든 경로를 index.html로" 설정이 필요 없다(설계 문서 3.1).
// 사람이 입력한 문자열(닉네임 등)은 항상 textContent로 넣는다(스크립트 삽입 방지).

const $ = <T extends HTMLElement>(sel: string) => document.querySelector<T>(sel)!;

const els = {
  notice: $<HTMLParagraphElement>('#notice'),
  home: $<HTMLElement>('#home'),
  homeForm: $<HTMLFormElement>('#home-form'),
  lobbySkins: $<HTMLDivElement>('#lobby-skins'),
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
  gameWrap: $<HTMLDivElement>('.game-wrap'),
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
  hudHpFill: $<HTMLElement>('#hud-hp-fill'),
  deaf: $<HTMLDivElement>('#deaf'),
  deafText: $<HTMLSpanElement>('#deaf-text'),
  hudCredits: $<HTMLSpanElement>('#hud-credits'),
  hudWalls: $<HTMLSpanElement>('#hud-walls'),
  hudAmmo: $<HTMLSpanElement>('#hud-ammo'),
  difficulty: $<HTMLDivElement>('#difficulty'),
  gameGuns: $<HTMLDivElement>('#game-guns'),
  lobbyGuns: $<HTMLDivElement>('#lobby-guns'),
  shopTitle: $<HTMLSpanElement>('#shop-title'),
  shopHelp: $<HTMLParagraphElement>('#shop-help'),
  lobbyCredits: $<HTMLSpanElement>('#lobby-credits'),
  skinCredits: $<HTMLSpanElement>('#skin-credits'),
  mapSelect: $<HTMLDivElement>('#map-select'),
  chatLog: $<HTMLUListElement>('#chat-log'),
  chatForm: $<HTMLFormElement>('#chat-form'),
  chatInput: $<HTMLInputElement>('#chat-input'),
  gameChatLog: $<HTMLUListElement>('#game-chat-log'),
  gameChatForm: $<HTMLFormElement>('#game-chat-form'),
  gameChatInput: $<HTMLInputElement>('#game-chat-input'),
  pauseBtn: $<HTMLButtonElement>('#pause-btn'),
  muteBtn: $<HTMLButtonElement>('#mute-btn'),
  volume: $<HTMLInputElement>('#volume'),
  pauseVolume: $<HTMLInputElement>('#pause-volume'),
  pauseMenu: $<HTMLDivElement>('#pause-menu'),
  pauseText: $<HTMLParagraphElement>('#pause-text'),
  pauseActions: $<HTMLDivElement>('#pause-actions'),
  resumeBtn: $<HTMLButtonElement>('#resume-btn'),
  abortBtn: $<HTMLButtonElement>('#abort-btn'),
  buildHint: $<HTMLDivElement>('#build-hint'),
  useHint: $<HTMLDivElement>('#use-hint'),
  mapDesc: $<HTMLParagraphElement>('#map-desc'),
  result: $<HTMLDivElement>('#result'),
  resultTitle: $<HTMLHeadingElement>('#result-title'),
  resultRows: $<HTMLTableSectionElement>('#result-rows'),
};

/** 내 프로필(서버의 me 메시지). 크레딧 숫자는 서버에만 있고 여기서는 보여 주기만 한다(구매 판단도 서버가 한다). */
const me = { credits: 0, loadout: [] as GunId[] };

let connection: GameConnection | null = null;
let myId = 0;

// 게임 상태(화면 쪽). 판정은 모두 서버가 하고, 화면은 받은 스냅숏을 보간해서 그리기만 한다.
const renderer = new Renderer(els.canvas);
const input = new InputController(els.canvas);

// 예전에 실험했던 1인칭 화면의 선택 기록은 지운다(게임은 탑뷰만 쓴다)
try {
  localStorage.removeItem('shutter-run:view');
} catch {
  // 저장소를 못 쓰는 환경이면 무시
}
let rules: Rules | null = null;
let buffer: SnapshotBuffer | null = null;
/** 내 캐릭터 예측기(키를 누른 즉시 움직여 보이게). 판정은 서버가 하고, 스냅숏이 오면 서버 위치로 보정한다. */
let predictor: Predictor | null = null;
/** 가장 최근 스냅숏의 내 상태(보간 전 원본). 조작 가능 여부·HUD 숫자는 100ms 늦은 보간 값 대신 이것을 쓴다. */
let serverMe: SnapPlayer | null = null;
/** 예측기의 벽 격자. 스냅숏의 바리케이드를 여기에 반영한다. */
let wallGrid: WallGrid | null = null;
let snapPhase: Phase = 'LOBBY';
/** 재장전을 시작한 시각(플레이어 id → performance.now()). 머리 위 재장전 막대의 진행을 계산한다 */
const reloadStarted = new Map<number, number>();
let phase: Phase = 'LOBBY';
let difficulty: DifficultyId = 'NORMAL';
let hostId = 0;
/** 고를 수 있는 맵(welcome)과 지금 방의 맵 id(lobby) */
let maps: MapView[] = [];
let currentMapId = '';
/** 좀비탈출 모드에서 내가 고른 총(대기실 목록으로 온다) */
let myKit: GunId = 'E_SMG';
let solo = false;
const names = new Map<number, string>();
/** 플레이어 id → 색 번호(서버가 방 안에서 겹치지 않게 정함) */
const colors = new Map<number, number>();
/** 플레이어 id → 캐릭터 그림(스킨) 번호 */
const skins = new Map<number, number>();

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

// ---------------------------------------------------------------- 캐릭터(스킨) 고르기

/** 내가 고른 캐릭터 그림 번호(브라우저에 기억). 고른 적이 없으면 0번을 선택한 것으로 보여 준다 */
let mySkin = loadSkin() ?? 0; // 아래에서 산 목록에 없으면 0번으로 맞춘다

/** 대기실의 캐릭터 고르기 칸 */
/** 무료 스킨(0~3번). 서버가 보유 목록(me.skins)을 보내기 전까지는 이것만 가진 것으로 본다 */
const FREE_SKINS = SKIN_PRICES.map((p, i) => (p === 0 ? i : -1)).filter((i) => i >= 0);
/** 내가 가진 스킨(무료 포함). 크레딧처럼 프로필에 저장돼 서버가 알려 준다 */
let ownedSkins = new Set<number>([...FREE_SKINS, ...loadOwnedSkins()]);
// 기억해 둔 선택이 아직 안 산 스킨이면, 메인 화면에서도 무료 스킨이 선택된 것으로 보여 준다(방에 들어가면 서버도 같은 결정을 한다)
if (!ownedSkins.has(mySkin)) mySkin = 0;

function renderSkinPickers(): void {
  // 캐릭터 고르기는 방(싱글·멀티)에 들어간 대기실에만 있다
  for (const box of [els.lobbySkins]) {
    box.replaceChildren(
      ...SKIN_ORDER.map((i) => {
        const label = SKIN_NAMES[i];
        const owned = ownedSkins.has(i);
        const price = SKIN_PRICES[i];
        const ready = SKIN_RELEASED[i];
        const b = document.createElement('button');
        b.type = 'button';
        b.className = (i === mySkin ? 'skin on' : 'skin') + (owned ? '' : ' locked') + (ready ? '' : ' soon');
        b.title = !ready ? `${label} — 준비 중` : owned ? label : `${label} — ${price} 크레딧`;
        b.setAttribute('aria-pressed', String(i === mySkin));
        const card = renderer.skinCard(i);
        const pic = document.createElement('i');
        if (card.stand) pic.className = 'stand'; // 정면 전신 그림은 돌리지 않는다
        pic.style.backgroundImage = `url(${card.url})`;
        const name = document.createElement('span');
        name.textContent = label;
        b.append(pic, name);
        if (!ready) {
          const tagEl = document.createElement('em');
          tagEl.className = 'skin-price';
          tagEl.textContent = '준비 중';
          b.append(tagEl);
        } else if (!owned) {
          // 아직 안 산 스킨: 자물쇠와 가격
          const tagEl = document.createElement('em');
          tagEl.className = 'skin-price';
          tagEl.textContent = `🔒 ${price}`;
          b.append(tagEl);
        }
        b.addEventListener('click', () => {
          if (!ready) {
            showNotice(`${label}은(는) 아직 준비 중인 캐릭터입니다 (${price} 크레딧 예정)`);
            return;
          }
          if (owned) {
            mySkin = i;
            saveSkin(i);
            connection?.skin(i); // 방에 있으면 바로 바뀐다(게임 중에도)
            renderSkinPickers();
            return;
          }
          // 안 산 스킨: 크레딧은 서버(프로필)에 있으므로 방에 들어가 있어야 살 수 있다
          if (!connection) {
            showNotice(`${label} 스킨은 ${price} 크레딧입니다 — 방에 들어가서 살 수 있습니다`);
            return;
          }
          if (me.credits < price) {
            showNotice(`크레딧이 부족합니다 (필요 ${price}, 보유 ${me.credits})`);
            return;
          }
          if (window.confirm(`'${label}' 스킨을 ${price} 크레딧에 살까요? (보유 ${me.credits})`)) {
            connection.skin(i); // 서버가 크레딧을 빼고 보유 목록·대기실 목록을 다시 보내 준다
          }
        });
        return b;
      }),
    );
  }
}
renderSkinPickers();
// 동작 그림을 다 불러오면 카드를 사격 자세(게임 속 기본 모습)로 다시 그린다
void renderer.whenReady().then(() => renderSkinPickers());
els.soloBtn.addEventListener('click', () => void createAndEnter(true, els.soloBtn));

// ---------------------------------------------------------------- 도감

let codex: Codex | null = null;
void getCodex()
  .then((c) => (codex = c))
  .catch(() => {});

async function openCodex(kind: 'maps' | 'zombies'): Promise<void> {
  showNotice(null);
  show('codex');
  els.codexTitle.textContent = kind === 'maps' ? '맵 도감' : '도감 — 좀비 · 총 · 아이템';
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
  Z: ['#2a2e36', ''],
  E: ['#e0b04c', '탈출구 후보(판마다 한 곳만 열림)'],
};

/** 층이 있는 맵의 바닥 색(levels의 '1' = 2층, 's' = 계단, 'b' = 낮은 상자). 1층은 TILE_COLORS의 바닥색 그대로 */
const LEVEL_COLORS: Record<string, [string, string]> = {
  '1': ['#5b7099', '2층(아래를 내려다보며 쏠 수 있다. 계단으로, 또는 상자를 밟고 뛰어서 오른다)'],
  s: ['#b9a24c', '계단'],
  b: ['#a0703c', '낮은 상자(스페이스로 뛰어서 올라선다)'],
};

/**
 * 맵 타일을 그대로 작은 그림으로 그린다(서버가 쓰는 맵과 같다). px: 타일 하나의 크기.
 * levels가 있으면 2층·계단·낮은 상자를 다른 색으로 칠한다.
 */
function miniMap(rows: string[], w: number, h: number, px: number, levels?: string[] | null): HTMLCanvasElement {
  const canvas = document.createElement('canvas');
  canvas.width = w * px;
  canvas.height = h * px;
  const g = canvas.getContext('2d')!;
  rows.forEach((row, y) =>
    [...row].forEach((ch, x) => {
      const level = ch === '.' ? LEVEL_COLORS[levels?.[y]?.[x] ?? ''] : undefined;
      g.fillStyle = (level ?? TILE_COLORS[ch] ?? TILE_COLORS['.'])[0];
      g.fillRect(x * px, y * px, px, px);
    }),
  );
  return canvas;
}

/** 맵에 2층·계단·낮은 상자가 하나라도 있는가 */
function hasLevels(levels?: string[] | null): boolean {
  return !!levels && levels.some((row) => /[1sb]/.test(row));
}

function renderMapCodex(c: Codex): HTMLElement {
  const wrap = document.createElement('div');
  wrap.className = 'codex-map';
  // 생존맵(웨이브 + 탈출 셔터)을 먼저, 탈출맵(좀비탈출 모드)을 뒤에 묶어서 보여 준다
  const ordered = [...c.maps.filter((m) => m.mode !== 'escape'), ...c.maps.filter((m) => m.mode === 'escape')];
  let group = '';
  for (const m of ordered) {
    const g = m.mode === 'escape' ? '탈출맵 — 좀비탈출 모드' : '생존맵 — 웨이브를 버티고 셔터로 탈출';
    if (g !== group) {
      group = g;
      const head = document.createElement('h2');
      head.className = 'map-group';
      head.textContent = g;
      wrap.append(head);
    }
    const title = document.createElement('h3');
    title.textContent = m.name;
    const desc = document.createElement('p');
    desc.textContent = m.description;
    // 맵 파일의 타일을 그대로 작은 그림으로 그린다(서버가 쓰는 맵과 같다).
    const canvas = mapPicture(m, 10);
    const legend = document.createElement('div');
    legend.className = 'legend';
    const legendItems = [...Object.values(TILE_COLORS), ...(hasLevels(m.levels) ? Object.values(LEVEL_COLORS) : [])];
    for (const [color, label] of legendItems.filter(([, l]) => l)) {
      const item = document.createElement('span');
      const swatch = document.createElement('i');
      swatch.style.background = color;
      item.append(swatch, label);
      legend.append(item);
    }
    const stats = document.createElement('div');
    stats.className = 'stats';
    for (const text of [`크기 ${m.w}×${m.h}`, `탈출구 후보 ${m.exits.length}곳`, `${formatTime(rules?.exitOpenAt ?? 150)}에 한 곳이 열리며 공개`, `좀비는 화면 밖 무작위 위치에서 출현`]) {
      const s = document.createElement('span');
      s.textContent = text;
      stats.append(s);
    }
    wrap.append(title, desc, canvas, legend, stats);
  }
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
      `체력 ${z.hp} (보통 기준, 권총 ${shots}발)`,
      z.speed ? `속도 ×${z.speed}` : '',
      z.damage ? `한 번에 체력 ${z.damage}` : '',
      z.knockbackTaken !== undefined && z.knockbackTaken < 1 ? `넉백 ${Math.round(z.knockbackTaken * 100)}%만 받음` : '',
      z.credits ? `처치 시 팀원 모두 +${z.credits} 크레딧` : '',
      z.dropFactor && z.dropFactor > 1 ? `아이템 드롭 ×${z.dropFactor}` : '',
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
  note.textContent = '2웨이브부터 일반 좀비 6마리(보통)·5마리(어려움)·4마리(매우 어려움)마다 특수좀비 한 마리가 섞이고, 웨이브가 오를수록 새 종류가 나옵니다. 난이도가 오르면 좀비 체력이 늘어납니다(어려움 1.15배, 매우 어려움 1.3배).';
  wrap.append(note, renderLootCodex(c));
  return wrap;
}

const pct = (v: number) => `${+(v * 100).toFixed(2)}%`;

/** 총과 드롭 아이템 표. 총은 권총만 들고 시작하고 나머지는 좀비가 떨어뜨린 것을 줍는다. */
function renderLootCodex(c: Codex): HTMLElement {
  const wrap = document.createElement('div');
  wrap.className = 'loot';
  const h = document.createElement('h3');
  h.textContent = '드롭 아이템 (일반 좀비 한 마리 기준, 특수좀비는 2~3배)';
  wrap.append(h);
  const cards = document.createElement('div');
  cards.className = 'item-cards';
  for (const item of c.items) {
    const card = document.createElement('div');
    card.className = 'item-card';
    const icon = document.createElement('canvas');
    icon.width = 64;
    icon.height = 64;
    renderer.drawItemIcon(icon, item.code);
    const body = document.createElement('div');
    const title = document.createElement('strong');
    title.textContent = `${item.label} · ${pct(item.chance)}`;
    const gun = c.guns.find((g) => g.id === item.id);
    const desc = document.createElement('p');
    desc.textContent = gun
      ? `${item.description} 상점 ${gun.price} 크레딧. 피해 ${gun.damage}, 연사 ${gun.interval}초, 탄창 ${gun.magazine} / 예비 ${gun.reserve}`
      : item.description;
    body.append(title, desc);
    card.append(icon, body);
    cards.append(card);
  }
  const pistol = c.guns.find((g) => g.id === 'PISTOL');
  const base = document.createElement('p');
  base.className = 'muted small';
  base.textContent = pistol
    ? `권총(기본): 피해 ${pistol.damage}, 연사 ${pistol.interval}초, 탄창 ${pistol.magazine} / 예비 무한. 쓰러지면 주운 총과 바리케이드를 잃고 권총만 남습니다.`
    : '';
  wrap.append(cards, base);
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
  els.chatLog.replaceChildren();
  els.gameChatLog.replaceChildren();
  show('lobby');

  connection = new GameConnection(room, name, {
    onMessage: handleMessage,
    onStatus: handleStatus,
    onRtt: (ms) => {
      els.rtt.textContent = `· 왕복 ${Math.round(ms)}ms`;
      els.hudRtt.textContent = `왕복 ${Math.round(ms)}ms` + (buffer ? ` · 보간 ${Math.round(buffer.delayMs)}ms` : '');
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
      solo = msg.solo;
      els.inviteBlock.hidden = msg.solo;
      els.roomKind.textContent = msg.solo ? '싱글플레이' : '방';
      maps = msg.maps;
      buffer = new SnapshotBuffer(1000 / msg.rules.tickRate);
      // 재접속하면 서버가 입력 번호를 처음부터 다시 받으므로 예측도 새로 시작한다(다음 lobby에서 맵과 함께 만든다).
      currentMapId = '';
      useMap(maps[0]?.id ?? '');
      renderCredits();
      renderDifficulty();
      break;
    case 'lobby':
      names.clear();
      colors.clear();
      skins.clear();
      for (const p of msg.players) {
        names.set(p.id, p.name);
        colors.set(p.id, p.color);
        skins.set(p.id, p.skin);
        if (p.id === myId && p.skin !== mySkin) {
          // 서버가 정한 그림(고른 적이 없거나, 아직 안 산 스킨을 기억하고 있었거나, 방금 산 스킨)을 내 선택으로 맞춘다
          mySkin = p.skin;
          saveSkin(p.skin);
          renderSkinPickers();
        }
      }
      difficulty = msg.difficulty;
      hostId = msg.host;
      useMap(msg.map);
      myKit = msg.players.find((p) => p.id === myId)?.kit ?? myKit;
      renderLobby(msg.host, msg.players);
      renderDifficulty();
      renderMaps();
      renderShop();
      gunsKey = '';
      setPhase(msg.phase);
      break;
    case 'me':
      me.credits = msg.credits;
      me.loadout = msg.loadout ?? [];
      ownedSkins = new Set(msg.skins ?? FREE_SKINS);
      saveOwnedSkins([...ownedSkins]);
      renderCredits();
      renderSkinPickers();
      break;
    case 'snap':
      buffer?.push(msg, performance.now());
      onSnapForPrediction(msg);
      setPhase(msg.phase);
      break;
    case 'event':
      handleEvent(msg);
      break;
    case 'result':
      showResult(msg.winner, msg.players);
      break;
    case 'error':
      // 게임 중의 가벼운 알림(없는 총, 바리케이드 못 세움)은 화면 왼쪽 위에 잠깐 띄운다.
      if (phase === 'LOBBY') showNotice(msg.msg);
      else pushFeed(msg.msg, 'bad');
      break;
    case 'pong':
      break;
    case 'chat':
      appendChat(msg.from, msg.name, msg.color, msg.text);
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

// ---------- 미니맵(게임 화면 오른쪽 맨 위. 소리·일시정지는 왼쪽 위에 있다) ----------
const minimapEl = document.getElementById('minimap') as HTMLCanvasElement;
/** 맵 전체를 미리 그려 둔 바탕 그림과, 타일 하나의 크기(바탕 그림의 px) */
let minimapBase: HTMLCanvasElement | null = null;
let minimapTile = 1;
let minimapDrawnAt = 0;
/** 유도 화살표가 가리키는 다음 장치(타일 좌표). 미니맵에도 찍는다 */
let minimapGuide: { x: number; y: number } | null = null;
/** 화면에 보이는 미니맵의 긴 변(CSS px) */
const MINIMAP_SIZE = 190;

/** 맵이 바뀔 때 바탕 그림을 다시 그린다: 벽·바닥·층(2층 주황, 3층 하늘색 — 게임 화면의 층 경계 색과 같다)·탈출구 */
function buildMinimap(map: { rows: string[]; w: number; h: number; levels?: string[] | null }): void {
  // 타일 하나를 2~8px로(작은 맵은 크게, 큰 맵은 촘촘하게). 화면에는 긴 변이 MINIMAP_SIZE가 되게 줄이거나 늘려 보여 준다
  const T = Math.max(2, Math.min(8, Math.round((MINIMAP_SIZE * 2) / Math.max(map.w, map.h))));
  const base = document.createElement('canvas');
  base.width = map.w * T;
  base.height = map.h * T;
  const g = base.getContext('2d')!;
  const FLOOR: Record<string, string> = {
    '1': '#b98a4a', u: '#b98a4a', '2': '#5aa9cf', w: '#5aa9cf', s: '#d8c27a', l: '#e8e4d6',
  };
  for (let y = 0; y < map.h; y++) {
    for (let x = 0; x < map.w; x++) {
      const ch = map.rows[y][x];
      const lv = map.levels?.[y]?.[x] ?? '0';
      g.fillStyle = ch === '#' ? '#11141a' : ch === 'E' ? '#f2c94c' : ch === 'S' ? '#3f8f5a' : (FLOOR[lv] ?? '#5a606c');
      g.fillRect(x * T, y * T, T, T);
    }
  }
  minimapBase = base;
  minimapDrawnAt = 0;
  minimapTile = T;
  const scale = MINIMAP_SIZE / Math.max(base.width, base.height);
  minimapEl.width = base.width;
  minimapEl.height = base.height;
  minimapEl.style.width = `${Math.round(base.width * scale)}px`;
  minimapEl.style.height = `${Math.round(base.height * scale)}px`;
}

/** 매 프레임: 바탕 위에 사람(나 = 노란 점 + 흰 테, 동료 = 하늘색, 쓰러진 사람 = 회색)과 다음 장치(주황 마름모)를 찍는다. 좀비는 찍지 않는다 */
function drawMinimap(players: { id: number; x: number; y: number; s: string }[]): void {
  if (!minimapBase) return;
  // 1초에 10번만 다시 그린다(매 프레임 그릴 필요가 없다)
  const nowMs = performance.now();
  if (nowMs - minimapDrawnAt < 100) return;
  minimapDrawnAt = nowMs;
  const g = minimapEl.getContext('2d')!;
  const T = minimapTile;
  g.clearRect(0, 0, minimapEl.width, minimapEl.height);
  g.drawImage(minimapBase, 0, 0);
  // 점의 크기는 화면에서 늘 비슷하게(바탕 그림 px로 환산)
  const unit = Math.max(minimapEl.width, minimapEl.height) / MINIMAP_SIZE;
  if (minimapGuide) {
    const gx = minimapGuide.x * T;
    const gy = minimapGuide.y * T;
    const r = 4.5 * unit;
    g.fillStyle = '#ff8c2a';
    g.strokeStyle = '#1a1206';
    g.lineWidth = unit;
    g.beginPath();
    g.moveTo(gx, gy - r);
    g.lineTo(gx + r, gy);
    g.lineTo(gx, gy + r);
    g.lineTo(gx - r, gy);
    g.closePath();
    g.fill();
    g.stroke();
  }
  const dot = (x: number, y: number, r: number, fill: string, ring: string) => {
    g.beginPath();
    g.arc(x * T, y * T, r * unit, 0, Math.PI * 2);
    g.fillStyle = fill;
    g.fill();
    g.lineWidth = 1.2 * unit;
    g.strokeStyle = ring;
    g.stroke();
  };
  for (const p of players) {
    if (p.id === myId || (p.s !== 'A' && p.s !== 'D')) continue;
    dot(p.x, p.y, 3, p.s === 'D' ? '#8a8f99' : '#5fd0ff', '#0b1a22');
  }
  const mine = players.find((p) => p.id === myId);
  if (mine) dot(mine.x, mine.y, 3.8, mine.s === 'A' || mine.s === 'D' ? '#ffe14a' : '#8a8f99', '#ffffff');
}

/**
 * 꾹 누르는 장치의 발판에 서 있으면 안내를 띄운다: 누를 키, 남은 시간, 손을 놓았을 때의 처리.
 * 남은 시간은 스냅숏의 문 칸 코드(200 + 남은 초)에서 읽는다.
 */
function renderUseHint(mine: { x: number; y: number; s: string } | undefined, barricades: number[]): void {
  const gates = maps.find((m) => m.id === currentMapId)?.gates;
  let text = '';
  if (gates && mine && mine.s === 'A') {
    const tx = Math.floor(mine.x);
    const ty = Math.floor(mine.y);
    for (const g of gates) {
      if (g.kind !== 'crank' && g.kind !== 'winch' && g.kind !== 'latch') continue;
      if (tx < g.tx || tx >= g.tx + g.tw || ty < g.ty || ty >= g.ty + g.th) continue;
      let left = -1;
      for (let i = 0; i + 2 < barricades.length; i += 3) {
        if (barricades[i] === g.x && barricades[i + 1] === g.y && barricades[i + 2] >= 200) left = barricades[i + 2] - 200;
      }
      if (left < 0) continue; // 이미 열렸다
      if (left === 0) left = Math.ceil(g.hold); // 아직 아무도 손대지 않았다
      const pct = Math.max(0, Math.min(100, Math.round((1 - left / Math.max(1, g.hold)) * 100)));
      text = `E(또는 스페이스)를 꾹 누르세요 — ${GATE_LABELS[g.kind]} ${pct}% · ${left}초 남음 (${CRANK_NOTES[g.kind]})`;
    }
  }
  if (els.useHint.textContent !== text) els.useHint.textContent = text;
  els.useHint.hidden = text === '';
}

/** 방의 맵이 바뀌면 그림과 예측기의 벽을 새 맵으로 바꾼다. */
function useMap(id: string): void {
  if (id === currentMapId || !rules) return;
  const map = maps.find((m) => m.id === id);
  if (!map) return;
  currentMapId = id;
  renderer.setMap(map);
  buildMinimap(map);
  wallGrid = new WallGrid(map);
  predictor = new Predictor(wallGrid, rules.playerRadius);
  serverMe = null;
}

function renderLobby(hostId: number, players: LobbyPlayer[]): void {
  els.count.textContent = `${players.length}/${MAX_PLAYERS}`;
  els.players.replaceChildren(
    ...players.map((p) => {
      // 참가자 카드: 게임 속 캐릭터 그림(색 번호와 같은 그림) + 이름 + 표시(방장·나·연결 끊김)
      const li = document.createElement('li');
      li.className = p.conn ? '' : 'off';
      li.style.setProperty('--pc', playerColor(p.color));
      const avatar = document.createElement('i');
      avatar.className = 'avatar';
      const card = renderer.skinCard(p.skin);
      if (card.stand) avatar.classList.add('stand'); // 정면 전신 그림: 돌리지 않고 얼굴 쪽을 보여 준다
      avatar.style.backgroundImage = `url(${card.url})`;
      const box = document.createElement('div');
      box.className = 'player-name';
      const name = document.createElement('span');
      name.textContent = p.name;
      const tags = document.createElement('div');
      tags.className = 'tags';
      if (p.id === hostId) tags.append(tag('방장', 'host'));
      if (p.id === myId) tags.append(tag('나', 'me'));
      if (!p.conn) tags.append(tag('연결 끊김'));
      box.append(name, tags);
      li.append(avatar, box);
      return li;
    }),
  );
  const iAmHost = hostId === myId;
  els.startBtn.hidden = !iAmHost;
  els.waitHost.hidden = iAmHost;
}

els.startBtn.addEventListener('click', () => connection?.start());

// ---------------------------------------------------------------- 채팅

/** 채팅 한 줄을 대기실 채팅창과 게임 화면 왼쪽 아래에 함께 붙인다. 글은 항상 textContent로(스크립트 삽입 방지) */
function appendChat(from: number, name: string, color: number, text: string): void {
  const line = (): HTMLLIElement => {
    const li = document.createElement('li');
    if (from === 0) {
      li.className = 'system';
      li.textContent = text;
    } else {
      const who = document.createElement('span');
      who.className = 'who';
      who.textContent = name;
      who.style.color = playerColor(color);
      li.append(who, document.createTextNode(text));
    }
    return li;
  };
  const atBottom = els.chatLog.scrollHeight - els.chatLog.scrollTop - els.chatLog.clientHeight < 40;
  els.chatLog.append(line());
  while (els.chatLog.children.length > 100) els.chatLog.firstElementChild?.remove();
  if (atBottom) els.chatLog.scrollTop = els.chatLog.scrollHeight;

  // 게임 화면: 최근 6줄, 8초 뒤 흐려지며 사라짐
  const li = line();
  els.gameChatLog.append(li);
  while (els.gameChatLog.children.length > 6) els.gameChatLog.firstElementChild?.remove();
  window.setTimeout(() => li.classList.add('fade'), 8000);
  window.setTimeout(() => li.remove(), 8700);
}

function sendChat(input: HTMLInputElement): void {
  const text = input.value.trim();
  if (text) connection?.chat(text);
  input.value = '';
}

els.chatForm.addEventListener('submit', (e) => {
  e.preventDefault();
  sendChat(els.chatInput);
});

/** 게임 중 채팅: Enter로 입력창을 열고, Enter로 보내고, Esc로 닫는다. 입력하는 동안 캐릭터는 멈춘다. */
function openGameChat(): void {
  input.release();
  els.gameChatForm.hidden = false;
  els.gameChatInput.focus();
}

function closeGameChat(): void {
  els.gameChatInput.value = '';
  els.gameChatForm.hidden = true;
  els.gameChatInput.blur();
}

els.gameChatForm.addEventListener('submit', (e) => {
  e.preventDefault();
  sendChat(els.gameChatInput);
  closeGameChat();
});

els.gameChatInput.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    e.preventDefault();
    closeGameChat();
  }
});

window.addEventListener('keydown', (e) => {
  if (e.key !== 'Enter' || els.game.hidden || !els.gameChatForm.hidden) return;
  if (e.target instanceof HTMLInputElement || e.target instanceof HTMLTextAreaElement) return;
  e.preventDefault();
  openGameChat();
});

// ---------------------------------------------------------------- 게임 화면

/** 서버가 알려 준 단계에 따라 대기실/게임 화면을 바꾼다. */
function setPhase(next: Phase): void {
  if (next === phase && !(next !== 'LOBBY' && els.game.hidden)) return;
  const prev = phase;
  phase = next;
  // 대기실·결과 화면에서는 스냅숏이 오지 않으므로 여기서 예측을 멈춘다(다음 판 스냅숏에서 새 위치로 다시 시작).
  if (phase === 'LOBBY' || phase === 'RESULT') predictor?.deactivate();
  if (phase === 'LOBBY' || phase === 'RESULT') {
    // 비명 좀비 때문에 막힌 소리는 판이 끝나면 바로 푼다
    clearDeaf();
    els.deaf.hidden = true;
    setBuildMode(false);
    snapPaused = false;
    renderPause();
  }
  if (phase === 'LOBBY') {
    input.enabled = false;
    closeGameChat();
    buffer?.clear();
    renderer.clearEffects();
    els.result.hidden = true;
    if (myId !== 0) show('lobby');
  } else {
    if (phase === 'COUNTDOWN' && prev !== 'COUNTDOWN') {
      clearDeaf();
      renderer.clearEffects();
      els.result.hidden = true;
      showNotice(null); // 대기실에서 띄운 알림(크레딧 부족 등)이 게임 화면에 남지 않게
    }
    if (phase === 'RESULT') input.enabled = false;
    show('game');
  }
}

// ---------------------------------------------------------------- 게임 이벤트(효과·알림)

function nameOf(id: number | undefined): string {
  return id === myId ? '나' : (names.get(id ?? -1) ?? '누군가');
}

// ---------------------------------------------------------------- 효과음

/** 소리를 듣는 위치: 화면 중심(내 캐릭터, 관전 중이면 따라가는 사람). frame에서 매번 갱신 */
const listener = { x: 0, y: 0 };

/** 듣는 위치에서 (x, y)까지 거리(타일). 위치를 모르면 가까운 것으로 친다 */
function hearDist(x: number | undefined, y: number | undefined): number {
  if (x === undefined || y === undefined) return 0;
  return Math.hypot(x - listener.x, y - listener.y);
}

/** 좀비 위치(최신 스냅숏)까지 거리. 모르면 fallback 위치로 */
function zombieDist(id: number | undefined, fx?: number, fy?: number): number {
  const z = id !== undefined ? buffer?.latestZombie(id) : undefined;
  return z ? hearDist(z.x, z.y) : hearDist(fx, fy);
}

/** 소리 버튼 아이콘(끔·0이면 🔇, 작으면 🔉, 크면 🔊)과 두 막대(HUD·일시정지 창)를 지금 값에 맞춘다 */
function renderMute(): void {
  const off = isMuted();
  const v = getVolume();
  els.muteBtn.textContent = off || v === 0 ? '🔇' : v < 0.5 ? '🔉' : '🔊';
  els.muteBtn.title = off ? '소리 켜기 (M)' : '소리 끄기 (M)';
  els.muteBtn.setAttribute('aria-pressed', String(off));
  const pct = Math.round((off ? 0 : v) * 100);
  for (const s of [els.volume, els.pauseVolume]) {
    if (document.activeElement !== s) s.value = String(pct);
    s.style.setProperty('--fill', `${pct}%`);
  }
}

// 소리 크기 막대: 움직이는 동안 바로 적용하고, 놓으면 초점을 빼서 WASD·스페이스가 다시 게임을 조종하게 한다
for (const s of [els.volume, els.pauseVolume]) {
  s.addEventListener('input', () => {
    setVolume(Number(s.value) / 100);
    renderMute();
  });
  const release = () => {
    s.blur();
    renderMute();
  };
  s.addEventListener('change', release);
  s.addEventListener('pointerup', release);
}

installAudioUnlock();
renderMute();
els.muteBtn.addEventListener('click', () => {
  toggleMute();
  renderMute();
  els.muteBtn.blur(); // 버튼에 초점이 남아 스페이스(점프)가 버튼을 누르지 않게
});
window.addEventListener('keydown', (e) => {
  if (e.code !== 'KeyM' || e.repeat) return;
  if ((e.target instanceof HTMLInputElement && e.target.type !== 'range') || e.target instanceof HTMLTextAreaElement) return; // 채팅·닉네임 입력 중
  toggleMute();
  renderMute();
});

function handleEvent(e: GameEventMsg): void {
  const now = performance.now();
  switch (e.kind) {
    case 'shot': {
      renderer.addShot(e.x1!, e.y1!, e.x2!, e.y2!, now);
      if (e.player !== undefined) renderer.addRecoil(e.player, now);
      if (e.zombie !== undefined) renderer.markHit(e.zombie, now);
      // 사격음: 쏜 사람이 지금 든 총(최신 스냅숏)으로. 내 총은 그대로, 남의 총은 작게. 맞았으면 맞는 소리도
      const gun = e.player !== undefined ? buffer?.latestPlayer(e.player)?.g : undefined;
      gunshot(gunLook(gun ?? 'PISTOL'), hearDist(e.x1, e.y1), { mine: e.player !== undefined && e.player === myId, shooter: e.player });
      if (e.zombie !== undefined) zombieHit(zombieDist(e.zombie, e.x2, e.y2));
      break;
    }
    case 'hit': // 관통탄(소총, 최대 2회 관통 = 한 발에 최대 3마리)이 첫 좀비 뒤에서 추가로 맞힌 좀비
      renderer.markHit(e.zombie!, now);
      zombieHit(zombieDist(e.zombie));
      break;
    case 'killed': {
      zombieDeath(zombieDist(e.zombie, e.x1, e.y1), e.type);
      renderer.addKill(e.zombie!);
      const z = codex?.zombies.find((c) => c.id === e.type);
      if (e.player === myId && z && z.id !== 'NORMAL') pushFeed(`${z.label} 처치`, 'wave');
      break;
    }
    case 'exploded':
      renderer.addExplosion(e.x1!, e.y1!, now);
      explosion(hearDist(e.x1, e.y1), 0.8);
      break;
    case 'scream':
      if (e.x1 !== undefined && e.y1 !== undefined) renderer.addRing(e.x1, e.y1, now, '#b46cff', 9);
      break;
    case 'hurt':
      if (e.player !== undefined) renderer.markHurt(e.player, now);
      if (e.player === myId) {
        els.hurt.classList.add('on');
        window.setTimeout(() => els.hurt.classList.remove('on'), 60);
      }
      break;
    case 'died':
      if (e.player === myId) {
        pushFeed(solo ? '쓰러졌습니다' : '쓰러졌습니다 — 동료가 곁에 와서 5초 머물면 살아납니다', 'bad');
      } else {
        pushFeed(`${nameOf(e.player)}님이 쓰러졌습니다 — 곁에 가서 살려 주세요`, 'bad');
      }
      break;
    case 'revived': {
      const p = buffer?.latestPlayer(e.player!);
      if (p) renderer.addRing(p.x, p.y, now, '#7dffa8', 1.5);
      pushFeed(e.player === myId ? `${nameOf(e.by)}님이 나를 살렸습니다` : `${nameOf(e.by)}님이 ${nameOf(e.player)}님을 살렸습니다`, 'wave');
      break;
    }
    case 'escaped':
      pushFeed(e.player === myId ? '탈출했습니다' : `${nameOf(e.player)}님이 탈출했습니다`, 'wave');
      break;
    case 'deaf': // 비명 좀비: 그 사람은 sec초 동안 소리를 제대로 못 듣는다
      if (e.player === myId && e.sec) {
        deafen(e.sec);
        pushFeed('비명 때문에 귀가 먹먹합니다!', 'bad');
      }
      break;
    case 'acid': // 부머가 쓰러진 자리에 산성액
      acidSplash(hearDist(e.x1, e.y1));
      break;
    case 'pickup': {
      const item = rules?.items.find((i) => i.id === e.type);
      if (e.player === myId && item) pushFeed(`${item.label}을(를) 주웠습니다`, 'wave');
      break;
    }
    case 'broken':
      renderer.addRing(e.x1! + 0.5, e.y1! + 0.5, now, '#b08850', 1);
      break;
    case 'barricadeHit': // 겨누고 쏜 바리케이드가 깎임
      renderer.addRing(e.x1! + 0.5, e.y1! + 0.5, now, '#d9b36c', 0.5);
      break;
    case 'blast': // 바주카포 폭발(범위 6×6 — 그림도 1.5배)
      renderer.addBlast(e.x1!, e.y1!, now, 1.5);
      explosion(hearDist(e.x1, e.y1), 1);
      break;
    case 'built':
      break;
    case 'wave':
      pushFeed(`웨이브 ${e.wave} — 좀비 ${e.count}마리`, 'wave');
      break;
    case 'zone':
      if (e.type === 'trap') {
        renderer.addRing(e.x1!, e.y1!, now, '#ffe13c', 6);
        showCenter('전기 덫 작동 — 주변 좀비가 잠깐 멈춥니다', 2500);
      }
      else if (e.type === 'ammo' && e.player === myId) pushFeed('탄약을 가득 채웠습니다', 'wave');
      else if (e.type === 'heal' && e.player === myId) pushFeed('체력을 회복했습니다', 'wave');
      else if (e.type === 'tele') renderer.addRing(e.x1!, e.y1!, now, '#c882ff', 1.5);
      break;
    case 'released':
      showCenter(`좀비 ${e.count}마리가 풀려났습니다 — 달리세요!`, 3000);
      break;
    case 'gate': {
      const sec = Math.round(e.sec ?? 0);
      if (e.type === 'ladder') break; // 상자 알림과 같이 온다
      if (e.type === 'start') {
        showCenter(`철창이 ${sec}초 뒤에 열립니다 — 준비하세요`, sec * 1000);
        break;
      }
      if (e.type === 'crank' || e.type === 'winch' || e.type === 'latch') {
        pushFeed(`${GATE_LABELS[e.type]}를 돌리는 중 — ${sec}초 남았습니다. 조작하는 사람을 지켜 주세요!`, 'wave');
        break;
      }
      if (e.type === 'break') showCenter(`상자가 ${sec}초 뒤에 부서집니다 — 사다리는 한참 뒤에 내려옵니다`, 3500);
      else if (e.type === 'shut') showCenter(`셔터가 내려왔습니다 — ${sec}초 동안 좀비가 못 넘어옵니다. 지금 벌리세요!`, 3500);
      else if (e.type === 'collapse') showCenter(`다리가 ${sec}초 뒤에 무너집니다 — 건너가세요!`, 3500);
      else showCenter(`철문이 ${sec}초 뒤에 열립니다 — 좀비를 막으며 버티세요!`, 4000);
      break;
    }
    case 'gateOpen':
      if (e.type === 'start') showCenter('철창이 열렸습니다 — 달리세요!', 2500);
      else if (e.type === 'shut') pushFeed('셔터가 다시 열렸습니다', 'wave');
      else if (e.type === 'break') pushFeed('상자 계단이 부서졌습니다', 'wave');
      else if (e.type === 'ladder') pushFeed('사다리가 내려왔습니다 — 좀비가 올라옵니다', 'wave');
      else if (e.type === 'collapse') showCenter('다리가 무너졌습니다 — 좀비는 먼 길로 돌아와야 합니다', 3000);
      else if (e.type === 'crank' || e.type === 'winch' || e.type === 'latch') showCenter('탈출구가 열렸습니다 — 모두 뛰세요!', 3500);
      else showCenter('철문이 열렸습니다 — 달리세요!', 2500);
      break;
    case 'exitOpened':
      showCenter('셔터가 열렸습니다! 초록 EXIT 화살표를 따라 탈출하세요 — 좀비가 점점 늘어납니다', 5000);
      break;
  }
}

let centerTimer = 0;
function showCenter(text: string, ms: number, cls = ''): void {
  els.centerMsg.textContent = text;
  els.centerMsg.className = `center-msg${cls ? ` ${cls}` : ''}`;
  els.centerMsg.hidden = false;
  window.clearTimeout(centerTimer);
  centerTimer = window.setTimeout(() => (els.centerMsg.hidden = true), ms);
}

/** 판 결과의 한 사람 결과(서버 Room의 outcome). 모르는 값은 그대로 보여 준다 */
const OUTCOME_TEXT: Record<string, string> = {
  ESCAPED: '탈출',
  DEAD: '탈락',
  TRAPPED: '시간 초과',
  SURVIVED: '버팀',
  ALIVE: '중단됨',
};

function showResult(winner: 'HUMANS' | 'ZOMBIES', rows: ResultPlayer[]): void {
  clearDeaf();
  els.deaf.hidden = true;
  els.resultTitle.textContent = winner === 'HUMANS' ? '탈출 성공 — 인간 팀 승리' : '전멸 — 좀비 승리';
  els.resultRows.replaceChildren(
    ...rows.map((r) => {
      const tr = document.createElement('tr');
      for (const text of [r.name, OUTCOME_TEXT[r.outcome] ?? r.outcome, `${r.kills}`, `+${r.earned}`]) {
        const td = document.createElement('td');
        td.textContent = text;
        tr.append(td);
      }
      return tr;
    }),
  );
  els.result.hidden = false;
}

// ---------------------------------------------------------------- 총 슬롯·맵·난이도

input.onReload = () => connection?.reload();
// ---------------------------------------------------------------- 바리케이드 설치 모드(6 키)
// 6을 누르면 마우스가 가리키는 칸에 반투명 바리케이드가 보이고(세울 수 있으면 초록, 없으면 빨강), 클릭하면 그 칸에 세운다.
// 세운 뒤에도 설치 모드가 이어져 다른 곳에 또 세울 수 있다. 총 키(1~5)·우클릭·Esc·6을 누르면 그만둔다. 바리케이드가 다 떨어지면 저절로 끝난다. 최종 판단(거리·빈 칸)은 서버가 한다.
let buildMode = false;
let ghost: { tx: number; ty: number; ok: boolean } | null = null;
const BUILD_RANGE = 3;

function setBuildMode(on: boolean): void {
  buildMode = on;
  els.buildHint.hidden = !on;
  if (!on) ghost = null;
  if (on) input.release(); // 들고 있던 방아쇠를 놓는다
}

input.onBuild = () => {
  if (buildMode) return setBuildMode(false);
  if (!serverMe || serverMe.w <= 0) {
    pushFeed('바리케이드가 없습니다 — 좀비가 떨어뜨린 것을 주우세요', 'bad');
    return;
  }
  setBuildMode(true);
};

input.onCanvasClick = (button) => {
  if (!buildMode) return false;
  if (button === 2) {
    setBuildMode(false);
    return true;
  }
  if (button !== 0) return true;
  if (ghost?.ok) {
    connection?.build(ghost.tx, ghost.ty);
    if ((serverMe?.w ?? 0) <= 1) setBuildMode(false); // 마지막 하나를 세웠으면 끝. 남아 있으면 계속 다른 곳에 세울 수 있다
  } else {
    pushFeed(`여기에는 세울 수 없습니다 — 내 위치에서 ${BUILD_RANGE}칸 안의 빈 바닥만`, 'bad');
  }
  return true;
};

/** 마우스가 가리키는 칸이 세울 만한 곳인지(화면 쪽 짐작. 사람·좀비와 겹치는지는 서버가 본다) */
function ghostAt(wx: number, wy: number, from: { x: number; y: number }): { tx: number; ty: number; ok: boolean } {
  const tx = Math.floor(wx);
  const ty = Math.floor(wy);
  const map = maps.find((m) => m.id === currentMapId);
  const onExit = !!map?.exits.some(([x, y, w, h]) => tx >= x && tx < x + w && ty >= y && ty < y + h);
  const near = Math.hypot(tx + 0.5 - from.x, ty + 0.5 - from.y) <= BUILD_RANGE;
  const ownTile = tx === Math.floor(from.x) && ty === Math.floor(from.y);
  const ok = near && !ownTile && !onExit && !!wallGrid && !wallGrid.isWall(tx, ty);
  return { tx, ty, ok };
}

// ---------------------------------------------------------------- 일시정지(방장)
// 오른쪽 위 버튼(또는 Esc)으로 멈추면 모두에게 일시정지 화면이 뜬다. 방장은 재개 또는 메인 화면으로(이번 판 끝내기).
let snapPaused = false;

function renderPause(): void {
  const iAmHost = hostId === myId;
  const playing = snapPhase === 'PLAYING' && phase === 'PLAYING';
  els.pauseBtn.hidden = !iAmHost || !playing || snapPaused;
  els.pauseMenu.hidden = !snapPaused || !playing;
  els.pauseActions.hidden = !iAmHost;
  els.pauseText.textContent = iAmHost
    ? '재개하면 멈춘 곳부터 이어서 합니다. 메인 화면으로 가면 이번 판이 끝납니다.'
    : '방장이 게임을 멈췄습니다. 다시 시작할 때까지 기다려 주세요.';
}

els.pauseBtn.addEventListener('click', () => connection?.pause(true));
els.resumeBtn.addEventListener('click', () => connection?.pause(false));
els.abortBtn.addEventListener('click', () => {
  connection?.abort();
  // 끝내기 요청이 먼저 나가도록 잠깐 기다렸다가 방에서 나간다
  window.setTimeout(() => els.leaveBtn.click(), 150);
});

window.addEventListener('keydown', (e) => {
  if (e.key !== 'Escape' || els.game.hidden) return;
  if (e.target instanceof HTMLInputElement) return; // 채팅 입력 중이면 채팅이 처리
  if (buildMode) {
    setBuildMode(false);
    return;
  }
  if (hostId === myId && snapPhase === 'PLAYING') connection?.pause(!snapPaused);
});

/** 난이도 버튼. 방장만 누를 수 있고, 나머지는 현재 난이도만 본다. */
function renderDifficulty(): void {
  if (!rules) return;
  const iAmHost = hostId === myId;
  els.difficulty.replaceChildren(
    ...rules.difficulties.map((d) => {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.textContent = d.label;
      btn.className = `lv-${d.id}${d.id === difficulty ? ' selected' : ''}`;
      btn.disabled = !iAmHost;
      btn.addEventListener('click', () => connection?.setDifficulty(d.id));
      return btn;
    }),
  );
}

/** 맵 버튼. 방장만 바꿀 수 있다. */
function renderMaps(): void {
  const iAmHost = hostId === myId;
  // 생존맵과 탈출맵을 두 묶음으로 나눠 보여 준다(탈출맵을 고르면 그 방은 좀비탈출 모드로 돈다)
  const groupHead = (text: string) => {
    const h = document.createElement('div');
    h.className = 'map-group';
    h.textContent = text;
    return h;
  };
  const card = (m: MapView) => {
      // 맵 카드: 작은 지도 + 이름·크기. 방장만 누를 수 있다.
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = `map-card${m.id === currentMapId ? ' selected' : ''}`;
      btn.disabled = !iAmHost;
      const name = document.createElement('span');
      name.className = 'map-name';
      name.textContent = m.name;
      const size = document.createElement('span');
      size.className = 'map-size';
      size.textContent = `${m.w}×${m.h}`;
      btn.append(mapPicture(m, 4), name, size);
      btn.addEventListener('click', () => connection?.selectMap(m.id));
      return btn;
  };
  const survival = maps.filter((m) => m.mode !== 'escape');
  const escape = maps.filter((m) => m.mode === 'escape');
  els.mapSelect.replaceChildren(
    groupHead('생존맵'),
    ...survival.map(card),
    ...(escape.length ? [groupHead('탈출맵'), ...escape.map(card)] : []),
  );
  const current = maps.find((m) => m.id === currentMapId);
  els.mapDesc.textContent = current?.mode === 'escape'
    ? '좀비탈출 모드: 끝의 탈출구까지 달립니다. 좀비는 러너뿐이고 죽지 않습니다(쏘면 밀려나고 멈칫합니다). 철문 앞 발판을 밟으면 문이 열릴 때까지 버텨야 합니다(문 앞 2층 단은 한 줄 계단으로만 오를 수 있어 버티기 좋습니다). 2층·3층에 오르면 진흙·가스·증기를 피하고 좀비를 내려다보며 쏠 수 있습니다. 세 번 맞으면 쓰러집니다. 좀비 속도는 사람의 1.2배(보통) · 1.5배(어려움) · 2배(매우 어려움)이고, 탈출하면 1,500 · 2,500 · 4,000 크레딧을 받습니다.'
    : current ? `셔터가 열릴 때(${formatTime(rules?.exitOpenAt ?? 150)}) 탈출구 후보 ${current.exits.length}곳 중 한 곳이 공개됩니다.` : '';
}

function renderCredits(): void {
  els.lobbyCredits.textContent = `보유 ${me.credits.toLocaleString()} 크레딧`;
  els.skinCredits.textContent = els.lobbyCredits.textContent; // 캐릭터 구매도 같은 크레딧
  els.hudCredits.textContent = `${me.credits} 크레딧`;
  renderShop();
  gunsKey = ''; // HUD 슬롯의 "살 수 있음" 표시도 다시 그린다
}

/** 숫자 키: 가진 총이면 바꿔 들고, 없으면 크레딧으로 산다(판단은 서버가 한다). */
/** 게임 중에 없는 총의 숫자 키를 눌렀을 때: 바로 사지 않고 같은 키를 한 번 더 눌러야 산다(실수로 크레딧을 다 쓰지 않게) */
let pendingBuy: { gun: GunId | null; at: number } = { gun: null, at: 0 };
input.onGunKey = (index) => {
  const gun = escapeMode() ? ESCAPE_GUNS[index] : GUN_ORDER[index];
  if (!gun) return;
  if (buildMode) setBuildMode(false); // 설치 모드에서 총 키를 누르면 설치를 그만두고 그 총을 든다
  const inGame = snapPhase === 'PLAYING' || snapPhase === 'COUNTDOWN';
  const owned = !!serverMe && ((serverMe.o >> GUN_ORDER.indexOf(gun)) & 1) === 1;
  if (!escapeMode() && inGame && serverMe && !owned) {
    const info = rules?.guns.find((g) => g.id === gun);
    const now = performance.now();
    if (pendingBuy.gun !== gun || now - pendingBuy.at > 2500) {
      pendingBuy = { gun, at: now };
      pushFeed(`${info?.label ?? gun} ${info?.price ?? ''} 크레딧 — 같은 키를 한 번 더 누르면 삽니다`, 'wave');
      return;
    }
    pendingBuy = { gun: null, at: 0 };
  }
  connection?.selectGun(gun);
};


/** 구역 효과에 따른 내 이동 속도 배수(서버 World.zoneSpeed와 같은 값: 진흙 0.55, 철조망 0.85, 가속 1.6. 높이 0.5 미만일 때만) */
function zoneSpeed(x: number, y: number, z: number): number {
  const zones = maps.find((m) => m.id === currentMapId)?.zones;
  if (!zones || z >= 0.5) return 1;
  for (const zn of zones) {
    if (x >= zn.x && x < zn.x + zn.w && y >= zn.y && y < zn.y + zn.h) {
      return zn.kind === 'mud' ? 0.55 : zn.kind === 'wire' ? 0.85 : zn.kind === 'boost' ? 1.6 : 1;
    }
  }
  return 1;
}

/** 유도 화살표에 붙는 장치 이름 */
const GATE_LABELS: Record<string, string> = { hold: '철문', shut: '셔터', collapse: '다리', break: '상자 계단', crank: '권양기', winch: '셔터 손잡이', latch: '레버' };
/** 꾹 누르는 장치(상호작용 키): 손을 놓았을 때의 처리 설명 */
const CRANK_NOTES: Record<string, string> = { crank: '손을 놓아도 그대로', winch: '손을 놓으면 되감긴다', latch: '손을 놓으면 처음부터' };

/** 탈출맵의 대표 이미지(public/assets/art/maps). 없으면 작은 지도로 대신한다 */
function mapPicture(m: { id: string; mode?: string; rows: string[]; w: number; h: number; levels?: string[] | null }, px: number): HTMLElement {
  if (m.mode !== 'escape') return miniMap(m.rows, m.w, m.h, px, m.levels);
  const img = document.createElement('img');
  img.className = 'map-poster';
  img.alt = '';
  img.src = `/assets/art/maps/${m.id}.jpg`;
  img.addEventListener('error', () => img.replaceWith(miniMap(m.rows, m.w, m.h, px, m.levels)), { once: true });
  return img;
}

/** 지금 고른 맵이 좀비탈출 모드인가(docs/escape-spec.md). 그 모드에서는 총을 사지 않고 하나를 고른다 */
function escapeMode(): boolean {
  return maps.find((m) => m.id === currentMapId)?.mode === 'escape';
}

/** 좀비탈출의 총 설명(한 줄) */
const KIT_NOTES: Record<string, string> = {
  E_SMG: '모두 같은 총 · 맞은 좀비를 밀어내고 잠깐 멈춘다',
};
const SHOP_HELP = els.shopHelp.textContent ?? '';

/** 좀비탈출 대기실: 들고 갈 총(기관단총 하나로 고정)을 보여 준다 */
function renderKits(): void {
  if (!rules) return;
  els.lobbyGuns.replaceChildren(
    ...ESCAPE_GUNS.map((id) => {
      const g = rules!.guns.find((x) => x.id === id);
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'shop-item owned';
      btn.disabled = true;
      const icon = document.createElement('canvas');
      icon.width = 88;
      icon.height = 88;
      const itemIndex = rules!.items.findIndex((it) => it.id === gunLook(id));
      if (itemIndex >= 0) renderer.drawItemIcon(icon, itemIndex);
      const text = document.createElement('span');
      const label = document.createElement('span');
      label.className = 'shop-name';
      label.textContent = `${g?.label ?? id} ✓`;
      const note = document.createElement('span');
      note.className = 'price';
      const speed = Math.round((g?.speed ?? 1) * 100);
      const ammo = g ? g.magazine + Math.max(0, g.reserve) : 0;
      note.textContent = `${KIT_NOTES[id]} (이동 ${speed}% · 탄 ${ammo}발)`;
      text.append(label, note);
      btn.append(icon, text);
      return btn;
    }),
  );
}

/** 대기실 상점: 권총 말고 세 총. 산 총은 다음 판 시작 때 들고 들어간다. */
function renderShop(): void {
  if (!rules) return;
  const escape = escapeMode();
  els.shopTitle.textContent = escape ? '들고 갈 총' : '총 상점';
  els.shopHelp.textContent = escape
    ? '좀비탈출 모드에서는 모두 기관단총 하나만 들고 갑니다(무료, 이동 속도 115%). 탄은 줍지 못하니 아껴 쓰세요.'
    : SHOP_HELP;
  if (escape) {
    renderKits();
    return;
  }
  els.lobbyGuns.replaceChildren(
    ...rules.guns
      .filter((g) => g.price > 0)
      .map((g) => {
        const bought = me.loadout.includes(g.id);
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = `shop-item${bought ? ' owned' : ''}${!bought && me.credits < g.price ? ' locked' : ''}`;
        // 총 그림(드롭 아이템 아이콘과 같은 그림)
        const icon = document.createElement('canvas');
        icon.width = 88;
        icon.height = 88;
        const itemIndex = rules!.items.findIndex((it) => it.id === g.id);
        if (itemIndex >= 0) renderer.drawItemIcon(icon, itemIndex);
        const text = document.createElement('span');
        const label = document.createElement('span');
        label.className = 'shop-name';
        label.textContent = g.label + (g.pierce ? ' · 관통 2회' : '');
        const price = document.createElement('span');
        price.className = 'price';
        price.textContent = bought ? '다음 판에 들고 시작' : `${g.price.toLocaleString()} 크레딧`;
        text.append(label, price);
        btn.append(icon, text);
        btn.disabled = bought;
        btn.addEventListener('click', () => connection?.selectGun(g.id));
        return btn;
      }),
  );
}

/**
 * 게임 화면 아래 슬롯: 1~5 총(가진 총은 밝게, 든 총은 강조, 없는 총은 가격 — 크레딧이 모자라면 흐리게),
 * 6 바리케이드(남은 개수). 바뀔 때만 다시 그린다.
 */
let gunsKey = '';
function renderGuns(owned: number, current: GunId | null, walls: number): void {
  if (!rules) return;
  const escape = escapeMode();
  const key = `${owned}:${current}:${me.credits}:${walls}:${escape}`;
  if (key === gunsKey) return;
  gunsKey = key;
  const wallSlot = document.createElement('button');
  wallSlot.type = 'button';
  wallSlot.className = `gun${walls > 0 ? ' owned' : ' locked'}`;
  const wallKey = document.createElement('span');
  wallKey.className = 'key';
  wallKey.textContent = '6';
  const wallLabel = document.createElement('span');
  wallLabel.textContent = '바리케이드';
  const wallState = document.createElement('span');
  wallState.className = 'price';
  wallState.textContent = walls > 0 ? `${walls}개` : '없음';
  wallSlot.append(wallKey, wallLabel, wallState);
  els.gameGuns.replaceChildren(
    ...rules.guns.map((g, i) => {
      if (g.price < 0 !== escape) return null; // 좀비탈출의 총은 그 모드에서만 보인다
      const has = ((owned >> i) & 1) === 1;
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = `gun${has ? ' owned' : ''}${!has && me.credits < g.price ? ' locked' : ''}${current === g.id ? ' selected' : ''}`;
      const keyEl = document.createElement('span');
      keyEl.className = 'key';
      keyEl.textContent = `${escape ? ESCAPE_GUNS.indexOf(g.id as (typeof ESCAPE_GUNS)[number]) + 1 : i + 1}`;
      const label = document.createElement('span');
      label.textContent = g.label;
      const state = document.createElement('span');
      state.className = 'price';
      state.textContent = has ? (current === g.id ? '사용 중' : '보유') : escape ? '' : `${g.price} 크레딧`;
      btn.append(keyEl, label, state);
      return btn;
    }).filter((b): b is HTMLButtonElement => b !== null),
    ...(escape ? [] : [wallSlot]),
  );
}

window.addEventListener('resize', () => {
  if (els.game.hidden) return;
  renderer.resize();
});

// 입력 전송 규칙: 서버 틱과 같은 50ms마다 하나씩 보낸다(번호 seq를 붙여서).
// 내 캐릭터 예측은 "입력 하나 = 서버 한 틱 이동"으로 계산하므로, 서버와 같은 간격으로 보내야 예측과 서버 위치가 잘 맞는다.
// 연사는 "방아쇠를 당기고 있다"는 상태만 보내고, 실제 발사 간격은 서버가 총마다 지킨다.
let inputAcc = 0;
let lastFrameAt = 0;
let currentAim = 0;
/** 조준점(마우스가 가리키는 곳)까지의 거리. 서버가 "바리케이드를 직접 겨눴는지" 가리는 데 쓴다 */
let currentAimDist: number | undefined;
/** 마지막 프레임에 그린 라운드 시각(보간 시점). 입력에 실어 보내 사격 판정 지연 보정에 쓴다 */
let lastViewTime: number | undefined;

/** 스냅숏마다: 내 상태를 기억하고, 예측을 시작·보정·중단한다. */
function onSnapForPrediction(snap: Snap): void {
  snapPhase = snap.phase;
  serverMe = snap.p.find((p) => p.id === myId) ?? null;
  if (snapPaused !== !!snap.pa) {
    snapPaused = !!snap.pa;
    if (snapPaused) {
      input.release();
      setBuildMode(false);
    }
  }
  renderPause();
  // 재장전 시작·끝을 기록한다(서버는 "재장전 중"만 알려 주므로 시작 시각과 총의 재장전 시간으로 진행을 계산)
  const now = performance.now();
  for (const p of snap.p) {
    if (p.rl && !reloadStarted.has(p.id)) reloadStarted.set(p.id, now);
    else if (!p.rl) reloadStarted.delete(p.id);
  }
  wallGrid?.setBarricades(snap.b ?? []);
  // 좀비탈출: 유도 화살표는 아직 안 밟은 다음 장치(여닫이 문은 발판이 없어 건너뛴다)를 가리키고, 다 밟았으면 탈출구로 돌아간다
  const gateDefs = maps.find((m) => m.id === currentMapId)?.gates;
  const nextGate = gateDefs && snap.gs ? gateDefs.find((g, i) => snap.gs![i] === 0 && !g.opt && g.kind !== 'cycle' && g.kind !== 'ladder' && g.kind !== 'start') : undefined;
  minimapGuide = nextGate ? { x: nextGate.tx + nextGate.tw / 2, y: nextGate.ty + nextGate.th / 2 } : null;
  renderer.setGuide(nextGate ? { x: nextGate.tx + nextGate.tw / 2, y: nextGate.ty + nextGate.th / 2, label: GATE_LABELS[nextGate.kind ?? 'hold'] ?? '장치' } : null);
  if (!predictor) return;
  const controllable =
    !!serverMe && (serverMe.s === 'A' || serverMe.s === 'D') && (snap.phase === 'COUNTDOWN' || snap.phase === 'PLAYING');
  if (!controllable || !serverMe) {
    predictor.deactivate();
  } else if (!predictor.active) {
    predictor.reset(serverMe.x, serverMe.y, serverMe.z, serverMe.vz ?? 0, serverMe.gr !== 0);
    currentAim = serverMe.a;
  } else {
    // 높이(z)·수직 속도·땅에 서 있는지도 서버 값에서 다시 계산한다(뛰는 중에도 어긋나지 않게)
    predictor.reconcile(serverMe.x, serverMe.y, serverMe.q, serverMe.z, serverMe.vz ?? 0, serverMe.gr !== 0);
  }
}

/** 50ms마다 한 번: 입력을 보내고 같은 입력으로 내 캐릭터를 한 틱 미리 움직인다. */
function inputTick(): void {
  if (!predictor?.active || !connection || !rules || !serverMe || snapPaused) return; // 멈춘 동안은 보내지도, 움직이지도 않는다
  const { mx, my } = input.direction();
  // 화면이 지금 그리는 시각을 같이 보낸다: 서버는 그 시각의 좀비 위치로 명중을 판정한다(보이는 대로 맞게)
  // 점프: 스페이스를 누르고 있는 동안. 카운트다운 중에는 서버가 움직이지 않으므로 보내지도 예측하지도 않는다
  const use = input.jumping(); // 상호작용 키(E·스페이스): 좀비탈출의 꾹 누르는 장치. 예전 점프 칸(j)에 실어 보낸다
  const jump = false; // 점프는 없앴다(2026-11-20). 층 이동은 계단과 사다리로만 한다. 서버(Room)도 점프 입력을 받지 않는다
  const seq = connection.input(mx, my, currentAim, input.firing(), lastViewTime, currentAimDist, use);
  // 카운트다운 중에는 서버가 움직이지 않으므로 예측도 제자리. 총과 상관없이 속도는 같다.
  // 좀비탈출의 총은 이동 속도가 다르다(서버 World.moveHumans와 같은 배수)
  const gunSpeed = rules.guns.find((g) => g.id === serverMe!.g)?.speed ?? 1;
  const here = predictor.renderPos(1);
  const step = snapPhase === 'PLAYING' ? (rules.playerSpeed * gunSpeed * zoneSpeed(here.x, here.y, here.z ?? 0)) / rules.tickRate : 0;
  predictor.apply(seq, mx, my, step, jump);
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

/** 재장전 중인 사람마다 진행(0~1). 총이 바뀌면 그 총의 재장전 시간으로 계산한다 */
function reloadProgress(players: { id: number; g: GunId; rl: number }[], now: number): Map<number, number> {
  const out = new Map<number, number>();
  for (const p of players) {
    const started = reloadStarted.get(p.id);
    if (started === undefined || !p.rl) continue;
    const seconds = rules?.guns.find((g) => g.id === p.g)?.reload ?? 1;
    out.set(p.id, (now - started) / (seconds * 1000));
  }
  return out;
}

/** 체력 막대(0~max). null이면 숨긴다 */
function renderHp(hp: number | null, max: number): void {
  const bar = els.hudHpFill.parentElement!;
  bar.hidden = hp === null;
  if (hp === null) return;
  const v = Math.max(0, Math.min(max, hp));
  const ratio = v / max;
  els.hudHpFill.style.width = `${ratio * 100}%`;
  els.hudHp.textContent = `${Math.ceil(v)}`;
  bar.classList.toggle('low', ratio <= 1 / 3);
  bar.classList.toggle('mid', ratio > 1 / 3 && ratio <= 0.5);
}

/** 소리 막힘 표시: 막힌 동안 화면 가장자리와 남은 시간 */
function renderDeaf(now: number): void {
  const left = deafRemaining(now);
  els.deaf.hidden = left <= 0;
  if (left > 0) els.deafText.textContent = `🔇 귀가 먹먹합니다 ${left.toFixed(1)}초`;
}

function frame(now: number): void {
  requestAnimationFrame(frame);
  const dt = lastFrameAt ? now - lastFrameAt : 0;
  lastFrameAt = now;
  if (els.game.hidden || !buffer || !rules) return;
  const view = buffer.sample(now);
  if (view) lastViewTime = view.time;
  if (!view) return;

  // 입력은 50ms 간격으로 보낸다. 탭이 백그라운드였다 돌아와 시간이 크게 밀렸으면 몰아서 보내지 않고 버린다.
  const tickMs = 1000 / rules.tickRate;
  inputAcc += dt;
  if (inputAcc > tickMs * 4) inputAcc = tickMs;
  while (inputAcc >= tickMs) {
    inputAcc -= tickMs;
    inputTick();
  }
  predictor?.decay(dt);
  const predicted = predictor?.active ? predictor.renderPos(inputAcc / tickMs) : null;

  // 나는 예측 위치로, 다른 사람과 좀비는 보간한 서버 위치로 그린다.
  const players = predicted
    ? view.players.map((p) => (p.id === myId ? { ...p, x: predicted.x, y: predicted.y, z: predicted.z, a: currentAim } : p))
    : view.players;
  const mineAny = players.find((p) => p.id === myId);
  drawMinimap(players);
  renderUseHint(mineAny, view.barricades);
  // 내가 조종할 수 있는 상태: 살아 있고 탈출하지 않음(최신 스냅숏 기준)
  const controllable = !!predicted && !!serverMe;
  // 관전자(게임 중에 들어온 사람, 탈락·탈출한 사람)는 남아 있는 첫 번째 플레이어를 따라간다.
  const alive = players.find((p) => p.s === 'A' || p.s === 'D');
  const focus = predicted ?? alive ?? mineAny ?? { x: 24, y: 16 };
  listener.x = focus.x; // 효과음은 화면 중심에서 듣는다
  listener.y = focus.y;
  const cam = renderer.camera(focus.x, focus.y);
  renderer.draw(cam, {
    players,
    zombies: view.zombies,
    items: view.items,
    barricades: view.barricades,
    spits: view.spits,
    exitIndex: view.ex,
    names,
    colors,
    skins,
    myId,
    radius: rules.playerRadius,
    now,
    reloads: reloadProgress(players, now),
    ghost,
    difficulty,
    acid: view.acid,
  });
  els.countdown.hidden = view.time >= 0;
  els.countdown.textContent = view.time < 0 ? String(Math.ceil(-view.time)) : '';
  // 셔터가 열리기 전에는 셔터까지 남은 시간, 열린 뒤에는 라운드 끝까지 남은 시간(docs/stage-spec.md 1장)
  const t = Math.max(0, view.time);
  const escapeNow = escapeMode();
  renderer.setRoundTime(view.time);
  const roundSeconds = maps.find((m) => m.id === currentMapId)?.round ?? rules.roundSeconds;
  els.hudTime.textContent = escapeNow
    ? `남은 시간 ${formatTime(roundSeconds - t)}`
    : view.exit
    ? `탈출 ${formatTime(roundSeconds - t)}`
    : `셔터 ${formatTime((rules.exitOpenAt ?? 150) - t)}`;
  // 좀비탈출: 버티는 중인 철문이 있으면 남은 초(바리케이드 목록의 체력 200 + n)
  let gateLeft = 0;
  for (let i = 2; i < view.barricades.length; i += 3) {
    if (view.barricades[i] < 300) gateLeft = Math.max(gateLeft, view.barricades[i] - 200);
  }
  els.hudWave.textContent = escapeNow
    ? `${gateLeft > 0 ? `철문 ${gateLeft}초 · ` : ''}좀비 ${view.zombies.length}`
    : view.wave > 0 ? `웨이브 ${view.wave} · 좀비 ${view.zombies.length}` : '';
  // 체력·탄약은 보간을 기다리지 않고 가장 최근 스냅숏 값을 바로 보여 준다.
  const meNow = serverMe ?? mineAny;
  renderHp(meNow ? meNow.hp : null, rules.playerHp || 100);
  renderDeaf(now);
  // 탄약: 탄창 / 예비 탄(무한이면 ∞). 재장전 중이면 표시
  if (controllable && serverMe) {
    const reserve = serverMe.r < 0 ? '∞' : `${serverMe.r}`;
    const empty = serverMe.m === 0 && serverMe.r === 0;
    els.hudAmmo.textContent = serverMe.rl ? `재장전 중… / ${reserve}` : empty ? '탄약 없음 — 다른 총으로 바꾸세요' : `${serverMe.m} / ${reserve}`;
    els.hudAmmo.className = `ammo${serverMe.m === 0 ? ' empty' : ''}`;
    els.hudWalls.textContent = '';
    renderGuns(serverMe.o, serverMe.g, serverMe.w);
  } else {
    els.hudAmmo.textContent = '';
    els.hudWalls.textContent = '';
    renderGuns(1, null, 0);
  }
  els.spectate.hidden = controllable || phase === 'RESULT';
  if (!controllable) {
    const watching = alive ? ` — ${names.get(alive.id) ?? ''}님을 보는 중` : '';
    const state =
      mineAny?.s === 'E'
        ? '탈출했습니다'
        : mineAny && alive && !solo
          ? `쓰러졌습니다 — 동료가 곁에 와서 ${rules.reviveSeconds}초 머물면 살아납니다`
          : mineAny
            ? '탈락했습니다'
            : '관전 중 — 다음 판부터 참여합니다';
    els.spectate.textContent = state + (mineAny ? watching : '');
  }

  input.enabled = controllable && phase !== 'RESULT' && !snapPaused;
  if (buildMode && (!controllable || !serverMe || serverMe.w <= 0)) setBuildMode(false);
  if (predicted && input.mouse) {
    // 조준: 마우스가 가리키는 월드 좌표와 (예측한) 내 캐릭터 사이의 각도. 다음 입력에 실어 보낸다.
    const w = renderer.screenToWorld(cam, input.mouse.x, input.mouse.y);
    currentAim = Math.atan2(w.y - predicted.y, w.x - predicted.x);
    currentAimDist = Math.hypot(w.x - predicted.x, w.y - predicted.y);
    ghost = buildMode ? ghostAt(w.x, w.y, predicted) : null;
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
