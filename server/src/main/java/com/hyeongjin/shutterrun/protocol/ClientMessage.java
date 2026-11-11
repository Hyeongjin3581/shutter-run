package com.hyeongjin.shutterrun.protocol;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * 클라이언트 → 서버 메시지. JSON의 "t" 필드 값으로 어떤 record로 읽을지 정한다(설계 문서 5.1).
 * sealed interface라서 처리하는 쪽 switch에서 빠뜨린 타입이 있으면 컴파일 에러가 난다.
 * 이동 입력(in), 공격(atk), 시작(start)은 3일 차부터 추가한다.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "t")
@JsonSubTypes({
		@JsonSubTypes.Type(value = ClientMessage.Join.class, name = "join"),
		@JsonSubTypes.Type(value = ClientMessage.Ping.class, name = "ping"),
})
public sealed interface ClientMessage {

	/** 방 입장. token은 재접속일 때만 들어온다. */
	record Join(String room, String name, String token) implements ClientMessage {
	}

	/** c: 클라이언트 시각(ms). 그대로 돌려줘서 왕복 시간을 재게 한다. */
	record Ping(double c) implements ClientMessage {
	}
}
