package com.hyeongjin.shutterrun.game;

/**
 * 맵의 바닥 높이(규칙서 docs/heights-spec.md 2장). 화면(TypeScript)의 내 캐릭터 예측과 똑같은 값을 내야 하므로
 * 계산 순서를 기준 구현(tools/heights_ref.py)과 한 줄씩 맞췄다. 숫자는 모두 타일 단위, double.
 *
 * 칸 종류와 바닥 높이: 1층(땅) 0, 2층 UPPER_H, 3층 THIRD_H, 낮은 상자·울타리 BOX_H, 문 DOOR_H, 큰 상자 BIGBOX_H,
 * 계단은 낮은 끝(low)에서 높은 끝(high)으로 기운 경사면, 사다리는 맞닿은 칸 가운데 가장 낮은 바닥.
 * 벽·맵 밖은 0으로 돌려준다(막혔는지는 벽 판정이 따로 한다).
 */
final class Heights {

	static final double UPPER_H = 1.6;
	static final double BOX_H = 0.8;
	static final double DOOR_H = 1.6;
	static final double BIGBOX_H = 2.4;
	static final double THIRD_H = 3.2;

	private static final byte WALL = 0;
	private static final byte GROUND = 1;
	private static final byte UPPER = 2;
	private static final byte STAIRS = 3;
	private static final byte BOX = 4;
	private static final byte FENCE = 5;
	private static final byte DOOR = 6;
	private static final byte BIGBOX = 7;
	private static final byte THIRD = 8;
	private static final byte LADDER = 9;
	/** 건물 안: 바닥은 1층(0)이고 그 위에 2층 바닥(지붕, 1.6)이 한 겹 더 있다 */
	private static final byte UNDER2 = 10;
	/** 건물 안: 바닥은 1층(0)이고 그 위에 3층 바닥(지붕, 3.2)이 한 겹 더 있다 */
	private static final byte UNDER3 = 11;
	/** 2단 상자(높이 1.6). 문과 높이가 같고 모양만 다르다 */
	private static final byte BOX2 = 12;

	/** 이웃을 보는 순서(규칙서 2장 3번): (1,0), (-1,0), (0,1), (0,-1) */
	private static final int[] DX = { 1, -1, 0, 0 };
	private static final int[] DY = { 0, 0, 1, -1 };

	private final int w;
	private final int h;
	private final byte[] kind;
	/** 계단 칸: 오르는 방향과 양 끝 높이. 사다리 칸은 low에 바닥 높이를 둔다 */
	private final byte[] ux;
	private final byte[] uy;
	private final double[] low;
	private final double[] high;
	/** 높이가 0이 아닌 칸이 하나라도 있는가 */
	private final boolean any;

	/** @param levels 칸마다의 층(GameMap.LEVEL_*). null이면 모두 1층 */
	Heights(int w, int h, boolean[] walls, byte[] levels) {
		this.w = w;
		this.h = h;
		int n = w * h;
		this.kind = new byte[n];
		this.ux = new byte[n];
		this.uy = new byte[n];
		this.low = new double[n];
		this.high = new double[n];
		boolean found = false;
		for (int i = 0; i < n; i++) {
			if (walls[i]) {
				kind[i] = WALL;
				continue;
			}
			int l = levels == null ? GameMap.LEVEL_GROUND : levels[i];
			kind[i] = (byte) (l + 1); // LEVEL_* 값 + 1 = 칸 종류(GROUND 1 … LADDER 9)
			found |= kind[i] != GROUND;
		}
		this.any = found;
		if (!found) {
			return;
		}
		// lift: 2층 1, 계단은 0~1 사이, 나머지 0
		double[] lift = new double[n];
		for (int i = 0; i < n; i++) {
			if (kind[i] == UPPER) {
				lift[i] = 1.0;
			}
		}
		int[] down = steps(GROUND); // 건물 안(UNDER2·UNDER3)의 바닥도 1층으로 센다
		int[] up = steps(UPPER);
		for (int i = 0; i < n; i++) {
			if (kind[i] != STAIRS) {
				continue;
			}
			int a = down[i];
			int b = up[i];
			lift[i] = a > 0 && b > 0 ? (a - 0.5) / (a + b - 1) : a > 0 ? 0.25 : b > 0 ? 0.75 : 0.5;
		}
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int i = y * w + x;
				if (kind[i] != STAIRS) {
					continue;
				}
				double v = lift[i];
				int sux = 0;
				int suy = -1;
				double hi = -1.0;
				int lux = 0;
				int luy = 1;
				double lo = 2.0;
				for (int d = 0; d < 4; d++) {
					int nx = x + DX[d];
					int ny = y + DY[d];
					if (kindAt(nx, ny) == WALL) {
						continue;
					}
					double nv = lift[ny * w + nx];
					if (nv > v && nv > hi) {
						hi = nv;
						sux = DX[d];
						suy = DY[d];
					}
					if (nv < v && nv < lo) {
						lo = nv;
						lux = DX[d];
						luy = DY[d];
					}
				}
				if (hi < 0) {
					sux = -lux;
					suy = -luy;
				}
				byte hiKind = hi >= 0 ? kindAt(x + sux, y + suy) : WALL;
				byte back = kindAt(x - sux, y - suy);
				byte loKind = lo <= 1 ? back : WALL;
				double top = (hi < 0 ? v : hiKind == STAIRS ? (v + hi) / 2 : hi) * UPPER_H;
				double lowN = back != WALL ? lift[(y - suy) * w + (x - sux)] : v;
				double bottom = (loKind == STAIRS ? (v + lowN) / 2 : loKind == WALL ? v : lowN) * UPPER_H;
				ux[i] = (byte) sux;
				uy[i] = (byte) suy;
				low[i] = bottom;
				high[i] = top;
			}
		}
		// 사다리 칸의 바닥: 상하좌우로 맞닿은 칸(벽·사다리 제외) 중심 높이의 최솟값. 없으면 0
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int i = y * w + x;
				if (kind[i] != LADDER) {
					continue;
				}
				double base = Double.POSITIVE_INFINITY;
				for (int d = 0; d < 4; d++) {
					int nx = x + DX[d];
					int ny = y + DY[d];
					byte k = kindAt(nx, ny);
					if (k == WALL || k == LADDER) {
						continue;
					}
					base = Math.min(base, floorInTile(nx, ny, nx + 0.5, ny + 0.5));
				}
				low[i] = base == Double.POSITIVE_INFINITY ? 0.0 : base;
			}
		}
	}

	/** 칸 위에 한 겹 더 있는 바닥(지붕)의 높이. 없으면 0 */
	double roofAt(int tx, int ty) {
		if (!any) {
			return 0.0;
		}
		byte k = kindAt(tx, ty);
		return k == UNDER2 ? UPPER_H : k == UNDER3 ? THIRD_H : 0.0;
	}

	/** 지붕이 있는 칸이 하나라도 있는가 */
	boolean hasRoofs() {
		for (byte k : kind) {
			if (k == UNDER2 || k == UNDER3) {
				return true;
			}
		}
		return false;
	}

	/** 사다리 칸인가 */
	boolean isLadder(int tx, int ty) {
		return any && kindAt(tx, ty) == LADDER;
	}

	/** 계단 칸 가운데 target 칸과 맞닿은 칸을 1로 두고 계단 칸끼리 퍼져 나간 걸음 수(닿지 않으면 0) */
	private int[] steps(byte target) {
		int n = w * h;
		int[] d = new int[n];
		int[] queue = new int[n];
		int tail = 0;
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int i = y * w + x;
				if (kind[i] != STAIRS) {
					continue;
				}
				for (int k = 0; k < 4; k++) {
					int nx = x + DX[k];
					int ny = y + DY[k];
					if (nx >= 0 && ny >= 0 && nx < w && ny < h && (kind[ny * w + nx] == target
							|| (target == GROUND && (kind[ny * w + nx] == UNDER2 || kind[ny * w + nx] == UNDER3)))) {
						d[i] = 1;
						queue[tail++] = i;
						break;
					}
				}
			}
		}
		for (int head = 0; head < tail; head++) {
			int cur = queue[head];
			int x = cur % w;
			int y = cur / w;
			for (int k = 0; k < 4; k++) {
				int nx = x + DX[k];
				int ny = y + DY[k];
				if (nx >= 0 && ny >= 0 && nx < w && ny < h) {
					int j = ny * w + nx;
					if (kind[j] == STAIRS && d[j] == 0) {
						d[j] = d[cur] + 1;
						queue[tail++] = j;
					}
				}
			}
		}
		return d;
	}

	private byte kindAt(int x, int y) {
		if (x < 0 || y < 0 || x >= w || y >= h) {
			return WALL;
		}
		return kind[y * w + x];
	}

	/** 높이가 있는 칸(2층·계단·낮은 상자)이 하나도 없는 맵인가. 그러면 모든 높이가 0이다. */
	boolean flat() {
		return !any;
	}

	/**
	 * 칸 (tx, ty)의 바닥 높이를 (x, y)에서 잰 값. (x, y)는 그 칸 안으로 잘라서 쓴다
	 * (칸 밖의 점을 주면 그 칸에서 가장 가까운 점의 높이가 된다). 벽·맵 밖은 0.
	 */
	double floorInTile(int tx, int ty, double x, double y) {
		if (!any) {
			return 0.0;
		}
		byte k = kindAt(tx, ty);
		if (k == WALL || k == GROUND || k == UNDER2 || k == UNDER3) {
			return 0.0;
		}
		switch (k) {
			case UPPER:
				return UPPER_H;
			case BOX:
			case FENCE:
				return BOX_H;
			case DOOR:
			case BOX2:
				return DOOR_H;
			case BIGBOX:
				return BIGBOX_H;
			case THIRD:
				return THIRD_H;
			case LADDER:
				return low[ty * w + tx];
			default:
				break;
		}
		int i = ty * w + tx;
		double fx = Math.min(1.0, Math.max(0.0, x - tx));
		double fy = Math.min(1.0, Math.max(0.0, y - ty));
		double t = ux[i] != 0 ? (ux[i] > 0 ? fx : 1 - fx) : (uy[i] > 0 ? fy : 1 - fy);
		return low[i] + (high[i] - low[i]) * t;
	}

	/** 좌표 (x, y)의 바닥 높이 */
	double floorAt(double x, double y) {
		if (!any) {
			return 0.0;
		}
		int tx = (int) Math.floor(x);
		int ty = (int) Math.floor(y);
		return floorInTile(tx, ty, x, y);
	}

	/** 칸 중심의 바닥 높이(길찾기에서 칸 사이의 높이 차를 볼 때 쓴다) */
	double center(int tx, int ty) {
		return floorInTile(tx, ty, tx + 0.5, ty + 0.5);
	}
}
