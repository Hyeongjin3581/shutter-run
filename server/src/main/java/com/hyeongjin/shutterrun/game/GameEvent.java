package com.hyeongjin.shutterrun.game;

/**
 * 한 틱 안에서 일어난 "순간"(감염, 웨이브 시작 등). 스냅숏(상태)만으로는 알 수 없는 것을 클라이언트에 알린다.
 * World가 쌓아 두고 Room이 틱마다 꺼내서 보낸다.
 */
public record GameEvent(String kind, Integer player, Integer by, Integer wave, Integer count) {

	public static GameEvent infected(int playerId, int zombieId) {
		return new GameEvent("infected", playerId, zombieId, null, null);
	}

	public static GameEvent wave(int wave, int count) {
		return new GameEvent("wave", null, null, wave, count);
	}
}
