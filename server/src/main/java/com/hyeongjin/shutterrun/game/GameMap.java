package com.hyeongjin.shutterrun.game;

import java.util.List;

/**
 * 타일 맵(설계 문서 7.3). 좌표 단위는 타일이고, 타일 (tx, ty)는 [tx, tx+1) × [ty, ty+1) 영역이다.
 * 만든 뒤에는 바뀌지 않으므로(불변) 여러 방이 같은 객체를 함께 써도 안전하다.
 */
public final class GameMap implements Solid {

	public record Tile(int x, int y) {
		/** 타일 중심 좌표 */
		public double cx() {
			return x + 0.5;
		}

		public double cy() {
			return y + 0.5;
		}
	}

	/**
	 * 탈출구 후보 하나(E 타일이 모인 직사각형). 맵에 여러 개를 두고 판마다 하나를 무작위로 고른다.
	 * 셔터가 열리기 전에는 어느 것인지 알려 주지 않는다.
	 */
	public record ExitZone(int x, int y, int w, int h) {
		public boolean contains(int tx, int ty) {
			return tx >= x && tx < x + w && ty >= y && ty < y + h;
		}

		public double cx() {
			return x + w / 2.0;
		}

		public double cy() {
			return y + h / 2.0;
		}
	}

	/** 칸의 층: 1층(땅) */
	public static final int LEVEL_GROUND = 0;
	/** 칸의 층: 2층(높은 곳). 1층과는 계단으로만 오간다. */
	public static final int LEVEL_UPPER = 1;
	/** 칸의 층: 계단. 1층·2층 어느 쪽과도 이어진다. */
	public static final int LEVEL_STAIRS = 2;

	private final String id;
	private final String name;
	private final String description;
	private final int width;
	private final int height;
	private final List<String> rows;
	private final boolean[] walls;
	private final List<Tile> humanSpawns;
	private final List<Tile> zombieSpawns;
	private final List<Tile> exits;
	private final List<ExitZone> exitZones;
	/** 칸마다의 층(LEVEL_*). 벽 칸은 0. 층이 없는 맵은 모두 0 */
	private final byte[] levels;
	/** 2층이나 계단이 하나라도 있는가. 없으면 층 규칙을 모두 건너뛴다(예전 맵과 똑같이 동작). */
	private final boolean hasLevels;
	/** 클라이언트에 보내는 층 줄들('0' 1층, '1' 2층, 's' 계단). 층이 없는 맵은 null */
	private final List<String> levelRows;

	GameMap(String id, String name, String description, int width, int height, List<String> rows, boolean[] walls,
			List<Tile> humanSpawns, List<Tile> zombieSpawns, List<Tile> exits, List<ExitZone> exitZones) {
		this(id, name, description, width, height, rows, walls, humanSpawns, zombieSpawns, exits, exitZones, null);
	}

	/** levels: 칸마다의 층(LEVEL_*, 길이 width × height). null이면 모두 1층 */
	GameMap(String id, String name, String description, int width, int height, List<String> rows, boolean[] walls,
			List<Tile> humanSpawns, List<Tile> zombieSpawns, List<Tile> exits, List<ExitZone> exitZones,
			byte[] levels) {
		this.levels = new byte[width * height];
		boolean any = false;
		if (levels != null) {
			for (int i = 0; i < this.levels.length; i++) {
				if (!walls[i] && levels[i] != LEVEL_GROUND) {
					this.levels[i] = levels[i];
					any = true;
				}
			}
		}
		this.hasLevels = any;
		if (any) {
			List<String> out = new java.util.ArrayList<>(height);
			for (int y = 0; y < height; y++) {
				StringBuilder sb = new StringBuilder(width);
				for (int x = 0; x < width; x++) {
					byte l = this.levels[y * width + x];
					sb.append(l == LEVEL_UPPER ? '1' : l == LEVEL_STAIRS ? 's' : '0');
				}
				out.add(sb.toString());
			}
			this.levelRows = List.copyOf(out);
		} else {
			this.levelRows = null;
		}
		this.id = id;
		this.name = name;
		this.description = description;
		this.width = width;
		this.height = height;
		this.rows = List.copyOf(rows);
		this.walls = walls.clone();
		this.humanSpawns = List.copyOf(humanSpawns);
		this.zombieSpawns = List.copyOf(zombieSpawns);
		this.exits = List.copyOf(exits);
		this.exitZones = List.copyOf(exitZones);
	}

	/** 맵 밖은 벽으로 본다. 그래서 충돌 처리에서 경계 검사를 따로 하지 않아도 된다. */
	@Override
	public boolean isWall(int tx, int ty) {
		if (tx < 0 || ty < 0 || tx >= width || ty >= height) {
			return true;
		}
		return walls[ty * width + tx];
	}

	/** 2층이나 계단이 있는 맵인가 */
	public boolean hasLevels() {
		return hasLevels;
	}

	/** 타일의 층(LEVEL_GROUND·LEVEL_UPPER·LEVEL_STAIRS). 맵 밖과 벽은 1층으로 본다. */
	public int levelAt(int tx, int ty) {
		if (!hasLevels || tx < 0 || ty < 0 || tx >= width || ty >= height) {
			return LEVEL_GROUND;
		}
		return levels[ty * width + tx];
	}

	/** 좌표 (x, y)가 놓인 칸의 층 */
	public int levelAt(double x, double y) {
		return levelAt((int) Math.floor(x), (int) Math.floor(y));
	}

	/** 사격 층: 2층 칸에 서 있으면 2층, 그 밖(1층·계단)은 1층 */
	public int shotLevelAt(double x, double y) {
		return levelAt(x, y) == LEVEL_UPPER ? LEVEL_UPPER : LEVEL_GROUND;
	}

	/** 두 층이 서로 닿을 수 있는가: 같은 층이거나 한쪽이 계단 */
	public static boolean levelsMeet(int a, int b) {
		return a == b || a == LEVEL_STAIRS || b == LEVEL_STAIRS;
	}

	/** 두 좌표에 있는 것끼리 닿을 수 있는가(접촉 피해·줍기·소생). 층이 없는 맵은 항상 true */
	public boolean levelsMeet(double x1, double y1, double x2, double y2) {
		return !hasLevels || levelsMeet(levelAt(x1, y1), levelAt(x2, y2));
	}

	/**
	 * 이웃 칸으로 한 걸음 갈 수 있는가(층만 본다 — 벽은 따로 확인).
	 * 상하좌우는 두 칸의 층이 같거나 한쪽이 계단이어야 하고, 대각선은 네 칸(지금·목표·양옆)에 1층과 2층이 함께 있으면 안 된다.
	 */
	public boolean canPass(int ax, int ay, int bx, int by) {
		if (!hasLevels) {
			return true;
		}
		int a = levelAt(ax, ay);
		int b = levelAt(bx, by);
		if (ax == bx || ay == by) {
			return levelsMeet(a, b);
		}
		int c = levelAt(bx, ay);
		int d = levelAt(ax, by);
		boolean ground = a == LEVEL_GROUND || b == LEVEL_GROUND || c == LEVEL_GROUND || d == LEVEL_GROUND;
		boolean upper = a == LEVEL_UPPER || b == LEVEL_UPPER || c == LEVEL_UPPER || d == LEVEL_UPPER;
		return !(ground && upper);
	}

	/**
	 * mover(층 moverLevel에 서 있는 것)에게 이 칸이 층 때문에 막히는가.
	 * 1층에 있으면 2층 칸이, 2층에 있으면 1층 칸이 벽처럼 막는다. 계단 위에서는 막히지 않고, 계단 칸은 누구도 막지 않는다.
	 */
	public boolean blocksLevel(int tx, int ty, int moverLevel) {
		if (!hasLevels || moverLevel == LEVEL_STAIRS) {
			return false;
		}
		int l = levelAt(tx, ty);
		return l != LEVEL_STAIRS && l != moverLevel;
	}

	/** 클라이언트에 보내는 층 줄들. 층이 없는 맵은 null */
	public List<String> levels() {
		return levelRows;
	}

	public String id() {
		return id;
	}

	public String name() {
		return name;
	}

	public String description() {
		return description;
	}

	public int width() {
		return width;
	}

	public int height() {
		return height;
	}

	/** 클라이언트에 그대로 보내는 원본 줄들 */
	public List<String> rows() {
		return rows;
	}

	public List<Tile> humanSpawns() {
		return humanSpawns;
	}

	public List<Tile> zombieSpawns() {
		return zombieSpawns;
	}

	/** 모든 탈출구 후보의 E 타일 */
	public List<Tile> exits() {
		return exits;
	}

	public List<ExitZone> exitZones() {
		return exitZones;
	}

	/** 어느 후보든 탈출구 타일인가(바리케이드를 세우지 못하게 할 때 쓴다) */
	public boolean isExitTile(int tx, int ty) {
		for (ExitZone z : exitZones) {
			if (z.contains(tx, ty)) {
				return true;
			}
		}
		return false;
	}
}
