package com.hyeongjin.shutterrun.protocol;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * 서버 → 클라이언트 메시지(설계 문서 5.2). 직렬화하면 "t" 필드가 자동으로 붙는다.
 * snap, event, result는 게임 루프가 생기는 3일 차 이후에 추가한다.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "t")
@JsonSubTypes({
		@JsonSubTypes.Type(value = ServerMessage.Welcome.class, name = "welcome"),
		@JsonSubTypes.Type(value = ServerMessage.Lobby.class, name = "lobby"),
		@JsonSubTypes.Type(value = ServerMessage.ErrorMessage.class, name = "error"),
		@JsonSubTypes.Type(value = ServerMessage.Pong.class, name = "pong"),
})
public sealed interface ServerMessage {

	/** 입장 성공. token은 재접속할 때 같은 플레이어로 돌아오기 위한 값이다. */
	record Welcome(int you, String token, String room, int host) implements ServerMessage {
	}

	/** 대기실 인원·방장이 바뀔 때마다 전원에게 보낸다. */
	record Lobby(String phase, int host, List<LobbyPlayer> players) implements ServerMessage {
	}

	record LobbyPlayer(int id, String name, boolean conn) {
	}

	record ErrorMessage(String code, String msg) implements ServerMessage {
	}

	/** c: 클라이언트가 보낸 시각 그대로, s: 방의 서버 시각(초) */
	record Pong(double c, double s) implements ServerMessage {
	}
}
