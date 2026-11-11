package com.hyeongjin.shutterrun.room;

import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 보낸 메시지를 모아 두는 가짜 접속. Room 단위 테스트용 */
final class FakeConnection implements ClientConnection {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	private final String id;
	final List<JsonNode> received = new ArrayList<>();
	String closedReason;

	FakeConnection(String id) {
		this.id = id;
	}

	@Override
	public String id() {
		return id;
	}

	@Override
	public void send(String json) {
		received.add(MAPPER.readTree(json));
	}

	@Override
	public void close(String reason) {
		closedReason = reason;
	}

	/** 가장 최근에 받은 해당 타입 메시지 */
	JsonNode last(String type) {
		for (int i = received.size() - 1; i >= 0; i--) {
			if (received.get(i).get("t").asString().equals(type)) {
				return received.get(i);
			}
		}
		throw new AssertionError(id + " has no '" + type + "' message. received=" + received);
	}

	List<String> lobbyNames() {
		List<String> names = new ArrayList<>();
		last("lobby").get("players").forEach(p -> names.add(p.get("name").asString()));
		return names;
	}
}
