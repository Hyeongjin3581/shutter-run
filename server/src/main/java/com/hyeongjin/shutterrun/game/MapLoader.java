package com.hyeongjin.shutterrun.game;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.json.JsonMapper;

/**
 * 맵 JSON을 읽고 검증한다(설계 문서 7.3).
 * 검증에 실패하면 예외를 던져서 서버가 뜨지 않게 한다. 잘못된 맵이 배포돼 게임 중에 문제가 생기는 것보다
 * 배포 단계(헬스 체크 실패)에서 막히는 편이 낫다.
 */
public final class MapLoader {

	/** JSON 파일 형식 */
	record MapFile(String id, String name, String description, int w, int h, List<String> rows) {

		/** 설명 없이 만드는 테스트용 */
		MapFile(String id, String name, int w, int h, List<String> rows) {
			this(id, name, "", w, h, rows);
		}
	}

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	private MapLoader() {
	}

	public static GameMap loadResource(String path) {
		try (InputStream in = MapLoader.class.getClassLoader().getResourceAsStream(path)) {
			if (in == null) {
				throw new InvalidMapException("map resource not found: " + path);
			}
			return parse(MAPPER.readValue(in, MapFile.class));
		} catch (IOException e) {
			throw new InvalidMapException("cannot read map " + path + ": " + e.getMessage());
		}
	}

	static GameMap parse(MapFile f) {
		if (f.rows() == null || f.rows().size() != f.h()) {
			throw new InvalidMapException("row count must be h=" + f.h());
		}
		int w = f.w();
		int h = f.h();
		boolean[] walls = new boolean[w * h];
		List<GameMap.Tile> humans = new ArrayList<>();
		List<GameMap.Tile> zombies = new ArrayList<>();
		List<GameMap.Tile> exits = new ArrayList<>();

		for (int y = 0; y < h; y++) {
			String row = f.rows().get(y);
			if (row.length() != w) {
				throw new InvalidMapException("row " + y + " length " + row.length() + " != w=" + w);
			}
			for (int x = 0; x < w; x++) {
				char c = row.charAt(x);
				switch (c) {
					case '#' -> walls[y * w + x] = true;
					case '.' -> { }
					case 'S' -> humans.add(new GameMap.Tile(x, y));
					case 'Z' -> zombies.add(new GameMap.Tile(x, y));
					case 'E' -> exits.add(new GameMap.Tile(x, y));
					default -> throw new InvalidMapException("unknown tile '" + c + "' at " + x + "," + y);
				}
				boolean border = x == 0 || y == 0 || x == w - 1 || y == h - 1;
				if (border && c != '#') {
					throw new InvalidMapException("border must be wall at " + x + "," + y);
				}
			}
		}
		if (humans.isEmpty() || zombies.isEmpty() || exits.isEmpty()) {
			throw new InvalidMapException("map needs at least one S, Z and E");
		}

		GameMap map = new GameMap(f.id(), f.name(), f.description() == null ? "" : f.description(), w, h, f.rows(),
				walls, humans, zombies, exits);
		for (GameMap.Tile s : humans) {
			if (!canReachExit(map, s)) {
				throw new InvalidMapException("exit unreachable from spawn " + s);
			}
		}
		return map;
	}

	/** 시작 지점에서 상하좌우로만 움직여 탈출 지점에 갈 수 있는지(BFS) */
	private static boolean canReachExit(GameMap map, GameMap.Tile start) {
		boolean[] seen = new boolean[map.width() * map.height()];
		ArrayDeque<GameMap.Tile> queue = new ArrayDeque<>();
		queue.add(start);
		seen[start.y() * map.width() + start.x()] = true;
		int[][] dirs = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
		while (!queue.isEmpty()) {
			GameMap.Tile t = queue.poll();
			if (map.exits().contains(t)) {
				return true;
			}
			for (int[] d : dirs) {
				int nx = t.x() + d[0];
				int ny = t.y() + d[1];
				if (!map.isWall(nx, ny) && !seen[ny * map.width() + nx]) {
					seen[ny * map.width() + nx] = true;
					queue.add(new GameMap.Tile(nx, ny));
				}
			}
		}
		return false;
	}

	public static class InvalidMapException extends RuntimeException {
		public InvalidMapException(String message) {
			super(message);
		}
	}
}
