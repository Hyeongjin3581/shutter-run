package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 높이·점프 규칙(docs/heights-spec.md): 바닥 높이, 이동·점프, 길찾기·자동 점프, 사격·시야, 접촉, 출현 */
class LevelsTest {

	/**
	 * 2층 단상이 있는 맵. 2층은 (7~9, 1~3), 계단은 (5,2)·(6,2) 두 칸(양옆은 벽)으로 서쪽 1층에서 올라간다.
	 * 단상의 동쪽(x=10)과 남쪽(y=4)은 벽 없이 1층과 맞닿은 난간이다.
	 */
	private static final List<String> ROWS = List.of(
			"#############",
			"#S...##.....#",
			"#...........#",
			"#....##.....#",
			"#...........#",
			"#Z.........E#",
			"#############");
	private static final List<String> LEVELS = List.of(
			"0000000000000",
			"0000000111000",
			"00000ss111000",
			"0000000111000",
			"0000000000000",
			"0000000000000",
			"0000000000000");
	private static final GameMap DECK = MapLoader.parse(new MapLoader.MapFile("d", "deck", 13, 7, ROWS, LEVELS));

	/**
	 * 낮은 상자가 있는 맵. 상자는 (3,1), 2층은 (4,1)·(5,1). 2층으로 가는 길은 상자를 밟고 뛰어오르는 것뿐이다
	 * (2층의 동쪽 (6,1)과 남쪽 (4~5, 2)는 1층과 맞닿은 난간).
	 */
	private static final List<String> BOX_ROWS = List.of(
			"##########",
			"#S.......#",
			"#........#",
			"#Z......E#",
			"##########");
	private static final List<String> BOX_LEVELS = List.of(
			"0000000000",
			"000b110000",
			"0000000000",
			"0000000000",
			"0000000000");
	private static final GameMap BOX = MapLoader.parse(new MapLoader.MapFile("b", "box", 10, 5, BOX_ROWS, BOX_LEVELS));

	/** 보호 시간(3초)이 지났고 첫 웨이브(5초) 전인 시각 */
	private static final double T = 3.5;
	private static final double R = Rules.PLAYER_RADIUS;
	private static final double UP = GameMap.UPPER_HEIGHT;
	private static final double BOX_H = GameMap.BOX_HEIGHT;

	private long seq = 1;
	private double now = T;

	private World world(GameMap map) {
		World w = new World(map, new Random(1));
		w.spawn(1);
		return w;
	}

	private World world() {
		return world(DECK);
	}

	/** 사람 1을 (mx, my) 방향으로 ticks틱 움직인다. jump: 스페이스를 누르고 있는가 */
	private void walk(World w, int ticks, double mx, double my, boolean jump) {
		for (int i = 0; i < ticks; i++) {
			w.setInput(1, seq++, mx, my, 0, false, Double.NaN, Double.NaN, jump);
			w.step(now);
			now += Rules.DT;
		}
	}

	private void walk(World w, int ticks, double mx, double my) {
		walk(w, ticks, mx, my, false);
	}

	/** 사람 1이 angle 방향으로 한 발 쏜다. 이번 틱의 이벤트를 돌려준다. */
	private List<GameEvent> shoot(World w, double angle) {
		w.setInput(1, seq++, 0, 0, angle, true);
		w.step(now);
		now += Rules.DT;
		return w.drainEvents();
	}

	// ---------------------------------------------------------------- 맵 읽기

	@Test
	void 층_정보를_읽는다() {
		assertThat(DECK.hasLevels()).isTrue();
		assertThat(DECK.levelAt(4, 2)).isEqualTo(GameMap.LEVEL_GROUND);
		assertThat(DECK.levelAt(6, 2)).isEqualTo(GameMap.LEVEL_STAIRS);
		assertThat(DECK.levelAt(8, 2)).isEqualTo(GameMap.LEVEL_UPPER);
		assertThat(DECK.levelAt(6, 1)).isEqualTo(GameMap.LEVEL_GROUND); // 벽 칸은 1층으로 본다
		assertThat(DECK.levelAt(-1, 99)).isEqualTo(GameMap.LEVEL_GROUND); // 맵 밖
		assertThat(DECK.levels()).hasSize(7);
		assertThat(DECK.levels().get(2)).isEqualTo("00000ss111000");

		assertThat(BOX.levelAt(3, 1)).isEqualTo(GameMap.LEVEL_BOX);
		assertThat(BOX.levels().get(1)).isEqualTo("000b110000"); // 낮은 상자는 'b'로 화면에 간다
	}

	@Test
	void 층이_없거나_모두_아래층이면_층_없는_맵이다() {
		GameMap flat = MapLoader.parse(new MapLoader.MapFile("f", "flat", 13, 7, ROWS));
		GameMap zeros = MapLoader.parse(new MapLoader.MapFile("f", "flat", 13, 7, ROWS,
				java.util.Collections.nCopies(7, "0000000000000")));

		for (GameMap m : List.of(flat, zeros)) {
			assertThat(m.hasLevels()).isFalse();
			assertThat(m.levels()).isNull(); // 화면으로 보내지 않는다
			assertThat(m.levelAt(8, 2)).isEqualTo(GameMap.LEVEL_GROUND);
			assertThat(m.floorAt(8.5, 2.5)).isZero();
			assertThat(m.canMove(9, 2, 10, 2)).isTrue();
		}
	}

	@Test
	void 벽_칸의_층_값은_무시한다() {
		List<String> levels = new ArrayList<>(LEVELS);
		levels.set(0, "1s1b1s1b1s1b1"); // 맨 윗줄은 모두 벽
		GameMap map = MapLoader.parse(new MapLoader.MapFile("d", "deck", 13, 7, ROWS, levels));

		assertThat(map.levelAt(3, 0)).isEqualTo(GameMap.LEVEL_GROUND);
		assertThat(map.levels().get(0)).isEqualTo("0000000000000");
		assertThat(map.floorAt(2.5, 0.5)).isZero();
	}

	@Test
	void 층_줄의_크기나_글자가_틀리면_거절() {
		List<String> shortRows = LEVELS.subList(0, 6);
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("d", "d", 13, 7, ROWS, shortRows)))
				.isInstanceOf(MapLoader.InvalidMapException.class).hasMessageContaining("levels row count");

		List<String> shortLine = new ArrayList<>(LEVELS);
		shortLine.set(3, "00000");
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("d", "d", 13, 7, ROWS, shortLine)))
				.isInstanceOf(MapLoader.InvalidMapException.class).hasMessageContaining("levels row 3");

		List<String> badChar = new ArrayList<>(LEVELS);
		badChar.set(4, "0000009000000");
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("d", "d", 13, 7, ROWS, badChar)))
				.isInstanceOf(MapLoader.InvalidMapException.class).hasMessageContaining("unknown level '9'");
	}

	@Test
	void 시작_지점과_좀비_출현_지점과_탈출구는_아래층이어야_한다() {
		for (char level : new char[] { '1', 's', 'b' }) {
			for (int[] at : new int[][] { { 1, 1 }, { 1, 5 }, { 11, 5 } }) { // S, Z, E
				List<String> levels = new ArrayList<>(LEVELS);
				StringBuilder row = new StringBuilder(levels.get(at[1]));
				row.setCharAt(at[0], level);
				levels.set(at[1], row.toString());
				assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("d", "d", 13, 7, ROWS, levels)))
						.isInstanceOf(MapLoader.InvalidMapException.class).hasMessageContaining("ground level");
			}
		}
	}

	@Test
	void 뛰어도_못_오르는_높이를_건너야_하는_탈출구는_갈_수_없는_것으로_본다() {
		List<String> rows = List.of("#######", "#S.Z.E#", "#######");
		List<String> blocked = List.of("0000000", "0000100", "0000000"); // (4,1)이 2층: 땅에서 1.6은 못 오른다
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("x", "x", 7, 3, rows, blocked)))
				.isInstanceOf(MapLoader.InvalidMapException.class).hasMessageContaining("unreachable");

		List<String> box = List.of("0000000", "0000b00", "0000000"); // 낮은 상자(0.8)면 뛰어넘어 갈 수 있다
		assertThat(MapLoader.parse(new MapLoader.MapFile("x", "x", 7, 3, rows, box)).hasLevels()).isTrue();
		List<String> stairs = List.of("0000000", "0000s00", "0000000"); // 계단이어도 지나갈 수 있다
		assertThat(MapLoader.parse(new MapLoader.MapFile("x", "x", 7, 3, rows, stairs)).hasLevels()).isTrue();
	}

	// ---------------------------------------------------------------- 바닥 높이(규칙서 2장)

	@Test
	void 바닥_높이는_층마다_정해져_있고_계단은_경사면이다() {
		assertThat(DECK.floorAt(2.5, 2.5)).isZero();
		assertThat(DECK.floorAt(8.5, 2.5)).isEqualTo(UP);
		assertThat(DECK.floorAt(5.5, 0.5)).isZero(); // 벽
		assertThat(DECK.floorAt(-3, 40)).isZero(); // 맵 밖
		assertThat(BOX.floorAt(3.5, 1.5)).isEqualTo(BOX_H);

		// 두 칸짜리 계단: 서쪽 끝(x=5) 0 → 가운데(x=6) 0.8 → 동쪽 끝(x=7) 1.6
		assertThat(DECK.floorAt(5.0, 2.5)).isCloseTo(0.0, within(1e-9));
		assertThat(DECK.floorAt(5.5, 2.5)).isCloseTo(0.4, within(1e-9));
		assertThat(DECK.floorAt(6.0, 2.5)).isCloseTo(0.8, within(1e-9));
		assertThat(DECK.floorAt(6.75, 2.1)).isCloseTo(1.4, within(1e-9));
		assertThat(DECK.tileFloor(6, 2)).isCloseTo(1.2, within(1e-9));
		// 칸 밖의 점을 주면 그 칸에서 가장 가까운 점의 높이(이동 판정에 쓴다)
		assertThat(DECK.floorInTile(6, 2, 9.0, 2.5)).isCloseTo(UP, within(1e-9));
		assertThat(DECK.floorInTile(5, 2, 1.0, 2.5)).isCloseTo(0.0, within(1e-9));
	}

	@Test
	void 배포용_맵의_바닥_높이가_기준_구현의_표와_같다() throws Exception {
		// docs/heights-vectors.json: tools/heights_ref.py가 만든 [x, y, 높이] 표. 화면(TypeScript)도 같은 표로 검사한다.
		JsonNode vectors = JsonMapper.builder().build()
				.readTree(Files.readString(Path.of("..", "docs", "heights-vectors.json")));
		int checked = 0;
		List<String> ids = new ArrayList<>();
		for (var entry : vectors.properties()) { // 표에 있는 맵 모두(새 맵이 표에 더해지면 함께 검사된다)
			String id = entry.getKey();
			if (getClass().getClassLoader().getResource("maps/" + id + ".json") == null) {
				continue;
			}
			ids.add(id);
			GameMap map = MapLoader.loadResource("maps/" + id + ".json");
			for (JsonNode v : entry.getValue()) {
				double x = v.get(0).asDouble();
				double y = v.get(1).asDouble();
				assertThat(map.floorAt(x, y)).as("%s (%s, %s)", id, x, y).isCloseTo(v.get(2).asDouble(), within(1e-6));
				checked++;
			}
		}
		assertThat(ids).contains("villa", "italy", "warehouse");
		assertThat(checked).isGreaterThan(100);
	}

	// ---------------------------------------------------------------- 이동·점프(규칙서 3장)

	@Test
	void 사람은_땅에서_위층_칸으로_걸어_들어가지_못한다() {
		World w = world();
		w.teleport(1, 10.5, 2.5); // 단상 동쪽의 1층
		walk(w, 10, -1, 0); // 서쪽(단상 쪽)으로

		Human h = w.human(1);
		assertThat(h.x).isCloseTo(10 + R, within(1e-3)); // 턱(1.6)이 벽처럼 막는다
		assertThat(h.z).isZero();

		w.teleport(1, 8.5, 4.5); // 단상 남쪽의 1층
		walk(w, 10, 0, -1); // 북쪽(단상 쪽)으로
		assertThat(h.y).isCloseTo(4 + R, within(1e-3));
	}

	@Test
	void 땅에서_위층으로는_뛰어도_바로_못_올라간다() {
		World w = world();
		w.teleport(1, 11.5, 2.5);
		Human h = w.human(1);

		double highest = 0;
		for (int i = 0; i < 40; i++) {
			walk(w, 1, -1, 0, true); // 계속 뛰면서 단상 쪽으로
			highest = Math.max(highest, h.z);
			assertThat(h.x).isGreaterThanOrEqualTo(10 + R - 1e-3);
		}
		walk(w, 20, 0, 0);

		// 점프 정점: 틱 단위로 계산하면(vz에서 먼저 중력을 빼고 z를 옮긴다) 0.8. 2층에 들어서려면 1.25(1.6 - STEP_UP)가 필요하다
		assertThat(highest).isCloseTo(0.8, within(1e-9));
		assertThat(h.z).isZero();
		assertThat(h.grounded).isTrue();
	}

	@Test
	void 위층_가장자리에는_난간이_없어서_걸어_나가면_아래로_떨어진다() {
		World w = world();
		w.teleport(1, 8.5, 2.5); // 단상 위
		Human h = w.human(1);
		assertThat(h.z).isEqualTo(UP);

		walk(w, 6, 1, 0); // 몸이 가장자리에 걸쳐 있는 동안은 위층에 서 있다
		assertThat(h.z).isEqualTo(UP);
		assertThat(h.grounded).isTrue();
		walk(w, 20, 1, 0); // 계속 걸으면 몸이 다 벗어나 떨어진다
		assertThat(h.x).isGreaterThan(10 + R);
		assertThat(h.z).isZero();
		assertThat(h.grounded).isTrue();
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP); // 낙하 피해는 없다
	}

	@Test
	void 위층_가장자리에서_뛰어도_아래로_떨어진다() {
		World w = world();
		w.teleport(1, 9.4, 2.5);
		Human h = w.human(1);
		assertThat(h.z).isEqualTo(UP);

		walk(w, 1, 1, 0, true); // 뛴다
		assertThat(h.grounded).isFalse();
		walk(w, 30, 1, 0);

		assertThat(h.x).isGreaterThan(10 + R); // 몸이 다 넘어갔다
		assertThat(h.z).isZero();
		assertThat(h.grounded).isTrue();
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP); // 낙하 피해는 없다
	}

	@Test
	void 계단으로_위층에_올라가고_다시_내려온다() {
		World w = world();
		w.teleport(1, 4.5, 2.5); // 계단 서쪽의 1층
		Human h = w.human(1);

		walk(w, 5, 1, 0); // 계단 첫 칸 가운데쯤
		assertThat(h.z).isBetween(0.2, 0.8);
		assertThat(h.grounded).isTrue(); // 걸어 오르는 동안 뜨지 않는다
		walk(w, 10, 1, 0); // 모두 0.2타일 × 15 = 3.0타일
		assertThat(h.x).isCloseTo(7.5, within(1e-6));
		assertThat(h.z).isCloseTo(UP, within(1e-9));

		for (int i = 0; i < 20; i++) {
			walk(w, 1, -1, 0);
			assertThat(h.grounded).isTrue(); // 내려올 때도 바닥에 붙어 있다
		}
		assertThat(h.x).isCloseTo(3.5, within(1e-6));
		assertThat(h.z).isZero();
	}

	@Test
	void 낮은_상자는_걸어서는_못_오르고_뛰면_올라선다() {
		World w = world(BOX);
		w.teleport(1, 2.0, 1.5);
		Human h = w.human(1);

		walk(w, 6, 1, 0);
		assertThat(h.x).isCloseTo(3 - R, within(1e-3)); // 0.8은 걸어 오르기엔 높다
		assertThat(h.z).isZero();

		w.teleport(1, 2.0, 1.5);
		walk(w, 1, 1, 0, true); // 뛰면서 다가가면
		walk(w, 11, 1, 0);

		assertThat(h.z).isEqualTo(BOX_H); // 상자 위에 선다
		assertThat(h.grounded).isTrue();
		assertThat(h.x).isCloseTo(4 - R, within(1e-3)); // 상자에서 2층(1.6)으로는 걸어서 못 간다
	}

	@Test
	void 상자를_밟고_뛰면_위층에_올라간다() {
		World w = world(BOX);
		w.teleport(1, 3.5, 1.5); // 상자 위
		Human h = w.human(1);
		assertThat(h.z).isEqualTo(BOX_H);

		walk(w, 1, 1, 0, true);
		walk(w, 8, 1, 0);

		assertThat(h.z).isEqualTo(UP);
		assertThat(h.grounded).isTrue();
		assertThat(h.x).isBetween(4.5, 6.0); // 2층 위에 올라섰다
	}

	@Test
	void 상자에서는_걸어서_내려올_수_있다() {
		World w = world(BOX);
		w.teleport(1, 3.5, 1.5);
		Human h = w.human(1);

		walk(w, 12, -1, 0); // 0.8은 난간(1.0)보다 낮아 그냥 걸어 내려간다

		assertThat(h.x).isLessThan(3 - R);
		assertThat(h.z).isZero();
		assertThat(h.grounded).isTrue();
	}

	@Test
	void 높이가_없는_맵에서도_뛸_수_있고_이동은_예전과_같다() {
		GameMap flat = MapLoader.parse(new MapLoader.MapFile("f", "flat", 13, 7, ROWS));
		World w = world(flat);
		w.teleport(1, 3.5, 4.5);
		Human h = w.human(1);

		walk(w, 5, 1, 0, true);
		assertThat(h.z).isGreaterThan(0.5);
		assertThat(h.x).isCloseTo(4.5, within(1e-9)); // 뛰어도 걷는 속도는 같다
		walk(w, 20, 0, 0);
		assertThat(h.z).isZero();
		assertThat(h.grounded).isTrue();
	}

	// ---------------------------------------------------------------- 좀비 길찾기·자동 점프

	@Test
	void 흐름장은_오르는_쪽은_계단이나_상자로만_가고_내려가는_쪽은_난간을_넘는다() {
		FlowField f = new FlowField(DECK);
		f.update(new int[] { 1 * DECK.width() + 8 }); // 사람이 2층 (8,1)에 있다

		assertThat(f.distAt(9, 1)).isEqualTo(1); // 같은 2층
		assertThat(f.distAt(6, 2)).isEqualTo(2); // 계단: (8,1) ← (7,2) ← (6,2)
		assertThat(f.distAt(5, 2)).isEqualTo(3);
		assertThat(f.distAt(4, 2)).isEqualTo(4);
		assertThat(f.canStep(10, 1, 9, 1)).isFalse(); // 바로 옆이지만 땅에서 2층(1.6)으로는 못 오른다
		assertThat(f.canStep(9, 1, 10, 1)).isTrue(); // 2층에서 땅으로는 내려갈 수 있다(방향이 있는 규칙)
		// (10,1)은 단상 바로 옆 1층: 계단까지 단상을 남쪽으로 돌아가야 한다
		assertThat(f.distAt(10, 1)).isEqualTo(15);

		f.update(new int[] { 1 * DECK.width() + 10 }); // 사람이 단상 동쪽의 1층 (10,1)에 있다
		assertThat(f.distAt(9, 1)).isEqualTo(1); // 2층의 좀비는 난간을 넘어 바로 내려온다

		FlowField box = new FlowField(BOX);
		box.update(new int[] { 1 * BOX.width() + 5 }); // 사람이 2층 (5,1)에 있다
		assertThat(box.distAt(4, 1)).isEqualTo(1);
		assertThat(box.distAt(3, 1)).isEqualTo(2); // 상자 → 2층(0.8 오름)
		assertThat(box.distAt(2, 1)).isEqualTo(3); // 땅 → 상자(0.8 오름)
		assertThat(box.canStep(4, 2, 4, 1)).isFalse(); // 땅 → 2층은 불가
	}

	@Test
	void 좀비는_계단으로_돌아서_위층의_사람에게_온다() {
		World w = world();
		w.teleport(1, 8.5, 1.5); // 2층
		Zombie z = w.placeZombie(10.5, 1.5, 3.0); // 바로 옆 1층

		boolean usedStairs = false;
		boolean reached = false;
		for (int i = 0; i < 400 && !reached; i++) {
			w.step(now);
			now += Rules.DT;
			usedStairs |= DECK.levelAt(z.x, z.y) == GameMap.LEVEL_STAIRS;
			reached = z.grounded && z.z == UP;
		}

		assertThat(usedStairs).isTrue();
		assertThat(reached).isTrue();
	}

	@Test
	void 좀비는_상자를_밟고_뛰어서_위층의_사람에게_온다() {
		World w = world(BOX);
		w.teleport(1, 5.2, 1.5); // 2층
		Zombie z = w.placeZombie(1.5, 1.5, 3.0); // 서쪽 1층

		boolean onBox = false;
		boolean reached = false;
		for (int i = 0; i < 400 && !reached; i++) {
			w.step(now);
			now += Rules.DT;
			onBox |= z.grounded && z.z == BOX_H;
			reached = z.grounded && z.z == UP;
		}

		assertThat(onBox).isTrue();
		assertThat(reached).isTrue();
	}

	@Test
	void 좀비는_난간을_뛰어넘어_아래층의_사람에게_온다() {
		World w = world();
		w.teleport(1, 11.5, 2.5); // 단상 동쪽의 1층
		Zombie z = w.placeZombie(8.5, 2.5, 3.0); // 2층
		assertThat(z.z).isEqualTo(UP);

		boolean down = false;
		for (int i = 0; i < 200 && !down; i++) {
			w.step(now);
			now += Rules.DT;
			down = z.grounded && z.z == 0 && z.x > 10;
		}

		assertThat(down).isTrue();
	}

	@Test
	void 좀비도_가장자리_밖으로_밀려나면_아래로_떨어진다() {
		World w = world();
		w.teleport(1, 1.5, 4.5); // 사람은 멀리
		Zombie z = w.placeZombie(9.5, 2.5, 0); // 2층 동쪽 가장자리
		z.kvx = 20; // 동쪽으로 세게 밀린다
		z.stunUntil = now + 10;

		for (int i = 0; i < 20; i++) {
			w.step(now);
			now += Rules.DT;
		}

		assertThat(z.x).isGreaterThan(10 + Rules.ZOMBIE_RADIUS); // 난간이 없어 밖으로 나갔고
		assertThat(z.z).isZero(); // 1층으로 떨어졌다
	}

	@Test
	void 가장자리에_걸터_선_사람도_좀비가_그_층으로_찾아와_때린다() {
		World w = world();
		Human h = w.human(1);
		w.teleport(1, 10.2, 2.5); // 중심은 단상 동쪽의 1층 칸 위, 몸의 왼쪽만 2층에 걸쳐 있다
		h.z = UP;
		Zombie z = w.placeZombie(1.5, 4.5, 3.0); // 서쪽 1층

		w.step(now);
		now += Rules.DT;
		assertThat(h.z).isEqualTo(UP); // 걸터 선 채로 2층 높이에 있다
		assertThat(w.supportNode(h, R)).isEqualTo(2 * DECK.width() + 9); // 받치고 있는 칸은 2층의 (9, 2)
		boolean onDeck = false;
		for (int i = 0; i < 600 && h.hp() == Rules.PLAYER_HP; i++) {
			w.step(now);
			now += Rules.DT;
			onDeck |= z.grounded && z.z == UP;
		}
		assertThat(onDeck).isTrue(); // 아래에 모여 서 있지 않고 계단으로 올라왔다
		assertThat(h.hp()).isLessThan(Rules.PLAYER_HP);
	}

	// ---------------------------------------------------------------- 사격·시야(규칙서 5장: 보이면 맞는다)

	@Test
	void 위층_가장자리에서_아래층의_좀비를_쏠_수_있다() {
		World w = world();
		w.teleport(1, 9.6, 2.5); // 2층 동쪽 난간
		Zombie below = w.placeZombie(10.8, 2.5, 0); // 난간 아래 1층

		shoot(w, 0);

		assertThat(below.hp()).isEqualTo(ZombieType.NORMAL.hp() - Gun.PISTOL.damage());
	}

	@Test
	void 위층_안쪽에서는_턱_바로_아래의_좀비가_가려서_안_맞는다() {
		World w = world();
		w.teleport(1, 8.0, 2.5); // 난간에서 2칸 안쪽
		Zombie hugging = w.placeZombie(10.4, 2.5, 0); // 턱 바로 아래

		shoot(w, 0);

		assertThat(hugging.hp()).isEqualTo(ZombieType.NORMAL.hp());
	}

	@Test
	void 위층에서_쏜_탄은_계단과_아래층_위를_지나간다() {
		World w = world();
		w.teleport(1, 8.5, 2.5); // 2층
		Zombie west = w.placeZombie(3.5, 2.5, 0, ZombieType.NORMAL, 1); // 계단 너머 서쪽 1층(한 발에 쓰러진다)
		Zombie onStairs = w.placeZombie(6.5, 2.5, 0, ZombieType.NORMAL, 1);
		w.giveGun(1, Gun.RIFLE); // 관통: 계단 위 좀비와 1층 좀비를 함께

		shoot(w, Math.PI);

		assertThat(w.zombies()).doesNotContain(west, onStairs);
	}

	@Test
	void 아래층에서도_위층_가장자리에_보이는_좀비는_맞는다() {
		World w = world();
		w.teleport(1, 11.5, 2.5); // 동쪽 1층, 턱에서 1.5칸
		Zombie edge = w.placeZombie(9.6, 2.5, 0); // 2층 난간 끝

		List<GameEvent> events = shoot(w, Math.PI);

		assertThat(edge.hp()).isEqualTo(ZombieType.NORMAL.hp() - Gun.PISTOL.damage());
		GameEvent shot = events.stream().filter(e -> e.kind().equals("shot")).findFirst().orElseThrow();
		assertThat(shot.zombie()).isEqualTo(edge.id());
	}

	@Test
	void 아래층에서는_턱에_가린_위층_안쪽과_단상_너머의_좀비를_못_맞힌다() {
		World w = world();
		w.teleport(1, 10.4, 2.5); // 턱 바로 아래
		Zombie inside = w.placeZombie(7.5, 2.5, 0); // 2층 안쪽
		Zombie beyond = w.placeZombie(3.5, 2.5, 0); // 단상 너머 1층
		w.giveGun(1, Gun.RIFLE);

		List<GameEvent> events = shoot(w, Math.PI);

		assertThat(inside.hp()).isEqualTo(ZombieType.NORMAL.hp());
		assertThat(beyond.hp()).isEqualTo(ZombieType.NORMAL.hp());
		GameEvent shot = events.stream().filter(e -> e.kind().equals("shot")).findFirst().orElseThrow();
		assertThat(shot.zombie()).isNull();
		assertThat(shot.x2()).isCloseTo(10.0, within(0.11)); // 궤적은 총구보다 높은 턱(x=10)에서 끝난다
	}

	@Test
	void 계단_위의_좀비는_아래층에서_쏠_수_있다() {
		World w = world();
		w.teleport(1, 3.5, 2.5); // 서쪽 1층
		Zombie onStairs = w.placeZombie(6.5, 2.5, 0);

		shoot(w, 0);

		assertThat(onStairs.hp()).isEqualTo(ZombieType.NORMAL.hp() - Gun.PISTOL.damage());
	}

	@Test
	void 상자_위에서_위층의_좀비를_쏠_수_있다() {
		World w = world(BOX);
		Zombie upper = w.placeZombie(5.4, 1.5, 0); // 2층
		w.teleport(1, 3.5, 1.5); // 상자 위: 총구 높이 0.8 + 1.3

		shoot(w, 0);

		assertThat(upper.hp()).isEqualTo(ZombieType.NORMAL.hp() - Gun.PISTOL.damage());
	}

	@Test
	void 시야도_턱에_가리면_안_보이고_가장자리에서는_위아래가_서로_보인다() {
		World w = world();

		assertThat(w.lineOfSight(10.4, 2.5, 7.5, 2.5)).isFalse(); // 턱 아래 → 2층 안쪽
		assertThat(w.lineOfSight(11.5, 2.5, 3.5, 2.5)).isFalse(); // 1층 → 단상 너머 1층
		assertThat(w.lineOfSight(11.5, 2.5, 9.6, 2.5)).isTrue(); // 1층 → 2층 가장자리
		assertThat(w.lineOfSight(9.6, 2.5, 11.5, 2.5)).isTrue(); // 2층 가장자리 → 1층
		assertThat(w.lineOfSight(8.5, 2.5, 3.5, 2.5)).isTrue(); // 2층 → 계단 너머 1층
		assertThat(w.lineOfSight(11.5, 4.5, 2.5, 4.5)).isTrue(); // 1층끼리
		assertThat(w.lineOfSight(4.5, 1.5, 7.5, 1.5)).isFalse(); // 벽 너머
	}

	@Test
	void 아래층에서_뱉은_침은_위층_턱에_막힌다() {
		World w = world();
		w.teleport(1, 7.5, 2.5); // 2층 안쪽
		w.spits().add(new Spit(99, 10.4, 2.5, -1, 0, Rules.CHEST_HEIGHT, UP + Rules.CHEST_HEIGHT, 2.9));

		for (int i = 0; i < 30; i++) {
			w.step(now);
			now += Rules.DT;
		}

		assertThat(w.spits()).isEmpty();
		assertThat(w.human(1).hp()).isEqualTo(Rules.PLAYER_HP);
	}

	// ---------------------------------------------------------------- 접촉·줍기

	@Test
	void 높이가_다른_좀비는_닿아_있어도_사람을_공격하지_못한다() {
		World w = world();
		w.teleport(1, 9.6, 1.5); // 2층 난간 끝
		w.placeZombie(10.2, 1.5, 0); // 난간 바로 아래 1층(원이 겹치는 거리)

		w.step(now);

		assertThat(w.human(1).hp()).isEqualTo(Rules.PLAYER_HP);
		assertThat(w.drainEvents()).noneMatch(e -> e.kind().equals("hurt"));
	}

	@Test
	void 같은_높이면_같은_거리에서_공격당한다() {
		World w = world();
		w.teleport(1, 9.6, 4.5); // 둘 다 1층
		w.placeZombie(10.2, 4.5, 0);

		w.step(now);

		assertThat(w.human(1).hp()).isEqualTo(Rules.PLAYER_HP - Rules.ZOMBIE_DAMAGE);
	}

	@Test
	void 높이가_다른_곳의_아이템은_줍지_못한다() {
		World w = world();
		w.placeItem(ItemType.BARRICADE, 9.6, 1.5); // 2층
		w.teleport(1, 10.2, 1.5); // 0.6타일 옆의 1층

		w.step(now);
		assertThat(w.human(1).barricades()).isZero();
		assertThat(w.items()).hasSize(1);

		w.teleport(1, 9.0, 1.5); // 2층으로 올라가면 줍는다
		w.step(now + Rules.DT);
		assertThat(w.human(1).barricades()).isEqualTo(ItemType.BARRICADES_PER_PICKUP);
	}

	// ---------------------------------------------------------------- 출현

	@Test
	void 좀비는_아래층에서만_나온다() {
		// 60×24: 왼쪽(x ≤ 28)은 1층, 오른쪽(x ≥ 30)은 계단 (29,11) 하나로 이어진 넓은 2층. 사람은 왼쪽 위 구석.
		int w = 60;
		int h = 24;
		List<String> rows = new ArrayList<>();
		List<String> levels = new ArrayList<>();
		for (int y = 0; y < h; y++) {
			StringBuilder row = new StringBuilder();
			StringBuilder level = new StringBuilder();
			for (int x = 0; x < w; x++) {
				boolean border = x == 0 || y == 0 || x == w - 1 || y == h - 1;
				boolean divider = x == 29 && y != 11;
				char c = border || divider ? '#' : '.';
				if (x == 2 && y == 2) {
					c = 'S';
				} else if (x == 5 && y == 20) {
					c = 'Z';
				} else if (x == 2 && y == 20) {
					c = 'E';
				}
				row.append(c);
				level.append(c == '#' ? '0' : x >= 30 ? '1' : x == 29 ? 's' : '0');
			}
			rows.add(row.toString());
			levels.add(level.toString());
		}
		GameMap big = MapLoader.parse(new MapLoader.MapFile("b", "big", w, h, rows, levels));
		World world = new World(big, new Random(7));
		world.setDifficulty(Difficulty.VERY_HARD); // 사람 가까이에서도 나온다
		world.spawn(1);

		int maxId = 0;
		for (double t = 0; t < 30.0; t += Rules.DT) {
			world.step(t);
			for (Zombie z : world.zombies()) {
				maxId = Math.max(maxId, z.id());
				// 사람이 1층에 있으므로 좀비는 2층(막다른 곳)으로 갈 일이 없다. 2층에 있다면 거기서 생긴 것이다.
				assertThat(big.levelAt(z.x(), z.y())).isEqualTo(GameMap.LEVEL_GROUND);
			}
		}
		assertThat(maxId).isGreaterThanOrEqualTo(15); // 웨이브 1~2(5 + 10마리)는 다 나왔다
	}

	// ---------------------------------------------------------------- 3층·구조물·사다리(규칙서 1·3장)

	/**
	 * 한 줄로 늘어선 단: 울타리 (3,1) 0.8 → 문 (4,1) 1.6 → 큰 상자 (5,1) 2.4 → 3층 (6~7,1) 3.2 → 사다리 (8,1) → 1층.
	 * 사다리의 북쪽 (8,0)은 벽, 남쪽 (8,2)와 동쪽 (9,1)은 1층이다.
	 */
	private static final List<String> TOWER_ROWS = List.of(
			"##############",
			"#S...........#",
			"#............#",
			"#Z..........E#",
			"##############");
	private static final List<String> TOWER_LEVELS = List.of(
			"00000000000000",
			"000fdB22l00000",
			"00000000000000",
			"00000000000000",
			"00000000000000");
	private static final GameMap TOWER = MapLoader
			.parse(new MapLoader.MapFile("t", "tower", 14, 5, TOWER_ROWS, TOWER_LEVELS));

	@Test
	void 울타리와_문과_큰_상자와_3층의_높이가_한_단씩_오른다() {
		assertThat(TOWER.floorAt(3.5, 1.5)).isEqualTo(0.8); // 울타리 = 낮은 상자와 같은 높이
		assertThat(TOWER.floorAt(4.5, 1.5)).isEqualTo(1.6); // 문 = 2층 높이
		assertThat(TOWER.floorAt(5.5, 1.5)).isEqualTo(2.4); // 큰 상자
		assertThat(TOWER.floorAt(6.5, 1.5)).isEqualTo(3.2); // 3층
		assertThat(TOWER.floorAt(8.5, 1.5)).isZero(); // 사다리 칸의 바닥 = 맞닿은 칸 가운데 가장 낮은 곳
		// 2단 상자('c')는 문과 같은 높이이고, 지붕이 있는 칸으로 잘못 읽히지 않는다
		GameMap boxes = MapLoader.parse(new MapLoader.MapFile("x", "boxes", 8, 3,
				List.of("########", "#S...ZE#", "########"), List.of("00000000", "00bcB000", "00000000")));
		assertThat(boxes.floorAt(2.5, 1.5)).isEqualTo(0.8);
		assertThat(boxes.floorAt(3.5, 1.5)).isEqualTo(1.6);
		assertThat(boxes.floorAt(4.5, 1.5)).isEqualTo(2.4);
		assertThat(boxes.hasRoofs()).isFalse();
		assertThat(boxes.roofAt(3, 1)).isZero();
		assertThat(TOWER.isLadder(8, 1)).isTrue();
		assertThat(TOWER.isLadder(7, 1)).isFalse();
		assertThat(TOWER.levels().get(1)).isEqualTo("000fdB22l00000"); // 화면에 그대로 보낸다
		// 길찾기: 한 단씩만 오르고(0.9 이하), 사다리에서는 높이와 상관없이 오른다
		assertThat(TOWER.canMove(2, 1, 3, 1)).isTrue();
		assertThat(TOWER.canMove(3, 1, 4, 1)).isTrue();
		assertThat(TOWER.canMove(4, 1, 5, 1)).isTrue();
		assertThat(TOWER.canMove(5, 1, 6, 1)).isTrue();
		assertThat(TOWER.canMove(4, 2, 4, 1)).isFalse(); // 땅에서 문(1.6)으로 바로는 못 간다
		assertThat(TOWER.canMove(6, 2, 6, 1)).isFalse(); // 땅에서 3층으로도
		assertThat(TOWER.canMove(8, 1, 7, 1)).isTrue(); // 사다리 → 3층
		assertThat(TOWER.canMove(9, 1, 8, 1)).isTrue(); // 땅 → 사다리
		assertThat(TOWER.canMove(7, 1, 8, 1)).isTrue(); // 3층 → 사다리(내려간다)
	}

	@Test
	void 한_단씩_차례로_뛰어_3층까지_오르고_건너뛰지는_못한다() {
		World w = world(TOWER);
		Human h = w.human(1);
		w.teleport(1, 4.5, 2.5); // 문의 남쪽 땅
		walk(w, 30, 0, -1, true); // 뛰어도 문(1.6) 위로는 못 오른다
		assertThat(h.y).isGreaterThanOrEqualTo(2 + R - 1e-3);
		assertThat(h.z).isLessThan(1.0);

		w.teleport(1, 2.5, 1.5);
		double top = 0;
		boolean fence = false;
		boolean door = false;
		boolean big = false;
		for (int i = 0; i < 200 && top < Heights.THIRD_H; i++) {
			walk(w, 1, 1, 0, true); // 스페이스를 누른 채 동쪽으로
			if (h.grounded) {
				fence |= h.z == 0.8;
				door |= h.z == 1.6;
				big |= h.z == 2.4;
				top = Math.max(top, h.z);
			}
		}
		assertThat(fence && door && big).isTrue(); // 울타리 → 문 → 큰 상자를 차례로 밟았다
		assertThat(top).isEqualTo(Heights.THIRD_H);
	}

	@Test
	void 삼층에서_걸어_나가면_1층까지_떨어지고_다치지_않는다() {
		World w = world(TOWER);
		Human h = w.human(1);
		w.teleport(1, 6.5, 1.5);
		assertThat(h.z).isEqualTo(Heights.THIRD_H);

		walk(w, 30, 0, 1); // 난간이 없어 그대로 걸어 나간다
		assertThat(h.z).isZero();
		assertThat(h.grounded).isTrue();
		assertThat(h.y).isGreaterThan(2.0);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP);
	}

	@Test
	void 사다리에서는_옆_칸이_아무리_높아도_오르고_벽은_못_오른다() {
		World w = world(TOWER);
		Human h = w.human(1);
		w.teleport(1, 9.5, 1.5); // 사다리 동쪽의 땅

		walk(w, 9, -1, 0); // 사다리 칸으로 걸어 들어가 3층 쪽으로 민다
		assertThat(h.z).isGreaterThan(0).isLessThan(Heights.THIRD_H); // 오르는 중
		assertThat(h.grounded).isTrue();
		walk(w, 18, -1, 0);
		assertThat(h.z).isEqualTo(Heights.THIRD_H);
		assertThat(h.x).isLessThan(8.0); // 3층 위에 올라섰다
		assertThat(Rules.CLIMB_V).isEqualTo(3.0);

		// 벽 쪽으로는 오르지 못한다
		w.teleport(1, 8.5, 1.5);
		walk(w, 20, 0, -1);
		assertThat(h.z).isZero();
		assertThat(h.y).isCloseTo(1 + R, within(1e-3));
	}

	@Test
	void 사다리를_오르다_손을_놓으면_떨어지고_위에서_사다리_칸으로_걸어_나가면_내려온다() {
		World w = world(TOWER);
		Human h = w.human(1);
		w.teleport(1, 8.5, 1.5);
		walk(w, 10, -1, 0);
		assertThat(h.z).isGreaterThan(1.0);
		walk(w, 20, 0, 0); // 입력을 멈추면 떨어진다
		assertThat(h.z).isZero();
		assertThat(h.grounded).isTrue();

		w.teleport(1, 7.5, 1.5); // 3층 동쪽 끝
		walk(w, 30, 1, 0); // 사다리 칸으로는 난간 없이 걸어 나간다
		assertThat(h.x).isGreaterThan(8.0);
		assertThat(h.z).isZero();
	}

	@Test
	void 좀비는_사다리를_타고_3층의_사람에게_온다() {
		World w = world(TOWER);
		w.teleport(1, 6.5, 1.5); // 3층
		Zombie z = w.placeZombie(11.5, 1.5, 3.0); // 동쪽 1층: 가까운 길은 사다리

		boolean reached = false;
		for (int i = 0; i < 400 && !reached; i++) {
			w.step(now);
			now += Rules.DT;
			reached = z.grounded && z.z == Heights.THIRD_H;
		}
		assertThat(reached).isTrue();
	}

	@Test
	void 좀비는_단을_차례로_뛰어올라_3층의_사람에게_온다() {
		World w = world(TOWER);
		w.teleport(1, 6.5, 1.5); // 3층
		Zombie z = w.placeZombie(1.5, 1.5, 3.0); // 서쪽 1층: 울타리 → 문 → 큰 상자 쪽이 가깝다

		boolean big = false;
		boolean reached = false;
		for (int i = 0; i < 600 && !reached; i++) {
			w.step(now);
			now += Rules.DT;
			big |= z.grounded && z.z == 2.4;
			reached = z.grounded && z.z == Heights.THIRD_H;
		}
		assertThat(big).isTrue();
		assertThat(reached).isTrue();
	}

	// ---------------------------------------------------------------- 건물 안과 지붕(두 겹 바닥, 규칙서 1·3·5장)

	/**
	 * 벽 없는 2층 건물: 'u' (4~7, 2~4)는 바닥이 1층이고 그 위에 2층 바닥(지붕 1.6)이 한 겹 더 있다.
	 * 서쪽 (3,3)에 낮은 상자, 동쪽 (8,3)에 2층 높이 기둥, 그 옆 (9,3)에 사다리.
	 */
	private static final List<String> HOUSE_ROWS = List.of(
			"############",
			"#S.........#",
			"#..........#",
			"#..........#",
			"#..........#",
			"#Z........E#",
			"############");
	private static final List<String> HOUSE_LEVELS = List.of(
			"000000000000",
			"000000000000",
			"0000uuuu0000",
			"000buuuu1l00",
			"0000uuuu0000",
			"000000000000",
			"000000000000");
	private static final GameMap HOUSE = MapLoader
			.parse(new MapLoader.MapFile("h", "house", 12, 7, HOUSE_ROWS, HOUSE_LEVELS));

	@Test
	void 건물_칸은_바닥과_지붕_두_겹이다() {
		assertThat(HOUSE.hasRoofs()).isTrue();
		assertThat(DECK.hasRoofs()).isFalse();
		assertThat(HOUSE.floorAt(5.5, 3.5)).isZero(); // 바닥은 1층
		assertThat(HOUSE.roofAt(5, 3)).isEqualTo(UP); // 그 위에 2층 바닥
		assertThat(HOUSE.roofAt(3, 3)).isZero();
		assertThat(HOUSE.isUnder(5.5, 3.5, 0)).isTrue();
		assertThat(HOUSE.isUnder(5.5, 3.5, UP)).isFalse();
		assertThat(HOUSE.isUnder(2.5, 3.5, 0)).isFalse();
		// 길찾기: 땅에서는 건물 안으로만, 상자에서는 안으로도 지붕 위로도, 안에서는 지붕 위로 못 간다
		assertThat(HOUSE.canMove(3, 2, false, 4, 2, false)).isTrue();
		assertThat(HOUSE.canMove(3, 2, false, 4, 2, true)).isFalse();
		assertThat(HOUSE.canMove(3, 3, false, 4, 3, false)).isTrue();
		assertThat(HOUSE.canMove(3, 3, false, 4, 3, true)).isTrue();
		assertThat(HOUSE.canMove(4, 3, false, 5, 3, true)).isFalse();
		assertThat(HOUSE.canMove(4, 3, true, 5, 3, true)).isTrue();
		assertThat(HOUSE.canMove(4, 3, true, 5, 3, false)).isFalse(); // 지붕 위에서 옆 칸의 건물 안으로는 못 간다
		assertThat(HOUSE.canMove(8, 3, false, 7, 3, true)).isTrue(); // 2층 기둥 → 지붕
		assertThat(HOUSE.canMove(4, 2, true, 3, 2, false)).isTrue(); // 지붕 → 땅(뛰어내린다)
		// 시야: 지붕 두께 안을 지나면 가려진다
		assertThat(HOUSE.blocksAt(5.5, 3.5, 1.3)).isFalse();
		assertThat(HOUSE.blocksAt(5.5, 3.5, 1.5)).isTrue();
		assertThat(HOUSE.blocksAt(5.5, 3.5, 1.7)).isFalse();
	}

	@Test
	void 땅에서_건물_안으로_걸어_들어가고_안에서_뛰어도_지붕을_뚫지_못한다() {
		World w = world(HOUSE);
		Human h = w.human(1);
		w.teleport(1, 2.5, 2.5);

		walk(w, 15, 1, 0);
		assertThat(h.x).isGreaterThan(5.0);
		assertThat(h.z).isZero();
		assertThat(HOUSE.isUnder(h.x, h.y, h.z)).isTrue();

		double top = 0;
		for (int i = 0; i < 20; i++) {
			walk(w, 1, 0, 0, i == 0);
			top = Math.max(top, h.z);
		}
		assertThat(top).isLessThan(UP - Rules.STEP_UP); // 지붕 아래에서 멈춘다
		assertThat(h.z).isZero();
		assertThat(h.grounded).isTrue();
	}

	@Test
	void 상자에서_걸어가면_건물_안으로_내려서고_뛰면_지붕_위에_올라선다() {
		World w = world(HOUSE);
		Human h = w.human(1);
		w.teleport(1, 3.5, 3.5); // 상자 위
		walk(w, 10, 1, 0);
		assertThat(h.x).isGreaterThan(4.3);
		assertThat(h.z).isZero(); // 걸어서는 건물 안으로

		w.teleport(1, 3.5, 3.5);
		walk(w, 1, 1, 0, true);
		walk(w, 14, 1, 0);
		assertThat(h.z).isEqualTo(UP); // 뛰면 지붕 위로
		assertThat(h.grounded).isTrue();
		assertThat(h.x).isGreaterThan(4.3);
		assertThat(HOUSE.isUnder(h.x, h.y, h.z)).isFalse();
	}

	@Test
	void 지붕_가장자리에서_걸어_나가면_땅으로_떨어진다() {
		World w = world(HOUSE);
		Human h = w.human(1);
		w.teleport(1, 5.5, 2.5);
		h.z = UP; // 지붕 위

		walk(w, 3, 0, -1);
		assertThat(h.z).isEqualTo(UP); // 걸쳐 있는 동안은 지붕 위
		walk(w, 25, 0, -1);
		assertThat(h.y).isLessThan(2.0);
		assertThat(h.z).isZero();
	}

	@Test
	void 사다리로_기둥에_올라_지붕_위를_걷는다() {
		World w = world(HOUSE);
		Human h = w.human(1);
		w.teleport(1, 10.5, 3.5);

		walk(w, 40, -1, 0); // 사다리 → 2층 기둥 → 지붕
		assertThat(h.z).isEqualTo(UP);
		assertThat(h.x).isLessThan(8.0);
		assertThat(HOUSE.isUnder(h.x, h.y, h.z)).isFalse();
	}

	@Test
	void 건물_안과_지붕_위는_서로_쏠_수_없다() {
		World w = world(HOUSE);
		w.teleport(1, 4.5, 3.5); // 건물 안
		Zombie above = w.placeZombie(6.5, 3.5, 0);
		above.z = UP; // 지붕 위
		shoot(w, 0);
		assertThat(above.hp()).isEqualTo(ZombieType.NORMAL.hp()); // 지붕에 가려 안 맞는다

		World w2 = world(HOUSE);
		w2.teleport(1, 4.5, 3.5);
		Zombie inside = w2.placeZombie(6.5, 3.5, 0); // 같은 건물 안
		seq = 1;
		now = T;
		shoot(w2, 0);
		assertThat(inside.hp()).isEqualTo(ZombieType.NORMAL.hp() - Gun.PISTOL.damage());
	}

	@Test
	void 좀비는_지붕_위의_사람에게_상자나_사다리로_올라온다() {
		World w = world(HOUSE);
		Human h = w.human(1);
		w.teleport(1, 5.5, 3.5);
		h.z = UP; // 지붕 위
		Zombie z = w.placeZombie(1.5, 5.5, 3.0);

		boolean reached = false;
		for (int i = 0; i < 600 && !reached; i++) {
			w.step(now);
			now += Rules.DT;
			reached = z.grounded && z.z == UP && HOUSE.roofAt((int) Math.floor(z.x), (int) Math.floor(z.y)) > 0;
		}
		assertThat(reached).isTrue();
	}

	@Test
	void 좀비는_건물_안의_사람에게_걸어_들어오고_지붕_위의_좀비는_뛰어내려_들어온다() {
		World w = world(HOUSE);
		Human h = w.human(1);
		w.teleport(1, 5.5, 3.5); // 건물 안
		Zombie ground = w.placeZombie(10.5, 5.5, 3.0);
		for (int i = 0; i < 80; i++) {
			w.step(now);
			now += Rules.DT;
			assertThat(ground.z).isLessThan(0.5); // 땅의 좀비는 지붕으로 올라가지 않는다
		}
		assertThat(h.hp()).isLessThan(Rules.PLAYER_HP); // 걸어 들어와서 때렸다

		World w2 = world(HOUSE);
		w2.teleport(1, 5.5, 3.5); // 건물 안
		Zombie roof = w2.placeZombie(6.5, 3.5, 3.0);
		roof.z = UP; // 사람 바로 위의 지붕에서 시작
		boolean inside = false;
		for (int i = 0; i < 200 && !inside; i++) {
			w2.step(now);
			now += Rules.DT;
			assertThat(w2.human(1).hp()).isEqualTo(Rules.PLAYER_HP); // 지붕 위에서는 건물 안의 사람을 못 때린다
			inside = roof.grounded && roof.z == 0 && HOUSE.isUnder(roof.x, roof.y, roof.z);
		}
		assertThat(inside).isTrue(); // 지붕에서 뛰어내려 건물 안으로 들어왔다
	}
}
