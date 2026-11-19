package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Random;

import org.junit.jupiter.api.Test;

/** 동시에 맵에 있는 좀비 수의 상한: 플레이어 한 명당 Rules.ZOMBIES_PER_PLAYER마리 */
class ZombieCapTest {

	private static final GameMap MAP = MapLoader.loadResource("maps/warehouse.json");

	/** players명이 있는 판을 seconds초 돌리며, 상한에 닿을 때마다 좀비를 모두 쓰러뜨린다. [가장 많았던 수, 나온 좀비 수]를 돌려준다. */
	private static int[] run(int players, double seconds) {
		World world = new World(MAP, new Random(3));
		world.setDifficulty(Difficulty.VERY_HARD); // 웨이브가 가장 크고 잦다
		for (int p = 1; p <= players; p++) {
			world.spawn(p);
		}
		int cap = Rules.ZOMBIES_PER_PLAYER * players;
		int most = 0;
		int maxId = 0;
		for (double t = Rules.SPAWN_PROTECTION_SECONDS; t < seconds; t += Rules.DT) {
			world.step(t);
			most = Math.max(most, world.zombies().size());
			assertThat(world.zombies().size()).isLessThanOrEqualTo(cap);
			for (Zombie z : world.zombies()) {
				maxId = Math.max(maxId, z.id());
			}
			if (world.zombies().size() == cap) {
				for (Zombie z : world.zombies()) {
					z.dead = true; // 다음 틱에 치워진다 → 자리가 나면 기다리던 좀비가 이어서 나와야 한다
				}
			}
		}
		return new int[] { most, maxId };
	}

	@Test
	void 혼자면_좀비가_동시에_일곱_마리를_넘지_않고_쓰러뜨리면_이어서_나온다() {
		int[] r = run(1, 40);

		assertThat(r[0]).isEqualTo(Rules.ZOMBIES_PER_PLAYER); // 상한까지는 찬다
		assertThat(r[1]).isGreaterThan(Rules.ZOMBIES_PER_PLAYER * 2); // 쓰러진 만큼 계속 나왔다
	}

	@Test
	void 상한은_플레이어_수에_비례한다() {
		int[] r = run(3, 40);

		assertThat(r[0]).isEqualTo(Rules.ZOMBIES_PER_PLAYER * 3);
		assertThat(r[1]).isGreaterThan(Rules.ZOMBIES_PER_PLAYER * 3);
	}
}
