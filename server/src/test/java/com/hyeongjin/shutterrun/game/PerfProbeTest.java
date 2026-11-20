package com.hyeongjin.shutterrun.game;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * 부하 측정(평소 테스트에서는 돌지 않는다): PERF=1 ./gradlew test --tests PerfProbeTest -i
 * 사람 3명 + 좀비 약 200마리(매우 어려움)로 한 틱(World.step)에 걸리는 시간을 맵별로 잰다. 틱 예산은 50ms.
 */
@EnabledIfEnvironmentVariable(named = "PERF", matches = "1")
class PerfProbeTest {

	private static final int ZOMBIES = 200;

	@Test
	void 좀비_200마리_한_틱_시간() {
		for (String id : List.of("flat-warehouse", "flat-subway", "villa", "italy")) {
			measure(id);
		}
	}

	private static void measure(String id) {
		GameMap map = MapLoader.loadResource("maps/" + id + ".json");
		Random random = new Random(7);
		World world = new World(map, random);
		world.setDifficulty(Difficulty.VERY_HARD);
		for (int p = 1; p <= 3; p++) {
			world.spawn(p);
		}
		List<GameMap.Tile> floor = new ArrayList<>();
		for (int y = 1; y < map.height() - 1; y++) {
			for (int x = 1; x < map.width() - 1; x++) {
				if (!map.isWall(x, y) && map.levelAt(x, y) == GameMap.LEVEL_GROUND) {
					floor.add(new GameMap.Tile(x, y));
				}
			}
		}
		ZombieType[] types = ZombieType.values();
		int warm = 300;
		int ticks = 1000;
		long[] ns = new long[ticks];
		int maxZombies = 0;
		for (int t = 0; t < warm + ticks; t++) {
			// 좀비 수를 200마리로 유지(죽은 만큼 다시 넣는다)
			while (world.zombies().size() < ZOMBIES) {
				GameMap.Tile tile = floor.get(random.nextInt(floor.size()));
				world.spawnZombie(tile.cx(), tile.cy(), 1.9, types[random.nextInt(types.length)]);
			}
			double time = Rules.SPAWN_PROTECTION_SECONDS + t * Rules.DT;
			for (int p = 1; p <= 3; p++) {
				double a = (t / 40 + p) * 1.3; // 2초마다 방향을 바꾸며 움직이고 계속 쏜다
				world.setInput(p, t, Math.cos(a), Math.sin(a), a + t * 0.05, true);
			}
			long start = System.nanoTime();
			world.step(time);
			world.drainEvents();
			long took = System.nanoTime() - start;
			if (t >= warm) {
				ns[t - warm] = took;
				maxZombies = Math.max(maxZombies, world.zombies().size());
			}
		}
		Arrays.sort(ns);
		double avg = Arrays.stream(ns).average().orElse(0) / 1e6;
		System.out.printf("PERF %-10s %dx%d zombies<=%d  avg %.3f ms  p95 %.3f ms  p99 %.3f ms  max %.3f ms%n", id,
				map.width(), map.height(), maxZombies, avg, ns[(int) (ticks * 0.95)] / 1e6, ns[(int) (ticks * 0.99)] / 1e6,
				ns[ticks - 1] / 1e6);
	}
}
