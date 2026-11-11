package com.hyeongjin.shutterrun.game;

/** 게임 수치(설계 문서 2.6). 플레이테스트 후 조정한다. 시간 단위는 초, 거리 단위는 타일. */
public final class Rules {

	public static final int TICK_RATE = 20;
	public static final double DT = 1.0 / TICK_RATE;

	public static final double PLAYER_SPEED = 4.0;
	public static final double PLAYER_RADIUS = 0.35;
	/** 좀비에게 3번 맞으면 탈락 */
	public static final int PLAYER_HP = 3;
	/** 한 번 맞은 뒤 이 시간 동안은 다시 맞지 않는다. 없으면 좀비와 겹친 채로 3틱(0.15초) 만에 탈락한다. */
	public static final double HURT_INVULNERABLE_SECONDS = 1.0;

	public static final int COUNTDOWN_SECONDS = 3;
	public static final int ROUND_SECONDS = 240;
	public static final int RESULT_SECONDS = 8;
	/** 시작 직후 이 시간 동안은 피해를 입지 않는다. */
	public static final double SPAWN_PROTECTION_SECONDS = 3.0;

	/** 탈출 셔터가 열리는 시각. 이때 마지막 웨이브가 평소의 2배로 나온다. */
	public static final double EXIT_OPEN_AT = 150.0;

	public static final double ZOMBIE_RADIUS = 0.35;
	public static final int ZOMBIE_HP = 6;
	public static final double ZOMBIE_BASE_SPEED = 3.0;
	public static final double ZOMBIE_SPEED_PER_WAVE = 0.1;
	public static final double ZOMBIE_MAX_SPEED = 3.8;
	/** 동시에 살아 있는 좀비 상한. 서버 부하(틱 처리 시간)를 일정 이하로 묶기 위해 둔다. */
	public static final int MAX_ZOMBIES = 150;
	/** 넉백 속도가 틱마다 줄어드는 비율. 밀린 거리 = 초기 속도 × DT / (1 - 비율) */
	public static final double KNOCKBACK_DECAY = 0.7;
	/** 맞은 좀비가 추적을 멈추는 시간 */
	public static final double ZOMBIE_STUN_SECONDS = 0.25;

	public static final double FIRST_WAVE_AT = 5.0;
	public static final double WAVE_INTERVAL = 20.0;
	/** 한 웨이브를 이 시간에 걸쳐 나눠서 내보낸다(한꺼번에 튀어나오지 않게). */
	public static final double WAVE_SPAWN_SECONDS = 2.0;
	/** 출현 지점에서 이 거리 안에 인간이 있으면 그 지점은 건너뛴다(눈앞에서 갑자기 생기지 않게). */
	public static final double SPAWN_SAFE_DISTANCE = 6.0;

	/** 크레딧: 좀비를 마지막으로 맞혀 죽인 사람이 받는다. */
	public static final int CREDITS_PER_KILL = 10;
	public static final int CREDITS_ESCAPE_BONUS = 50;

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

	/** 넉백 거리(타일)를 내려면 처음에 줘야 하는 속도(타일/초) */
	public static double knockbackSpeed(double distance) {
		return distance * (1 - KNOCKBACK_DECAY) / DT;
	}
}
