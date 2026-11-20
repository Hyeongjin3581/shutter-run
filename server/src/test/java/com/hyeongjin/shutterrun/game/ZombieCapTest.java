package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Random;

import org.junit.jupiter.api.Test;

/**
 * 좀비 수(규칙서 docs/stage-spec.md 2·3장): 동시에 사람 수 × Rules.ZOMBIES_PER_PLAYER(40)마리, 전체 Rules.MAX_ZOMBIES(150)까지.
 * 넘는 만큼은 버리지 않고 자리가 날 때까지 기다린다. 탱커·돌격은 동시에 2마리까지.
 */
class ZombieCapTest {

	private static final GameMap MAP = MapLoader.loadResource("maps/flat-warehouse.json");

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

	/** players명이 있는 판을 seconds초 돌린다(좀비는 쓰러뜨리지 않는다). 가장 많았던 수를 돌려준다. */
	private static int most(World world, int cap, double seconds) {
		int most = 0;
		for (int tick = 0; tick < seconds * Rules.TICK_RATE; tick++) {
			world.step(tick * Rules.DT);
			most = Math.max(most, world.zombies().size());
			assertThat(world.zombies().size()).isLessThanOrEqualTo(cap);
		}
		return most;
	}

	@Test
	void 상한은_한_명에_40마리이고_전체_150마리다() {
		assertThat(Rules.ZOMBIES_PER_PLAYER).isEqualTo(40);
		assertThat(Rules.MAX_ZOMBIES).isEqualTo(150);
		for (Difficulty d : Difficulty.values()) {
			assertThat(d.maxZombies()).isEqualTo(Rules.MAX_ZOMBIES);
		}
	}

	@Test
	void 혼자면_좀비가_동시에_40마리를_넘지_않고_쓰러뜨리면_기다리던_좀비가_이어서_나온다() {
		World world = world(1, Difficulty.VERY_HARD); // 웨이브가 가장 크고 잦다
		int cap = Rules.ZOMBIES_PER_PLAYER;

		// 웨이브 5 + 10 + 15 + 20 = 50마리 → 40마리에서 멈춘다
		assertThat(most(world, cap, 45)).isEqualTo(cap);
		int lastId = world.zombies().stream().mapToInt(Zombie::id).max().orElseThrow();

		// 열 마리를 쓰러뜨리면 기다리던 좀비가 그 자리를 채운다
		for (int i = 0; i < 10; i++) {
			world.zombies().get(i).dead = true;
		}
		for (int tick = 0; tick < 40; tick++) {
			world.step(45 + tick * Rules.DT);
		}
		assertThat(world.zombies()).hasSize(cap);
		assertThat(world.zombies().stream().mapToInt(Zombie::id).max().orElseThrow()).isGreaterThan(lastId);
	}

	@Test
	void 네_명이면_전체_상한_150마리에서_멈춘다() {
		World world = world(4, Difficulty.VERY_HARD);

		// 웨이브 20 + 40 + 60 + 80 = 200마리 → 150마리에서 멈춘다(4 × 40 = 160이 아니라)
		assertThat(most(world, Rules.MAX_ZOMBIES, 45)).isEqualTo(Rules.MAX_ZOMBIES);
	}

	@Test
	void 사람이_탈출하면_남은_사람_수로_상한을_센다() {
		World world = world(2, Difficulty.NORMAL);
		assertThat(world.activeHumans()).isEqualTo(2);

		world.human(2).escaped = true;

		assertThat(world.activeHumans()).isEqualTo(1);
	}

	@Test
	void 탱커와_돌격_좀비는_동시에_두_마리까지만_나온다() {
		assertThat(ZombieType.TANK.maxAlive()).isEqualTo(2);
		assertThat(ZombieType.CHARGER.maxAlive()).isEqualTo(2);
		assertThat(ZombieType.RUNNER.maxAlive()).isEqualTo(Integer.MAX_VALUE);

		World world = world(4, Difficulty.VERY_HARD);
		// 이미 두 마리씩 있다 → 새로 뽑힌 탱커·돌격은 일반 좀비로 바뀐다
		for (int i = 0; i < 2; i++) {
			world.placeZombie(20.5 + i, 2.5, 0, ZombieType.TANK);
			world.placeZombie(20.5 + i, 3.5, 0, ZombieType.CHARGER);
		}
		int specials = 0;
		int lastId = world.zombies().stream().mapToInt(Zombie::id).max().orElseThrow();
		for (int tick = 0; tick < 140 * Rules.TICK_RATE; tick++) {
			world.step(tick * Rules.DT);
			assertThat(world.aliveOfType(ZombieType.TANK)).isEqualTo(2);
			assertThat(world.aliveOfType(ZombieType.CHARGER)).isEqualTo(2);
			for (Zombie z : world.zombies()) {
				if (z.id() > lastId) {
					lastId = z.id();
					if (!z.type().plain()) {
						specials++;
					}
					z.dead = true; // 새로 나온 좀비는 바로 치운다(상한에 걸리지 않게)
				}
			}
		}
		assertThat(world.wave()).isGreaterThanOrEqualTo(5); // 탱커(4웨이브)·돌격(5웨이브)이 뽑힐 수 있는 때까지 돌렸다
		assertThat(specials).isGreaterThan(50);
	}
}
