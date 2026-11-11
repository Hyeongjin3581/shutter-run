package com.hyeongjin.shutterrun.game;

/** AI 좀비. 방의 틱 스레드에서만 다룬다. 5일 차에 넉백 속도와 기절 시간이 붙는다. */
public final class Zombie {

	final int id;
	double x;
	double y;
	final double speed;

	Zombie(int id, double x, double y, double speed) {
		this.id = id;
		this.x = x;
		this.y = y;
		this.speed = speed;
	}

	public int id() {
		return id;
	}

	public double x() {
		return x;
	}

	public double y() {
		return y;
	}
}
