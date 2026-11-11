package com.hyeongjin.shutterrun.room;

/**
 * 네트워크 스레드가 방에 넘기는 명령. 네트워크 스레드는 이것을 방의 입력 큐에 넣기만 하고,
 * 실제 처리는 방의 틱 스레드가 한다(단일 작성자, 설계 문서 4.3).
 */
public sealed interface Command {

	ClientConnection conn();

	record Join(ClientConnection conn, String name, String token) implements Command {
	}

	/** WebSocket 연결이 끊김. 플레이어를 바로 지우지 않고 재접속 유예 시간을 준다. */
	record Disconnected(ClientConnection conn) implements Command {
	}

	/** 방장의 게임 시작 요청 */
	record Start(ClientConnection conn) implements Command {
	}

	/** 이동 입력. 값 검증은 World.setInput에서 한다. */
	record Input(ClientConnection conn, long seq, double mx, double my, double aim) implements Command {
	}
}
