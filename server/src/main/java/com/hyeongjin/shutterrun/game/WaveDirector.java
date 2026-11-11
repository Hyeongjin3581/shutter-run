package com.hyeongjin.shutterrun.game;

import java.util.List;
import java.util.Random;

/**
 * 좀비 웨이브(설계 문서 2.3, 2.6). 난이도에 따라 시작 시각·간격·크기·속도·출현 위치가 달라진다.
 * - 웨이브 k의 좀비 수 = (2 + 2k + 살아 있는 인간 수) × 난이도 배율
 * - 한꺼번에 튀어나오지 않게 2초(40틱)에 나눠서 내보낸다.
 * - 출현 지점(Z)은 돌아가며 쓰되, 근처(6타일)에 인간이 있는 지점은 건너뛴다.
 * - 어려움 이상에서는 일부 좀비가 Z 대신 "매복 위치"(인간에게서 길로 8~14걸음 떨어진 바닥)에서 나온다.
 * - 탈출 셔터가 열릴 때는 평소의 2배인 "마지막 웨이브"가 나온다.
 * - 2웨이브부터 특수좀비(러너·탱커·부머)가 확률적으로 섞인다(ZombieType.pick).
 */
final class WaveDirector {

	static final int AMBUSH_MIN_STEPS = 8;
	static final int AMBUSH_MAX_STEPS = 14;
	private static final int AMBUSH_TRIES = 30;

	private final Difficulty difficulty;
	private final Random random;
	private int wave;
	private int pending;
	private int perTick;
	private int spawnCursor;
	private double nextWaveAt;

	WaveDirector(Difficulty difficulty, Random random) {
		this.difficulty = difficulty;
		this.random = random;
		this.nextWaveAt = difficulty.firstWaveAt();
	}

	int wave() {
		return wave;
	}

	void update(double time, World world) {
		if (time >= nextWaveAt) {
			nextWaveAt += difficulty.waveInterval();
			startWave(world, 1);
		}
		for (int i = 0; i < perTick && pending > 0; i++) {
			if (world.zombies().size() >= difficulty.maxZombies()) {
				pending = 0; // 상한에 닿으면 남은 좀비는 버린다
				return;
			}
			// 보통 난이도(확률 0)에서는 난수를 쓰지 않아 3~4일 차와 같은 결과가 나온다.
			boolean ambush = difficulty.ambushChance() > 0 && random.nextDouble() < difficulty.ambushChance();
			double[] at = ambush ? pickAmbush(world) : null;
			if (at == null) {
				GameMap.Tile tile = pickSpawn(world);
				if (tile == null) {
					return; // 모든 출현 지점 근처에 인간이 있으면 다음 틱에 다시 시도
				}
				at = new double[] { tile.cx(), tile.cy() };
			}
			ZombieType type = wave >= 2 ? ZombieType.pick(wave, difficulty.specialFactor(), random.nextDouble())
					: ZombieType.NORMAL;
			world.spawnZombie(at[0], at[1], (Rules.zombieSpeed(wave) + difficulty.speedBonus()) * type.speedFactor(),
					type);
			pending--;
		}
	}

	/** 탈출 셔터가 열릴 때의 마지막 웨이브: 평소의 2배 */
	void startFinalWave(World world) {
		startWave(world, 2);
	}

	private void startWave(World world, int multiplier) {
		wave++;
		int base = Rules.waveSize(wave, world.targetableHumanCount()) * multiplier;
		int count = (int) Math.round(base * difficulty.sizeFactor());
		pending += count;
		perTick = Math.max(1, (int) Math.ceil(pending / (Rules.WAVE_SPAWN_SECONDS * Rules.TICK_RATE)));
		world.emit(GameEvent.wave(wave, count));
	}

	private GameMap.Tile pickSpawn(World world) {
		List<GameMap.Tile> spawns = world.map().zombieSpawns();
		for (int tries = 0; tries < spawns.size(); tries++) {
			GameMap.Tile t = spawns.get(spawnCursor);
			spawnCursor = (spawnCursor + 1) % spawns.size();
			Human near = world.nearestTargetableHuman(t.cx(), t.cy());
			if (near == null || Math.hypot(near.x - t.cx(), near.y - t.cy()) >= Rules.SPAWN_SAFE_DISTANCE) {
				return t;
			}
		}
		return null;
	}

	/** 흐름장 거리(가장 가까운 인간까지 걸음 수)가 8~14인 바닥 칸을 무작위로 찾는다. 못 찾으면 null(Z에서 나온다). */
	private double[] pickAmbush(World world) {
		GameMap map = world.map();
		for (int i = 0; i < AMBUSH_TRIES; i++) {
			int tx = 1 + random.nextInt(map.width() - 2);
			int ty = 1 + random.nextInt(map.height() - 2);
			int d = world.flowDistance(tx, ty);
			if (d >= AMBUSH_MIN_STEPS && d <= AMBUSH_MAX_STEPS) {
				return new double[] { tx + 0.5, ty + 0.5 };
			}
		}
		return null;
	}
}
