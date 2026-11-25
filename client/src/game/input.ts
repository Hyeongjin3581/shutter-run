/**
 * 키보드(WASD·방향키, 스페이스 = 점프), 마우스(조준·발사), 숫자 키(총 고르기) 입력을 모은다.
 * 서버에는 "누르고 있는 방향", 조준 각도, "방아쇠를 당기고 있는가", "점프 키를 누르고 있는가"만 보낸다. 위치·명중은 서버가 계산한다(설계 문서 4.1).
 */

const UP = new Set(['KeyW', 'ArrowUp']);
const DOWN = new Set(['KeyS', 'ArrowDown']);
const LEFT = new Set(['KeyA', 'ArrowLeft']);
const RIGHT = new Set(['KeyD', 'ArrowRight']);
const GUN_KEYS: Record<string, number> = { Digit1: 0, Digit2: 1, Digit3: 2, Digit4: 3, Digit5: 4 };
const GAME_KEYS = new Set([...UP, ...DOWN, ...LEFT, ...RIGHT, 'Space', 'KeyE']);

export interface InputState {
  mx: number;
  my: number;
}

export class InputController {
  private readonly pressed = new Set<string>();
  private mouseDown = false;
  /** 캔버스 안 마우스 위치(CSS px). 아직 움직인 적이 없으면 null */
  mouse: { x: number; y: number } | null = null;
  enabled = false;
  /** 숫자 키 1~4를 눌렀을 때(총 목록의 순서) */
  onGunKey: (index: number) => void = () => {};
  /** R 키(재장전) */
  onReload: () => void = () => {};
  /** 6 키(바리케이드 설치 모드 켜고 끄기). 1~5 총 슬롯 옆의 여섯 번째 슬롯 */
  onBuild: () => void = () => {};
  /**
   * 캔버스 클릭을 발사 대신 다른 일(바리케이드 설치)에 쓰고 싶을 때. true를 돌려주면 그 클릭은 발사로 쓰지 않는다.
   * button: 0 왼쪽, 2 오른쪽
   */
  onCanvasClick: (button: number) => boolean = () => false;

  /** 포인터 잠금(1인칭) 중에 쌓인 마우스 이동량(px). consumeLook()으로 꺼내 간다 */
  private lookX = 0;
  private lookY = 0;

  /** @param extra 같은 방식으로 클릭을 받을 다른 캔버스(1인칭 화면) */
  constructor(canvas: HTMLCanvasElement, extra: HTMLCanvasElement[] = []) {
    window.addEventListener('keydown', (e) => {
      if (isTyping(e.target)) return;
      if (e.code in GUN_KEYS && !e.repeat) this.onGunKey(GUN_KEYS[e.code]);
      if (e.code === 'KeyR' && !e.repeat && this.enabled) this.onReload();
      if (e.code === 'Digit6' && !e.repeat && this.enabled) this.onBuild();
      if (!this.enabled) return;
      if (GAME_KEYS.has(e.code)) e.preventDefault(); // 방향키·스페이스로 페이지가 스크롤되지 않게
      this.pressed.add(e.code);
    });
    window.addEventListener('keyup', (e) => this.pressed.delete(e.code));
    // 창이 포커스를 잃으면 keyup을 못 받아 키가 눌린 채로 남을 수 있어서 모두 뗀 것으로 본다.
    window.addEventListener('blur', () => {
      this.pressed.clear();
      this.mouseDown = false;
    });
    canvas.addEventListener('mousemove', (e) => {
      const rect = canvas.getBoundingClientRect();
      this.mouse = { x: e.clientX - rect.left, y: e.clientY - rect.top };
    });
    for (const el of [canvas, ...extra]) {
      el.addEventListener('mousedown', (e) => {
        e.preventDefault(); // 글자 선택·끌기 같은 브라우저 기본 동작 대신 발사만
        if (this.onCanvasClick(e.button)) return;
        if (e.button !== 0) return;
        this.mouseDown = true;
      });
      el.addEventListener('contextmenu', (e) => e.preventDefault());
    }
    window.addEventListener('mouseup', (e) => {
      if (e.button === 0) this.mouseDown = false;
    });
    // 1인칭: 마우스가 화면에 잠겨 있는 동안의 움직임을 시점 회전으로 쓴다
    document.addEventListener('mousemove', (e) => {
      if (document.pointerLockElement && extra.includes(document.pointerLockElement as HTMLCanvasElement)) {
        this.lookX += e.movementX;
        this.lookY += e.movementY;
      }
    });
  }

  /** 지난번 이후 쌓인 마우스 이동량을 돌려주고 비운다 */
  consumeLook(): { dx: number; dy: number } {
    const out = { dx: this.lookX, dy: this.lookY };
    this.lookX = 0;
    this.lookY = 0;
    return out;
  }

  /** 누르고 있던 키·버튼을 모두 뗀 것으로 본다(채팅 입력을 시작할 때 캐릭터가 계속 걸어가지 않게). */
  release(): void {
    this.pressed.clear();
    this.mouseDown = false;
  }

  /** 대각선도 속도가 같도록 방향 벡터 길이를 1로 맞춘다. */
  direction(): InputState {
    if (!this.enabled) return { mx: 0, my: 0 };
    const has = (keys: Set<string>) => [...keys].some((k) => this.pressed.has(k));
    let mx = (has(RIGHT) ? 1 : 0) - (has(LEFT) ? 1 : 0);
    let my = (has(DOWN) ? 1 : 0) - (has(UP) ? 1 : 0);
    const len = Math.hypot(mx, my);
    if (len > 0) {
      mx /= len;
      my /= len;
    }
    return { mx, my };
  }

  /** 방아쇠: 마우스 왼쪽 버튼을 누르고 있는 동안. 연사 간격은 서버가 지킨다. (스페이스는 점프) */
  firing(): boolean {
    return this.enabled && this.mouseDown;
  }

  /**
   * 상호작용: E 또는 스페이스를 누르고 있는 동안(좀비탈출의 꾹 누르는 장치). 예전 점프 키 자리를 쓴다 — 서버로는 같은 칸(j)에 실어 보낸다
   */
  jumping(): boolean {
    return this.enabled && (this.pressed.has('Space') || this.pressed.has('KeyE'));
  }
}

/** 글자를 입력하는 중인가(채팅·닉네임). 소리 크기 막대(range)는 글 입력이 아니므로 게임 키를 막지 않는다 */
function isTyping(target: EventTarget | null): boolean {
  return (target instanceof HTMLInputElement && target.type !== 'range') || target instanceof HTMLTextAreaElement;
}
