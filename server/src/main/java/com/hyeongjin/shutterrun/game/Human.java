package com.hyeongjin.shutterrun.game;

/**
 * 맵 위의 인간 캐릭터. 방의 틱 스레드에서만 다룬다.
 * 클라이언트가 보낸 것은 이동 방향(mx, my), 조준 각도(aim), 방아쇠 상태(fire), 재장전 요청뿐이고
 * 위치·체력·발사·탄약은 서버가 계산한다.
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

	/** 총별 탄창 안의 탄, 예비 탄(Gun.ordinal로 찾음). 총을 바꿔도 각 총의 탄은 그대로 남는다. */
	final int[] mag = new int[Gun.values().length];
	final int[] reserve = new int[Gun.values().length];
	/** 재장전이 끝나는 시각. 재장전 중이 아니면 0 */
	double reloadUntil;
	boolean reloadRequested;

	boolean dead;
	boolean escaped;

	Human(int playerId, double x, double y) {
		this.playerId = playerId;
		this.x = x;
		this.y = y;
		for (Gun g : Gun.values()) {
			refill(g);
		}
	}

	/** 그 총의 탄창과 예비 탄을 가득 채운다(판 시작, 판 중간에 새로 산 총). */
	void refill(Gun g) {
		mag[g.ordinal()] = g.magazine();
		reserve[g.ordinal()] = g.reserve();
	}

	/** 좀비가 쫓고 공격할 대상인가. 죽었거나 탈출했으면 빠진다. */
	public boolean isTargetable() {
		return !dead && !escaped;
	}

	public boolean isReloading() {
		return reloadUntil > 0;
	}

	public int magazine() {
		return mag[gun.ordinal()];
	}

	/** 들고 있는 총의 예비 탄. 무한이면 Gun.INFINITE */
	public int reserveAmmo() {
		return reserve[gun.ordinal()];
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

	/** 마지막으로 반영한 입력 번호. 스냅숏에 실어 보내 클라이언트 예측이 어디까지 서버에 반영됐는지 알게 한다. */
	public long lastSeq() {
		return lastSeq;
	}

	public int hp() {
		return hp;
	}

	public Gun gun() {
		return gun;
	}
}
