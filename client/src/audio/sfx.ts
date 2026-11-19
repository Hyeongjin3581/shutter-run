import type { GunId } from '../net/protocol';

/**
 * 효과음. 대부분 소리 파일 없이 Web Audio API로 그 자리에서 만든다(흰 소음 + 필터 + 짧은 음).
 * - 권총·기관단총·소총·MG3 총소리는 CC0 실녹음 샘플(public/assets/sfx, 출처는 그 폴더의 CREDITS.md)을 쓴다.
 *   샘플을 아직 못 불러왔거나 불러오기에 실패하면 합성음으로 대신한다.
 * - 내가 쏜 총소리는 그대로, 다른 플레이어의 총소리는 OTHER_PLAYER_GAIN(65%)로 작게 낸다.
 * - MG3는 매 발 소리를 내지 않고 쏜 사람마다 루프 하나를 돌리다가, 발사가 끊기면 총열이 감속하는 소리로 끝낸다.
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
/** 다른 플레이어가 쏜 총소리 음량 배율(내 총소리는 1) */
export const OTHER_PLAYER_GAIN = 0.65;
/** MG3: 이 시간(초) 동안 발사가 없으면 멈춘 것으로 보고 루프를 끝낸다(발사 간격 0.07초보다 넉넉히) */
const MINIGUN_HOLD = 0.16;

/** 총소리 샘플 */
type SampleId = 'pistol' | 'smg' | 'rifle' | 'minigunLoop' | 'minigunStart' | 'minigunSpindown';
const SAMPLE_FILES: Record<SampleId, string> = {
  pistol: '/assets/sfx/pistol.wav',
  smg: '/assets/sfx/smg.wav',
  rifle: '/assets/sfx/rifle.flac',
  minigunLoop: '/assets/sfx/minigun_loop.wav',
  minigunStart: '/assets/sfx/minigun_start.wav',
  minigunSpindown: '/assets/sfx/minigun_spindown.wav',
};
/** 샘플마다 기준 음량 */
const SAMPLE_GAIN: Record<SampleId, number> = {
  pistol: 0.7,
  smg: 0.55,
  rifle: 0.85,
  minigunLoop: 0.5,
  minigunStart: 0.5,
  minigunSpindown: 0.5,
};
/** 한 발씩 재생하는 총 → 샘플 */
const SHOT_SAMPLE: Partial<Record<GunId, SampleId>> = { PISTOL: 'pistol', SMG: 'smg', RIFLE: 'rifle' };
const samples: Partial<Record<SampleId, AudioBuffer>> = {};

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

/** 쏜 사람 → 음량 배율. 내 총은 1, 다른 플레이어(또는 누가 쐈는지 모를 때)는 OTHER_PLAYER_GAIN */
export function shooterGain(mine: boolean): number {
  return mine ? 1 : OTHER_PLAYER_GAIN;
}

/** 한 발마다 조금씩 다르게: 재생 속도(피치) ±5%, 음량 90~100%. rnd는 0~1 난수 */
export function shotJitter(rnd: () => number = Math.random): { rate: number; gain: number } {
  return { rate: 0.95 + rnd() * 0.1, gain: 0.9 + rnd() * 0.1 };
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
  // 소리 차단(비명 좀비): 압축기 → 먹먹하게(저역 통과) → 작게 → 전체 음량. 평소에는 그대로 통과한다
  deafLp = ctx.createBiquadFilter();
  deafLp.type = 'lowpass';
  deafLp.frequency.value = DEAF_OPEN_HZ;
  deafLp.Q.value = 0.7;
  deafGain = ctx.createGain();
  deafGain.gain.value = 1;
  comp.connect(deafLp).connect(deafGain).connect(master).connect(ctx.destination);
  (master as GainNode & { input?: AudioNode }).input = comp;
  // 흰 소음 1초짜리를 한 번 만들어 두고 계속 다시 쓴다
  noiseBuffer = ctx.createBuffer(1, ctx.sampleRate, ctx.sampleRate);
  const data = noiseBuffer.getChannelData(0);
  for (let i = 0; i < data.length; i++) data[i] = Math.random() * 2 - 1;
  loadSamples(ctx);
  return ctx;
}

/** 총소리 샘플을 미리 불러 둔다. 다 불러오기 전에는(또는 실패하면) 그 총은 합성음으로 낸다 */
function loadSamples(c: AudioContext): void {
  for (const [id, url] of Object.entries(SAMPLE_FILES) as [SampleId, string][]) {
    fetch(url)
      .then((r) => {
        if (!r.ok) throw new Error(`${r.status}`);
        return r.arrayBuffer();
      })
      .then((data) => c.decodeAudioData(data))
      .then((buf) => {
        samples[id] = buf;
      })
      .catch((err: unknown) => {
        console.warn(`효과음 ${url}을(를) 불러오지 못해 합성음을 씁니다`, err);
      });
  }
}

// ---------------------------------------------------------------- 소리 차단(비명 좀비, docs/survival-spec.md 5장)

/** 평소(막히지 않았을 때) 저역 통과 주파수 */
const DEAF_OPEN_HZ = 20000;
/** 막혔을 때: 이 주파수 위는 거의 안 들리고, 전체 음량도 줄인다 */
const DEAF_CLOSED_HZ = 380;
const DEAF_CLOSED_GAIN = 0.3;
/** 막힘이 풀릴 때 서서히 돌아오는 시간(초) */
export const DEAF_RELEASE_SECONDS = 0.8;
let deafLp: BiquadFilterNode | null = null;
let deafGain: GainNode | null = null;
/** 소리가 막힌 끝 시각(performance.now 기준 ms) */
let deafUntilMs = 0;

/**
 * 소리 막힘 정도(0 = 평소, 1 = 완전히 막힘). 막힌 동안 1, 끝난 뒤 DEAF_RELEASE_SECONDS 동안 1 → 0으로 줄어든다.
 * 화면 표시와 테스트에서 쓴다.
 */
export function deafAmount(nowMs: number, untilMs: number): number {
  if (!(untilMs > 0) || nowMs >= untilMs + DEAF_RELEASE_SECONDS * 1000) return 0;
  if (nowMs <= untilMs) return 1;
  return 1 - (nowMs - untilMs) / (DEAF_RELEASE_SECONDS * 1000);
}

/** 막힘 정도 → 저역 통과 주파수(로그 눈금으로 옮긴다: 귀는 주파수를 비율로 듣는다) */
export function deafCutoff(amount: number): number {
  const a = Math.min(1, Math.max(0, amount));
  return Math.exp(Math.log(DEAF_OPEN_HZ) + (Math.log(DEAF_CLOSED_HZ) - Math.log(DEAF_OPEN_HZ)) * a);
}

/** 막힘 정도 → 음량 배수 */
export function deafVolume(amount: number): number {
  const a = Math.min(1, Math.max(0, amount));
  return 1 + (DEAF_CLOSED_GAIN - 1) * a;
}

/**
 * 비명 좀비: seconds초 동안 모든 효과음이 먹먹하고 작게 들린다. 이미 막혀 있으면 더 늦게 끝나는 쪽으로 늘린다.
 * 끝나면 DEAF_RELEASE_SECONDS 동안 서서히 돌아온다. 소리를 깨우기 전(첫 클릭 전)이면 시각만 기억한다.
 */
export function deafen(seconds: number, nowMs = performance.now()): void {
  if (!(seconds > 0)) return;
  deafUntilMs = Math.max(deafUntilMs, nowMs + seconds * 1000);
  const c = ctx;
  if (!c || !deafLp || !deafGain) return;
  const t = c.currentTime;
  const end = t + (deafUntilMs - nowMs) / 1000;
  for (const p of [deafLp.frequency, deafGain.gain]) {
    p.cancelScheduledValues(t);
    p.setValueAtTime(p.value, t);
  }
  // 막힘: 0.08초 만에 먹먹해지고, 끝나면 천천히 돌아온다
  deafLp.frequency.setTargetAtTime(DEAF_CLOSED_HZ, t, 0.03);
  deafGain.gain.setTargetAtTime(DEAF_CLOSED_GAIN, t, 0.03);
  deafLp.frequency.setTargetAtTime(DEAF_OPEN_HZ, end, DEAF_RELEASE_SECONDS / 4);
  deafGain.gain.setTargetAtTime(1, end, DEAF_RELEASE_SECONDS / 4);
  // 귀가 울리는 소리(막히기 직전에 한 번, 필터를 거치지 않고 바로 들린다)
  if (!muted && master) {
    const o = c.createOscillator();
    o.type = 'sine';
    o.frequency.value = 3400;
    const g = c.createGain();
    g.gain.setValueAtTime(0.0001, t);
    g.gain.exponentialRampToValueAtTime(0.05, t + 0.05);
    g.gain.exponentialRampToValueAtTime(0.0001, t + Math.min(2.5, seconds));
    o.connect(g).connect(master);
    o.start(t);
    o.stop(t + Math.min(2.5, seconds) + 0.05);
  }
}

/** 지금 소리가 막혀 있으면 남은 초(아니면 0) */
export function deafRemaining(nowMs = performance.now()): number {
  return Math.max(0, (deafUntilMs - nowMs) / 1000);
}

/** 판이 끝나거나 대기실로 돌아가면 막힘을 바로 푼다 */
export function clearDeaf(): void {
  deafUntilMs = 0;
  const c = ctx;
  if (!c || !deafLp || !deafGain) return;
  const t = c.currentTime;
  for (const p of [deafLp.frequency, deafGain.gain]) p.cancelScheduledValues(t);
  deafLp.frequency.setTargetAtTime(DEAF_OPEN_HZ, t, 0.05);
  deafGain.gain.setTargetAtTime(1, t, 0.05);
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

/** 샘플 하나를 voice() 출력으로 재생한다(거리 감쇠·저역 통과·동시 소리 수 제한을 그대로 거친다). 못 내면 false */
function playSample(id: SampleId, distance: number, k: number, jitter = true): boolean {
  const buf = samples[id];
  if (!buf) return false;
  const j = jitter ? shotJitter() : { rate: 1, gain: 1 };
  const v = voice(distance, SAMPLE_GAIN[id] * k * j.gain, buf.duration / j.rate);
  if (!v) return true; // 꺼 둠·너무 멂·동시 소리 수 초과 — 합성음으로 대신하지도 않는다
  const src = v.c.createBufferSource();
  src.buffer = buf;
  src.playbackRate.value = j.rate;
  src.connect(v.out);
  src.start(v.t);
  return true;
}

/** 쏜 사람마다 돌고 있는 MG3 루프 */
interface MinigunLoop {
  src: AudioBufferSourceNode;
  out: GainNode;
  lp: BiquadFilterNode;
  distance: number;
  k: number;
  timer: number;
}
const minigunLoops = new Map<number | 'unknown', MinigunLoop>();

/** MG3 루프를 끝낸다: 루프를 짧게 줄이고 총열이 감속하는 소리를 낸다 */
function stopMinigun(key: number | 'unknown'): void {
  const loop = minigunLoops.get(key);
  if (!loop) return;
  minigunLoops.delete(key);
  window.clearTimeout(loop.timer);
  voices--;
  const c = loop.src.context;
  loop.out.gain.cancelScheduledValues(c.currentTime);
  loop.out.gain.setTargetAtTime(0, c.currentTime, 0.03);
  loop.src.stop(c.currentTime + 0.2);
  playSample('minigunSpindown', loop.distance, loop.k, false);
}

/**
 * MG3 한 발: 쏜 사람의 루프가 없으면 시작 펀치 + 루프를 켜고, 있으면 거리 음량·필터만 맞추고 정지 타이머를 늘린다.
 * 루프 샘플을 아직 못 불러왔으면 false(합성음으로 대신).
 */
function minigunShot(distance: number, k: number, key: number | 'unknown'): boolean {
  const loopBuf = samples.minigunLoop;
  if (!loopBuf) return false;
  const c = audio();
  const input = bus();
  const playing = minigunLoops.get(key);
  if (muted || !c || !input || c.state !== 'running') {
    if (playing) stopMinigun(key);
    return true;
  }
  const g = distanceGain(distance) * SAMPLE_GAIN.minigunLoop * k;
  const restart = () => window.setTimeout(() => stopMinigun(key), MINIGUN_HOLD * 1000);
  if (playing) {
    playing.out.gain.setTargetAtTime(g, c.currentTime, 0.03);
    playing.lp.frequency.setTargetAtTime(distanceCutoff(distance), c.currentTime, 0.03);
    playing.distance = distance;
    playing.k = k;
    window.clearTimeout(playing.timer);
    playing.timer = restart();
    return true;
  }
  if (g <= 0.005 || voices >= MAX_VOICES) return true;
  voices++; // 루프 하나를 동시 소리 1개로 센다(stopMinigun에서 뺀다)
  const out = c.createGain();
  out.gain.setValueAtTime(0.0001, c.currentTime);
  out.gain.exponentialRampToValueAtTime(g, c.currentTime + 0.015);
  const lp = c.createBiquadFilter();
  lp.type = 'lowpass';
  lp.frequency.value = distanceCutoff(distance);
  out.connect(lp).connect(input);
  const src = c.createBufferSource();
  src.buffer = loopBuf;
  src.loop = true;
  src.connect(out);
  src.start(c.currentTime);
  minigunLoops.set(key, { src, out, lp, distance, k, timer: restart() });
  playSample('minigunStart', distance, k);
  return true;
}

/**
 * 총소리: 총마다 다르게. distance: 듣는 사람(내 화면 중심)에서 쏜 곳까지 거리(타일).
 * opts.mine: 내가 쏜 총인지(아니면 OTHER_PLAYER_GAIN만큼 작게). opts.shooter: 쏜 플레이어 id(MG3 루프를 사람마다 따로 돌린다)
 */
export function gunshot(gun: GunId, distance: number, opts: { mine: boolean; shooter?: number } = { mine: false }): void {
  const k = shooterGain(opts.mine);
  if (gun === 'MINIGUN') {
    if (minigunShot(distance, k, opts.shooter ?? 'unknown')) return;
  } else {
    const id = SHOT_SAMPLE[gun];
    if (id && playSample(id, distance, k)) return;
  }
  synthGunshot(gun, distance, k);
}

/** 합성 총소리(샘플이 없을 때, 바주카포는 늘). k: 쏜 사람에 따른 음량 배율 */
function synthGunshot(gun: GunId, distance: number, k: number): void {
  switch (gun) {
    case 'PISTOL': {
      // 짧고 날카로운 '탁': 고역 소음 + 짧은 저음
      const v = voice(distance, 0.9 * k, 0.2);
      if (!v) return;
      noise(v.c, v.out, v.t, { type: 'highpass', freq: 1800, gain: 0.9, decay: 0.07 });
      noise(v.c, v.out, v.t, { type: 'bandpass', freq: 900, q: 1.2, gain: 0.5, decay: 0.12 });
      tone(v.c, v.out, v.t, { type: 'triangle', freq: 220, freqEnd: 70, gain: 0.6, decay: 0.08 });
      break;
    }
    case 'SMG': {
      // 가볍고 빠른 '팟'
      const v = voice(distance, 0.55 * k, 0.12);
      if (!v) return;
      noise(v.c, v.out, v.t, { type: 'highpass', freq: 2400, gain: 0.8, decay: 0.045 });
      noise(v.c, v.out, v.t, { type: 'bandpass', freq: 1300, q: 1.5, gain: 0.4, decay: 0.07 });
      tone(v.c, v.out, v.t, { type: 'triangle', freq: 260, freqEnd: 110, gain: 0.35, decay: 0.05 });
      break;
    }
    case 'RIFLE': {
      // 묵직한 '쾅' + 길게 울리는 꼬리
      const v = voice(distance, 1.0 * k, 0.6);
      if (!v) return;
      noise(v.c, v.out, v.t, { type: 'highpass', freq: 1200, gain: 1.0, decay: 0.09 });
      noise(v.c, v.out, v.t, { type: 'lowpass', freq: 2200, freqEnd: 300, gain: 0.7, attack: 0.004, decay: 0.45 });
      tone(v.c, v.out, v.t, { type: 'sine', freq: 160, freqEnd: 45, gain: 0.9, decay: 0.18 });
      break;
    }
    case 'MINIGUN': {
      // 0.07초마다 쏘므로 아주 짧고 작게 '탁탁'
      const v = voice(distance, 0.35 * k, 0.08);
      if (!v) return;
      noise(v.c, v.out, v.t, { type: 'bandpass', freq: 1800 + Math.random() * 400, q: 1.1, gain: 0.8, decay: 0.035 });
      tone(v.c, v.out, v.t, { type: 'square', freq: 180, freqEnd: 90, gain: 0.18, decay: 0.03 });
      break;
    }
    case 'BAZOOKA': {
      // 발사: 낮은 '퉁' + 바람 빠지는 소리
      const v = voice(distance, 1.0 * k, 0.5);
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

/** 산성액이 생기는 소리(부머가 쓰러진 자리): 쏟아지는 '촤악' + 지글지글 끓는 소리 + 거품 몇 개 */
export function acidSplash(distance: number): void {
  const v = voice(distance, 0.7, 1.1);
  if (!v) return;
  const { c, out, t } = v;
  noise(c, out, t, { type: 'lowpass', freq: 1800, freqEnd: 400, gain: 0.8, attack: 0.01, decay: 0.35 });
  noise(c, out, t + 0.05, { type: 'highpass', freq: 3500, gain: 0.22, attack: 0.08, decay: 0.9 });
  for (let i = 0; i < 4; i++) {
    const f = 300 + Math.random() * 500;
    tone(c, out, t + 0.1 + i * 0.13 + Math.random() * 0.05, { type: 'sine', freq: f, freqEnd: f * 1.8, gain: 0.12, decay: 0.06 });
  }
}

/** 폭발(바주카포 탄착·부머): 크고 낮은 '쿠웅' + 우르르 */
export function explosion(distance: number, scale = 1): void {
  const v = voice(distance, 1.0 * scale, 1.3);
  if (!v) return;
  tone(v.c, v.out, v.t, { type: 'sine', freq: 90, freqEnd: 28, gain: 1.0, decay: 0.6 });
  noise(v.c, v.out, v.t, { type: 'lowpass', freq: 3000, freqEnd: 120, gain: 1.0, attack: 0.004, decay: 1.1 });
  noise(v.c, v.out, v.t, { type: 'highpass', freq: 2000, gain: 0.5, decay: 0.12 });
}
