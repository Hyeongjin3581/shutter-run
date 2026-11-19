package com.hyeongjin.shutterrun.game;

/**
 * 산성액 웅덩이(규칙서 docs/survival-spec.md 3장). 부머가 쓰러진 자리에 생겨 Rules.ACID_SECONDS 동안 남는다.
 * 반지름 Rules.ACID_RADIUS 안에 서 있는 사람(높이 차 Rules.REACH_HEIGHT 이하)은 들어선 순간과 그 뒤 1초마다 체력이 닳는다.
 */
public final class Acid {

	final double x;
	final double y;
	/** 웅덩이 바닥 높이 */
	final double z;
	final double expiresAt;

	Acid(double x, double y, double z, double expiresAt) {
		this.x = x;
		this.y = y;
		this.z = z;
		this.expiresAt = expiresAt;
	}

	public double x() {
		return x;
	}

	public double y() {
		return y;
	}

	/** 라운드 시각 time에 남은 시간(초, 0 이상) */
	public double remaining(double time) {
		return Math.max(0, expiresAt - time);
	}

	boolean covers(Body b) {
		return Math.hypot(b.x - x, b.y - y) <= Rules.ACID_RADIUS && Math.abs(b.z - z) <= Rules.REACH_HEIGHT;
	}
}
