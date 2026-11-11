package com.hyeongjin.shutterrun.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * 실제 포트로 서버를 띄우고 JDK 내장 HTTP/WebSocket 클라이언트로 확인한다.
 * 외부 클라이언트 라이브러리를 쓰지 않아 브라우저와 비슷하게 "밖에서 접속하는" 상황을 본다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class EchoWebSocketTest {

	@LocalServerPort
	int port;

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

	@Test
	void healthz는_ok를_돌려준다() throws Exception {
		HttpResponse<String> res = http.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/healthz")).build(),
				HttpResponse.BodyHandlers.ofString());

		assertThat(res.statusCode()).isEqualTo(200);
		assertThat(res.body()).isEqualTo("ok");
	}

	@Test
	void 보낸_텍스트를_그대로_돌려받는다() throws Exception {
		CompletableFuture<String> received = new CompletableFuture<>();

		// Origin 헤더를 붙이지 않는 비브라우저 클라이언트는 출처 검사 대상이 아니다.
		WebSocket ws = http.newWebSocketBuilder()
				.buildAsync(URI.create("ws://localhost:" + port + "/ws"), new WebSocket.Listener() {
					@Override
					public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
						received.complete(data.toString());
						return null;
					}
				})
				.get(3, TimeUnit.SECONDS);

		ws.sendText("{\"t\":\"ping\",\"c\":1}", true).get(3, TimeUnit.SECONDS);

		assertThat(received.get(3, TimeUnit.SECONDS)).isEqualTo("{\"t\":\"ping\",\"c\":1}");
		ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(3, TimeUnit.SECONDS);
	}

	@Test
	void 다른_출처의_브라우저_요청은_거절한다() {
		CompletableFuture<WebSocket> attempt = http.newWebSocketBuilder()
				.header("Origin", "https://evil.example.com")
				.buildAsync(URI.create("ws://localhost:" + port + "/ws"), new WebSocket.Listener() {});

		assertThat(attempt).failsWithin(Duration.ofSeconds(3));
	}
}
