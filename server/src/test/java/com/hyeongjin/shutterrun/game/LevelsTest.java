package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

/** 층(1층·2층·계단) 규칙: 이동, 길찾기, 사격, 접촉, 출현 */
class LevelsTest {

	/**
	 * 2층 단상이 있는 맵. 2층은 (7~9, 1~3), 계단은 (6,2) 하나(양옆 (6,1)·(6,3)은 벽).
	 * 단상의 동쪽(x=10)과 남쪽(y=4)은 벽 없이 1층과 맞닿은 난간이다.
	 */
	private static final List<String> ROWS = List.of(
			"############",
			"#S....#....#",
			"#..........#",
			"#.....#....#",
			"#..........#",
			"#Z........E#",
			"############");
	private static final List<String> LEVELS = List.of(
			"000000000000",
			"000000011100",
			"000000s11100",
			"000000011100",
			"000000000000",
			"000000000000",
			"000000000000");
	private static final GameMap DECK = MapLoader.parse(new MapLoader.MapFile("d", "deck", 12, 7, ROWS, LEVELS));

	/** 보호 시간(3초)이 지났고 첫 웨이브(5초) 전인 시각 */
	private static final double T = 3.5;
	private static final double R = Rules.PLAYER_RADIUS;

	private long seq = 1;
	private double now = T;

	private World world() {
		World w = new World(DECK, new Random(1));
		w.spawn(1);
		return w;
	}

	/** 사람 1을 (mx, my) 방향으로 ticks틱 걷게 한다. */
	private void walk(World w, int ticks, double mx, double my) {
		for (int i = 0; i < ticks; i++) {
			w.setInput(1, seq++, mx, my, 0);
			w.step(now);
			now += Rules.DT;
		}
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
		assertThat(DECK.levelAt(5, 2)).isEqualTo(GameMap.LEVEL_GROUND);
		assertThat(DECK.levelAt(6, 2)).isEqualTo(GameMap.LEVEL_STAIRS);
		assertThat(DECK.levelAt(8, 2)).isEqualTo(GameMap.LEVEL_UPPER);
		assertThat(DECK.levelAt(6, 1)).isEqualTo(GameMap.LEVEL_GROUND); // 벽 칸은 1층으로 본다
		assertThat(DECK.levelAt(-1, 99)).isEqualTo(GameMap.LEVEL_GROUND); // 맵 밖
		assertThat(DECK.levels()).hasSize(7);
		assertThat(DECK.levels().get(2)).isEqualTo("000000s11100");
	}

	@Test
	void 층이_없거나_모두_아래층이면_층_없는_맵이다() {
		GameMap flat = MapLoader.parse(new MapLoader.MapFile("f", "flat", 12, 7, ROWS));
		GameMap zeros = MapLoader.parse(new MapLoader.MapFile("f", "flat", 12, 7, ROWS,
				java.util.Collections.nCopies(7, "000000000000")));

		for (GameMap m : List.of(flat, zeros)) {
			assertThat(m.hasLevels()).isFalse();
			assertThat(m.levels()).isNull(); // 화면으로 보내지 않는다
			assertThat(m.levelAt(8, 2)).isEqualTo(GameMap.LEVEL_GROUND);
			assertThat(m.canPass(9, 2, 10, 2)).isTrue();
		}
	}

	@Test
	void 벽_칸의_층_값은_무시한다() {
		List<String> levels = new ArrayList<>(LEVELS);
		levels.set(0, "1s1s1s1s1s1s"); // 맨 윗줄은 모두 벽
		GameMap map = MapLoader.parse(new MapLoader.MapFile("d", "deck", 12, 7, ROWS, levels));

		assertThat(map.levelAt(3, 0)).isEqualTo(GameMap.LEVEL_GROUND);
		assertThat(map.levels().get(0)).isEqualTo("000000000000");
	}

	@Test
	void 층_줄의_크기나_글자가_틀리면_거절() {
		List<String> shortRows = LEVELS.subList(0, 6);
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("d", "d", 12, 7, ROWS, shortRows)))
				.isInstanceOf(MapLoader.InvalidMapException.class).hasMessageContaining("levels row count");

		List<String> shortLine = new ArrayList<>(LEVELS);
		shortLine.set(3, "00000");
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("d", "d", 12, 7, ROWS, shortLine)))
				.isInstanceOf(MapLoader.InvalidMapException.class).hasMessageContaining("levels row 3");

		List<String> badChar = new ArrayList<>(LEVELS);
		badChar.set(4, "000000200000");
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("d", "d", 12, 7, ROWS, badChar)))
				.isInstanceOf(MapLoader.InvalidMapException.class).hasMessageContaining("unknown level '2'");
	}

	@Test
	void 시작_지점과_좀비_출현_지점과_탈출구는_아래층이어야_한다() {
		for (int[] at : new int[][] { { 1, 1 }, { 1, 5 }, { 10, 5 } }) { // S, Z, E
			List<String> levels = new ArrayList<>(LEVELS);
			StringBuilder row = new StringBuilder(levels.get(at[1]));
			row.setCharAt(at[0], '1');
			levels.set(at[1], row.toString());
			assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("d", "d", 12, 7, ROWS, levels)))
					.isInstanceOf(MapLoader.InvalidMapException.class).hasMessageContaining("ground level");
		}
	}

	@Test
	void 계단_없이_위층을_건너야_하는_탈출구는_갈_수_없는_것으로_본다() {
		List<String> rows = List.of("#######", "#S.Z.E#", "#######");
		List<String> blocked = List.of("0000000", "0000100", "0000000"); // (4,1)이 2층: Z와 E 사이를 막는다
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("x", "x", 7, 3, rows, blocked)))
				.isInstanceOf(MapLoader.InvalidMapException.class).hasMessageContaining("unreachable");

		List<String> stairs = List.of("0000000", "0000s00", "0000000"); // 그 칸이 계단이면 지나갈 수 있다
		assertThat(MapLoader.parse(new MapLoader.MapFile("x", "x", 7, 3, rows, stairs)).hasLevels()).isTrue();
	}

	// ---------------------------------------------------------------- 이동

	@Test
	void 층_사이는_계단으로만_걸어갈_수_있다() {
		assertThat(DECK.canPass(9, 2, 10, 2)).isFalse(); // 2층 → 1층(난간)
		assertThat(DECK.canPass(10, 2, 9, 2)).isFalse();
		assertThat(DECK.canPass(8, 3, 8, 4)).isFalse();
		assertThat(DECK.canPass(5, 2, 6, 2)).isTrue(); // 1층 → 계단
		assertThat(DECK.canPass(6, 2, 7, 2)).isTrue(); // 계단 → 2층
		assertThat(DECK.canPass(8, 1, 9, 2)).isTrue(); // 2층 안의 대각선
		// 대각선: 네 칸에 1층과 2층이 함께 있으면 안 된다. (9,4)→(10,3)은 둘 다 1층이지만 옆 칸 (9,3)이 2층
		assertThat(DECK.canPass(9, 4, 10, 3)).isFalse();
		assertThat(DECK.canPass(10, 4, 10, 3)).isTrue();
	}

	@Test
	void 사람은_아래층에서_위층_칸으로_들어가지_못한다() {
		World w = world();
		w.teleport(1, 10.5, 2.5); // 단상 동쪽의 1층
		walk(w, 10, -1, 0); // 서쪽(단상 쪽)으로

		Human h = w.human(1);
		assertThat(h.x).isCloseTo(10 + R, within(1e-3)); // 난간에 막힌다
		assertThat(DECK.levelAt(h.x, h.y)).isEqualTo(GameMap.LEVEL_GROUND);

		w.teleport(1, 8.5, 4.5); // 단상 남쪽의 1층
		walk(w, 10, 0, -1); // 북쪽(단상 쪽)으로
		assertThat(h.y).isCloseTo(4 + R, within(1e-3));
	}

	@Test
	void 사람은_위층에서_아래층_칸으로_내려가지_못한다() {
		World w = world();
		w.teleport(1, 8.5, 2.5); // 단상 위
		walk(w, 10, 1, 0);

		Human h = w.human(1);
		assertThat(h.x).isCloseTo(10 - R, within(1e-3)); // 동쪽 난간
		assertThat(DECK.levelAt(h.x, h.y)).isEqualTo(GameMap.LEVEL_UPPER);

		walk(w, 10, 0, 1);
		assertThat(h.y).isCloseTo(4 - R, within(1e-3)); // 남쪽 난간
		assertThat(DECK.levelAt(h.x, h.y)).isEqualTo(GameMap.LEVEL_UPPER);
	}

	@Test
	void 계단으로_위층에_올라가고_다시_내려온다() {
		World w = world();
		w.teleport(1, 5.5, 2.5); // 계단 서쪽의 1층
		Human h = w.human(1);

		walk(w, 12, 1, 0); // 0.2타일 × 12 = 2.4타일
		assertThat(DECK.levelAt(h.x, h.y)).isEqualTo(GameMap.LEVEL_UPPER);
		assertThat(h.x).isCloseTo(7.9, within(1e-6));

		walk(w, 15, -1, 0);
		assertThat(DECK.levelAt(h.x, h.y)).isEqualTo(GameMap.LEVEL_GROUND);
		assertThat(h.x).isLessThan(6);
	}

	// ---------------------------------------------------------------- 좀비 길찾기

	@Test
	void 흐름장은_난간을_넘지_않고_계단으로_돌아간다() {
		FlowField f = new FlowField(DECK);
		f.update(new int[] { 1 * DECK.width() + 8 }); // 사람이 2층 (8,1)에 있다

		assertThat(f.distAt(9, 1)).isEqualTo(1); // 같은 2층
		assertThat(f.distAt(6, 2)).isEqualTo(2); // 계단: (8,1) → (7,2) → (6,2)
		assertThat(f.distAt(5, 2)).isEqualTo(3);
		assertThat(f.canStep(10, 1, 9, 1)).isFalse(); // 바로 옆이지만 1층 → 2층은 못 간다
		// (10,1)은 단상 바로 옆 1층: 계단까지 단상을 남쪽으로 돌아가야 한다
		// (5,2) 3 → (5,3) 4 → (5,4) 5 → (6,4)…(10,4) 10 → (10,3) 11 → (10,2) 12 → (10,1) 13
		// (벽 모서리 (6,3)과 단상 모서리 (9,3) 때문에 대각선으로 질러가지 못한다)
		assertThat(f.distAt(10, 1)).isEqualTo(13);
	}

	@Test
	void 좀비는_계단으로_돌아서_위층의_사람에게_온다() {
		World w = world();
		w.teleport(1, 8.5, 1.5); // 2층
		Zombie z = w.placeZombie(10.5, 1.5, 3.0); // 바로 옆 1층

		boolean usedStairs = false;
		boolean reached = false;
		for (int i = 0; i < 300 && !reached; i++) {
			int before = DECK.levelAt(z.x, z.y);
			w.step(now);
			now += Rules.DT;
			int after = DECK.levelAt(z.x, z.y);
			// 1층에서 2층으로(또는 반대로) 한 틱에 건너뛰지 않는다
			assertThat(GameMap.levelsMeet(before, after)).isTrue();
			usedStairs |= after == GameMap.LEVEL_STAIRS;
			reached = after == GameMap.LEVEL_UPPER;
		}

		assertThat(usedStairs).isTrue();
		assertThat(reached).isTrue();
	}

	// ---------------------------------------------------------------- 사격

	@Test
	void 위층에서_아래층의_좀비를_쏠_수_있다() {
		World w = world();
		w.teleport(1, 8.5, 2.5); // 2층
		Zombie east = w.placeZombie(10.5, 2.5, 0); // 동쪽 난간 아래 1층

		shoot(w, 0);

		assertThat(east.hp()).isEqualTo(ZombieType.NORMAL.hp() - Gun.PISTOL.damage());
	}

	@Test
	void 위층에서_쏜_탄은_계단과_아래층_위를_지나간다() {
		World w = world();
		w.teleport(1, 8.5, 2.5); // 2층
		Zombie west = w.placeZombie(3.5, 2.5, 0); // 계단 너머 서쪽 1층
		Zombie onStairs = w.placeZombie(6.5, 2.5, 0);
		w.giveGun(1, Gun.RIFLE); // 관통: 계단 위 좀비와 1층 좀비를 함께

		shoot(w, Math.PI);

		assertThat(w.zombies()).doesNotContain(west, onStairs);
	}

	@Test
	void 아래층에서는_위층의_좀비를_쏠_수_없다() {
		World w = world();
		w.teleport(1, 10.5, 2.5); // 동쪽 1층
		Zombie upper = w.placeZombie(8.5, 2.5, 0); // 2층
		Zombie beyond = w.placeZombie(4.5, 2.5, 0); // 단상 너머 1층
		w.giveGun(1, Gun.RIFLE);

		List<GameEvent> events = shoot(w, Math.PI);

		assertThat(upper.hp()).isEqualTo(ZombieType.NORMAL.hp());
		assertThat(beyond.hp()).isEqualTo(ZombieType.NORMAL.hp()); // 단상이 벽처럼 막는다
		GameEvent shot = events.stream().filter(e -> e.kind().equals("shot")).findFirst().orElseThrow();
		assertThat(shot.zombie()).isNull();
		assertThat(shot.x2()).isCloseTo(10.0, within(0.11)); // 궤적은 난간(x=10)에서 끝난다
	}

	@Test
	void 계단_위의_좀비는_아래층에서_쏠_수_있다() {
		World w = world();
		w.teleport(1, 3.5, 2.5); // 서쪽 1층
		Zombie onStairs = w.placeZombie(6.5, 2.5, 0);
		Zombie upper = w.placeZombie(8.5, 2.5, 0);
		w.giveGun(1, Gun.RIFLE);

		shoot(w, 0);

		assertThat(w.zombies()).doesNotContain(onStairs);
		assertThat(upper.hp()).isEqualTo(ZombieType.NORMAL.hp()); // 탄은 2층 칸 앞에서 멈춘다
	}

	@Test
	void 바주카_폭발도_아래층에서_쏘면_위층의_좀비에게_닿지_않는다() {
		World w = world();
		w.teleport(1, 10.5, 2.5);
		w.giveGun(1, Gun.BAZOOKA);
		Zombie upper = w.placeZombie(8.5, 2.5, 0); // 폭발 범위 안이지만 2층
		Zombie ground = w.placeZombie(10.5, 4.5, 0); // 폭발 범위 안의 1층

		shoot(w, Math.PI); // 난간에 맞고 터진다

		assertThat(upper.hp()).isEqualTo(ZombieType.NORMAL.hp());
		assertThat(w.zombies()).doesNotContain(ground);
	}

	@Test
	void 시야도_아래층에서는_위층이_안_보이고_위층에서는_아래가_보인다() {
		World w = world();

		assertThat(w.lineOfSight(10.5, 2.5, 8.5, 2.5)).isFalse(); // 1층 → 2층 위
		assertThat(w.lineOfSight(10.5, 2.5, 4.5, 2.5)).isFalse(); // 1층 → 단상 너머 1층
		assertThat(w.lineOfSight(8.5, 2.5, 10.5, 2.5)).isTrue(); // 2층 → 1층
		assertThat(w.lineOfSight(8.5, 2.5, 3.5, 2.5)).isTrue(); // 2층 → 계단 너머 1층
		assertThat(w.lineOfSight(10.5, 4.5, 2.5, 4.5)).isTrue(); // 1층끼리
	}

	// ---------------------------------------------------------------- 접촉·줍기

	@Test
	void 층이_다른_좀비는_닿아_있어도_사람을_공격하지_못한다() {
		World w = world();
		w.teleport(1, 9.6, 1.5); // 2층 난간 끝
		w.placeZombie(10.2, 1.5, 0); // 난간 바로 아래 1층(원이 겹치는 거리)

		w.step(now);

		assertThat(w.human(1).hp()).isEqualTo(Rules.PLAYER_HP);
		assertThat(w.drainEvents()).noneMatch(e -> e.kind().equals("hurt"));
	}

	@Test
	void 같은_층이면_같은_거리에서_공격당한다() {
		World w = world();
		w.teleport(1, 9.6, 4.5); // 둘 다 1층
		w.placeZombie(10.2, 4.5, 0);

		w.step(now);

		assertThat(w.human(1).hp()).isEqualTo(Rules.PLAYER_HP - 1);
	}

	@Test
	void 층이_다른_곳의_아이템은_줍지_못한다() {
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
		world.setDifficulty(Difficulty.VERY_HARD); // 웨이브가 크고 잦다
		world.spawn(1);

		int maxId = 0;
		for (double t = 3.0; t < 30.0; t += Rules.DT) {
			world.step(t);
			for (Zombie z : world.zombies()) {
				maxId = Math.max(maxId, z.id());
				// 사람이 1층에 있으므로 좀비는 2층(막다른 곳)으로 갈 일이 없다. 2층에 있다면 거기서 생긴 것이다.
				assertThat(big.levelAt(z.x(), z.y())).isEqualTo(GameMap.LEVEL_GROUND);
			}
		}
		assertThat(maxId).isGreaterThanOrEqualTo(Rules.ZOMBIES_PER_PLAYER); // 충분히 많이 나왔다
	}
}
