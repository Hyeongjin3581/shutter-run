package com.hyeongjin.shutterrun.game;

/**
 * 맵 위의 인간 캐릭터. 방의 틱 스레드에서만 다룬다.
 * 클라이언트가 보낸 것은 이동 방향(mx, my), 조준 각도(aim), 방아쇠 상태(fire), 점프(jump), 재장전 요청뿐이고
 * 위치·체력·발사·탄약은 서버가 계산한다.
 */
public final class Human extends Body {

	final int playerId;
	double aim;
	double mx;
	double my;
	boolean fire;
	/** 점프 입력(스페이스를 누르고 있는가). 누르고 있으면 땅에 닿을 때마다 뛴다. */
	boolean jump;
	long lastSeq = -1;
	/** 마지막 입력 때 이 사람 화면이 그리던 라운드 시각(보간 시점). 없으면 NaN(지연 보정 없이 판정) */
	double viewTime = Double.NaN;
	/** 조준점까지의 거리(타일): 마우스가 가리키는 곳. 바리케이드를 직접 겨눴는지 가리는 데 쓴다. 없으면 NaN */
	double aimDist = Double.NaN;

	int hp = Rules.PLAYER_HP;
	/** 이 시각까지 좀비에게 맞지 않는다(맞은 뒤 1초, 소생 뒤 2초) */
	double hurtUntil;
	/** 이 시각까지는 돌진에도 쓰러지지 않는다(소생 직후) */
	double safeUntil;
	/** 이 시각까지 좀비 폭탄에 다시 맞지 않는다 */
	double bombUntil;
	/** 산성액이 다음에 피해를 줄 수 있는 시각(밟고 있는 동안 ACID_INTERVAL마다) */
	double acidNextAt;
	/** 밀리는 속도(타일/초, 좀비 폭탄). 틱마다 줄어든다. 서버만 계산한다(화면은 서버 보정으로 따라간다) */
	double kvx;
	double kvy;
	Gun gun = Gun.PISTOL;
	/** 마지막으로 땅에 서 있을 때 몸을 받치던 칸(길찾기용, World.supportNode). 제자리에서 뛰는 동안에도 좀비가 이 칸으로 온다. 없으면 -1 */
	int supportNode = -1;
	double supportX;
	double supportY;
	/** 좀비탈출 모드에서 고른 총. 이 총 하나만 들고, 쓰러졌다 일어나도 그대로다. 다른 모드에서는 null */
	Gun kit;
	double nextFireAt;

	/** 총별 탄창 안의 탄, 예비 탄(Gun.ordinal로 찾음). 총을 바꿔도 각 총의 탄은 그대로 남는다. */
	final int[] mag = new int[Gun.values().length];
	final int[] reserve = new int[Gun.values().length];
	/** 재장전이 끝나는 시각. 재장전 중이 아니면 0 */
	double reloadUntil;
	boolean reloadRequested;

	/** 이번 판에 가진 총(Gun.ordinal). 권총은 항상 있고 나머지는 주워서 얻는다. 탈락하면 권총만 남는다. */
	final boolean[] owned = new boolean[Gun.values().length];
	/** 들고 있는 바리케이드 수 */
	int barricades;

	boolean dead;
	boolean escaped;
	/** 돌진에 다시 맞을 수 있는 시각(한 번의 돌진에 여러 번 맞지 않게) */
	double chargeHitUntil;
	/** 쓰러진 뒤 동료가 곁에 머문 시간(초). REVIVE_SECONDS가 되면 살아난다. */
	double reviveProgress;

	Human(int playerId, double x, double y) {
		this.playerId = playerId;
		this.x = x;
		this.y = y;
		owned[Gun.PISTOL.ordinal()] = true;
		for (Gun g : Gun.values()) {
			refill(g);
		}
	}

	/** 탈락하면 주운 총을 모두 잃고 권총만 남는다. 바리케이드도 잃는다. */
	void loseItems() {
		if (kit != null) {
			reloadUntil = 0;
			reloadRequested = false;
			return; // 좀비탈출: 고른 총과 남은 탄을 그대로 둔다
		}
		java.util.Arrays.fill(owned, false);
		owned[Gun.PISTOL.ordinal()] = true;
		gun = Gun.PISTOL;
		reloadUntil = 0;
		reloadRequested = false;
		barricades = 0;
		refill(Gun.PISTOL);
	}

	/** 좀비탈출 모드: 고른 총 하나만 든다(탄 가득) */
	void setKit(Gun g) {
		java.util.Arrays.fill(owned, false);
		owned[g.ordinal()] = true;
		kit = g;
		gun = g;
		reloadUntil = 0;
		reloadRequested = false;
		refill(g);
	}

	public boolean owns(Gun g) {
		return owned[g.ordinal()];
	}

	/** 가진 총 비트 묶음(bit i = Gun.values()[i]). 스냅숏용 */
	public int ownedMask() {
		int mask = 0;
		for (int i = 0; i < owned.length; i++) {
			if (owned[i]) {
				mask |= 1 << i;
			}
		}
		return mask;
	}

	public int barricades() {
		return barricades;
	}

	public double reviveProgress() {
		return reviveProgress;
	}

	/** 그 총의 탄창과 예비 탄을 가득 채운다(판 시작, 판 중간에 새로 산 총). */
	void refill(Gun g) {
		mag[g.ordinal()] = g.magazine();
		reserve[g.ordinal()] = g.reserve();
	}

	/** 좀비가 쫓고 공격할 대상인가. 쓰러졌거나 탈출했으면 빠진다. */
	public boolean isTargetable() {
		return !dead && !escaped;
	}

	public boolean isEscaped() {
		return escaped;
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
