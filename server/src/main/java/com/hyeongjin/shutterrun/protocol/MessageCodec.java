package com.hyeongjin.shutterrun.protocol;

import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON 변환을 한곳에 모은다. 나중에 스냅숏을 바이너리로 바꾸더라도(설계 문서 5.4) 이 클래스만 고치면 된다.
 * Spring이 만든 ObjectMapper 대신 자체 JsonMapper를 쓰는 이유: 게임 메시지 형식이 웹 설정 변경에 영향받지 않게 하고,
 * Spring 없이 도는 단위 테스트에서도 같은 변환을 쓰기 위해서다. JsonMapper는 설정 후에는 스레드 안전하다.
 */
@Component
public class MessageCodec {

	private final JsonMapper mapper = JsonMapper.builder().build();

	public String encode(ServerMessage message) {
		return mapper.writeValueAsString(message);
	}

	/** 형식이 틀리거나 모르는 "t"면 BadMessageException */
	public ClientMessage decode(String json) {
		try {
			ClientMessage message = mapper.readValue(json, ClientMessage.class);
			if (message == null) {
				throw new BadMessageException("empty message");
			}
			return message;
		} catch (JacksonException e) {
			throw new BadMessageException(e.getOriginalMessage());
		}
	}

	public static class BadMessageException extends RuntimeException {
		public BadMessageException(String message) {
			super(message);
		}
	}
}
