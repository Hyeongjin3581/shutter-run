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

	/**
	 * JSON 파일 형식.
	 * levels(선택): 칸마다의 층. rows와 같은 크기의 문자열들이고 '0' = 1층(땅), '1' = 2층, '2' = 3층, 's' = 계단, 'b' = 낮은 상자, 'f' = 울타리, 'd' = 문, 'B' = 큰 상자, 'l' = 사다리, 'u' = 2층 건물의 1층 안, 'w' = 3층 높이 건물의 1층 안, 'c' = 2단 상자. 없으면 모두 1층.
	 * 벽 칸의 값은 무시한다.
	 */
	record MapFile(String id, String name, String description, int w, int h, List<String> rows, List<String> levels,
			String mode, List<GameMap.Gate> gates, Integer roundSeconds, List<GameMap.Zone> zones) {

		MapFile(String id, String name, String description, int w, int h, List<String> rows, List<String> levels,
				String mode, List<GameMap.Gate> gates, Integer roundSeconds) {
			this(id, name, description, w, h, rows, levels, mode, gates, roundSeconds, null);
		}

		MapFile(String id, String name, String description, int w, int h, List<String> rows, List<String> levels,
				String mode, List<GameMap.Gate> gates) {
			this(id, name, description, w, h, rows, levels, mode, gates, null, null);
		}

		MapFile(String id, String name, String description, int w, int h, List<String> rows, List<String> levels) {
			this(id, name, description, w, h, rows, levels, null, null, null, null);
		}

		/** 설명·층 없이 만드는 테스트용 */
		MapFile(String id, String name, int w, int h, List<String> rows) {
			this(id, name, "", w, h, rows, null);
		}

		/** 층이 있는 맵을 만드는 테스트용 */
		MapFile(String id, String name, int w, int h, List<String> rows, List<String> levels) {
			this(id, name, "", w, h, rows, levels);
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
		byte[] levels = parseLevels(f, walls);

		List<GameMap.ExitZone> zones = exitZones(exits, w, h);
		String mode = f.mode() == null ? GameMap.MODE_STAGE : f.mode();
		if (!mode.equals(GameMap.MODE_STAGE) && !mode.equals(GameMap.MODE_ESCAPE)) {
			throw new InvalidMapException("unknown mode " + mode);
		}
		List<GameMap.Gate> gates = f.gates() == null ? List.of() : f.gates();
		for (GameMap.Gate g : gates) {
			// 철문 칸은 1층 빈 바닥이어야 하고(닫힌 동안만 막힌다), 발판은 맵 안이어야 한다
			if (g.w() < 1 || g.h() < 1 || g.tw() < 1 || g.th() < 1 || g.hold() < 0 || g.tx() < 0 || g.ty() < 0
					|| g.tx() + g.tw() > w || g.ty() + g.th() > h) {
				throw new InvalidMapException("bad gate " + g);
			}
			if (!g.known()) {
				throw new InvalidMapException("unknown gate kind " + g.kind());
			}
			for (int y = g.y(); y < g.y() + g.h(); y++) {
				for (int x = g.x(); x < g.x() + g.w(); x++) {
					if (x < 0 || y < 0 || x >= w || y >= h || f.rows().get(y).charAt(x) != '.'
							|| (levels == null ? 0 : levels[y * w + x]) != (GameMap.Gate.LADDER.equals(g.kind())
									? GameMap.LEVEL_LADDER : GameMap.LEVEL_GROUND)) {
						throw new InvalidMapException("gate tile must be ground floor (ladder for a ladder gate) at " + x + "," + y);
					}
				}
			}
		}
		List<GameMap.Zone> effects = f.zones() == null ? List.of() : f.zones();
		for (GameMap.Zone z : effects) {
			if (!GameMap.Zone.KINDS.contains(z.kind()) || z.w() < 1 || z.h() < 1 || z.x() < 0 || z.y() < 0 || z.x() + z.w() > w
					|| z.y() + z.h() > h) {
				throw new InvalidMapException("bad zone " + z);
			}
			if ("tele".equals(z.kind()) && (z.a() < 0 || z.b() < 0 || z.a() >= w || z.b() >= h
					|| walls[(int) z.b() * w + (int) z.a()])) {
				throw new InvalidMapException("zone target must be floor: " + z);
			}
		}
		GameMap map = new GameMap(f.id(), f.name(), f.description() == null ? "" : f.description(), w, h, f.rows(),
				walls, humans, zombies, exits, zones, levels, mode, gates,
				f.roundSeconds() == null ? Rules.ROUND_SECONDS : Math.max(30, Math.min(900, f.roundSeconds())), effects);
		// 판마다 어느 후보가 열릴지 모르므로, 모든 시작 지점에서 모든 후보에 갈 수 있어야 한다(높이는 GameMap.canMove 규칙: 0.9까지 오르고, 내려가는 것은 자유).
		for (GameMap.Tile s : humans) {
			for (GameMap.ExitZone zone : zones) {
				if (!canReach(map, s, zone)) {
					throw new InvalidMapException("exit " + zone + " unreachable from spawn " + s);
				}
			}
		}
		return map;
	}

	/**
	 * 층 줄들을 읽는다. 없으면 null(모두 1층).
	 * 줄 수·길이·글자를 확인하고, 시작 지점(S)·좀비 출현 지점(Z)·탈출구(E)는 반드시 1층('0')이어야 한다.
	 */
	private static byte[] parseLevels(MapFile f, boolean[] walls) {
		if (f.levels() == null) {
			return null;
		}
		int w = f.w();
		int h = f.h();
		if (f.levels().size() != h) {
			throw new InvalidMapException("levels row count must be h=" + h);
		}
		byte[] levels = new byte[w * h];
		for (int y = 0; y < h; y++) {
			String row = f.levels().get(y);
			if (row == null || row.length() != w) {
				throw new InvalidMapException(
						"levels row " + y + " length " + (row == null ? 0 : row.length()) + " != w=" + w);
			}
			for (int x = 0; x < w; x++) {
				char c = row.charAt(x);
				int found = GameMap.LEVEL_CHARS.indexOf(c);
				if (found < 0) {
					throw new InvalidMapException("unknown level '" + c + "' at " + x + "," + y);
				}
				byte level = (byte) found;
				if (walls[y * w + x]) {
					continue; // 벽 칸의 층은 무시한다
				}
				char tile = f.rows().get(y).charAt(x);
				if (level != GameMap.LEVEL_GROUND && tile != '.') {
					throw new InvalidMapException("'" + tile + "' must be on ground level at " + x + "," + y);
				}
				levels[y * w + x] = level;
			}
		}
		return levels;
	}

	/**
	 * E 타일을 상하좌우로 이어진 덩어리로 묶어 탈출구 후보를 만든다. 덩어리는 꽉 찬 직사각형이어야 한다
	 * (화면에서 셔터 하나로 그리고, "어느 후보가 열렸는가"를 번호 하나로 보내기 위해서).
	 */
	static List<GameMap.ExitZone> exitZones(List<GameMap.Tile> exits, int w, int h) {
		boolean[] isExit = new boolean[w * h];
		for (GameMap.Tile t : exits) {
			isExit[t.y() * w + t.x()] = true;
		}
		boolean[] seen = new boolean[w * h];
		List<GameMap.ExitZone> zones = new ArrayList<>();
		for (GameMap.Tile start : exits) {
			if (seen[start.y() * w + start.x()]) {
				continue;
			}
			int minX = start.x(), maxX = start.x(), minY = start.y(), maxY = start.y(), count = 0;
			ArrayDeque<GameMap.Tile> queue = new ArrayDeque<>();
			queue.add(start);
			seen[start.y() * w + start.x()] = true;
			while (!queue.isEmpty()) {
				GameMap.Tile t = queue.poll();
				count++;
				minX = Math.min(minX, t.x());
				maxX = Math.max(maxX, t.x());
				minY = Math.min(minY, t.y());
				maxY = Math.max(maxY, t.y());
				for (int[] d : DIRS) {
					int nx = t.x() + d[0];
					int ny = t.y() + d[1];
					if (nx >= 0 && ny >= 0 && nx < w && ny < h && isExit[ny * w + nx] && !seen[ny * w + nx]) {
						seen[ny * w + nx] = true;
						queue.add(new GameMap.Tile(nx, ny));
					}
				}
			}
			GameMap.ExitZone zone = new GameMap.ExitZone(minX, minY, maxX - minX + 1, maxY - minY + 1);
			if (zone.w() * zone.h() != count) {
				throw new InvalidMapException("exit tiles must form rectangles: " + zone);
			}
			zones.add(zone);
		}
		return zones;
	}

	private static final int[][] DIRS = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };

	/** 시작 지점에서 상하좌우로만 움직여 탈출구 후보에 갈 수 있는지(BFS). 높이는 GameMap.canMove 규칙을 따른다. */
	private static boolean canReach(GameMap map, GameMap.Tile start, GameMap.ExitZone zone) {
		// 칸마다 두 겹(아래 = 바닥·건물 안, 위 = 지붕 위)을 본다. 지붕이 없는 맵에서는 위 겹으로 갈 수 없어 예전과 같다
		int w = map.width();
		int tiles = w * map.height();
		boolean[] seen = new boolean[tiles * 2];
		ArrayDeque<Integer> queue = new ArrayDeque<>();
		queue.add(start.y() * w + start.x());
		seen[start.y() * w + start.x()] = true;
		while (!queue.isEmpty()) {
			int node = queue.poll();
			boolean up = node >= tiles;
			int tile = up ? node - tiles : node;
			int x = tile % w;
			int y = tile / w;
			if (!up && zone.contains(x, y)) {
				return true;
			}
			for (int[] d : DIRS) {
				int nx = x + d[0];
				int ny = y + d[1];
				if (map.isWall(nx, ny)) {
					continue;
				}
				for (int layer = 0; layer < 2; layer++) {
					int next = ny * w + nx + layer * tiles;
					if (!seen[next] && map.canMove(x, y, up, nx, ny, layer == 1)) {
						seen[next] = true;
						queue.add(next);
					}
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
