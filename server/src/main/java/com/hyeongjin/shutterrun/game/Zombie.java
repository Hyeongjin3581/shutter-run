package com.hyeongjin.shutterrun.game;

/** AI 좀비. 방의 틱 스레드에서만 다룬다. */
public final class Zombie {

	final int id;
	final ZombieType type;
	double x;
	double y;
	final double speed;
	int hp;
	/** 넉백 속도(타일/초). 틱마다 줄어든다. */
	double kvx;
	double kvy;
	/** 이 시각(라운드 초)까지 추적을 멈춘다. */
	double stunUntil;
	boolean dead;

	// 특수좀비 능력(스피터 침, 비명, 돌격)
	/** 다음에 능력을 쓸 수 있는 시각 */
	double actionAt;
	/** 비명을 듣고 빨라진 상태가 끝나는 시각 */
	double boostUntil;
	/** 돌격 좀비 상태: MODE_NORMAL, MODE_WINDUP(움츠림), MODE_CHARGE(돌진) */
	int mode;
	double modeUntil;
	/** 돌진 방향(단위 벡터) */
	double cdx;
	double cdy;

	/** 최근 위치 기록(World.HISTORY 칸 원형 버퍼). 사격 판정 지연 보정에 쓴다. histFrame은 그 칸이 몇 번째 프레임인지 */
	final double[] histX = new double[World.HISTORY];
	final double[] histY = new double[World.HISTORY];
	final long[] histFrame = new long[World.HISTORY];

	static final int MODE_NORMAL = 0;
	static final int MODE_WINDUP = 1;
	static final int MODE_CHARGE = 2;

	Zombie(int id, ZombieType type, double x, double y, double speed) {
		this.id = id;
		this.type = type;
		this.x = x;
		this.y = y;
		this.speed = speed;
		this.hp = type.hp();
		java.util.Arrays.fill(histFrame, -1);
	}

	public int id() {
		return id;
	}

	public ZombieType type() {
		return type;
	}

	public double x() {
		return x;
	}

	public double y() {
		return y;
	}

	public int hp() {
		return hp;
	}

	/** 화면 표시용 상태 비트: 1 비명으로 빨라짐, 2 돌진 준비(움츠림), 4 돌진 중 */
	public int flags(double time) {
		int f = 0;
		if (time < boostUntil) {
			f |= 1;
		}
		if (mode == MODE_WINDUP) {
			f |= 2;
		} else if (mode == MODE_CHARGE) {
			f |= 4;
		}
		return f;
	}
}
