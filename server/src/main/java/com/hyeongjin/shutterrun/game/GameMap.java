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

	GameMap(String id, String name, String description, int width, int height, List<String> rows, boolean[] walls,
			List<Tile> humanSpawns, List<Tile> zombieSpawns, List<Tile> exits, List<ExitZone> exitZones) {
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
