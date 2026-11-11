package com.hyeongjin.shutterrun.room;

/**
 * 방이 보는 "접속 하나". WebSocketSession을 직접 쓰지 않고 이 인터페이스로 감싸는 이유는
 * Room을 네트워크 없이 단위 테스트하기 위해서다(테스트에서는 보낸 메시지를 모아 두는 가짜 구현을 쓴다).
 * 구현은 여러 스레드에서 send를 불러도 안전해야 한다.
 */
public interface ClientConnection {

	String id();

	void send(String json);

	/** reason은 WebSocket 규격상 123바이트 이하라서 짧은 영문 코드로 넣는다. */
	void close(String reason);
}
