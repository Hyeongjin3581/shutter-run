package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

class ZombieTest {

	private static GameMap map(String... rows) {
		return MapLoader.parse(new MapLoader.MapFile("t", "test", rows[0].length(), rows.length, List.of(rows)));
	}

	/** 가운데에 벽이 있어서 돌아가야 하는 맵. S(1,1) ↔ 오른쪽 아래 영역은 아래쪽으로만 이어진다. */
	private static final GameMap DETOUR = map(
			"##########",
			"#S...#..Z#",
			"#....#...#",
			"#....#...#",
			"#........#",
			"#.......E#",
			"##########");

	private static double time(int ticks) {
		return Rules.SPAWN_PROTECTION_SECONDS + ticks * Rules.DT;
	}

	// ---------------------------------------------------------------- 흐름장

	@Test
	void 흐름장은_인간_위치에서의_걸음_수를_구한다() {
		FlowField f = new FlowField(DETOUR);
		f.update(new int[] { 1 * DETOUR.width() + 1 }); // (1,1)

		assertThat(f.distAt(1, 1)).isZero();
		assertThat(f.distAt(4, 1)).isEqualTo(3);
		assertThat(f.distAt(2, 2)).isEqualTo(1); // 대각선도 1걸음
		// (6,1)은 벽 건너편: 아래(4행)로 돌아가야 한다.
		// (1,1)→(4,4) 대각선 3 → (5,4) 4 → (6,4) 5 (벽 모서리 (5,3) 때문에 (6,3)으로 대각선 불가) → (6,3) 6 → (6,2) 7 → (6,1) 8
		assertThat(f.distAt(6, 1)).isEqualTo(8);
		assertThat(f.distAt(5, 1)).isEqualTo(FlowField.UNREACHABLE); // 벽
	}

	@Test
	void 벽_모서리를_대각선으로_뚫고_가지_않는다() {
		FlowField f = new FlowField(DETOUR);
		// (4,3)과 (6,3) 사이에는 벽 (5,3)이 있다. (4,4)→(5,3)은 벽이고, (5,4)→(6,3)은 양옆 (6,4),(5,3) 중 (5,3)이 벽이라 금지
		assertThat(f.canStep(5, 4, 6, 3)).isFalse();
		assertThat(f.canStep(5, 4, 6, 4)).isTrue();
	}

	@Test
	void 인간이_같은_타일_안에서_움직이면_다시_계산하지_않는다() {
		FlowField f = new FlowField(DETOUR);
		int tile = 1 * DETOUR.width() + 1;

		assertThat(f.update(new int[] { tile })).isTrue();
		assertThat(f.update(new int[] { tile })).isFalse();
		assertThat(f.recomputeCount()).isEqualTo(1);
	}

	// ---------------------------------------------------------------- 좀비 이동·감염

	@Test
	void 좀비는_벽을_돌아서_인간에게_가서_네_번_때리면_쓰러뜨린다() {
		World world = new World(DETOUR, new Random(1));
		Human h = world.spawn(1); // (1.5, 1.5)
		Zombie z = world.placeZombie(7.5, 1.5, 3.0); // 벽 건너편

		for (int t = 0; t < 400 && !h.isDead(); t++) {
			world.step(time(t));
			assertThat(TileCollider.overlapsWall(DETOUR, z.x(), z.y(), Rules.ZOMBIE_RADIUS)).isFalse();
		}

		assertThat(h.isDead()).isTrue();
		List<GameEvent> events = world.drainEvents();
		// 체력 100, 한 번에 33 → 네 번째에 쓰러진다
		assertThat(events).filteredOn(e -> e.kind().equals("hurt")).hasSize(4);
		assertThat(events).contains(GameEvent.died(1, z.id()));
	}

	@Test
	void 시작_직후_보호_시간에는_닿아도_맞지_않는다() {
		World world = new World(DETOUR, new Random(1));
		Human h = world.spawn(1);
		world.placeZombie(h.x(), h.y(), 0);

		world.step(Rules.SPAWN_PROTECTION_SECONDS - Rules.DT);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP);

		world.step(Rules.SPAWN_PROTECTION_SECONDS);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - Rules.ZOMBIE_DAMAGE);
	}

	@Test
	void 한_번_맞으면_1초_동안은_다시_맞지_않는다() {
		World world = new World(DETOUR, new Random(1));
		Human h = world.spawn(1);
		world.placeZombie(h.x(), h.y(), 0);

		double t0 = Rules.SPAWN_PROTECTION_SECONDS;
		world.step(t0);
		world.step(t0 + Rules.HURT_INVULNERABLE_SECONDS - Rules.DT);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - Rules.ZOMBIE_DAMAGE);

		world.step(t0 + Rules.HURT_INVULNERABLE_SECONDS);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - 2 * Rules.ZOMBIE_DAMAGE);
	}

	@Test
	void 탈락한_인간은_움직이지_않고_좀비의_목표에서_빠진다() {
		World world = new World(DETOUR, new Random(1));
		Human h = world.spawn(1);
		world.placeZombie(h.x() + 0.3, h.y(), 0);
		for (int i = 0; i < 4; i++) { // 33 × 4 ≥ 100
			world.step(time(0) + i * Rules.HURT_INVULNERABLE_SECONDS);
		}
		assertThat(h.isDead()).isTrue();

		double x0 = h.x();
		world.setInput(1, 1, 1, 0, 0);
		world.step(time(1));

		assertThat(h.x()).isEqualTo(x0);
		assertThat(world.targetableHumanCount()).isZero();
	}

	@Test
	void 좀비끼리는_서로_밀어내서_한_점에_겹치지_않는다() {
		World world = new World(DETOUR, new Random(1));
		Zombie a = world.placeZombie(7.0, 3.5, 3.0);
		Zombie b = world.placeZombie(7.05, 3.5, 3.0);
		// 인간이 없으면 흐름장 방향은 (0, 0)이라 분리 힘만으로 움직인다.

		for (int t = 0; t < 20; t++) {
			world.step(0);
		}

		assertThat(Math.hypot(a.x() - b.x(), a.y() - b.y())).isGreaterThan(0.6);
	}

	// ---------------------------------------------------------------- 웨이브

	@Test
	void 첫_웨이브는_5초에_시작하고_2초에_걸쳐_나온다() {
		GameMap warehouse = MapLoader.loadResource("maps/flat-warehouse.json");
		World world = new World(warehouse, new Random(1));
		world.spawn(1);
		world.spawn(2);

		world.step(Rules.FIRST_WAVE_AT - Rules.DT);
		assertThat(world.zombies()).isEmpty();
		assertThat(world.wave()).isZero();

		world.step(Rules.FIRST_WAVE_AT);
		int expected = Rules.waveSize(1, 3, 2); // 보통 3 × 1웨이브 × 2명 = 6
		assertThat(world.drainEvents()).contains(GameEvent.wave(1, expected));
		assertThat(world.wave()).isEqualTo(1);
		assertThat(world.zombies()).hasSizeLessThan(expected); // 한꺼번에 나오지 않는다

		for (int t = 1; t <= Rules.WAVE_SPAWN_SECONDS * Rules.TICK_RATE; t++) {
			world.step(Rules.FIRST_WAVE_AT + t * Rules.DT);
		}
		assertThat(world.zombies()).hasSize(expected);
		// 1웨이브에는 특수좀비가 없다(일반뿐)
		assertThat(world.zombies()).allMatch(z -> z.type().plain());
	}

	@Test
	void 인간이_가까이_있는_출현_지점에서는_나오지_않는다() {
		World world = new World(DETOUR, new Random(1));
		Human h = world.spawn(1);
		// 유일한 출현 지점 Z(8,1) 바로 옆으로 옮긴다
		world.setInput(1, 1, 0, 0, 0);
		h.x = 7.5;
		h.y = 2.5;

		world.step(Rules.FIRST_WAVE_AT);
		world.step(Rules.FIRST_WAVE_AT + Rules.DT);

		assertThat(world.zombies()).isEmpty();
	}

	@Test
	void 좀비_수는_상한을_넘지_않는다() {
		GameMap warehouse = MapLoader.loadResource("maps/flat-warehouse.json");
		World world = new World(warehouse, new Random(1));
		world.spawn(1);
		for (int i = 0; i < Rules.MAX_ZOMBIES; i++) {
			world.placeZombie(20.5, 2.5, 0);
		}

		world.step(Rules.FIRST_WAVE_AT);
		world.step(Rules.FIRST_WAVE_AT + 1);

		assertThat(world.zombies()).hasSize(Rules.MAX_ZOMBIES);
	}

	@Test
	void 좀비_속도는_웨이브마다_0_05씩_빨라지고_1_9까지만_오른다() {
		org.assertj.core.data.Offset<Double> eps = org.assertj.core.data.Offset.offset(1e-9);
		assertThat(Rules.zombieSpeed(1)).isEqualTo(1.5);
		assertThat(Rules.zombieSpeed(2)).isCloseTo(1.55, eps);
		assertThat(Rules.zombieSpeed(9)).isCloseTo(1.9, eps);
		assertThat(Rules.zombieSpeed(30)).isCloseTo(1.9, eps);
		assertThat(Difficulty.NORMAL.speedBonus()).isZero();
		assertThat(Difficulty.HARD.speedBonus()).isCloseTo(0.1, eps);
		assertThat(Difficulty.VERY_HARD.speedBonus()).isCloseTo(0.2, eps);
	}
}
