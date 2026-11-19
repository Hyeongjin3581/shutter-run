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

	// ---------------------------------------------------------------- 출현(준비 40초 뒤)

	@Test
	void 준비_40초_동안은_좀비가_없고_그_뒤_2초에_걸쳐_사람_수_곱하기_7마리가_나온다() {
		GameMap warehouse = MapLoader.loadResource("maps/warehouse.json");
		World world = new World(warehouse, new Random(1));
		world.spawn(1);
		world.spawn(2);

		for (double t = 0; t < Rules.PREP_SECONDS - Rules.DT / 2; t += Rules.DT) {
			world.step(t);
			assertThat(world.zombies()).isEmpty();
		}

		world.step(Rules.PREP_SECONDS);
		int expected = Rules.ZOMBIES_PER_PLAYER * 2;
		assertThat(world.zombies()).isNotEmpty().hasSizeLessThan(expected); // 한꺼번에 나오지 않는다

		for (int t = 1; t <= Rules.FIRST_SPAWN_SECONDS * Rules.TICK_RATE; t++) {
			world.step(Rules.PREP_SECONDS + t * Rules.DT);
		}
		assertThat(world.zombies()).hasSize(expected);
		assertThat(world.drainEvents()).noneMatch(e -> e.kind().equals("wave") || e.kind().equals("exitOpened"));
		assertThat(world.wave()).isZero();
	}

	@Test
	void 인간이_가까이_있는_출현_지점에서는_나오지_않는다() {
		World world = new World(DETOUR, new Random(1));
		Human h = world.spawn(1);
		// 유일한 출현 지점 Z(8,1) 바로 옆으로 옮긴다
		world.setInput(1, 1, 0, 0, 0);
		h.x = 7.5;
		h.y = 2.5;

		world.step(Rules.PREP_SECONDS);
		world.step(Rules.PREP_SECONDS + Rules.DT);

		assertThat(world.zombies()).isEmpty();
	}

	@Test
	void 좀비_수는_상한을_넘지_않는다() {
		GameMap warehouse = MapLoader.loadResource("maps/warehouse.json");
		World world = new World(warehouse, new Random(1));
		world.spawn(1);
		for (int i = 0; i < Rules.MAX_ZOMBIES; i++) {
			world.placeZombie(20.5, 2.5, 0);
		}

		world.step(Rules.PREP_SECONDS);
		world.step(Rules.PREP_SECONDS + 1);

		assertThat(world.zombies()).hasSize(Rules.MAX_ZOMBIES);
	}

	@Test
	void 좀비_속도는_버티기_30초마다_0_1씩_빨라지고_0_5까지만_오른다() {
		assertThat(Rules.zombieSpeed(0, Difficulty.NORMAL)).isEqualTo(1.7);
		assertThat(Rules.zombieSpeed(Rules.PREP_SECONDS, Difficulty.NORMAL)).isEqualTo(1.7);
		assertThat(Rules.zombieSpeed(Rules.PREP_SECONDS + 29.9, Difficulty.NORMAL)).isEqualTo(1.7);
		assertThat(Rules.zombieSpeed(Rules.PREP_SECONDS + 30, Difficulty.NORMAL)).isCloseTo(1.8, org.assertj.core.data.Offset.offset(1e-9));
		assertThat(Rules.zombieSpeed(Rules.PREP_SECONDS + 149, Difficulty.NORMAL)).isCloseTo(2.1, org.assertj.core.data.Offset.offset(1e-9));
		assertThat(Rules.zombieSpeed(Rules.ROUND_SECONDS, Difficulty.NORMAL)).isCloseTo(2.2, org.assertj.core.data.Offset.offset(1e-9));
		assertThat(Rules.zombieSpeed(1000, Difficulty.NORMAL)).isCloseTo(2.2, org.assertj.core.data.Offset.offset(1e-9));
		assertThat(Rules.zombieSpeed(Rules.PREP_SECONDS, Difficulty.HARD)).isCloseTo(1.8, org.assertj.core.data.Offset.offset(1e-9));
		assertThat(Rules.zombieSpeed(Rules.PREP_SECONDS, Difficulty.VERY_HARD)).isCloseTo(1.9, org.assertj.core.data.Offset.offset(1e-9));
	}
}
