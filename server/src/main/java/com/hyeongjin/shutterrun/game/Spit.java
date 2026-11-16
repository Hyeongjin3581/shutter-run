package com.hyeongjin.shutterrun.game;

/**
 * 스피터가 뱉은 산성 침. 일정한 속도로 날아가다 벽·바리케이드에 닿거나 사거리가 끝나면 사라지고,
 * 사람에게 닿으면 체력 1칸을 깎는다. 느리게 날아오므로 보고 피할 수 있다.
 */
public final class Spit {

	/** 속도(타일/초), 사거리(타일), 맞는 거리(사람 반지름 + 침 반지름) */
	static final double SPEED = 7.0 * 2 / 3; // 약 4.67(처음 7에서 2/3로 너프)
	static final double RANGE = 9.0;
	static final double HIT_RADIUS = Rules.PLAYER_RADIUS + 0.2;

	final int zombieId;
	double x;
	double y;
	final double vx;
	final double vy;
	double traveled;

	Spit(int zombieId, double x, double y, double dx, double dy) {
		this.zombieId = zombieId;
		this.x = x;
		this.y = y;
		this.vx = dx * SPEED;
		this.vy = dy * SPEED;
	}

	public double x() {
		return x;
	}

	public double y() {
		return y;
	}
}
