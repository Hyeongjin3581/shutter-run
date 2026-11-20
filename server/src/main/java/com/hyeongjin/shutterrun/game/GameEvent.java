package com.hyeongjin.shutterrun.game;

/**
 * 한 틱 안에서 일어난 "순간". 스냅숏(상태)만으로는 알 수 없는 것을 클라이언트에 알린다.
 * World가 쌓아 두고 Room이 틱마다 꺼내서 보낸다(크레딧 지급 같은 후처리도 Room이 이 이벤트를 보고 한다).
 *
 * kind별로 쓰는 필드:
 * shot(player, x1,y1 → x2,y2, zombie=처음 맞은 좀비 또는 null), hit(zombie = 관통탄·폭발이 추가로 맞힌 좀비),
 * killed(player=죽인 사람, zombie, type=좀비 종류), hurt(player, hp), died(player, zombie=마지막으로 공격한 좀비, 없으면 null),
 * revived(player, by=살린 사람), scream(zombie, x1,y1), deaf(player, sec=소리가 막히는 시간),
 * acid(x1,y1 = 산성액이 생긴 곳), bomb(player=맞은 사람, zombie=쏜 스피터, x1,y1=맞은 곳),
 * pickup(player, type=아이템 종류), built(player, x1,y1=타일), broken(x1,y1=타일),
 * blast(player, x1,y1 = 바주카포가 터진 곳), barricadeHit(player, x1,y1=타일)
 * escaped(player), wave(wave, count), exitOpened(count=열린 후보 번호)
 */
public record GameEvent(String kind, Integer player, Integer zombie, Integer hp, Integer wave, Integer count,
		Double x1, Double y1, Double x2, Double y2, String type, Integer by, Double sec) {

	private static GameEvent of(String kind, Integer player, Integer zombie, Integer hp, Double x1, Double y1,
			Double x2, Double y2, String type, Integer by, Double sec) {
		return new GameEvent(kind, player, zombie, hp, null, null, x1, y1, x2, y2, type, by, sec);
	}

	public static GameEvent shot(int playerId, double x1, double y1, double x2, double y2, Integer zombieId) {
		return of("shot", playerId, zombieId, null, x1, y1, x2, y2, null, null, null);
	}

	/** 관통탄(소총)이 첫 좀비 뒤에서 추가로 맞힌 좀비. 화면이 맞은 좀비를 번쩍이게 한다. */
	public static GameEvent hit(int zombieId) {
		return of("hit", null, zombieId, null, null, null, null, null, null, null, null);
	}

	public static GameEvent killed(int playerId, int zombieId, ZombieType type) {
		return of("killed", playerId, zombieId, null, null, null, null, null, type.name(), null, null);
	}

	public static GameEvent hurt(int playerId, int hp) {
		return of("hurt", playerId, null, hp, null, null, null, null, null, null, null);
	}

	/** 쓰러짐. zombieId: 마지막으로 공격한 좀비(산성액 등으로 쓰러지면 null) */
	public static GameEvent died(int playerId, Integer zombieId) {
		return of("died", playerId, zombieId, null, null, null, null, null, null, null, null);
	}

	public static GameEvent escaped(int playerId) {
		return of("escaped", playerId, null, null, null, null, null, null, null, null, null);
	}

	public static GameEvent wave(int wave, int count) {
		return new GameEvent("wave", null, null, null, wave, count, null, null, null, null, null, null, null);
	}

	public static GameEvent exitOpened(int zoneIndex) {
		return new GameEvent("exitOpened", null, null, null, null, zoneIndex, null, null, null, null, null, null, null);
	}

	/** 좀비탈출: 철문 앞 발판을 밟아 버티기가 시작됐다(count = 철문 번호, sec = 열릴 때까지 초) */
	public static GameEvent gate(int index, double seconds, String kind) {
		return new GameEvent("gate", null, null, null, null, index, null, null, null, null, kind, null, seconds);
	}

	/** 좀비탈출: 철문이 열렸다(count = 철문 번호) */
	public static GameEvent gateOpen(int index, String kind) {
		return new GameEvent("gateOpen", null, null, null, null, index, null, null, null, null, kind, null, null);
	}

	/** 좀비탈출: 좀비가 풀려났다(count = 마릿수) */
	public static GameEvent released(int count) {
		return new GameEvent("released", null, null, null, null, count, null, null, null, null, null, null, null);
	}

	/** 좀비탈출의 구역 효과가 일어났다(type = 구역 종류, player = 밟은 사람, x1·y1 = 구역 가운데) */
	public static GameEvent zone(String kind, int playerId, double x, double y) {
		return of("zone", playerId, null, null, x, y, null, null, kind, null, null);
	}

	public static GameEvent revived(int playerId, int byId) {
		return of("revived", playerId, null, null, null, null, null, null, null, byId, null);
	}

	public static GameEvent scream(int zombieId, double x, double y) {
		return of("scream", null, zombieId, null, x, y, null, null, null, null, null);
	}

	/** 비명에 그 사람의 소리가 sec초 동안 막힌다 */
	public static GameEvent deaf(int playerId, double sec) {
		return of("deaf", playerId, null, null, null, null, null, null, null, null, sec);
	}

	/** 부머가 쓰러진 자리에 산성액이 생겼다 */
	public static GameEvent acid(double x, double y) {
		return of("acid", null, null, null, x, y, null, null, null, null, null);
	}

	/** 좀비 폭탄(스피터)이 사람에게 맞았다 */
	public static GameEvent bomb(int playerId, int zombieId, double x, double y) {
		return of("bomb", playerId, zombieId, null, x, y, null, null, null, null, null);
	}

	public static GameEvent pickup(int playerId, ItemType item) {
		return of("pickup", playerId, null, null, null, null, null, null, item.name(), null, null);
	}

	public static GameEvent built(int playerId, int tx, int ty) {
		return of("built", playerId, null, null, (double) tx, (double) ty, null, null, null, null, null);
	}

	public static GameEvent blast(int playerId, double x, double y) {
		return of("blast", playerId, null, null, x, y, null, null, null, null, null);
	}

	public static GameEvent barricadeHit(int playerId, int tx, int ty) {
		return of("barricadeHit", playerId, null, null, (double) tx, (double) ty, null, null, null, null, null);
	}

	public static GameEvent broken(int tx, int ty) {
		return of("broken", null, null, null, (double) tx, (double) ty, null, null, null, null, null);
	}
}
