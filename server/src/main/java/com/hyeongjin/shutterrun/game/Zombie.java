package com.hyeongjin.shutterrun.game;

/** AI 좀비. 방의 틱 스레드에서만 다룬다. */
public final class Zombie extends Body {

	final int id;
	final ZombieType type;
	final double speed;
	int hp;
	/** 넉백 속도(타일/초). 틱마다 줄어든다. */
	double kvx;
	double kvy;
	/** 이 시각(라운드 초)까지 추적을 멈춘다. */
	double stunUntil;
	boolean dead;

	// 특수좀비 능력(규칙서 docs/stage-spec.md 3장)
	/** 다음에 능력을 쓸 수 있는 시각. 0이면 아직 한 번도 정하지 않았다(첫 틱에 종류별로 정한다) */
	double actionAt;
	/** 러너: 빠르게 달리는 상태가 끝나는 시각 */
	double sprintUntil;
	/** 탱커: 받는 피해를 줄이는 상태가 끝나는 시각 */
	double guardUntil;
	/** 걸으려 했는데 거의 못 움직인 틱 수(좁은 길에서 서로 밀어 막힌 것을 푸는 데 쓴다) */
	int stuckTicks;
	/** 땅에 서 있을 때 마지막으로 가려던 방향(공중에서는 이 방향을 그대로 쓴다) */
	double airDx;
	double airDy;
	/** 길찾기가 고른 다음 칸이 지붕 위인가(지붕이 있는 맵에서 자동 점프가 어느 겹을 볼지 정한다) */
	boolean pathUpper;
	/** 원피스: 반투명한 상태가 끝나는 시각 */
	double cloakUntil;
	/** 비명 좀비: 소리치는 중(멈춰 섬)이 끝나는 시각 */
	double shoutUntil;
	/** 방어 중에 줄어든 피해의 소수점 아래(정수 체력에 모아 두었다가 1이 넘으면 깎는다) */
	double damageCarry;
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
		this(id, type, x, y, speed, type.hp());
	}

	Zombie(int id, ZombieType type, double x, double y, double speed, int hp) {
		this.id = id;
		this.type = type;
		this.x = x;
		this.y = y;
		this.speed = speed;
		this.hp = hp;
		java.util.Arrays.fill(histFrame, -1);
	}

	/** 탱커가 몸을 웅크려 받는 피해가 줄어드는 중인가 */
	boolean isGuarding(double time) {
		return time < guardUntil;
	}

	/**
	 * 피해를 받는다. 방어 중인 탱커는 TANK_GUARD_FACTOR배만 받고, 소수점 아래는 모아 두었다가 깎는다(체력은 정수).
	 * @return 실제로 깎인 체력
	 */
	int takeDamage(int amount, double time) {
		if (!isGuarding(time)) {
			hp -= amount;
			return amount;
		}
		damageCarry += amount * World.TANK_GUARD_FACTOR;
		int whole = (int) Math.floor(damageCarry + 1e-9);
		damageCarry -= whole;
		hp -= whole;
		return whole;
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

	/** 화면 표시용 상태 비트: 1 달리기(러너), 2 돌진 준비(움츠림), 4 돌진 중, 8 방어(탱커), 16 비명 중, 32 반투명(원피스) */
	public int flags(double time) {
		int f = 0;
		if (time < sprintUntil) {
			f |= 1;
		}
		if (mode == MODE_WINDUP) {
			f |= 2;
		} else if (mode == MODE_CHARGE) {
			f |= 4;
		}
		if (time < guardUntil) {
			f |= 8;
		}
		if (time < shoutUntil) {
			f |= 16;
		}
		if (time < cloakUntil) {
			f |= 32;
		}
		return f;
	}
}
