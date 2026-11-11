package com.hyeongjin.shutterrun.protocol;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * 서버 → 클라이언트 메시지(설계 문서 5.2). 직렬화하면 "t" 필드가 자동으로 붙는다.
 * event, result는 4~5일 차에 추가한다.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "t")
@JsonSubTypes({
		@JsonSubTypes.Type(value = ServerMessage.Welcome.class, name = "welcome"),
		@JsonSubTypes.Type(value = ServerMessage.Lobby.class, name = "lobby"),
		@JsonSubTypes.Type(value = ServerMessage.Snapshot.class, name = "snap"),
		@JsonSubTypes.Type(value = ServerMessage.ErrorMessage.class, name = "error"),
		@JsonSubTypes.Type(value = ServerMessage.Pong.class, name = "pong"),
})
public sealed interface ServerMessage {

	/**
	 * 입장 성공. token은 재접속할 때 같은 플레이어로 돌아오기 위한 값이다.
	 * 맵과 규칙 상수도 같이 보낸다. 클라이언트가 맵 파일을 따로 갖지 않으므로 서버와 어긋날 일이 없다.
	 */
	record Welcome(int you, String token, String room, int host, MapView map, RulesView rules)
			implements ServerMessage {
	}

	record MapView(String id, String name, int w, int h, List<String> rows) {
	}

	record RulesView(int tickRate, double playerRadius, double playerSpeed, int roundSeconds) {
	}

	/** 대기실 인원·방장·단계가 바뀔 때마다 전원에게 보낸다. */
	record Lobby(String phase, int host, List<LobbyPlayer> players) implements ServerMessage {
	}

	record LobbyPlayer(int id, String name, boolean conn) {
	}

	/**
	 * 게임 중 매 틱(초당 20번) 보내는 상태.
	 * time: 라운드 시작 후 초(카운트다운 중에는 음수), p: 맵 위의 인간들.
	 * 이름은 lobby 메시지로 이미 알고 있으므로 id만 보낸다.
	 */
	record Snapshot(long tick, String phase, double time, List<SnapPlayer> p) implements ServerMessage {
	}

	/** s: A(살아 있음), D(연결 끊김). 좌표는 소수 둘째 자리까지(0.01타일 ≈ 0.3px). */
	record SnapPlayer(int id, double x, double y, double a, String s) {
	}

	record ErrorMessage(String code, String msg) implements ServerMessage {
	}

	/** c: 클라이언트가 보낸 시각 그대로, s: 방의 서버 시각(초) */
	record Pong(double c, double s) implements ServerMessage {
	}
}
