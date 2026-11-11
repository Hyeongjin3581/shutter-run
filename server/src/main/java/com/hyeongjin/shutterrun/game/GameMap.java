package com.hyeongjin.shutterrun.game;

import java.util.List;

/**
 * 타일 맵(설계 문서 7.3). 좌표 단위는 타일이고, 타일 (tx, ty)는 [tx, tx+1) × [ty, ty+1) 영역이다.
 * 만든 뒤에는 바뀌지 않으므로(불변) 여러 방이 같은 객체를 함께 써도 안전하다.
 */
public final class GameMap {

	public record Tile(int x, int y) {
		/** 타일 중심 좌표 */
		public double cx() {
			return x + 0.5;
		}

		public double cy() {
			return y + 0.5;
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

	GameMap(String id, String name, String description, int width, int height, List<String> rows, boolean[] walls,
			List<Tile> humanSpawns, List<Tile> zombieSpawns, List<Tile> exits) {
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
	}

	/** 맵 밖은 벽으로 본다. 그래서 충돌 처리에서 경계 검사를 따로 하지 않아도 된다. */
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

	public List<Tile> exits() {
		return exits;
	}
}
