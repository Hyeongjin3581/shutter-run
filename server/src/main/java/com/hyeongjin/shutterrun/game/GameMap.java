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

	/**
	 * 좀비탈출 모드의 철문. (x, y, w, h) 칸이 닫혀 있는 동안 벽처럼 막고, 사람이 발판 (tx, ty, tw, th)을 밟으면
	 * hold초 뒤에 열린다(그동안 좀비를 막아 내며 버틴다).
	 * kind(없으면 hold): hold = 닫혀 있다가 발판을 밟고 hold초 버티면 열리는 철문,
	 * shut = 열려 있다가 발판을 밟으면 hold초 동안 닫히는 셔터(뒤따라오는 좀비를 막는다),
	 * collapse = 발판을 밟고 hold초 뒤에 무너져 끝까지 막히는 다리(좀비는 먼 길로 돌아와야 한다),
	 * break = collapse와 같지만 부서지는 상자 더미 앞(그림만 다르다),
	 * ladder = hold와 같지만 사다리 칸 위에 놓는다(hold초 뒤에 사다리가 내려온다),
	 * cycle = 발판 없이 hold초마다 열렸다 닫혔다 하는 문(문 번호가 홀수면 반 박자 어긋난다).
	 */
	public record Gate(int x, int y, int w, int h, int tx, int ty, int tw, int th, double hold, String kind, Boolean opt) {

		public static final String HOLD = "hold";
		public static final String SHUT = "shut";
		public static final String COLLAPSE = "collapse";
		public static final String BREAK = "break";
		public static final String LADDER = "ladder";
		public static final String CYCLE = "cycle";
		/** 시작 철창: 발판 없이 판이 시작되고 hold초 뒤에 저절로 열린다 */
		public static final String START = "start";
		/**
		 * 꾹 누르는 장치(최종 셔터·권양기 등): 발판 위에서 상호작용 키를 누르고 있는 동안만 진행이 쌓이고 hold초가 차면 열린다.
		 * 손을 놓았을 때: crank = 진행 유지, winch = 천천히 되감김(절반 속도), latch = 처음부터 다시.
		 * 누르던 사람이 쓰러지면 손을 놓은 것과 같고, 다른 사람이 이어서 누를 수 있다.
		 */
		public static final String CRANK = "crank";
		public static final String WINCH = "winch";
		public static final String LATCH = "latch";

		public Gate(int x, int y, int w, int h, int tx, int ty, int tw, int th, double hold) {
			this(x, y, w, h, tx, ty, tw, th, hold, HOLD, null);
		}

		/** opt = 고르는 길의 장치(지름길·우회로). 꼭 밟아야 하는 것이 아니므로 화면의 유도 화살표가 가리키지 않는다 */
		public Gate(int x, int y, int w, int h, int tx, int ty, int tw, int th, double hold, String kind) {
			this(x, y, w, h, tx, ty, tw, th, hold, kind, null);
		}

		public Gate {
			kind = kind == null ? HOLD : kind;
		}

		public boolean isHold() {
			return HOLD.equals(kind);
		}

		/** 닫힌 채로 시작해 시간이 지나면 열리는 것(철문, 내려오는 사다리) */
		public boolean opens() {
			return HOLD.equals(kind) || LADDER.equals(kind) || START.equals(kind) || cranks();
		}

		/** 상호작용 키를 꾹 눌러 여는 장치인가 */
		public boolean cranks() {
			return CRANK.equals(kind) || WINCH.equals(kind) || LATCH.equals(kind);
		}

		/** 열린 채로 시작해 시간이 지나면 끝까지 막히는 것(다리, 부서지는 상자) */
		public boolean falls() {
			return COLLAPSE.equals(kind) || BREAK.equals(kind);
		}

		public boolean cycles() {
			return CYCLE.equals(kind);
		}

		public boolean known() {
			return opens() || falls() || cycles() || SHUT.equals(kind);
		}

		public boolean covers(int px, int py) {
			return px >= x && px < x + w && py >= y && py < y + h;
		}

		public boolean triggers(int px, int py) {
			return px >= tx && px < tx + tw && py >= ty && py < ty + th;
		}
	}

	/**
	 * 좀비탈출 모드의 구역 효과(규칙서 docs/escape-spec.md 4장). (x, y, w, h) 칸에 발을 딛고 있을 때(높이 0.5 미만) 걸린다.
	 * kind: mud(모두 느려진다) · wire(좀비가 크게 느려진다) · boost(사람이 빨라진다) · steam(a초마다 켜졌다 꺼지며 켜진 동안 1초마다 피해 b)
	 * · gas(늘 켜져 있고 1초마다 피해 b) · trap(밟으면 반지름 a 안의 좀비가 b초 멈춘다, 15초에 한 번) · ammo(한 사람에 한 번 탄을 채운다)
	 * · heal(한 사람에 한 번 체력 +34) · tele(밟으면 칸 (a, b)로 옮겨진다 — 집라인·도약대)
	 * · rail(난간: 이 칸의 지붕 위(다리)에 서 있는 동안은 더 낮은 곳으로 걸어 나가거나 뛰어내릴 수 없다. 다리 끝의 같은 높이 칸으로만 나간다)
	 */
	public record Zone(int x, int y, int w, int h, String kind, double a, double b) {
		public static final java.util.Set<String> KINDS = java.util.Set.of("mud", "wire", "boost", "steam", "gas", "trap", "ammo",
				"heal", "tele", "rail");

		public boolean contains(double px, double py) {
			return px >= x && px < x + w && py >= y && py < y + h;
		}

		public double cx() {
			return x + w / 2.0;
		}

		public double cy() {
			return y + h / 2.0;
		}
	}

	/** 맵의 모드: 웨이브 + 탈출 셔터(기본) */
	public static final String MODE_STAGE = "stage";
	/** 맵의 모드: 좀비탈출(규칙서 docs/escape-spec.md) */
	public static final String MODE_ESCAPE = "escape";

	/** 칸의 층: 1층(땅) */
	public static final int LEVEL_GROUND = 0;
	/** 칸의 층: 2층(높은 곳, 높이 1.6). 계단이나 낮은 상자를 밟고 올라간다. */
	public static final int LEVEL_UPPER = 1;
	/** 칸의 층: 계단. 낮은 끝에서 높은 끝으로 기운 경사면 */
	public static final int LEVEL_STAIRS = 2;
	/** 칸의 층: 낮은 상자(높이 0.8). 뛰어서 올라설 수 있고, 상자를 밟고 2층으로 뛰어오를 수 있다. */
	public static final int LEVEL_BOX = 3;
	/** 칸의 층: 울타리(높이 0.8). 낮은 상자와 같은 높이이고 모양만 다르다. */
	public static final int LEVEL_FENCE = 4;
	/** 칸의 층: 문(높이 1.6, 2층 바닥과 같은 높이의 구조물). 낮은 상자·울타리를 밟고 뛰어오른다. */
	public static final int LEVEL_DOOR = 5;
	/** 칸의 층: 큰 상자(높이 2.4). 2층·문 위에서 뛰어오르고, 여기서 3층으로 뛰어오른다. */
	public static final int LEVEL_BIGBOX = 6;
	/** 칸의 층: 3층(높이 3.2) */
	public static final int LEVEL_THIRD = 7;
	/** 칸의 층: 사다리. 벽이 아닌 맞닿은 칸이면 높이와 상관없이 오를 수 있다. */
	public static final int LEVEL_LADDER = 8;
	/** levels 줄의 글자(위치 = LEVEL_* 값) */
	/** 칸의 층: 2층 건물의 1층 안(바닥 0, 위에 2층 바닥 1.6이 지붕처럼 덮여 있다). 지붕 위도 걸을 수 있다. */
	public static final int LEVEL_UNDER2 = 9;
	/** 칸의 층: 3층 높이 건물의 1층 안(바닥 0, 지붕 3.2) */
	public static final int LEVEL_UNDER3 = 10;
	/** 칸의 층: 2단 상자(높이 1.6). 낮은 상자·울타리를 밟고 뛰어오른다. */
	public static final int LEVEL_BOX2 = 11;
	public static final String LEVEL_CHARS = "01sbfdB2luwc";

	/** 2층 바닥 높이, 낮은 상자 높이(타일) */
	public static final double UPPER_HEIGHT = Heights.UPPER_H;
	public static final double BOX_HEIGHT = Heights.BOX_H;
	/** 길찾기: 한 칸을 옮겨 가며 뛰어오를 수 있는 높이(점프 정점 약 0.96보다 조금 낮게) */
	public static final double CLIMB_MAX = 0.9;
	/** 길찾기: 대각선으로 갈 수 있는 네 칸의 높이 차 */
	public static final double DIAGONAL_FLAT = 0.6;
	/** 지붕(위 겹 바닥)의 두께. 시야·사격이 이 안을 지나면 가려진다 */
	public static final double ROOF_SLAB = 0.2;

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
	/** 지붕이 있는 칸(건물 안)이 하나라도 있는가 */
	private final boolean hasRoofs;
	private final String mode;
	/** 한 판의 길이(초). 맵 파일에 없으면 Rules.ROUND_SECONDS. 길이 긴 좀비탈출 맵은 더 길게 둔다 */
	private final int roundSeconds;
	private final List<Gate> gates;
	private final List<Zone> zones;
	/** 난간이 있는 다리 칸(rail 구역) */
	private final boolean[] railed;

	GameMap(String id, String name, String description, int width, int height, List<String> rows, boolean[] walls,
			List<Tile> humanSpawns, List<Tile> zombieSpawns, List<Tile> exits, List<ExitZone> exitZones) {
		this(id, name, description, width, height, rows, walls, humanSpawns, zombieSpawns, exits, exitZones, null);
	}

	/** levels: 칸마다의 층(LEVEL_*, 길이 width × height). null이면 모두 1층 */
	GameMap(String id, String name, String description, int width, int height, List<String> rows, boolean[] walls,
			List<Tile> humanSpawns, List<Tile> zombieSpawns, List<Tile> exits, List<ExitZone> exitZones,
			byte[] levels) {
		this(id, name, description, width, height, rows, walls, humanSpawns, zombieSpawns, exits, exitZones, levels,
				MODE_STAGE, List.of(), Rules.ROUND_SECONDS, List.of());
	}

	/** mode: MODE_STAGE 또는 MODE_ESCAPE, gates: 좀비탈출 모드의 철문들(순서 = 번호) */
	GameMap(String id, String name, String description, int width, int height, List<String> rows, boolean[] walls,
			List<Tile> humanSpawns, List<Tile> zombieSpawns, List<Tile> exits, List<ExitZone> exitZones,
			byte[] levels, String mode, List<Gate> gates, int roundSeconds, List<Zone> zones) {
		this.zones = List.copyOf(zones);
		this.railed = new boolean[width * height];
		for (Zone z : this.zones) {
			if ("rail".equals(z.kind())) {
				for (int y = z.y(); y < z.y() + z.h(); y++) {
					for (int x = z.x(); x < z.x() + z.w(); x++) {
						railed[y * width + x] = true;
					}
				}
			}
		}
		this.roundSeconds = roundSeconds;
		this.mode = mode;
		this.gates = List.copyOf(gates);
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
					sb.append(LEVEL_CHARS.charAt(l));
				}
				out.add(sb.toString());
			}
			this.levelRows = List.copyOf(out);
		} else {
			this.levelRows = null;
		}
		this.heights = new Heights(width, height, walls, this.levels);
		this.hasRoofs = any && this.heights.hasRoofs();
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

	/** 좀비탈출 모드 맵인가 */
	public boolean isEscape() {
		return MODE_ESCAPE.equals(mode);
	}

	public int roundSeconds() {
		return roundSeconds;
	}

	public String mode() {
		return mode;
	}

	public List<Gate> gates() {
		return gates;
	}

	public List<Zone> zones() {
		return zones;
	}

	/** 난간이 있는 다리 칸인가(그 지붕 위에서는 낮은 곳으로 못 나간다) */
	public boolean isRailed(int tx, int ty) {
		return tx >= 0 && ty >= 0 && tx < width && ty < height && railed[ty * width + tx];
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

	/** 지붕이 있는 칸(건물 안)이 하나라도 있는가. 있으면 길찾기가 칸마다 아래 겹·위 겹을 따로 본다 */
	public boolean hasRoofs() {
		return hasRoofs;
	}

	/** 칸 위에 한 겹 더 있는 바닥(지붕)의 높이. 없으면 0 */
	public double roofAt(int tx, int ty) {
		return hasRoofs ? heights.roofAt(tx, ty) : 0.0;
	}

	/** 높이 z에 있는 것이 (x, y)에서 지붕 아래(건물 안)에 있는가 */
	public boolean isUnder(double x, double y, double z) {
		if (!hasRoofs) {
			return false;
		}
		double roof = heights.roofAt((int) Math.floor(x), (int) Math.floor(y));
		return roof > 0 && z + Rules.STEP_UP < roof;
	}

	/**
	 * 높이 h의 점 (x, y)가 바닥이나 지붕에 가려지는가(사격·시야·침). 바닥보다 낮으면 가려지고,
	 * 지붕이 있는 칸에서는 지붕 두께(ROOF_SLAB) 안에 있을 때도 가려진다(건물 안과 지붕 위는 서로 안 보인다).
	 */
	public boolean blocksAt(double x, double y, double h) {
		if (h < heights.floorAt(x, y)) {
			return true;
		}
		if (!hasRoofs) {
			return false;
		}
		double roof = heights.roofAt((int) Math.floor(x), (int) Math.floor(y));
		return roof > 0 && h < roof && h >= roof - ROOF_SLAB;
	}

	/**
	 * 겹을 나눈 길찾기 규칙. (ax, ay, aUp) → 이웃 (bx, by, bUp)으로 갈 수 있는가(높이만 본다).
	 * Up = 지붕 위(그 칸에 지붕이 있을 때만 쓸 수 있다). Up이 아니면 그 칸의 바닥(지붕이 있으면 건물 안)이다.
	 * - 지붕 위로: 건물 안에서는 못 가고, 오르는 높이가 CLIMB_MAX 이하(내려서는 것은 자유).
	 * - 건물 안으로: 지붕 높이에 못 미치는 곳에서만(그렇지 않으면 지붕 위에 올라선다), 오르는 높이 CLIMB_MAX 이하.
	 * - 사다리에서는 지붕 없는 옆 칸이면 높이와 상관없이 오른다(지붕 있는 칸으로는 다른 칸과 같은 규칙).
	 * - 건물 안에서 지붕 없는 칸으로: 오르는 높이 CLIMB_MAX 이하이고 머리 위 지붕에 닿지 않는 높이까지.
	 * - 대각선: 네 칸이 같은 겹에서 평평할 때만.
	 */
	public boolean canMove(int ax, int ay, boolean aUp, int bx, int by, boolean bUp) {
		if (!hasRoofs) {
			return !aUp && !bUp && canMove(ax, ay, bx, by);
		}
		double ra = heights.roofAt(ax, ay);
		double rb = heights.roofAt(bx, by);
		if ((aUp && ra <= 0) || (bUp && rb <= 0)) {
			return false;
		}
		double ha = aUp ? ra : heights.center(ax, ay);
		if (aUp && railed[ay * width + ax] && (bUp ? rb : heights.center(bx, by)) < ha - Rules.STEP_UP) {
			return false; // 난간: 다리 위에서 낮은 곳으로는 못 내려간다(길찾기도 그쪽을 고르지 않는다)
		}
		boolean aUnder = !aUp && ra > 0;
		if (ax == bx || ay == by) {
			if (rb <= 0 && heights.isLadder(ax, ay)) {
				return true; // 사다리에서는 지붕 없는 옆 칸이면 높이와 상관없이 오른다
			}
			if (bUp) {
				return !aUnder && rb - ha <= CLIMB_MAX;
			}
			double hb = heights.center(bx, by);
			if (rb > 0) {
				return ha + Rules.STEP_UP < rb && hb - ha <= CLIMB_MAX;
			}
			return hb - ha <= CLIMB_MAX && (!aUnder || hb <= ra - Rules.STEP_UP);
		}
		// 대각선
		if (aUnder) {
			if (bUp || rb <= 0 || heights.roofAt(bx, ay) <= 0 || heights.roofAt(ax, by) <= 0) {
				return false;
			}
			return flat(ha, heights.center(bx, by), heights.center(bx, ay), heights.center(ax, by));
		}
		if (rb > 0 && !bUp) {
			return false;
		}
		return flat(ha, surface(bx, by), surface(bx, ay), surface(ax, by));
	}

	/** 위에서 본 겉면 높이: 지붕이 있으면 지붕, 없으면 바닥 */
	private double surface(int tx, int ty) {
		double roof = heights.roofAt(tx, ty);
		return roof > 0 ? roof : heights.center(tx, ty);
	}

	private static boolean flat(double a, double b, double c, double d) {
		double max = Math.max(Math.max(a, b), Math.max(c, d));
		double min = Math.min(Math.min(a, b), Math.min(c, d));
		return max - min <= DIAGONAL_FLAT;
	}

	/** 사다리 칸인가(맵 밖·벽은 아니다) */
	public boolean isLadder(int tx, int ty) {
		return hasLevels && heights.isLadder(tx, ty);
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
		if (hasRoofs) {
			return canMove(ax, ay, false, bx, by, false); // 지붕이 있는 맵: 아래 겹끼리(맵 검증용)
		}
		if (heights.isLadder(ax, ay) && (ax == bx || ay == by)) {
			return true; // 사다리에서는 맞닿은 칸이면 높이와 상관없이 오른다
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
