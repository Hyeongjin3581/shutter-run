/**
 * 1인칭 화면 아래에 보이는 내 총(임시 그림). 화면 오른쪽 아래에서 가운데 위쪽을 향해 뻗은 모습을 코드로 그린다.
 * 1인칭용 총 그림(public/assets/art/fp/gun_pistol.png 등, 오른쪽 아래에 놓일 그림)이 있으면 그것을 대신 쓴다.
 */

const cache = new Map<string, HTMLImageElement | null>();

function gunImage(gun: string, onLoad: () => void): HTMLImageElement | null {
  if (cache.has(gun)) return cache.get(gun) ?? null;
  cache.set(gun, null);
  const img = new Image();
  img.onload = () => {
    cache.set(gun, img);
    onLoad();
  };
  img.src = `/assets/art/fp/gun_${gun.toLowerCase()}.png`;
  return null;
}

/** 총마다 굵기·길이·색이 다른 임시 모양 */
const SHAPES: Record<string, { w: number; len: number; body: string; trim?: string; scope?: boolean; barrels?: number }> = {
  PISTOL: { w: 46, len: 150, body: '#2c2f34' },
  SMG: { w: 58, len: 210, body: '#3a3f47' },
  RIFLE: { w: 54, len: 300, body: '#15171b', trim: '#d6aa3a', scope: true },
  MINIGUN: { w: 110, len: 250, body: '#5d636c', barrels: 3 },
  BAZOOKA: { w: 120, len: 280, body: '#4b5a3c', trim: '#c9772e' },
};

/**
 * @param canvas 520×360 캔버스(화면 오른쪽 아래에 놓인다)
 * @param recoil 방금 쏜 정도(0~1): 총이 뒤(아래)로 튕긴다
 * @param sway 걸음에 따른 좌우 흔들림(-1~1)
 */
export function drawFpGun(canvas: HTMLCanvasElement, gun: string, recoil: number, sway: number, redraw: () => void): void {
  const g = canvas.getContext('2d')!;
  const W = canvas.width;
  const H = canvas.height;
  g.clearRect(0, 0, W, H);
  const kick = recoil * 22;
  const img = gunImage(gun, redraw);
  if (img) {
    const k = Math.min(W / img.width, H / img.height);
    g.drawImage(img, W - img.width * k + sway * 6, H - img.height * k + kick, img.width * k, img.height * k);
    return;
  }
  const s = SHAPES[gun] ?? SHAPES.PISTOL;
  g.save();
  // 손잡이는 오른쪽 아래, 총구는 화면 가운데 위쪽을 향한다
  g.translate(W * 0.62 + sway * 6, H + 70 + kick);
  g.rotate(-0.3);
  g.scale(1.9, 1.9);
  g.lineJoin = 'round';
  g.strokeStyle = '#08090b';
  g.lineWidth = 5;
  // 팔(소매)
  g.fillStyle = '#3b3f4a';
  g.beginPath();
  g.roundRect(-s.w * 0.75, -40, s.w * 1.5, 190, 22);
  g.fill();
  g.stroke();
  // 몸통: 앞으로 갈수록 좁아 보이게(원근)
  const body = (x0: number, x1: number, y0: number, y1: number, color: string) => {
    g.fillStyle = color;
    g.beginPath();
    g.moveTo(-x0, y0);
    g.lineTo(x0, y0);
    g.lineTo(x1, y1);
    g.lineTo(-x1, y1);
    g.closePath();
    g.fill();
    g.stroke();
  };
  body(s.w / 2, s.w * 0.36, -30, -30 - s.len * 0.55, s.body);
  if (s.barrels) {
    for (const dx of [-0.24, 0, 0.24]) {
      g.fillStyle = '#23262b';
      g.beginPath();
      g.roundRect(s.w * dx - 9, -30 - s.len, 18, s.len * 0.5, 4);
      g.fill();
      g.stroke();
    }
  } else {
    body(s.w * 0.2, s.w * 0.13, -30 - s.len * 0.55, -30 - s.len, '#1b1d21');
  }
  if (s.trim) {
    g.fillStyle = s.trim;
    g.fillRect(-s.w * 0.36, -34 - s.len * 0.55, s.w * 0.72, 8);
    g.fillRect(-s.w / 2 + 4, -48, s.w - 8, 7);
  }
  if (s.scope) {
    g.fillStyle = '#0c0d10';
    g.beginPath();
    g.roundRect(-15, -30 - s.len * 0.5, 30, s.len * 0.36, 10);
    g.fill();
    g.stroke();
    g.fillStyle = '#74bdf2';
    g.beginPath();
    g.ellipse(0, -30 - s.len * 0.16, 9, 5, 0, 0, Math.PI * 2);
    g.fill();
  }
  // 가늠쇠
  g.fillStyle = '#0b0c0e';
  g.fillRect(-4, -44 - s.len * 0.55, 8, 14);
  g.restore();
}
