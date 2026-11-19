package com.hyeongjin.shutterrun.game;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Random;

/**
 * 좀비 출현(규칙서 docs/survival-spec.md 3장). 웨이브는 없다.
 *
 * - 준비 구간(라운드 시각 Rules.PREP_SECONDS 전)에는 아무것도 나오지 않는다.
 * - 버티기가 시작되면 "사람 수 × Rules.ZOMBIES_PER_PLAYER"마리를 Rules.FIRST_SPAWN_SECONDS에 걸쳐 나눠서 내보낸다.
 * - 그 뒤로는 좀비가 쓰러질 때마다 Rules.RESPAWN_SECONDS 뒤에 한 마리를 새로 내보낸다(종류는 다시 뽑는다).
 *   쓰러진 수는 따로 세지 않고 "목표 수 - (맵의 좀비 + 기다리는 부활 + 지금 내보낼 것)"으로 알아낸다.
 *   그래서 사람이 나가 목표 수가 줄면 남는 만큼은 다시 나오지 않는다.
 * - 종류는 ZombieType.weight 비중으로 뽑고, 탱커·돌격은 동시에 사람 수만큼까지만 둔다(넘으면 일반).
 * - 체력은 난이도 배수(Difficulty.hpFactor), 속도는 Rules.zombieSpeed × 종류별 배수.
 *
 * 출현 위치: 맵의 아무 바닥 칸을 무작위로 고른다. 단,
 * - 누군가의 화면(카메라 범위) 안이면 안 된다 — 눈앞에서 갑자기 생기지 않게.
 * - 가장 가까운 사람에게서 길로 difficulty.spawnMinSteps 걸음 이상 떨어져야 한다(어려울수록 가깝다).
 * - 벽·바리케이드 칸이 아니고 사람에게 갈 수 있는 1층(땅) 칸이어야 한다.
 * 조건에 맞는 칸을 못 찾으면 맵의 예비 출현 지점(Z) 중 화면 밖인 곳을 쓴다. 그래도 없으면 다음 틱에 다시 시도한다.
 */
final class ZombieDirector {

	private static final int SPAWN_TRIES = 40;

	private final Difficulty difficulty;
	private final Random random;
	/** 버티기 구간의 첫 출현을 했는가 */
	private boolean started;
	/** 지금 내보내야 하는 수(자리를 못 찾으면 다음 틱으로 넘어간다) */
	private int pending;
	/** 한 틱에 내보내는 최대 수 */
	private int perTick = 1;
	/** 부활 대기: 새 좀비가 나올 라운드 시각들(오름차순) */
	private final ArrayDeque<Double> respawns = new ArrayDeque<>();
	private int spawnCursor;

	ZombieDirector(Difficulty difficulty, Random random) {
		this.difficulty = difficulty;
		this.random = random;
	}

	/** 지금 기다리는 부활 수(테스트용) */
	int waitingRespawns() {
		return respawns.size();
	}

	/** 맵에 동시에 둘 좀비 수 */
	static int target(World world) {
		return Math.min(Rules.MAX_ZOMBIES, Rules.ZOMBIES_PER_PLAYER * Math.max(1, world.activeHumans()));
	}

	void update(double time, World world) {
		if (time < Rules.PREP_SECONDS) {
			return;
		}
		int target = target(world);
		int alive = alive(world);
		if (!started) {
			started = true;
			pending = target;
			perTick = Math.max(1, (int) Math.ceil(target / (Rules.FIRST_SPAWN_SECONDS * Rules.TICK_RATE)));
		} else {
			// 쓰러진 만큼(부족한 만큼) 부활을 예약한다
			int missing = target - alive - respawns.size() - pending;
			for (int i = 0; i < missing; i++) {
				respawns.addLast(time + Rules.RESPAWN_SECONDS);
			}
			// 목표가 줄었으면(사람이 나감) 예약을 줄인다
			while (missing < 0 && !respawns.isEmpty()) {
				respawns.removeLast();
				missing++;
			}
			if (missing < 0) {
				pending = Math.max(0, pending + missing);
			}
		}
		while (!respawns.isEmpty() && respawns.peekFirst() <= time + 1e-9) {
			respawns.removeFirst();
			pending++;
		}
		for (int i = 0; i < perTick && pending > 0; i++) {
			if (alive >= target) {
				return;
			}
			double[] at = pickSpawn(world);
			if (at == null) {
				return; // 알맞은 자리가 없으면 다음 틱에 다시 시도
			}
			ZombieType type = pickType(world);
			double speed = Rules.zombieSpeed(time, difficulty) * type.speedFactor();
			world.spawnZombie(at[0], at[1], speed, type);
			alive++;
			pending--;
		}
	}

	/** 살아 있는 좀비 수. 이번 틱에 쓰러진 좀비는 틱 끝에 목록에서 빠지므로 여기서 미리 뺀다 */
	private static int alive(World world) {
		int n = 0;
		for (Zombie z : world.zombies()) {
			if (!z.dead) {
				n++;
			}
		}
		return n;
	}

	/** 비중대로 뽑되, 탱커·돌격이 이미 사람 수만큼 있으면 일반 좀비로 */
	private ZombieType pickType(World world) {
		ZombieType type = ZombieType.pick(random.nextDouble());
		int limit = type.maxAlive(world.activeHumans());
		if (limit != Integer.MAX_VALUE) {
			int alive = 0;
			for (Zombie z : world.zombies()) {
				if (!z.dead && z.type == type) {
					alive++;
				}
			}
			if (alive >= limit) {
				return ZombieType.NORMAL;
			}
		}
		return type;
	}

	/** 출현 위치(타일 중심). 못 찾으면 null */
	private double[] pickSpawn(World world) {
		GameMap map = world.map();
		Terrain terrain = world.terrain();
		for (int i = 0; i < SPAWN_TRIES; i++) {
			int tx = 1 + random.nextInt(map.width() - 2);
			int ty = 1 + random.nextInt(map.height() - 2);
			if (terrain.isWall(tx, ty) || map.isExitTile(tx, ty) || map.levelAt(tx, ty) != GameMap.LEVEL_GROUND) {
				continue; // 2층·계단·상자 위에서는 생기지 않는다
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
