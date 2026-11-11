package com.hyeongjin.shutterrun.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.hyeongjin.shutterrun.game.GameMap;
import com.hyeongjin.shutterrun.game.MapLoader;
import com.hyeongjin.shutterrun.protocol.MessageCodec;

import tools.jackson.databind.JsonNode;

/**
 * 네트워크와 실행기 없이 Room만 테스트한다. tick()을 직접 불러 시간을 진행시킨다(20틱 = 1초).
 */
class RoomTest {

	private Room room;
	private final List<Room> closedRooms = new ArrayList<>();

	private static final GameMap MAP = MapLoader.loadResource("maps/warehouse.json");

	@BeforeEach
	void setUp() {
		room = new Room("ABCDEF", new MessageCodec(), MAP, closedRooms::add);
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

	// ---------------------------------------------------------------- 3일 차: 시작, 이동, 라운드

	@Test
	void welcome에_맵과_규칙이_들어_있다() {
		FakeConnection a = join("a", "형진");

		JsonNode map = a.last("welcome").get("map");
		assertThat(map.get("w").asInt()).isEqualTo(MAP.width());
		assertThat(map.get("rows").size()).isEqualTo(MAP.height());
		assertThat(a.last("welcome").get("rules").get("tickRate").asInt()).isEqualTo(20);
	}

	@Test
	void 방장이_아니면_시작할_수_없다() {
		join("a", "형진");
		FakeConnection b = join("b", "민수");

		room.offer(new Command.Start(b));
		room.tick();

		assertThat(b.last("error").get("code").asString()).isEqualTo("NOT_HOST");
		assertThat(room.phase()).isEqualTo(RoomPhase.LOBBY);
	}

	@Test
	void 방장이_시작하면_카운트다운_3초_뒤_PLAYING이_되고_매_틱_스냅숏을_보낸다() {
		FakeConnection a = join("a", "형진");
		FakeConnection b = join("b", "민수");

		room.offer(new Command.Start(a));
		room.tick();
		assertThat(room.phase()).isEqualTo(RoomPhase.COUNTDOWN);
		JsonNode snap = b.last("snap");
		assertThat(snap.get("time").asDouble()).isNegative();
		assertThat(snap.get("p").size()).isEqualTo(2);

		ticks(Room.COUNTDOWN_TICKS);
		assertThat(room.phase()).isEqualTo(RoomPhase.PLAYING);
		assertThat(b.last("lobby").get("phase").asString()).isEqualTo("PLAYING");

		int before = b.received.size();
		ticks(5);
		long snaps = b.received.subList(before, b.received.size()).stream()
				.filter(m -> m.get("t").asString().equals("snap")).count();
		assertThat(snaps).isEqualTo(5);
	}

	@Test
	void 이동_입력을_보내면_서버가_속도만큼만_움직인다() {
		FakeConnection a = join("a", "형진");
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);
		double x0 = a.last("snap").get("p").get(0).get("x").asDouble();

		// 길이 10짜리 방향을 보내도 1로 잘린다(속도 조작 방지). 시작 지점 위쪽은 비어 있으므로 위로 움직인다.
		room.offer(new Command.Input(a, 1, 0, -10, 0));
		ticks(10); // 0.5초
		JsonNode me = a.last("snap").get("p").get(0);

		assertThat(me.get("x").asDouble()).isEqualTo(x0);
		double startY = MAP.humanSpawns().get(0).cy();
		assertThat(startY - me.get("y").asDouble()).isCloseTo(4.0 * 0.5, org.assertj.core.data.Offset.offset(0.011));
	}

	@Test
	void 라운드_시간이_끝나면_대기실로_돌아간다() {
		FakeConnection a = join("a", "형진");
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS + Room.ROUND_TICKS);

		assertThat(room.phase()).isEqualTo(RoomPhase.LOBBY);
		assertThat(a.last("lobby").get("phase").asString()).isEqualTo("LOBBY");
	}

	@Test
	void 가만히_있으면_좀비에게_감염되고_전원_감염이면_대기실로_돌아간다() {
		FakeConnection a = join("a", "형진");
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);

		// 첫 웨이브(5초) 뒤 좀비가 시작 지점까지 걸어올 시간을 넉넉히 준다.
		for (int i = 0; i < 60 * Room.TICK_RATE && room.phase() != RoomPhase.LOBBY; i++) {
			room.tick();
		}

		assertThat(room.phase()).isEqualTo(RoomPhase.LOBBY);
		JsonNode infected = a.received.stream()
				.filter(m -> m.get("t").asString().equals("event") && m.get("kind").asString().equals("infected"))
				.findFirst().orElseThrow();
		assertThat(infected.get("player").asInt()).isEqualTo(a.last("welcome").get("you").asInt());
		assertThat(a.received.stream().anyMatch(m -> m.get("t").asString().equals("snap")
				&& m.get("z").size() > 0)).isTrue();
	}

	@Test
	void 게임_중에_들어온_사람은_캐릭터_없이_관전한다() {
		FakeConnection a = join("a", "형진");
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);

		FakeConnection late = join("late", "늦은사람");
		room.tick();

		assertThat(late.last("snap").get("p").size()).isEqualTo(1);
		assertThat(late.lobbyNames()).containsExactly("형진", "늦은사람");
	}

	@Test
	void 새로고침_재접속하면_입력_번호를_처음부터_다시_받는다() {
		FakeConnection a = join("a", "형진");
		String token = a.last("welcome").get("token").asString();
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);
		room.offer(new Command.Input(a, 500, 0, 0, 0));
		room.tick();

		FakeConnection a2 = join("a2", "형진", token);
		double y0 = a2.last("snap").get("p").get(0).get("y").asDouble();
		room.offer(new Command.Input(a2, 1, 0, -1, 0)); // 새 페이지는 1부터 센다
		ticks(5);

		assertThat(a2.last("snap").get("p").get(0).get("y").asDouble()).isLessThan(y0);
	}
}
