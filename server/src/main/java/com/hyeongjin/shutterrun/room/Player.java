package com.hyeongjin.shutterrun.room;

import com.hyeongjin.shutterrun.profile.ProfileData;

/**
 * 방 안의 플레이어. 방의 틱 스레드에서만 읽고 쓰므로 동기화하지 않는다.
 * 맵 위의 캐릭터(위치·체력·총)는 game.Human이고, 여기는 사람 단위 정보(이름, 색, 접속, 크레딧)를 둔다.
 */
final class Player {

	static final long CONNECTED = -1;

	final int id;
	final String name;
	final String token;
	/** 플레이어 색 번호(0~7). 방에 있는 사람끼리 겹치지 않게 입장할 때 정한다. 화면의 캐릭터·이름표·화면 밖 표시에 쓴다. */
	final int color;
	Role role = Role.HUMAN;

	/** 현재 접속. 연결이 끊긴 동안은 null */
	ClientConnection conn;

	/** 연결이 끊긴 틱. 접속 중이면 CONNECTED */
	long disconnectedAtTick = CONNECTED;

	// 프로필(판이 끝나도 남는 값). 바뀌면 저장 큐에 넣는다.
	final String profileToken;
	int credits;

	// 이번 판 기록(결과 화면용)
	int kills;
	int earned;

	Player(int id, String name, String token, int color, ClientConnection conn, ProfileData profile) {
		this.id = id;
		this.name = name;
		this.token = token;
		this.color = color;
		this.conn = conn;
		this.profileToken = profile.token();
		this.credits = profile.credits();
	}

	boolean isConnected() {
		return conn != null;
	}

	ProfileData profile() {
		return new ProfileData(profileToken, credits);
	}
}
