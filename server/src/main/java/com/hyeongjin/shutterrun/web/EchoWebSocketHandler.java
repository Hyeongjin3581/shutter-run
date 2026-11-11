package com.hyeongjin.shutterrun.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * 1일 차 확인용 에코 핸들러. 받은 텍스트를 그대로 돌려준다.
 * 배포 환경에서 wss 연결, 프록시, 출처 검사가 모두 통과하는지 보는 것이 목적이다.
 * 2일 차에 방(Room) 입장을 처리하는 GameWebSocketHandler로 바뀐다.
 *
 * 여기서는 응답을 메시지를 받은 스레드에서 바로 보낸다. 한 세션에 동시에 보내는 스레드가 하나뿐이라 안전하다.
 * 게임 루프가 생기면 틱 스레드도 같은 세션에 보내게 되므로 ConcurrentWebSocketSessionDecorator로 감싼다(설계 문서 4.3).
 */
public class EchoWebSocketHandler extends TextWebSocketHandler {

	private static final Logger log = LoggerFactory.getLogger(EchoWebSocketHandler.class);

	@Override
	public void afterConnectionEstablished(WebSocketSession session) {
		log.info("ws connected id={} remote={}", session.getId(), session.getRemoteAddress());
	}

	@Override
	protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
		session.sendMessage(new TextMessage(message.getPayload()));
	}

	@Override
	public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
		log.info("ws closed id={} status={}", session.getId(), status);
	}
}
