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
	/** 칸의 층: 2층(높은 곳, 높이 1.6). 계단이나 낮은 상자를 밟고 올라간다. */
	public static final int LEVEL_UPPER = 1;
	/** 칸의 층: 계단. 낮은 끝에서 높은 끝으로 기운 경사면 */
	public static final int LEVEL_STAIRS = 2;
	/** 칸의 층: 낮은 상자(높이 0.8). 뛰어서 올라설 수 있고, 상자를 밟고 2층으로 뛰어오를 수 있다. */
	public static final int LEVEL_BOX = 3;

	/** 2층 바닥 높이, 낮은 상자 높이(타일) */
	public static final double UPPER_HEIGHT = Heights.UPPER_H;
	public static final double BOX_HEIGHT = Heights.BOX_H;
	/** 길찾기: 한 칸을 옮겨 가며 뛰어오를 수 있는 높이(점프 정점 약 0.96보다 조금 낮게) */
	public static final double CLIMB_MAX = 0.9;
	/** 길찾기: 대각선으로 갈 수 있는 네 칸의 높이 차 */
	public static final double DIAGONAL_FLAT = 0.6;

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
	/** 2층·계단·낮은 상자가 하나라도 있는가. 없으면 모든 바닥 높이가 0이다(예전 맵과 똑같이 동작). */
	private final boolean hasLevels;
	/** 클라이언트에 보내는 층 줄들('0' 1층, '1' 2층, 's' 계단, 'b' 낮은 상자). 층이 없는 맵은 null */
	private final List<String> levelRows;
	/** 바닥 높이 계산(규칙서 2장) */
	private final Heights heights;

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
					sb.append(l == LEVEL_UPPER ? '1' : l == LEVEL_STAIRS ? 's' : l == LEVEL_BOX ? 'b' : '0');
				}
				out.add(sb.toString());
			}
			this.levelRows = List.copyOf(out);
		} else {
			this.levelRows = null;
		}
		this.heights = new Heights(width, height, walls, this.levels);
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

	/** 2층·계단·낮은 상자가 있는 맵인가 */
	public boolean hasLevels() {
		return hasLevels;
	}

	/** 타일의 층(LEVEL_GROUND·LEVEL_UPPER·LEVEL_STAIRS·LEVEL_BOX). 맵 밖과 벽은 1층으로 본다. */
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

	/** 좌표 (x, y)의 바닥 높이(규칙서 2장). 1층 0, 2층 1.6, 낮은 상자 0.8, 계단은 경사면. 벽·맵 밖은 0 */
	public double floorAt(double x, double y) {
		return heights.floorAt(x, y);
	}

	/** 칸 (tx, ty)의 바닥 높이를 (x, y)에서 잰 값. (x, y)가 칸 밖이면 그 칸에서 가장 가까운 점의 높이 */
	public double floorInTile(int tx, int ty, double x, double y) {
		return heights.floorInTile(tx, ty, x, y);
	}

	/** 칸 중심의 바닥 높이 */
	public double tileFloor(int tx, int ty) {
		return heights.center(tx, ty);
	}

	/**
	 * 칸 A(ax, ay)에서 이웃 칸 B(bx, by)로 걸어서(필요하면 뛰어서) 갈 수 있는가 — 높이만 본다(벽은 따로 확인).
	 * 상하좌우: 오르는 높이(B 중심 - A 중심)가 CLIMB_MAX 이하. 내려가는 쪽은 높이 차와 상관없이 갈 수 있다(난간은 뛰어넘는다).
	 * 대각선: 네 칸(지금·목표·양옆)의 중심 높이 차가 DIAGONAL_FLAT 이하일 때만(턱 모서리를 비스듬히 넘지 않게).
	 * 방향이 있는 규칙이다: 낮은 상자 위로는 올라가지만 2층에서 1층으로는 내려가기만 한다.
	 */
	public boolean canMove(int ax, int ay, int bx, int by) {
		if (!hasLevels) {
			return true;
		}
		double a = heights.center(ax, ay);
		double b = heights.center(bx, by);
		if (ax == bx || ay == by) {
			return b - a <= CLIMB_MAX;
		}
		double c = heights.center(bx, ay);
		double d = heights.center(ax, by);
		double max = Math.max(Math.max(a, b), Math.max(c, d));
		double min = Math.min(Math.min(a, b), Math.min(c, d));
		return max - min <= DIAGONAL_FLAT;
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
