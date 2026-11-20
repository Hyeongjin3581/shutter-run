package com.hyeongjin.shutterrun.room;

import java.util.EnumSet;
import java.util.List;

import com.hyeongjin.shutterrun.game.Gun;
import com.hyeongjin.shutterrun.game.Rules;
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
	/** 캐릭터 그림 번호(0~7). 사람이 고르며 겹쳐도 된다(구분은 색 고리·이름표로). 처음에는 무료 스킨 중 하나(색 번호 % 4) */
	int skin;
	/** 산 유료 스킨(비트 묶음, 프로필에 저장) */
	int ownedSkins;
	Role role = Role.HUMAN;

	/** 현재 접속. 연결이 끊긴 동안은 null */
	ClientConnection conn;

	/** 연결이 끊긴 틱. 접속 중이면 CONNECTED */
	long disconnectedAtTick = CONNECTED;

	/** 이 틱 전에는 다음 채팅을 받지 않는다(도배 방지) */
	long nextChatTick;

	// 프로필(판이 끝나도 남는 값). 바뀌면 저장 큐에 넣는다.
	final String profileToken;
	int credits;
	/** 마지막으로 저장소에 반영한 크레딧. 저장은 이 값과의 차이(번 만큼·쓴 만큼)만 보낸다 */
	int savedCredits;

	/** 캐릭터가 없을 때(대기실·관전·쓰러짐) 산 총. 다음 판을 시작할 때 들려 주고 비운다. */
	final EnumSet<Gun> loadout = EnumSet.noneOf(Gun.class);

	/** 좀비탈출 모드에서 들고 시작할 총(대기실·카운트다운 중에 고른다) */
	Gun kit = Gun.E_SMG;

	// 이번 판 기록(결과 화면용)
	int kills;
	int earned;

	Player(int id, String name, String token, int color, ClientConnection conn, ProfileData profile) {
		this.id = id;
		this.name = name;
		this.token = token;
		this.color = color;
		this.skin = color % Rules.FREE_SKINS;
		this.conn = conn;
		this.profileToken = profile.token();
		this.credits = profile.credits();
		this.savedCredits = profile.credits();
		this.ownedSkins = profile.skins();
	}

	boolean isConnected() {
		return conn != null;
	}

	List<String> loadoutNames() {
		return loadout.stream().map(Gun::name).toList();
	}

	ProfileData profile() {
		return new ProfileData(profileToken, credits, ownedSkins);
	}

	/** 쓸 수 있는 스킨인가: 무료이거나 산 것 */
	boolean ownsSkin(int s) {
		int price = Rules.skinPrice(s);
		return price == 0 || (price > 0 && (ownedSkins & (1 << s)) != 0);
	}

	/** 쓸 수 있는 스킨 번호 전부(무료 포함, 작은 순) */
	List<Integer> ownedSkinList() {
		return java.util.stream.IntStream.range(0, Rules.SKIN_COUNT).filter(this::ownsSkin).boxed().toList();
	}
}
