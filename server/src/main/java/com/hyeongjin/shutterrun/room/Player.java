package com.hyeongjin.shutterrun.room;

import java.util.EnumSet;
import java.util.List;

import com.hyeongjin.shutterrun.game.Gun;
import com.hyeongjin.shutterrun.profile.ProfileData;

/**
 * 방 안의 플레이어. 방의 틱 스레드에서만 읽고 쓰므로 동기화하지 않는다.
 * 맵 위의 캐릭터(위치·체력)는 game.Human이고, 여기는 사람 단위 정보(이름, 접속, 크레딧, 보유 총)를 둔다.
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

	// 프로필(판이 끝나도 남는 값). 바뀌면 저장 큐에 넣는다.
	final String profileToken;
	int credits;
	final EnumSet<Gun> owned;
	Gun selected = Gun.PISTOL;

	// 이번 판 기록(결과 화면용)
	int kills;
	int earned;

	Player(int id, String name, String token, ClientConnection conn, ProfileData profile) {
		this.id = id;
		this.name = name;
		this.token = token;
		this.conn = conn;
		this.profileToken = profile.token();
		this.credits = profile.credits();
		this.owned = EnumSet.copyOf(profile.owned());
	}

	boolean isConnected() {
		return conn != null;
	}

	ProfileData profile() {
		return new ProfileData(profileToken, credits, owned);
	}

	List<String> ownedNames() {
		return owned.stream().map(Gun::name).toList();
	}

	/** 탈락하면 산 총을 모두 잃고 권총만 남는다. 크레딧은 남는다. */
	void loseGuns() {
		owned.clear();
		owned.add(Gun.PISTOL);
		selected = Gun.PISTOL;
	}
}
