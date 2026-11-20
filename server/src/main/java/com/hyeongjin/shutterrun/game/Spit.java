package com.hyeongjin.shutterrun.game;

/**
 * 스피터가 쏜 좀비 폭탄. 일정한 속도로 날아가다 벽·바리케이드에 닿거나 사거리가 끝나면 사라지고,
 * 사람에게 닿으면 체력 Rules.BOMB_DAMAGE를 깎고 날아온 방향으로 밀어낸다. 느리게 날아오므로 보고 피할 수 있다.
 */
public final class Spit {

	/** 속도(타일/초), 사거리(타일), 맞는 거리(사람 반지름 + 침 반지름) */
	static final double SPEED = 3.75; // 처음 7 → 4.67 → 3.75(보고 피하기 쉽게 더 느리게)
	static final double RANGE = 9.0;
	static final double HIT_RADIUS = Rules.PLAYER_RADIUS + 0.2;

	final int zombieId;
	double x;
	double y;
	final double vx;
	final double vy;
	/**
	 * 높이: 뱉은 높이(z0)에서 목표의 가슴 높이(z1)로 직선으로 날아간다(reach = 뱉을 때 목표까지의 수평 거리).
	 * 목표를 지나서도 같은 기울기로 계속 가고, 바닥보다 낮아지면 사라진다. 그래서 1층에서 뱉은 침은 2층 턱에 막힌다.
	 */
	final double z0;
	final double z1;
	final double reach;
	double traveled;

	/** 높이가 없는 테스트용: 가슴 높이로 수평으로 날아간다 */
	Spit(int zombieId, double x, double y, double dx, double dy) {
		this(zombieId, x, y, dx, dy, 1.0, 1.0, 1.0);
	}

	Spit(int zombieId, double x, double y, double dx, double dy, double z0, double z1, double reach) {
		this.zombieId = zombieId;
		this.x = x;
		this.y = y;
		this.vx = dx * SPEED;
		this.vy = dy * SPEED;
		this.z0 = z0;
		this.z1 = z1;
		this.reach = Math.max(reach, 1e-6);
	}

	/** 지금 날아가는 높이 */
	double height() {
		return z0 + (z1 - z0) * (traveled / reach);
	}

	public double x() {
		return x;
	}

	public double y() {
		return y;
	}
}
