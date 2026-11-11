package com.hyeongjin.shutterrun.room;

/**
 * 방 안의 플레이어. 방의 틱 스레드에서만 읽고 쓰므로 동기화하지 않는다.
 * 3일 차부터 위치·조준 같은 게임 상태가 붙는다.
 */
final class Player {

	static final long CONNECTED = -1;

	final int id;
	final String name;
	final String token;
	Role role = Role.HUMAN;

	/** 현재 접속. 연결이 끊긴 동안은 null */
	ClientConnection conn;

	/** 연결이 끊긴 틱. 접속 중이면 CONNECTED */
	long disconnectedAtTick = CONNECTED;

	Player(int id, String name, String token, ClientConnection conn) {
		this.id = id;
		this.name = name;
		this.token = token;
		this.conn = conn;
	}

	boolean isConnected() {
		return conn != null;
	}
}
