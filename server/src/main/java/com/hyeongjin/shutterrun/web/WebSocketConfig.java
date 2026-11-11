package com.hyeongjin.shutterrun.web;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

/**
 * 순수 WebSocket 엔드포인트 등록. STOMP(@EnableWebSocketMessageBroker)를 쓰지 않는다.
 * 이유: 게임은 틱마다 방 전체 상태를 직접 보내므로 브로커·구독 계층이 필요 없고,
 * 프레임을 직접 다뤄야 전송량을 재고 줄이기 쉽다(설계 문서 3장).
 */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

	private final GameWebSocketHandler gameHandler;
	private final List<String> allowedOrigins;
	private final int maxTextMessageBytes;

	public WebSocketConfig(
			GameWebSocketHandler gameHandler,
			@Value("${app.ws.allowed-origins:}") List<String> allowedOrigins,
			@Value("${app.ws.max-text-message-bytes:1024}") int maxTextMessageBytes) {
		this.gameHandler = gameHandler;
		this.allowedOrigins = allowedOrigins.stream().filter(s -> !s.isBlank()).toList();
		this.maxTextMessageBytes = maxTextMessageBytes;
	}

	@Override
	public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
		// 허용 목록이 비어 있으면 같은 출처만 허용된다(Spring 기본 동작).
		registry.addHandler(gameHandler, "/ws")
				.setAllowedOriginPatterns(allowedOrigins.toArray(String[]::new));
	}

	/** 메시지 크기 제한. 큰 메시지로 메모리를 쓰게 하는 요청을 연결 단계에서 막는다. */
	@Bean
	public ServletServerContainerFactoryBean webSocketContainer() {
		ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
		container.setMaxTextMessageBufferSize(maxTextMessageBytes);
		container.setMaxBinaryMessageBufferSize(maxTextMessageBytes);
		return container;
	}
}
