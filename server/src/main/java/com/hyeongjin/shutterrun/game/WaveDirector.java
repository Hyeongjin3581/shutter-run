package com.hyeongjin.shutterrun.game;

import java.util.List;
import java.util.Random;

/**
 * 좀비 출현(설계 문서 2.3, 2.6). 난이도에 따라 시작 시각·간격·크기·속도·출현 거리가 달라진다.
 *
 * 셔터가 열리기 전(웨이브):
 * - 웨이브 k의 좀비 수 = 난이도별 증가량(보통 3, 어려움 4, 매우 어려움 5) × k × 이번 판 인원 수
 * - 2웨이브부터 일반 좀비 N마리(보통 6, 어려움 5, 매우 어려움 4)마다 특수좀비 한 마리가 섞인다(순서대로 세어 비율을 맞춘다).
 * - 한꺼번에 튀어나오지 않게 2초(40틱)에 나눠서 내보낸다.
 * - 동시에 맵에 있는 좀비는 플레이어 한 명당 40마리까지(Rules.ZOMBIES_PER_PLAYER, 전체 150). 넘는 만큼은 자리가 날 때까지 기다린다.
 *
 * 셔터가 열린 뒤(탈출 러시): 웨이브 대신 좀비가 끊임없이 나온다(특수좀비 비율은 같음). 초당 출현 수가 시간에 비례해 늘어나서
 * 처음에는 여유가 있지만 늦게 탈출할수록 점점 많아진다. 웨이브 번호(속도·특수좀비 비율)는 같은 간격으로 계속 오른다.
 *
 * 출현 위치: 맵의 아무 바닥 칸을 무작위로 고른다. 단,
 * - 누군가의 화면(카메라 범위) 안이면 안 된다 — 눈앞에서 갑자기 생기지 않게.
 * - 가장 가까운 사람에게서 길로 difficulty.spawnMinSteps 걸음 이상 떨어져야 한다(어려울수록 가깝다).
 * - 벽·바리케이드·탈출구 칸이 아니고 사람에게 갈 수 있는 칸이어야 한다. 층이 있는 맵에서는 1층(땅) 칸에서만 나온다.
 * 조건에 맞는 칸을 못 찾으면 맵의 예비 출현 지점(Z) 중 화면 밖인 곳을 쓴다.
 */
final class WaveDirector {

	private static final int SPAWN_TRIES = 40;
	/** 탈출 러시 중 한 틱에 내보내는 최대 수 */
	private static final int RUSH_MAX_PER_TICK = 6;

	private final Difficulty difficulty;
	private final Random random;
	private int wave;
	private int pending;
	private int perTick;
	private int spawnCursor;
	private double nextWaveAt;
	private boolean rush;
	private double rushStartedAt;
	private double rushAccumulator;
	/** 2웨이브부터 나온 좀비 수. specialEvery + 1마리마다 한 마리를 특수좀비로 만든다. */
	private int mixCounter;

	WaveDirector(Difficulty difficulty, Random random) {
		this.difficulty = difficulty;
		this.random = random;
		this.nextWaveAt = difficulty.firstWaveAt();
	}

	int wave() {
		return wave;
	}

	boolean isRush() {
		return rush;
	}

	/** 셔터가 열렸다: 이제부터 웨이브 대신 점점 늘어나는 연속 출현 */
	void startRush(double time) {
		rush = true;
		rushStartedAt = time;
		rushAccumulator = 0;
	}

	/** 탈출 러시의 초당 출현 수(혼자 보통 기준 0.4 + 0.05 × 열린 뒤 초, 인원 수와 난이도 증가량에 비례) */
	double rushRate(double time, int humans) {
		double t = Math.max(0, time - rushStartedAt);
		return (Rules.RUSH_BASE + Rules.RUSH_GROWTH * t) * Math.max(1, humans) * difficulty.perWave() / 3.0;
	}

	void update(double time, World world) {
		if (time >= nextWaveAt) {
			nextWaveAt += difficulty.waveInterval();
			if (rush) {
				wave++; // 러시 중에도 좀비는 점점 빨라지고 특수좀비가 늘어난다
			} else {
				startWave(world);
			}
		}
		int limit = perTick;
		if (rush) {
			rushAccumulator += rushRate(time, world.humans().size()) * Rules.DT;
			int n = (int) rushAccumulator;
			rushAccumulator -= n;
			pending += n;
			limit = Math.max(perTick, RUSH_MAX_PER_TICK);
		}
		// 동시에 있을 수 있는 좀비 수: 플레이어 한 명당 ZOMBIES_PER_PLAYER마리(탈출한 사람은 빼고 센다).
		// 상한에 닿으면 버리지 않고 기다렸다가, 좀비가 쓰러져 자리가 나면 이어서 내보낸다(쌓아 두는 수는 상한의 2배까지).
		int cap = Math.min(difficulty.maxZombies(), Rules.ZOMBIES_PER_PLAYER * Math.max(1, world.activeHumans()));
		pending = Math.min(pending, cap * 2);
		for (int i = 0; i < limit && pending > 0; i++) {
			if (world.zombies().size() >= cap) {
				return;
			}
			double[] at = pickSpawn(world);
			if (at == null) {
				return; // 알맞은 자리가 없으면 다음 틱에 다시 시도
			}
			int w = Math.max(1, wave);
			ZombieType type = ZombieType.NORMAL;
			if (w >= 2 && ++mixCounter % (difficulty.specialEvery() + 1) == 0) {
				type = ZombieType.pickSpecial(w, random.nextDouble());
				if (world.aliveOfType(type) >= type.maxAlive()) {
					type = ZombieType.NORMAL; // 탱커·돌격은 동시에 2마리까지만
				}
			}
			if (type == ZombieType.NORMAL && random.nextBoolean()) {
				type = ZombieType.ONEPIECE; // 일반 자리의 절반쯤은 원피스(능력·체력은 같다)
			}
			world.spawnZombie(at[0], at[1], (Rules.zombieSpeed(w) + difficulty.speedBonus()) * type.speedFactor(), type);
			pending--;
		}
	}

	private void startWave(World world) {
		wave++;
		int count = Rules.waveSize(wave, difficulty.perWave(), world.humans().size());
		pending += count;
		perTick = Math.max(1, (int) Math.ceil(pending / (Rules.WAVE_SPAWN_SECONDS * Rules.TICK_RATE)));
		world.emit(GameEvent.wave(wave, count));
	}

	/** 출현 위치(타일 중심). 못 찾으면 null */
	private double[] pickSpawn(World world) {
		GameMap map = world.map();
		Terrain terrain = world.terrain();
		for (int i = 0; i < SPAWN_TRIES; i++) {
			int tx = 1 + random.nextInt(map.width() - 2);
			int ty = 1 + random.nextInt(map.height() - 2);
			if (terrain.isWall(tx, ty) || map.isExitTile(tx, ty) || map.levelAt(tx, ty) != GameMap.LEVEL_GROUND) {
				continue; // 2층·계단에서는 생기지 않는다(좀비는 계단으로 올라와야 한다)
			}
			int d = world.spawnDistance(tx, ty);
			if (d == FlowField.UNREACHABLE || d < difficulty.spawnMinSteps()) {
				continue;
			}
			if (world.visibleToAnyHuman(tx + 0.5, ty + 0.5)) {
				continue;
			}
			return new double[] { tx + 0.5, ty + 0.5 };
		}
		// 예비: 정해 둔 출현 지점(Z) 중 화면 밖이고 가깝지 않은 곳
		List<GameMap.Tile> spawns = map.zombieSpawns();
		for (int tries = 0; tries < spawns.size(); tries++) {
			GameMap.Tile t = spawns.get(spawnCursor);
			spawnCursor = (spawnCursor + 1) % spawns.size();
			Human near = world.nearestTargetableHuman(t.cx(), t.cy());
			boolean farEnough = near == null
					|| Math.hypot(near.x - t.cx(), near.y - t.cy()) >= Rules.SPAWN_SAFE_DISTANCE;
			if (farEnough && !world.visibleToAnyHuman(t.cx(), t.cy()) && !terrain.isWall(t.x(), t.y())) {
				return new double[] { t.cx(), t.cy() };
			}
		}
		return null;
	}
}
