package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Random;

import org.junit.jupiter.api.Test;

/** 좀비 수와 부활(규칙서 docs/survival-spec.md 3장): 사람 한 명당 Rules.ZOMBIES_PER_PLAYER마리를 유지하고, 쓰러지면 10초 뒤 다시 나온다 */
class ZombieCapTest {

	private static final GameMap MAP = MapLoader.loadResource("maps/warehouse.json");

	/** 좀비에게 맞아도 쓰러지지 않게 한다(수만 보는 테스트용) */
	private static void sturdy(Human h) {
		h.hp = 1_000_000;
		h.hurtUntil = 1e9;
		h.safeUntil = 1e9;
	}

	private static World world(int players, Difficulty difficulty) {
		World world = new World(MAP, new Random(3));
		world.setDifficulty(difficulty);
		for (int p = 1; p <= players; p++) {
			sturdy(world.spawn(p));
		}
		return world;
	}

	private static double at(int tick) {
		return Rules.PREP_SECONDS + tick * Rules.DT;
	}

	/** players명이 있는 판을 버티기 seconds초 동안 돌리며, 다 찰 때마다 좀비를 모두 쓰러뜨린다. [가장 많았던 수, 나온 좀비 수]를 돌려준다. */
	private static int[] run(int players, double seconds) {
		World world = world(players, Difficulty.VERY_HARD);
		int cap = Rules.ZOMBIES_PER_PLAYER * players;
		int most = 0;
		int maxId = 0;
		for (int tick = 0; tick < seconds * Rules.TICK_RATE; tick++) {
			world.step(at(tick));
			most = Math.max(most, world.zombies().size());
			assertThat(world.zombies().size()).isLessThanOrEqualTo(cap);
			for (Zombie z : world.zombies()) {
				maxId = Math.max(maxId, z.id());
			}
			if (world.zombies().size() == cap) {
				for (Zombie z : world.zombies()) {
					z.dead = true; // 다음 틱에 치워진다 → 10초 뒤 그만큼 다시 나와야 한다
				}
			}
		}
		return new int[] { most, maxId };
	}

	@Test
	void 혼자면_좀비가_동시에_일곱_마리를_넘지_않고_쓰러뜨리면_다시_나온다() {
		int[] r = run(1, 35);

		assertThat(r[0]).isEqualTo(Rules.ZOMBIES_PER_PLAYER); // 목표 수까지는 찬다
		assertThat(r[1]).isGreaterThan(Rules.ZOMBIES_PER_PLAYER * 2); // 쓰러진 만큼 계속 나왔다
	}

	@Test
	void 좀비_수는_플레이어_수에_비례한다() {
		int[] r = run(3, 35);

		assertThat(r[0]).isEqualTo(Rules.ZOMBIES_PER_PLAYER * 3);
		assertThat(r[1]).isGreaterThan(Rules.ZOMBIES_PER_PLAYER * 3);
	}

	@Test
	void 좀비가_쓰러지면_10초_뒤에_한_마리가_다시_나온다() {
		World world = world(1, Difficulty.NORMAL);
		int tick = 0;
		for (; tick < 3 * Rules.TICK_RATE; tick++) {
			world.step(at(tick));
		}
		assertThat(world.zombies()).hasSize(Rules.ZOMBIES_PER_PLAYER);
		assertThat(world.director().waitingRespawns()).isZero();
		int lastId = world.zombies().stream().mapToInt(Zombie::id).max().orElseThrow();

		world.zombies().get(0).dead = true; // 이번 틱에 쓰러졌다
		int killedTick = tick;
		int respawnTick = killedTick + (int) Math.round(Rules.RESPAWN_SECONDS * Rules.TICK_RATE);
		for (; tick < respawnTick; tick++) {
			world.step(at(tick));
			assertThat(world.zombies()).as("tick %d", tick).hasSize(Rules.ZOMBIES_PER_PLAYER - 1);
			assertThat(world.director().waitingRespawns()).isEqualTo(1);
		}
		// 10초가 된 틱(자리를 못 찾으면 다음 틱에 다시 시도하므로 몇 틱의 여유를 둔다)
		for (int i = 0; i < 5 && world.zombies().size() < Rules.ZOMBIES_PER_PLAYER; i++, tick++) {
			world.step(at(tick));
		}
		assertThat(world.zombies()).hasSize(Rules.ZOMBIES_PER_PLAYER);
		assertThat(world.director().waitingRespawns()).isZero();
		assertThat(world.zombies().stream().mapToInt(Zombie::id).max().orElseThrow()).isGreaterThan(lastId); // 새 좀비
	}

	@Test
	void 탱커와_돌격_좀비는_동시에_사람_수까지만_나온다() {
		World world = world(1, Difficulty.NORMAL);
		// 이미 한 마리씩 있다 → 새로 뽑힌 탱커·돌격은 일반 좀비로 바뀐다
		Zombie tank = world.placeZombie(20.5, 2.5, 0, ZombieType.TANK);
		Zombie charger = world.placeZombie(21.5, 2.5, 0, ZombieType.CHARGER);
		int spawned = 0;
		int lastId = charger.id();
		for (int tick = 0; tick < 300 * Rules.TICK_RATE; tick++) {
			world.step(at(tick));
			long tanks = world.zombies().stream().filter(z -> z.type() == ZombieType.TANK).count();
			long chargers = world.zombies().stream().filter(z -> z.type() == ZombieType.CHARGER).count();
			assertThat(tanks).isEqualTo(1);
			assertThat(chargers).isEqualTo(1);
			for (Zombie z : world.zombies()) {
				if (z.id() > lastId) {
					lastId = z.id();
					spawned++;
				}
			}
			if (world.zombies().size() == Rules.ZOMBIES_PER_PLAYER) {
				for (Zombie z : world.zombies()) {
					if (z != tank && z != charger) {
						z.dead = true;
					}
				}
			}
		}
		assertThat(spawned).isGreaterThan(100); // 탱커·돌격이 여러 번 뽑혔을 만큼 충분히 많이 나왔다
		assertThat(ZombieType.TANK.maxAlive(3)).isEqualTo(3);
		assertThat(ZombieType.CHARGER.maxAlive(8)).isEqualTo(8);
		assertThat(ZombieType.NORMAL.maxAlive(1)).isEqualTo(Integer.MAX_VALUE);
	}

	@Test
	void 사람이_나가면_좀비_목표_수도_줄어든다() {
		World world = world(2, Difficulty.NORMAL);
		for (int tick = 0; tick < 3 * Rules.TICK_RATE; tick++) {
			world.step(at(tick));
		}
		assertThat(world.zombies()).hasSize(Rules.ZOMBIES_PER_PLAYER * 2);
		assertThat(ZombieDirector.target(world)).isEqualTo(Rules.ZOMBIES_PER_PLAYER * 2);

		world.remove(2);
		assertThat(ZombieDirector.target(world)).isEqualTo(Rules.ZOMBIES_PER_PLAYER);
	}
}
