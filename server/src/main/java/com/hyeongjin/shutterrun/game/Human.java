package com.hyeongjin.shutterrun.game;

/**
 * 맵 위의 인간 캐릭터. 방의 틱 스레드에서만 다룬다.
 * 클라이언트가 보낸 것은 이동 방향(mx, my)과 조준 각도(aim)뿐이고, 위치(x, y)는 서버가 계산한다.
 */
public final class Human {

	final int playerId;
	double x;
	double y;
	double aim;
	double mx;
	double my;
	long lastSeq = -1;
	boolean infected;

	Human(int playerId, double x, double y) {
		this.playerId = playerId;
		this.x = x;
		this.y = y;
	}

	/** 좀비가 쫓을 대상인가. 감염되면 탈락(MVP)이라 대상에서 빠진다. 5일 차에 "탈출함"도 여기서 빠진다. */
	public boolean isTargetable() {
		return !infected;
	}

	public boolean isInfected() {
		return infected;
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
}
