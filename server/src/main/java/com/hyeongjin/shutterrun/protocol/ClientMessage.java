package com.hyeongjin.shutterrun.protocol;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * 클라이언트 → 서버 메시지. JSON의 "t" 필드 값으로 어떤 record로 읽을지 정한다(설계 문서 5.1).
 * sealed interface라서 처리하는 쪽 switch에서 빠뜨린 타입이 있으면 컴파일 에러가 난다.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "t")
@JsonSubTypes({
		@JsonSubTypes.Type(value = ClientMessage.Join.class, name = "join"),
		@JsonSubTypes.Type(value = ClientMessage.Ping.class, name = "ping"),
		@JsonSubTypes.Type(value = ClientMessage.Start.class, name = "start"),
		@JsonSubTypes.Type(value = ClientMessage.Input.class, name = "in"),
		@JsonSubTypes.Type(value = ClientMessage.Weapon.class, name = "gun"),
		@JsonSubTypes.Type(value = ClientMessage.Reload.class, name = "reload"),
		@JsonSubTypes.Type(value = ClientMessage.SetDifficulty.class, name = "difficulty"),
		@JsonSubTypes.Type(value = ClientMessage.SelectMap.class, name = "map"),
		@JsonSubTypes.Type(value = ClientMessage.Build.class, name = "build"),
		@JsonSubTypes.Type(value = ClientMessage.Chat.class, name = "chat"),
		@JsonSubTypes.Type(value = ClientMessage.Skin.class, name = "skin"),
		@JsonSubTypes.Type(value = ClientMessage.Pause.class, name = "pause"),
		@JsonSubTypes.Type(value = ClientMessage.Abort.class, name = "abort"),
})
public sealed interface ClientMessage {

	/**
	 * 방 입장. token: 재접속용(방 안에서만 의미), profile: 크레딧 기록을 찾는 프로필 토큰(브라우저 localStorage).
	 * skin: 고른 캐릭터 그림 번호(0~7, 브라우저에 기억). 없거나 범위 밖이면 플레이어 색 번호와 같은 그림.
	 */
	record Join(String room, String name, String token, String profile, Integer skin) implements ClientMessage {
	}

	/** 캐릭터 그림(스킨) 바꾸기(0~7). 대기실·게임 중 언제든. 그림만 바뀌고 능력치는 같다 */
	record Skin(int skin) implements ClientMessage {
	}

	/** c: 클라이언트 시각(ms). 그대로 돌려줘서 왕복 시간을 재게 한다. */
	record Ping(double c) implements ClientMessage {
	}

	/** 방장만 유효 */
	record Start() implements ClientMessage {
	}

	/**
	 * 입력. 위치가 아니라 "누르고 있는 방향"과 "방아쇠를 당기고 있는가"만 보낸다.
	 * mx, my: 방향 벡터(길이 1 이하), aim: 조준 각도(라디안), fire: 방아쇠, seq: 증가하는 번호,
	 * vt: 이 입력을 보낼 때 화면이 그리던 라운드 시각(보간 시점). 서버는 이 시각의 좀비 위치로 명중을 판정한다(없으면 null).
	 * ad: 조준점(마우스가 가리키는 곳)까지의 거리. 바리케이드를 직접 겨누고 쏘면 그 바리케이드가 깎인다(없으면 null).
	 * j: 점프(스페이스를 누르고 있는가). 누르고 있으면 땅에 닿을 때마다 뛴다(없으면 false).
	 */
	record Input(long seq, double mx, double my, double aim, boolean fire, Double vt, Double ad, Boolean j)
			implements ClientMessage {
	}

	/** 총 고르기(1~4 키, 대기실 상점). 가진 총이면 바꿔 들고, 없으면 크레딧으로 산다. */
	record Weapon(String gun) implements ClientMessage {
	}

	/** 재장전(R 키) */
	record Reload() implements ClientMessage {
	}

	/** 난이도 고르기(방장, 대기실에서만) */
	record SetDifficulty(String level) implements ClientMessage {
	}

	/** 맵 고르기(방장, 대기실에서만). map: 맵 id */
	record SelectMap(String map) implements ClientMessage {
	}

	/** 바리케이드 세우기(6 키 → 설치 모드에서 클릭한 칸 tx, ty). 칸이 없으면 바라보는 방향 바로 앞 칸 */
	record Build(Integer tx, Integer ty) implements ClientMessage {
	}

	/** 일시정지(on=true)·재개(on=false). 방장만, 게임 중에만 */
	record Pause(boolean on) implements ClientMessage {
	}

	/** 이번 판 그만두기(방장만). 결과 화면 뒤 모두 대기실로 돌아간다 */
	record Abort() implements ClientMessage {
	}

	/** 방 채팅(대기실·게임 중 모두). 서버가 정리(100글자)하고 방 전원에게 보낸다. */
	record Chat(String text) implements ClientMessage {
	}
}
