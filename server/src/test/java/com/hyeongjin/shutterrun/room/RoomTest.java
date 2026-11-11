package com.hyeongjin.shutterrun.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.hyeongjin.shutterrun.protocol.MessageCodec;

import tools.jackson.databind.JsonNode;

/**
 * 네트워크와 실행기 없이 Room만 테스트한다. tick()을 직접 불러 시간을 진행시킨다(20틱 = 1초).
 */
class RoomTest {

	private Room room;
	private final List<Room> closedRooms = new ArrayList<>();

	@BeforeEach
	void setUp() {
		room = new Room("ABCDEF", new MessageCodec(), closedRooms::add);
	}

	private FakeConnection join(String connId, String name) {
		return join(connId, name, null);
	}

	private FakeConnection join(String connId, String name, String token) {
		FakeConnection conn = new FakeConnection(connId);
		room.offer(new Command.Join(conn, name, token));
		room.tick();
		return conn;
	}

	private void ticks(long n) {
		for (long i = 0; i < n; i++) {
			room.tick();
		}
	}

	@Test
	void 입장하면_welcome과_lobby를_받고_첫_입장자가_방장이다() {
		FakeConnection a = join("a", "형진");

		JsonNode welcome = a.last("welcome");
		assertThat(welcome.get("room").asString()).isEqualTo("ABCDEF");
		assertThat(welcome.get("token").asString()).isNotBlank();
		int myId = welcome.get("you").asInt();

		JsonNode lobby = a.last("lobby");
		assertThat(lobby.get("host").asInt()).isEqualTo(myId);
		assertThat(a.lobbyNames()).containsExactly("형진");
	}

	@Test
	void 두_번째_입장자가_들어오면_두_사람_모두_서로를_본다() {
		FakeConnection a = join("a", "형진");
		FakeConnection b = join("b", "민수");

		assertThat(a.lobbyNames()).containsExactly("형진", "민수");
		assertThat(b.lobbyNames()).containsExactly("형진", "민수");
	}

	@Test
	void 같은_닉네임은_뒤에_숫자가_붙는다() {
		join("a", "형진");
		FakeConnection b = join("b", "형진");

		assertThat(b.lobbyNames()).containsExactly("형진", "형진2");
	}

	@Test
	void 닉네임이_비어_있으면_거절하고_연결을_닫는다() {
		FakeConnection a = join("a", "  \t ");

		assertThat(a.last("error").get("code").asString()).isEqualTo("NAME_INVALID");
		assertThat(a.closedReason).isEqualTo("NAME_INVALID");
		assertThat(room.playerCount()).isZero();
	}

	@Test
	void 아홉_번째_입장자는_ROOM_FULL로_거절된다() {
		for (int i = 1; i <= Room.MAX_PLAYERS; i++) {
			join("c" + i, "p" + i);
		}
		FakeConnection ninth = join("c9", "늦은사람");

		assertThat(ninth.last("error").get("code").asString()).isEqualTo("ROOM_FULL");
		assertThat(ninth.closedReason).isEqualTo("ROOM_FULL");
		assertThat(room.playerCount()).isEqualTo(Room.MAX_PLAYERS);
	}

	@Test
	void 연결이_끊기면_유예_시간_동안_남아_있다가_지나면_제거되고_방장이_넘어간다() {
		FakeConnection a = join("a", "형진");
		FakeConnection b = join("b", "민수");
		int bId = b.last("welcome").get("you").asInt();

		room.offer(new Command.Disconnected(a));
		room.tick();
		assertThat(b.last("lobby").get("players").get(0).get("conn").asBoolean()).isFalse();
		assertThat(room.playerCount()).isEqualTo(2);

		ticks(Room.RECONNECT_GRACE_TICKS);

		assertThat(b.lobbyNames()).containsExactly("민수");
		assertThat(b.last("lobby").get("host").asInt()).isEqualTo(bId);
	}

	@Test
	void 유예_시간_안에_토큰으로_재접속하면_같은_플레이어로_돌아온다() {
		FakeConnection a = join("a", "형진");
		int id = a.last("welcome").get("you").asInt();
		String token = a.last("welcome").get("token").asString();

		room.offer(new Command.Disconnected(a));
		ticks(Room.RECONNECT_GRACE_TICKS - 1);
		FakeConnection a2 = join("a2", "아무이름", token);

		assertThat(a2.last("welcome").get("you").asInt()).isEqualTo(id);
		assertThat(a2.lobbyNames()).containsExactly("형진");
		ticks(Room.RECONNECT_GRACE_TICKS * 2);
		assertThat(room.playerCount()).isEqualTo(1);
	}

	@Test
	void 재접속한_뒤에_이전_연결의_끊김_알림이_늦게_와도_무시한다() {
		FakeConnection a = join("a", "형진");
		String token = a.last("welcome").get("token").asString();
		FakeConnection a2 = join("a2", "형진", token); // 새로고침: 새 연결이 먼저 붙고

		assertThat(a.closedReason).isEqualTo("replaced");
		room.offer(new Command.Disconnected(a)); // 이전 연결의 끊김이 나중에 도착
		room.tick();

		assertThat(a2.last("lobby").get("players").get(0).get("conn").asBoolean()).isTrue();
	}

	@Test
	void 빈_방은_60초_뒤_닫히고_그_뒤의_입장은_ROOM_NOT_FOUND를_받는다() {
		ticks(Room.EMPTY_ROOM_TTL_TICKS);

		assertThat(room.isClosed()).isTrue();
		assertThat(closedRooms).containsExactly(room);

		FakeConnection late = new FakeConnection("late");
		room.offer(new Command.Join(late, "늦은사람", null));
		assertThat(late.last("error").get("code").asString()).isEqualTo("ROOM_NOT_FOUND");
	}

	@Test
	void 사람이_있는_방은_닫히지_않는다() {
		join("a", "형진");
		ticks(Room.EMPTY_ROOM_TTL_TICKS * 2);

		assertThat(room.isClosed()).isFalse();
	}
}
