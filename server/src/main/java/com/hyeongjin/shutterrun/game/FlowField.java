package com.hyeongjin.shutterrun.game;

import java.util.Arrays;

/**
 * 흐름장(설계 문서 6.3). 살아 있는 인간들이 서 있는 타일을 모두 출발점으로 넣고 맵 전체에 BFS를 한 번 돌려
 * "각 타일에서 가장 가까운 인간까지 몇 걸음인가"를 구한다. 좀비는 이 값이 줄어드는 이웃 칸으로 가기만 하면 된다.
 *
 * 비용: BFS 한 번 O(타일 수). 좀비가 50마리든 500마리든 같다. 좀비마다 A*를 돌리는 방식(좀비 수에 비례)과의 차이가
 * 2주 차 측정 주제다.
 *
 * 이동은 8방향이고 대각선도 1걸음으로 센다. 대각선은 양옆 두 칸이 모두 비어 있을 때만 허용한다(벽 모서리를 뚫지 않게).
 * 벽 판정은 Solid로 받는다. 바리케이드까지 벽으로 보는 흐름장과, 고정 벽만 보는 흐름장을 같은 코드로 만든다.
 */
public final class FlowField {

	public static final int UNREACHABLE = Integer.MAX_VALUE;

	/** 8방향 (dx, dy). 앞 4개는 상하좌우, 뒤 4개는 대각선 */
	static final int[] DX = { 1, -1, 0, 0, 1, 1, -1, -1 };
	static final int[] DY = { 0, 0, 1, -1, 1, -1, 1, -1 };

	private final GameMap map;
	private final Solid solid;
	private final int[] dist;
	private final int[] queue;
	/** 지붕이 있는 맵: 칸마다 아래 겹(i)과 위 겹(tiles + i) 두 개의 값을 둔다 */
	private final boolean layered;
	private final int tiles;
	private int[] lastSources = new int[0];
	private int lastVersion = Integer.MIN_VALUE;
	private int recomputeCount;

	public FlowField(GameMap map) {
		this(map, map);
	}

	public FlowField(GameMap map, Solid solid) {
		this.map = map;
		this.solid = solid;
		this.tiles = map.width() * map.height();
		this.layered = map.hasRoofs();
		this.dist = new int[layered ? tiles * 2 : tiles];
		this.queue = new int[dist.length];
		Arrays.fill(dist, UNREACHABLE);
	}

	/**
	 * 출발 타일 목록(타일 인덱스)이나 지형 버전이 지난번과 다를 때만 다시 계산한다.
	 * 인간이 한 타일 안에서 움직이는 동안은 결과가 같으므로 재계산하지 않는다.
	 *
	 * @return 다시 계산했으면 true
	 */
	public boolean update(int[] sourceTiles) {
		return update(sourceTiles, 0);
	}

	public boolean update(int[] sourceTiles, int terrainVersion) {
		int[] sorted = sourceTiles.clone();
		Arrays.sort(sorted);
		if (Arrays.equals(sorted, lastSources) && terrainVersion == lastVersion) {
			return false;
		}
		lastSources = sorted;
		lastVersion = terrainVersion;
		compute(sorted);
		recomputeCount++;
		return true;
	}

	private void compute(int[] sources) {
		Arrays.fill(dist, UNREACHABLE);
		if (layered) {
			computeLayered(sources);
			return;
		}
		int w = map.width();
		int headIdx = 0;
		int tail = 0;
		for (int s : sources) {
			if (dist[s] != 0) {
				dist[s] = 0;
				queue[tail++] = s;
			}
		}
		while (headIdx < tail) {
			int cur = queue[headIdx++];
			int cx = cur % w;
			int cy = cur / w;
			int nd = dist[cur] + 1;
			for (int d = 0; d < 8; d++) {
				int nx = cx + DX[d];
				int ny = cy + DY[d];
				// 사람 쪽에서 퍼져 나가므로 좀비가 걷는 방향은 반대다: "이웃 칸 → 지금 칸"으로 갈 수 있어야 한다
				if (solid.isWall(nx, ny) || !canStep(nx, ny, cx, cy)) {
					continue;
				}
				int n = ny * w + nx;
				if (dist[n] == UNREACHABLE) {
					dist[n] = nd;
					queue[tail++] = n;
				}
			}
		}
	}

	/** 겹을 나눈 BFS. 출발점은 겹까지 담은 값(tile 또는 tiles + tile) */
	private void computeLayered(int[] sources) {
		int w = map.width();
		int headIdx = 0;
		int tail = 0;
		for (int s : sources) {
			if (dist[s] != 0) {
				dist[s] = 0;
				queue[tail++] = s;
			}
		}
		while (headIdx < tail) {
			int cur = queue[headIdx++];
			boolean cUp = cur >= tiles;
			int ct = cUp ? cur - tiles : cur;
			int cx = ct % w;
			int cy = ct / w;
			int nd = dist[cur] + 1;
			for (int d = 0; d < 8; d++) {
				int nx = cx + DX[d];
				int ny = cy + DY[d];
				if (solid.isWall(nx, ny)) {
					continue;
				}
				int nt = ny * w + nx;
				for (int layer = 0; layer < 2; layer++) {
					boolean nUp = layer == 1;
					if (nUp && map.roofAt(nx, ny) <= 0) {
						continue;
					}
					int n = nUp ? tiles + nt : nt;
					// 사람 쪽에서 퍼져 나가므로 "이웃 → 지금"으로 갈 수 있어야 한다
					if (dist[n] == UNREACHABLE && canStep(nx, ny, nUp, cx, cy, cUp)) {
						dist[n] = nd;
						queue[tail++] = n;
					}
				}
			}
		}
	}

	/** 겹을 나눈 한 걸음(GameMap.canMove의 여섯 값짜리). 대각선은 양옆이 벽이 아니어야 한다 */
	public boolean canStep(int cx, int cy, boolean cUp, int nx, int ny, boolean nUp) {
		if (solid.isWall(nx, ny)) {
			return false;
		}
		if (nx != cx && ny != cy && (solid.isWall(nx, cy) || solid.isWall(cx, ny))) {
			return false;
		}
		return map.canMove(cx, cy, cUp, nx, ny, nUp);
	}

	/** 겹을 나눈 거리 값. 지붕이 없는 맵에서는 up을 무시한다 */
	public int distAt(int tx, int ty, boolean up) {
		if (tx < 0 || ty < 0 || tx >= map.width() || ty >= map.height()) {
			return UNREACHABLE;
		}
		int t = ty * map.width() + tx;
		if (!layered) {
			return dist[t];
		}
		return up ? (map.roofAt(tx, ty) > 0 ? dist[tiles + t] : UNREACHABLE) : dist[t];
	}

	/** 겹을 나누는 흐름장인가 */
	public boolean layered() {
		return layered;
	}

	/**
	 * (cx, cy)에서 이웃 (nx, ny)로 한 걸음 갈 수 있는가(방향이 있다). 대각선은 양옆이 모두 비어 있어야 한다.
	 * 높이가 있는 맵에서는 0.9까지만 뛰어오를 수 있고 내려가는 것은 자유다(GameMap.canMove).
	 * 그래서 낮은 상자·계단으로는 올라가고, 2층 가장자리에서는 내려가기만 한다.
	 */
	public boolean canStep(int cx, int cy, int nx, int ny) {
		if (solid.isWall(nx, ny)) {
			return false;
		}
		if (nx != cx && ny != cy && (solid.isWall(nx, cy) || solid.isWall(cx, ny))) {
			return false;
		}
		return map.canMove(cx, cy, nx, ny);
	}

	public int distAt(int tx, int ty) {
		if (tx < 0 || ty < 0 || tx >= map.width() || ty >= map.height()) {
			return UNREACHABLE;
		}
		return dist[ty * map.width() + tx];
	}

	/** 측정용: 지금까지 다시 계산한 횟수 */
	public int recomputeCount() {
		return recomputeCount;
	}
}
