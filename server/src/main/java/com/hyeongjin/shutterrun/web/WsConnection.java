package com.hyeongjin.shutterrun.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import com.hyeongjin.shutterrun.room.ClientConnection;

/**
 * WebSocketSession을 방이 쓰는 ClientConnection으로 감싼다.
 * WebSocketSession.sendMessage는 여러 스레드가 동시에 부르면 안 되는데, 핸들러 스레드(pong, 에러)와
 * 방의 틱 스레드(lobby, 이후 snap)가 같은 세션에 보내므로 ConcurrentWebSocketSessionDecorator로 감싼다.
 * 느린 클라이언트 때문에 버퍼(64KB)나 전송 시간(1초) 제한을 넘으면 그 세션만 끊겨서 방 전체 틱이 멈추지 않는다.
 */
final class WsConnection implements ClientConnection {

	private static final Logger log = LoggerFactory.getLogger(WsConnection.class);
	static final int SEND_TIME_LIMIT_MS = 1000;
	static final int BUFFER_SIZE_LIMIT = 64 * 1024;

	private final WebSocketSession session;

	WsConnection(WebSocketSession session) {
		this.session = new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, BUFFER_SIZE_LIMIT);
	}

	@Override
	public String id() {
		return session.getId();
	}

	@Override
	public void send(String json) {
		if (!session.isOpen()) {
			return;
		}
		try {
			session.sendMessage(new TextMessage(json));
		} catch (Exception e) {
			// 끊기는 중이거나 제한을 넘은 경우. 끊김 처리는 afterConnectionClosed에서 한다.
			log.debug("send failed session={} : {}", session.getId(), e.toString());
		}
	}

	@Override
	public void close(String reason) {
		try {
			session.close(CloseStatus.NORMAL.withReason(reason));
		} catch (Exception e) {
			log.debug("close failed session={} : {}", session.getId(), e.toString());
		}
	}
}
