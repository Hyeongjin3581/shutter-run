package com.hyeongjin.shutterrun.game;

/** 게임 수치(설계 문서 2.6). 플레이테스트 후 조정한다. 시간 단위는 초, 거리 단위는 타일. */
public final class Rules {

	public static final int TICK_RATE = 20;
	public static final double DT = 1.0 / TICK_RATE;

	public static final double PLAYER_SPEED = 4.0;
	public static final double PLAYER_RADIUS = 0.35;

	public static final int COUNTDOWN_SECONDS = 3;
	public static final int ROUND_SECONDS = 240;
	/** 시작 직후 이 시간 동안은 감염되지 않는다. */
	public static final double SPAWN_PROTECTION_SECONDS = 3.0;

	public static final double ZOMBIE_RADIUS = 0.35;
	public static final double ZOMBIE_BASE_SPEED = 3.0;
	public static final double ZOMBIE_SPEED_PER_WAVE = 0.1;
	public static final double ZOMBIE_MAX_SPEED = 3.8;
	/** 동시에 살아 있는 좀비 상한. 좀비는 죽지 않고 쌓이므로 상한이 없으면 서버 부하가 계속 늘어난다. */
	public static final int MAX_ZOMBIES = 150;

	public static final double FIRST_WAVE_AT = 5.0;
	public static final double WAVE_INTERVAL = 20.0;
	/** 한 웨이브를 이 시간에 걸쳐 나눠서 내보낸다(한꺼번에 튀어나오지 않게). */
	public static final double WAVE_SPAWN_SECONDS = 2.0;
	/** 출현 지점에서 이 거리 안에 인간이 있으면 그 지점은 건너뛴다(눈앞에서 갑자기 생기지 않게). */
	public static final double SPAWN_SAFE_DISTANCE = 6.0;

	private Rules() {
	}

	/** 웨이브 k(1부터)의 좀비 수: 2 + 2k + 인간 수 */
	public static int waveSize(int wave, int humans) {
		return 2 + 2 * wave + humans;
	}

	/** 웨이브 k에 나온 좀비의 속도 */
	public static double zombieSpeed(int wave) {
		return Math.min(ZOMBIE_BASE_SPEED + ZOMBIE_SPEED_PER_WAVE * (wave - 1), ZOMBIE_MAX_SPEED);
	}
}
