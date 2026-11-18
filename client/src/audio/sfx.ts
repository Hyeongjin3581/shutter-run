import type { GunId } from '../net/protocol';

/**
 * 효과음. 소리 파일 없이 Web Audio API로 그 자리에서 만든다(흰 소음 + 필터 + 짧은 음).
 * - 브라우저는 사용자가 한 번 누르거나 클릭하기 전에는 소리를 막으므로, AudioContext는 처음 쓸 때 만들고 첫 입력 때 깨운다.
 * - 멀리서 난 소리일수록 작고 먹먹하게(저역 통과) 들린다. 너무 멀면(MAX_DISTANCE) 아예 내지 않는다.
 * - MG3(id는 MINIGUN)처럼 아주 빠르게 쏘는 총이 소리를 찢지 않도록 동시에 나는 소리 수를 제한하고 마지막에 압축기를 둔다.
 */

/** 전체 음량 */
const MASTER_VOLUME = 0.35;
/** 이보다 먼 곳(타일)의 소리는 내지 않는다 */
const MAX_DISTANCE = 22;
/** 동시에 울리는 소리 수 상한 */
const MAX_VOICES = 24;
const MUTE_KEY = 'shutter-run:mute';
const VOLUME_KEY = 'shutter-run:volume';
/** 처음 소리 크기(0~1) */
const DEFAULT_VOLUME = 0.8;

let ctx: AudioContext | null = null;
let master: GainNode | null = null;
let noiseBuffer: AudioBuffer | null = null;
let voices = 0;
let muted = loadMuted();
let volume = loadVolume();

/** 저장된 소리 크기 문자열 → 0~1. 없거나 이상하면 기본값 */
export function parseVolume(raw: string | null): number {
  if (raw === null || raw.trim() === '') return DEFAULT_VOLUME;
  const v = Number(raw);
  return Number.isFinite(v) ? clampVolume(v) : DEFAULT_VOLUME;
}

/** 0~1로 자른다 */
export function clampVolume(v: number): number {
  return Number.isFinite(v) ? Math.min(1, Math.max(0, v)) : DEFAULT_VOLUME;
}

function loadVolume(): number {
  try {
    return parseVolume(localStorage.getItem(VOLUME_KEY));
  } catch {
    return DEFAULT_VOLUME;
  }
}

/** 지금 실제로 걸 전체 음량(끔이면 0) */
function targetGain(): number {
  return muted ? 0 : MASTER_VOLUME * volume;
}

function applyGain(): void {
  if (master && ctx) master.gain.setTargetAtTime(targetGain(), ctx.currentTime, 0.02);
}

/** 소리 크기(0~1) */
export function getVolume(): number {
  return volume;
}

/**
 * 소리 크기 바꾸기(0~1, 브라우저에 기억). 꺼 둔 상태에서 0보다 크게 올리면 다시 켠다.
 * 0으로 내리면 사실상 무음이지만 '끔' 표시와는 따로 둔다.
 */
export function setVolume(v: number): void {
  volume = clampVolume(v);
  try {
    localStorage.setItem(VOLUME_KEY, String(volume));
  } catch {
    // 저장할 수 없으면 이번 접속에서만 적용된다.
  }
  if (muted && volume > 0) {
    muted = false;
    try {
      localStorage.setItem(MUTE_KEY, '0');
    } catch {
      // 위와 같음
    }
  }
  applyGain();
}

function loadMuted(): boolean {
  try {
    return localStorage.getItem(MUTE_KEY) === '1';
  } catch {
    return false;
  }
}

/** 소리 끔 여부 */
export function isMuted(): boolean {
  return muted;
}

/** 소리 켜기·끄기(브라우저에 기억). 바뀐 값을 돌려준다 */
export function toggleMute(): boolean {
  muted = !muted;
  try {
    localStorage.setItem(MUTE_KEY, muted ? '1' : '0');
  } catch {
    // 저장할 수 없으면 이번 접속에서만 적용된다.
  }
  applyGain();
  return muted;
}

/** 거리(타일) → 음량 배율(0~1). 가까우면 1, 멀어질수록 줄어 MAX_DISTANCE에서 0 */
export function distanceGain(distance: number): number {
  if (!Number.isFinite(distance) || distance <= 2) return 1;
  if (distance >= MAX_DISTANCE) return 0;
  const k = (distance - 2) / (MAX_DISTANCE - 2);
  return Math.max(0, (1 - k) * (1 - k));
}

/** 거리(타일) → 저역 통과 주파수(Hz). 멀수록 먹먹하게 */
export function distanceCutoff(distance: number): number {
  const d = Number.isFinite(distance) ? Math.max(0, distance) : 0;
  return Math.max(700, 16000 / (1 + d * 0.35));
}

function audio(): AudioContext | null {
  if (ctx) return ctx;
  const Ctor = window.AudioContext ?? (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
  if (!Ctor) return null;
  try {
    ctx = new Ctor();
  } catch {
    return null;
  }
  // 마지막 단: 압축기(여러 소리가 겹쳐도 찢어지지 않게) → 전체 음량 → 스피커
  const comp = ctx.createDynamicsCompressor();
  comp.threshold.value = -18;
  comp.knee.value = 12;
  comp.ratio.value = 6;
  comp.attack.value = 0.003;
  comp.release.value = 0.15;
  master = ctx.createGain();
  master.gain.value = targetGain();
  comp.connect(master).connect(ctx.destination);
  (master as GainNode & { input?: AudioNode }).input = comp;
  // 흰 소음 1초짜리를 한 번 만들어 두고 계속 다시 쓴다
  noiseBuffer = ctx.createBuffer(1, ctx.sampleRate, ctx.sampleRate);
  const data = noiseBuffer.getChannelData(0);
  for (let i = 0; i < data.length; i++) data[i] = Math.random() * 2 - 1;
  return ctx;
}

/** 압축기 입력(모든 소리가 여기로 모인다) */
function bus(): AudioNode | null {
  return (master as (GainNode & { input?: AudioNode }) | null)?.input ?? null;
}

/** 첫 클릭·키 입력 때 소리를 깨운다(브라우저 자동 재생 정책). main에서 한 번 부른다 */
export function installAudioUnlock(): void {
  const unlock = () => {
    const c = audio();
    if (c && c.state === 'suspended') void c.resume();
  };
  window.addEventListener('pointerdown', unlock, { passive: true });
  window.addEventListener('keydown', unlock);
}

/**
 * 소리 하나를 낼 준비: 거리 감쇠와 동시 소리 수를 확인하고, 이 소리 전용 출력(음량 → 저역 통과 → 압축기)을 만든다.
 * 낼 수 없으면 null. dur: 소리 길이(초) — 이 시간이 지나면 동시 소리 수에서 뺀다.
 */
function voice(distance: number, volume: number, dur: number): { c: AudioContext; out: GainNode; t: number } | null {
  if (muted) return null;
  const c = audio();
  const input = bus();
  if (!c || !input || c.state !== 'running') return null;
  const g = distanceGain(distance) * volume;
  if (g <= 0.005 || voices >= MAX_VOICES) return null;
  voices++;
  window.setTimeout(() => voices--, (dur + 0.05) * 1000);
  const out = c.createGain();
  out.gain.value = g;
  const lp = c.createBiquadFilter();
  lp.type = 'lowpass';
  lp.frequency.value = distanceCutoff(distance);
  out.connect(lp).connect(input);
  return { c, out, t: c.currentTime };
}

/** 흰 소음 한 토막: 필터를 거쳐 attack 동안 커졌다가 decay 동안 사라진다 */
function noise(
  c: AudioContext,
  out: AudioNode,
  t: number,
  opt: { type: BiquadFilterType; freq: number; q?: number; gain: number; attack?: number; decay: number; freqEnd?: number },
): void {
  if (!noiseBuffer) return;
  const src = c.createBufferSource();
  src.buffer = noiseBuffer;
  src.playbackRate.value = 0.9 + Math.random() * 0.2;
  const f = c.createBiquadFilter();
  f.type = opt.type;
  f.frequency.setValueAtTime(opt.freq, t);
  if (opt.freqEnd) f.frequency.exponentialRampToValueAtTime(opt.freqEnd, t + opt.decay);
  f.Q.value = opt.q ?? 0.8;
  const g = c.createGain();
  const a = opt.attack ?? 0.002;
  g.gain.setValueAtTime(0.0001, t);
  g.gain.exponentialRampToValueAtTime(opt.gain, t + a);
  g.gain.exponentialRampToValueAtTime(0.0001, t + a + opt.decay);
  src.connect(f).connect(g).connect(out);
  src.start(t, Math.random() * 0.5);
  src.stop(t + a + opt.decay + 0.02);
}

/** 짧은 음: freq에서 freqEnd로 미끄러지며 사라진다(총·폭발의 '쿵') */
function tone(
  c: AudioContext,
  out: AudioNode,
  t: number,
  opt: { type: OscillatorType; freq: number; freqEnd: number; gain: number; decay: number; attack?: number },
): void {
  const o = c.createOscillator();
  o.type = opt.type;
  o.frequency.setValueAtTime(opt.freq, t);
  o.frequency.exponentialRampToValueAtTime(Math.max(20, opt.freqEnd), t + opt.decay);
  const g = c.createGain();
  const a = opt.attack ?? 0.003;
  g.gain.setValueAtTime(0.0001, t);
  g.gain.exponentialRampToValueAtTime(opt.gain, t + a);
  g.gain.exponentialRampToValueAtTime(0.0001, t + a + opt.decay);
  o.connect(g).connect(out);
  o.start(t);
  o.stop(t + a + opt.decay + 0.02);
}

/** 총소리: 총마다 다르게. distance: 듣는 사람(내 화면 중심)에서 쏜 곳까지 거리(타일) */
export function gunshot(gun: GunId, distance: number): void {
  switch (gun) {
    case 'PISTOL': {
      // 짧고 날카로운 '탁': 고역 소음 + 짧은 저음
      const v = voice(distance, 0.9, 0.2);
      if (!v) return;
      noise(v.c, v.out, v.t, { type: 'highpass', freq: 1800, gain: 0.9, decay: 0.07 });
      noise(v.c, v.out, v.t, { type: 'bandpass', freq: 900, q: 1.2, gain: 0.5, decay: 0.12 });
      tone(v.c, v.out, v.t, { type: 'triangle', freq: 220, freqEnd: 70, gain: 0.6, decay: 0.08 });
      break;
    }
    case 'SMG': {
      // 가볍고 빠른 '팟'
      const v = voice(distance, 0.55, 0.12);
      if (!v) return;
      noise(v.c, v.out, v.t, { type: 'highpass', freq: 2400, gain: 0.8, decay: 0.045 });
      noise(v.c, v.out, v.t, { type: 'bandpass', freq: 1300, q: 1.5, gain: 0.4, decay: 0.07 });
      tone(v.c, v.out, v.t, { type: 'triangle', freq: 260, freqEnd: 110, gain: 0.35, decay: 0.05 });
      break;
    }
    case 'RIFLE': {
      // 묵직한 '쾅' + 길게 울리는 꼬리
      const v = voice(distance, 1.0, 0.6);
      if (!v) return;
      noise(v.c, v.out, v.t, { type: 'highpass', freq: 1200, gain: 1.0, decay: 0.09 });
      noise(v.c, v.out, v.t, { type: 'lowpass', freq: 2200, freqEnd: 300, gain: 0.7, attack: 0.004, decay: 0.45 });
      tone(v.c, v.out, v.t, { type: 'sine', freq: 160, freqEnd: 45, gain: 0.9, decay: 0.18 });
      break;
    }
    case 'MINIGUN': {
      // 0.07초마다 쏘므로 아주 짧고 작게 '탁탁'
      const v = voice(distance, 0.35, 0.08);
      if (!v) return;
      noise(v.c, v.out, v.t, { type: 'bandpass', freq: 1800 + Math.random() * 400, q: 1.1, gain: 0.8, decay: 0.035 });
      tone(v.c, v.out, v.t, { type: 'square', freq: 180, freqEnd: 90, gain: 0.18, decay: 0.03 });
      break;
    }
    case 'BAZOOKA': {
      // 발사: 낮은 '퉁' + 바람 빠지는 소리
      const v = voice(distance, 1.0, 0.5);
      if (!v) return;
      tone(v.c, v.out, v.t, { type: 'sine', freq: 120, freqEnd: 38, gain: 1.0, decay: 0.3 });
      noise(v.c, v.out, v.t, { type: 'bandpass', freq: 600, freqEnd: 2500, q: 0.7, gain: 0.6, attack: 0.01, decay: 0.35 });
      break;
    }
  }
}

/** 좀비가 맞는 소리: 짧고 축축한 '퍽'(대역 통과 저음 소음, 높이가 조금씩 다르게) */
export function zombieHit(distance: number): void {
  const v = voice(distance, 0.55, 0.15);
  if (!v) return;
  const f = 260 + Math.random() * 140;
  noise(v.c, v.out, v.t, { type: 'bandpass', freq: f, q: 2.2, gain: 0.9, decay: 0.09 });
  tone(v.c, v.out, v.t, { type: 'sine', freq: f * 0.6, freqEnd: f * 0.3, gain: 0.35, decay: 0.07 });
}

/** 좀비가 죽는 소리: 떨리며 내려가는 신음 + 꾸르륵. type: 서버 좀비 종류 이름(탱커·부머는 더 낮게) */
export function zombieDeath(distance: number, type?: string): void {
  const v = voice(distance, 0.6, 0.6);
  if (!v) return;
  const { c, out, t } = v;
  const low = type === 'TANK' || type === 'BOOMER';
  const base = (low ? 85 : 140) * (0.9 + Math.random() * 0.25);
  const dur = 0.38 + Math.random() * 0.12;
  // 신음: 톱니파가 아래로 미끄러지며 떨린다(비브라토), 저역 통과로 목소리처럼 먹먹하게
  const o = c.createOscillator();
  o.type = 'sawtooth';
  o.frequency.setValueAtTime(base, t);
  o.frequency.exponentialRampToValueAtTime(base * 0.55, t + dur);
  const lfo = c.createOscillator();
  lfo.frequency.value = 11 + Math.random() * 5;
  const lfoGain = c.createGain();
  lfoGain.gain.value = base * 0.06;
  lfo.connect(lfoGain).connect(o.frequency);
  const lp = c.createBiquadFilter();
  lp.type = 'lowpass';
  lp.frequency.setValueAtTime(low ? 700 : 1100, t);
  lp.frequency.exponentialRampToValueAtTime(300, t + dur);
  lp.Q.value = 4;
  const g = c.createGain();
  g.gain.setValueAtTime(0.0001, t);
  g.gain.exponentialRampToValueAtTime(0.5, t + 0.03);
  g.gain.exponentialRampToValueAtTime(0.0001, t + dur);
  o.connect(lp).connect(g).connect(out);
  o.start(t);
  lfo.start(t);
  o.stop(t + dur + 0.02);
  lfo.stop(t + dur + 0.02);
  // 꾸르륵: 끝에 낮은 소음 한 번
  noise(c, out, t + dur * 0.5, { type: 'bandpass', freq: low ? 180 : 260, q: 3, gain: 0.35, decay: dur * 0.5 });
}

/** 폭발(바주카포 탄착·부머): 크고 낮은 '쿠웅' + 우르르 */
export function explosion(distance: number, scale = 1): void {
  const v = voice(distance, 1.0 * scale, 1.3);
  if (!v) return;
  tone(v.c, v.out, v.t, { type: 'sine', freq: 90, freqEnd: 28, gain: 1.0, decay: 0.6 });
  noise(v.c, v.out, v.t, { type: 'lowpass', freq: 3000, freqEnd: 120, gain: 1.0, attack: 0.004, decay: 1.1 });
  noise(v.c, v.out, v.t, { type: 'highpass', freq: 2000, gain: 0.5, decay: 0.12 });
}
