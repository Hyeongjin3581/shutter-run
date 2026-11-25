package com.hyeongjin.shutterrun.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 실제 포트로 서버를 띄우고 JDK 내장 HTTP/WebSocket 클라이언트로 브라우저처럼 접속한다.
 * 방 만들기(REST) → WebSocket 입장 → 대기실 메시지까지 실제 실행기(20틱)를 거쳐 확인한다.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class GameWebSocketTest {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	@LocalServerPort
	int port;

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

	/** 받은 메시지를 큐에 모으는 테스트용 클라이언트 */
	private final class Client implements WebSocket.Listener {
		final BlockingQueue<JsonNode> inbox = new LinkedBlockingQueue<>();
		private final StringBuilder partial = new StringBuilder();
		WebSocket ws;

		Client connect() throws Exception {
			ws = http.newWebSocketBuilder()
					.buildAsync(URI.create("ws://localhost:" + port + "/ws"), this)
					.get(3, TimeUnit.SECONDS);
			return this;
		}

		void send(String json) throws Exception {
			ws.sendText(json, true).get(3, TimeUnit.SECONDS);
		}

		/** 해당 타입 메시지가 올 때까지 기다린다(다른 타입은 건너뜀). */
		JsonNode await(String type) throws InterruptedException {
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
			while (System.nanoTime() < deadline) {
				JsonNode msg = inbox.poll(100, TimeUnit.MILLISECONDS);
				if (msg != null && msg.get("t").asString().equals(type)) {
					return msg;
				}
			}
			throw new AssertionError("no '" + type + "' message within 3s");
		}

		@Override
		public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
			partial.append(data);
			if (last) {
				inbox.add(MAPPER.readTree(partial.toString()));
				partial.setLength(0);
			}
			webSocket.request(1);
			return null;
		}
	}

	private String createRoom() throws Exception {
		HttpResponse<String> res = http.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/rooms"))
						.POST(HttpRequest.BodyPublishers.noBody()).build(),
				HttpResponse.BodyHandlers.ofString());
		assertThat(res.statusCode()).isEqualTo(201);
		return MAPPER.readTree(res.body()).get("roomId").asString();
	}

	@Test
	void healthz는_ok를_돌려준다() throws Exception {
		HttpResponse<String> res = http.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/healthz")).build(),
				HttpResponse.BodyHandlers.ofString());

		assertThat(res.statusCode()).isEqualTo(200);
		assertThat(res.body()).isEqualTo("ok");
	}

	@Test
	void 방을_만들고_두_사람이_입장하면_둘_다_대기실에서_서로를_본다() throws Exception {
		String roomId = createRoom();
		Client a = new Client().connect();
		Client b = new Client().connect();

		a.send("{\"t\":\"join\",\"room\":\"" + roomId + "\",\"name\":\"형진\"}");
		JsonNode welcome = a.await("welcome");
		assertThat(welcome.get("room").asString()).isEqualTo(roomId);

		b.send("{\"t\":\"join\",\"room\":\"" + roomId.toLowerCase() + "\",\"name\":\"민수\"}");
		b.await("welcome");

		JsonNode lobbyA = a.await("lobby");
		while (lobbyA.get("players").size() < 2) {
			lobbyA = a.await("lobby");
		}
		assertThat(lobbyA.get("players").get(1).get("name").asString()).isEqualTo("민수");
		assertThat(lobbyA.get("host").asInt()).isEqualTo(welcome.get("you").asInt());

		HttpResponse<String> info = http.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/rooms/" + roomId)).build(),
				HttpResponse.BodyHandlers.ofString());
		assertThat(MAPPER.readTree(info.body()).get("players").asInt()).isEqualTo(2);
	}

	@Test
	void 없는_방에_입장하면_ROOM_NOT_FOUND를_받는다() throws Exception {
		Client a = new Client().connect();
		a.send("{\"t\":\"join\",\"room\":\"ZZZZZZ\",\"name\":\"형진\"}");

		assertThat(a.await("error").get("code").asString()).isEqualTo("ROOM_NOT_FOUND");
	}

	@Test
	void 도감은_좀비_8종과_맵_6개와_총_아이템을_돌려준다() throws Exception {
		HttpResponse<String> res = http.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/codex")).build(),
				HttpResponse.BodyHandlers.ofString());
		JsonNode codex = MAPPER.readTree(res.body());

		assertThat(res.statusCode()).isEqualTo(200);
		assertThat(codex.get("zombies").size()).isEqualTo(8);
		JsonNode onepiece = codex.get("zombies").get(7);
		assertThat(onepiece.get("id").asString()).isEqualTo("ONEPIECE"); // 여덟 번째 = 그림 번호 8
		assertThat(onepiece.get("code").asInt()).isEqualTo(7);
		assertThat(onepiece.get("hp").asInt()).isEqualTo(codex.get("zombies").get(1).get("hp").asInt()); // 러너와 같다
		assertThat(codex.get("zombies").get(2).get("hp").asInt()).isEqualTo(30); // 탱커
		assertThat(codex.get("zombies").get(2).get("firstWave").asInt()).isEqualTo(4);
		assertThat(codex.get("zombies").get(0).get("hp").asInt()).isEqualTo(6);
		assertThat(codex.get("zombies").get(0).get("firstWave").asInt()).isEqualTo(1);
		assertThat(codex.get("zombies").get(6).get("firstWave").asInt()).isEqualTo(5); // 돌격
		assertThat(codex.get("zombies").get(2).get("damage").asInt()).isEqualTo(33);
		assertThat(codex.get("maps").size()).isEqualTo(11);
		assertThat(codex.get("maps").get(5).get("id").asString()).isEqualTo("yard");
		assertThat(codex.get("maps").get(4).get("id").asString()).isEqualTo("rooftops");
		assertThat(codex.get("maps").get(3).get("id").asString()).isEqualTo("italy");
		assertThat(codex.get("maps").get(2).get("id").asString()).isEqualTo("villa");
		assertThat(codex.get("maps").get(2).get("levels").size()).isEqualTo(44); // 층이 있는 맵만 levels를 싣는다
		assertThat(codex.get("maps").get(0).has("levels")).isTrue(); // 물류창고에도 2·3층 구조물이 생겼다
		JsonNode minigun = codex.get("guns").get(3);
		assertThat(minigun.get("id").asString()).isEqualTo("MINIGUN"); // id는 그대로
		assertThat(minigun.get("label").asString()).isEqualTo("MG3"); // 표시 이름만 MG3
		assertThat(codex.get("maps").get(1).get("w").asInt()).isEqualTo(80);
		assertThat(codex.get("maps").get(0).get("description").asString()).isNotBlank();
		assertThat(codex.get("guns").size()).isEqualTo(5);
		assertThat(codex.get("items").size()).isEqualTo(7);
	}

	@Test
	void 상태_주소는_프로필_저장소_종류를_알려준다() throws Exception {
		HttpResponse<String> res = http.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/status")).build(),
				HttpResponse.BodyHandlers.ofString());
		JsonNode status = MAPPER.readTree(res.body());

		assertThat(res.statusCode()).isEqualTo(200);
		assertThat(status.get("store").asString()).isEqualTo("memory"); // 테스트는 기본값(memory). 운영 서버는 redis여야 한다
		assertThat(status.get("storeOk").asBoolean()).isTrue();

		HttpResponse<String> health = http.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/healthz")).build(),
				HttpResponse.BodyHandlers.ofString());
		assertThat(health.body()).isEqualTo("ok"); // 배포 헬스 체크는 그대로
	}

	@Test
	void 싱글플레이_방은_정원이_1명이다() throws Exception {
		HttpResponse<String> created = http.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/rooms?solo=true"))
						.POST(HttpRequest.BodyPublishers.noBody()).build(),
				HttpResponse.BodyHandlers.ofString());
		String roomId = MAPPER.readTree(created.body()).get("roomId").asString();

		HttpResponse<String> info = http.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/rooms/" + roomId)).build(),
				HttpResponse.BodyHandlers.ofString());
		assertThat(MAPPER.readTree(info.body()).get("maxPlayers").asInt()).isEqualTo(1);
		assertThat(MAPPER.readTree(info.body()).get("solo").asBoolean()).isTrue();
	}

	@Test
	void 없는_방_조회는_404() throws Exception {
		HttpResponse<String> res = http.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/rooms/ZZZZZZ")).build(),
				HttpResponse.BodyHandlers.ofString());

		assertThat(res.statusCode()).isEqualTo(404);
	}

	@Test
	void ping에는_보낸_시각을_그대로_담아_pong을_보낸다() throws Exception {
		Client a = new Client().connect();
		a.send("{\"t\":\"ping\",\"c\":1234.5}");

		assertThat(a.await("pong").get("c").asDouble()).isEqualTo(1234.5);
	}

	@Test
	void 모르는_메시지는_BAD_MESSAGE() throws Exception {
		Client a = new Client().connect();
		a.send("{\"t\":\"teleport\",\"x\":1}");

		assertThat(a.await("error").get("code").asString()).isEqualTo("BAD_MESSAGE");
	}

	@Test
	void 다른_출처의_브라우저_요청은_거절한다() {
		CompletableFuture<WebSocket> attempt = http.newWebSocketBuilder()
				.header("Origin", "https://evil.example.com")
				.buildAsync(URI.create("ws://localhost:" + port + "/ws"), new WebSocket.Listener() {});

		assertThat(attempt).failsWithin(Duration.ofSeconds(3));
	}
}
