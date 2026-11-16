package com.hyeongjin.shutterrun.game;

/**
 * 한 틱 안에서 일어난 "순간". 스냅숏(상태)만으로는 알 수 없는 것을 클라이언트에 알린다.
 * World가 쌓아 두고 Room이 틱마다 꺼내서 보낸다(크레딧 지급 같은 후처리도 Room이 이 이벤트를 보고 한다).
 *
 * kind별로 쓰는 필드:
 * shot(player, x1,y1 → x2,y2, zombie=처음 맞은 좀비 또는 null), hit(zombie = 관통탄이 추가로 맞힌 좀비), killed(player=죽인 사람, zombie, type=좀비 종류),
 * hurt(player, hp), died(player, zombie=마지막으로 공격한 좀비), escaped(player), revived(player, by=살린 사람),
 * exploded(zombie, x1,y1 = 폭발 위치), scream(zombie, x1,y1), wave(wave, count), exitOpened(count=열린 후보 번호),
 * pickup(player, type=아이템 종류), built(player, x1,y1=타일), broken(x1,y1=타일),
 * blast(player, x1,y1 = 바주카포가 터진 곳), barricadeHit(player, x1,y1=타일, hp=남은 체력%)
 */
public record GameEvent(String kind, Integer player, Integer zombie, Integer hp, Integer wave, Integer count,
		Double x1, Double y1, Double x2, Double y2, String type, Integer by) {

	public static GameEvent shot(int playerId, double x1, double y1, double x2, double y2, Integer zombieId) {
		return new GameEvent("shot", playerId, zombieId, null, null, null, x1, y1, x2, y2, null, null);
	}

	/** 관통탄(소총)이 첫 좀비 뒤에서 추가로 맞힌 좀비. 화면이 맞은 좀비를 번쩍이게 한다. */
	public static GameEvent hit(int zombieId) {
		return new GameEvent("hit", null, zombieId, null, null, null, null, null, null, null, null, null);
	}

	public static GameEvent killed(int playerId, int zombieId, ZombieType type) {
		return new GameEvent("killed", playerId, zombieId, null, null, null, null, null, null, null, type.name(),
				null);
	}

	public static GameEvent hurt(int playerId, int hp) {
		return new GameEvent("hurt", playerId, null, hp, null, null, null, null, null, null, null, null);
	}

	public static GameEvent died(int playerId, int zombieId) {
		return new GameEvent("died", playerId, zombieId, null, null, null, null, null, null, null, null, null);
	}

	public static GameEvent escaped(int playerId) {
		return new GameEvent("escaped", playerId, null, null, null, null, null, null, null, null, null, null);
	}

	public static GameEvent revived(int playerId, int byId) {
		return new GameEvent("revived", playerId, null, null, null, null, null, null, null, null, null, byId);
	}

	public static GameEvent exploded(int zombieId, double x, double y) {
		return new GameEvent("exploded", null, zombieId, null, null, null, x, y, null, null, null, null);
	}

	public static GameEvent scream(int zombieId, double x, double y) {
		return new GameEvent("scream", null, zombieId, null, null, null, x, y, null, null, null, null);
	}

	public static GameEvent wave(int wave, int count) {
		return new GameEvent("wave", null, null, null, wave, count, null, null, null, null, null, null);
	}

	public static GameEvent exitOpened(int zoneIndex) {
		return new GameEvent("exitOpened", null, null, null, null, zoneIndex, null, null, null, null, null, null);
	}

	public static GameEvent pickup(int playerId, ItemType item) {
		return new GameEvent("pickup", playerId, null, null, null, null, null, null, null, null, item.name(), null);
	}

	public static GameEvent built(int playerId, int tx, int ty) {
		return new GameEvent("built", playerId, null, null, null, null, (double) tx, (double) ty, null, null, null,
				null);
	}

	public static GameEvent blast(int playerId, double x, double y) {
		return new GameEvent("blast", playerId, null, null, null, null, x, y, null, null, null, null);
	}

	public static GameEvent barricadeHit(int playerId, int tx, int ty) {
		return new GameEvent("barricadeHit", playerId, null, null, null, null, (double) tx, (double) ty, null, null, null,
				null);
	}

	public static GameEvent broken(int tx, int ty) {
		return new GameEvent("broken", null, null, null, null, null, (double) tx, (double) ty, null, null, null,
				null);
	}
}
