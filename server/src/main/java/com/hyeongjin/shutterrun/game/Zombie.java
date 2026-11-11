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

	Zombie(int id, ZombieType type, double x, double y, double speed) {
		this.id = id;
		this.type = type;
		this.x = x;
		this.y = y;
		this.speed = speed;
		this.hp = type.hp();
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
}
