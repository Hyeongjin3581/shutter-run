package com.hyeongjin.shutterrun.game;

import java.util.List;

/**
 * 좀비 웨이브(설계 문서 2.3, 2.6).
 * 0:05부터 20초마다 웨이브가 시작되고, 웨이브 k의 좀비 수는 2 + 2k + 살아 있는 인간 수.
 * 한꺼번에 튀어나오지 않게 2초(40틱)에 나눠서 내보낸다.
 * 출현 지점은 돌아가며 쓰되, 근처(6타일)에 인간이 있는 지점은 건너뛴다.
 * 탈출 지점이 열릴 때의 "마지막 웨이브"는 5일 차에 추가한다.
 */
final class WaveDirector {

	private int wave;
	private int pending;
	private int perTick;
	private int spawnCursor;
	private double nextWaveAt = Rules.FIRST_WAVE_AT;

	int wave() {
		return wave;
	}

	void update(double time, World world) {
		if (time >= nextWaveAt) {
			wave++;
			int count = Rules.waveSize(wave, world.targetableHumanCount());
			pending += count;
			perTick = Math.max(1, (int) Math.ceil(count / (Rules.WAVE_SPAWN_SECONDS * Rules.TICK_RATE)));
			nextWaveAt += Rules.WAVE_INTERVAL;
			world.emit(GameEvent.wave(wave, count));
		}
		for (int i = 0; i < perTick && pending > 0; i++) {
			if (world.zombies().size() >= Rules.MAX_ZOMBIES) {
				pending = 0; // 상한에 닿으면 남은 좀비는 버린다
				return;
			}
			GameMap.Tile tile = pickSpawn(world);
			if (tile == null) {
				return; // 모든 출현 지점 근처에 인간이 있으면 다음 틱에 다시 시도
			}
			world.spawnZombie(tile, Rules.zombieSpeed(wave));
			pending--;
		}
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
}
