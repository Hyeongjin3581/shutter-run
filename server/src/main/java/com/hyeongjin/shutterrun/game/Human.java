package com.hyeongjin.shutterrun.game;

/**
 * 맵 위의 인간 캐릭터. 방의 틱 스레드에서만 다룬다.
 * 클라이언트가 보낸 것은 이동 방향(mx, my), 조준 각도(aim), 방아쇠 상태(fire)뿐이고
 * 위치·체력·발사는 서버가 계산한다.
 */
public final class Human {

	final int playerId;
	double x;
	double y;
	double aim;
	double mx;
	double my;
	boolean fire;
	long lastSeq = -1;

	int hp = Rules.PLAYER_HP;
	double hurtUntil;
	Gun gun = Gun.PISTOL;
	double nextFireAt;

	boolean dead;
	boolean escaped;

	Human(int playerId, double x, double y) {
		this.playerId = playerId;
		this.x = x;
		this.y = y;
	}

	/** 좀비가 쫓고 공격할 대상인가. 죽었거나 탈출했으면 빠진다. */
	public boolean isTargetable() {
		return !dead && !escaped;
	}

	public boolean isDead() {
		return dead;
	}

	public boolean isEscaped() {
		return escaped;
	}

	public int playerId() {
		return playerId;
	}

	public double x() {
		return x;
	}

	public double y() {
		return y;
	}

	public double aim() {
		return aim;
	}

	public int hp() {
		return hp;
	}

	public Gun gun() {
		return gun;
	}
}
