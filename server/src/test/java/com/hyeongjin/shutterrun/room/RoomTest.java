package com.hyeongjin.shutterrun.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.hyeongjin.shutterrun.game.GameMap;
import com.hyeongjin.shutterrun.game.Gun;
import com.hyeongjin.shutterrun.game.Human;
import com.hyeongjin.shutterrun.game.ItemType;
import com.hyeongjin.shutterrun.game.Rules;
import com.hyeongjin.shutterrun.game.World;
import com.hyeongjin.shutterrun.game.ZombieType;
import com.hyeongjin.shutterrun.game.MapLoader;
import com.hyeongjin.shutterrun.profile.InMemoryProfileStore;
import com.hyeongjin.shutterrun.profile.ProfileData;
import com.hyeongjin.shutterrun.profile.ProfileService;
import com.hyeongjin.shutterrun.protocol.MessageCodec;

import tools.jackson.databind.JsonNode;

/**
 * 네트워크와 실행기 없이 Room만 테스트한다. tick()을 직접 불러 시간을 진행시킨다(20틱 = 1초).
 */
class RoomTest {

	private Room room;
	private final List<Room> closedRooms = new ArrayList<>();
	private final InMemoryProfileStore store = new InMemoryProfileStore();
	private final ProfileService profiles = new ProfileService(store);

	private static final GameMap MAP = MapLoader.loadResource("maps/flat-warehouse.json");

	@BeforeEach
	void setUp() {
		room = new Room("ABCDEF", new MessageCodec(), MAP, profiles, closedRooms::add);
	}

	private FakeConnection join(String connId, String name) {
		return join(connId, name, null);
	}

	private FakeConnection join(String connId, String name, String token) {
		FakeConnection conn = new FakeConnection(connId);
		room.offer(new Command.Join(conn, name, token, ProfileData.fresh(UUID.randomUUID().toString())));
		room.tick();
		return conn;
	}

	private void ticks(long n) {
		for (long i = 0; i < n; i++) {
			room.tick();
		}
	}

	@Test
	void 무료_스킨은_입장할_때_고르고_언제든_바꿀_수_있으며_범위_밖이면_무시한다() {
		FakeConnection a = new FakeConnection("a");
		room.offer(new Command.Join(a, "형진", null, ProfileData.fresh(UUID.randomUUID().toString()), 2));
		room.tick();
		FakeConnection b = join("b", "민수"); // 고르지 않으면 무료 스킨(색 번호 % 4)
		JsonNode lobby = b.last("lobby");
		assertThat(lobby.get("players").get(0).get("skin").asInt()).isEqualTo(2);
		assertThat(lobby.get("players").get(1).get("skin").asInt())
				.isEqualTo(lobby.get("players").get(1).get("color").asInt() % Rules.FREE_SKINS);

		room.offer(new Command.Skin(b, 3));
		room.offer(new Command.Skin(a, 99)); // 범위 밖: 그대로
		room.tick();
		lobby = a.last("lobby");
		assertThat(lobby.get("players").get(0).get("skin").asInt()).isEqualTo(2);
		assertThat(lobby.get("players").get(1).get("skin").asInt()).isEqualTo(3);
		// 무료 스킨은 처음부터 내 목록에 있다
		assertThat(a.last("me").get("skins").toString()).isEqualTo("[0,1,2,3]");
	}

	@Test
	void 유료_스킨은_크레딧으로_사고_다음_접속에도_남는다() throws Exception {
		String token = UUID.randomUUID().toString();
		FakeConnection a = new FakeConnection("a");
		room.offer(new Command.Join(a, "형진", null, new ProfileData(token, 1000)));
		room.tick();

		room.offer(new Command.Skin(a, 4)); // 정장맨 800
		room.tick();
		assertThat(a.last("me").get("credits").asInt()).isEqualTo(200);
		assertThat(a.last("me").get("skins").toString()).isEqualTo("[0,1,2,3,4]");
		assertThat(a.last("lobby").get("players").get(0).get("skin").asInt()).isEqualTo(4);

		// 이미 산 스킨은 다시 골라도 크레딧이 안 줄어든다
		room.offer(new Command.Skin(a, 0));
		room.tick();
		room.offer(new Command.Skin(a, 4));
		room.tick();
		assertThat(a.last("me").get("credits").asInt()).isEqualTo(200);

		// 프로필에 저장되어 다른 방에서도 쓸 수 있다
		profiles.shutdown();
		ProfileData saved = store.find(token).orElseThrow();
		assertThat(saved.credits()).isEqualTo(200);
		Room other = new Room("ZZZZZZ", new MessageCodec(), MAP, new ProfileService(store), closedRooms::add);
		FakeConnection again = new FakeConnection("again");
		other.offer(new Command.Join(again, "형진", null, saved, 4));
		other.tick();
		assertThat(again.last("lobby").get("players").get(0).get("skin").asInt()).isEqualTo(4);
		assertThat(again.last("me").get("skins").toString()).isEqualTo("[0,1,2,3,4]");
	}

	@Test
	void 사무라이는_600_크레딧에_살_수_있고_없는_번호는_무시한다() {
		FakeConnection a = joinWithCredits("a", "형진", 1000);
		room.offer(new Command.Skin(a, 8)); // 사무라이 600
		room.tick();
		assertThat(a.last("me").get("credits").asInt()).isEqualTo(400);
		assertThat(a.last("lobby").get("players").get(0).get("skin").asInt()).isEqualTo(8);
		room.offer(new Command.Skin(a, 9)); // 없는 번호
		room.tick();
		assertThat(a.last("lobby").get("players").get(0).get("skin").asInt()).isEqualTo(8);
	}

	@Test
	void 크레딧이_모자라면_유료_스킨을_못_사고_그대로다() {
		FakeConnection a = joinWithCredits("a", "형진", 120);
		int before = a.last("lobby").get("players").get(0).get("skin").asInt();

		room.offer(new Command.Skin(a, 5)); // 여우귀 소녀 1000
		room.tick();

		assertThat(a.last("error").get("code").asString()).isEqualTo("SKIN_LOCKED");
		assertThat(a.last("error").get("msg").asString()).contains("1000").contains("120");
		assertThat(a.last("me").get("credits").asInt()).isEqualTo(120);
		assertThat(a.last("lobby").get("players").get(0).get("skin").asInt()).isEqualTo(before);
	}

	@Test
	void 안_산_유료_스킨으로_들어오면_무료_스킨이_된다() {
		FakeConnection a = new FakeConnection("a");
		room.offer(new Command.Join(a, "형진", null, new ProfileData(UUID.randomUUID().toString(), 5000), 6));
		room.tick();
		int skin = a.last("lobby").get("players").get(0).get("skin").asInt();
		assertThat(skin).isBetween(0, Rules.FREE_SKINS - 1);
		assertThat(a.last("me").get("credits").asInt()).isEqualTo(5000); // 입장만으로는 사지 않는다
	}

	@Test
	void 색_번호가_4_이상이어도_기본_스킨은_무료다() {
		FakeConnection first = join("c0", "사람0");
		for (int i = 1; i < 8; i++) {
			join("c" + i, "사람" + i);
		}
		JsonNode players = first.last("lobby").get("players");
		assertThat(players.size()).isEqualTo(8);
		boolean sawHighColor = false;
		for (JsonNode p : players) {
			int color = p.get("color").asInt();
			sawHighColor |= color >= Rules.FREE_SKINS;
			assertThat(p.get("skin").asInt()).isEqualTo(color % Rules.FREE_SKINS);
			assertThat(Rules.skinPrice(p.get("skin").asInt())).isZero();
		}
		assertThat(sawHighColor).isTrue();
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
		room.offer(new Command.Join(late, "늦은사람", null, ProfileData.fresh(UUID.randomUUID().toString())));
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

		JsonNode map = a.last("welcome").get("maps").get(0);
		assertThat(map.get("w").asInt()).isEqualTo(MAP.width());
		assertThat(map.get("rows").size()).isEqualTo(MAP.height());
		JsonNode rules = a.last("welcome").get("rules");
		assertThat(rules.get("tickRate").asInt()).isEqualTo(20);
		// 스테이지 모드(규칙서 docs/stage-spec.md): 240초, 150초에 탈출 셔터
		assertThat(rules.get("roundSeconds").asInt()).isEqualTo(240);
		assertThat(rules.get("exitOpenAt").asDouble()).isEqualTo(150.0);
		assertThat(rules.get("playerHp").asInt()).isEqualTo(100);
		assertThat(rules.get("zombieHp").asInt()).isEqualTo(6);
		assertThat(rules.has("prepSeconds")).isFalse();
		assertThat(rules.has("surviveSeconds")).isFalse();
		assertThat(rules.has("respawnSeconds")).isFalse();
		assertThat(rules.has("zombiesPerPlayer")).isFalse();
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
		room.offer(new Command.Input(a, 1, 0, -10, 0, false));
		ticks(10); // 0.5초
		JsonNode me = a.last("snap").get("p").get(0);

		assertThat(me.get("x").asDouble()).isEqualTo(x0);
		double startY = MAP.humanSpawns().get(0).cy();
		assertThat(startY - me.get("y").asDouble()).isCloseTo(4.0 * 0.5, org.assertj.core.data.Offset.offset(0.011));
	}

	@Test
	void 스냅숏에_서버가_반영한_마지막_입력_번호가_실린다() {
		FakeConnection a = join("a", "형진");
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);
		assertThat(a.last("snap").get("p").get(0).get("q").asLong()).isEqualTo(-1); // 아직 입력 없음

		room.offer(new Command.Input(a, 7, 0, -1, 0, false));
		room.offer(new Command.Input(a, 8, 0, -1, 0, false));
		room.offer(new Command.Input(a, 6, 0, 1, 0, false)); // 늦게 온 오래된 입력은 무시
		room.tick();

		assertThat(a.last("snap").get("p").get(0).get("q").asLong()).isEqualTo(8);
	}

	@Test
	void 라운드_시간이_끝나면_대기실로_돌아간다() {
		FakeConnection a = join("a", "형진");
		room.offer(new Command.Start(a));
		// 중간에 쓰러지든 끝까지 살아 있든, 결과 화면까지 지나면 대기실이다
		ticks(1 + Room.COUNTDOWN_TICKS + Room.ROUND_TICKS + Room.RESULT_TICKS);

		assertThat(room.phase()).isEqualTo(RoomPhase.LOBBY);
		assertThat(a.last("lobby").get("phase").asString()).isEqualTo("LOBBY");
	}

	@Test
	void 가만히_있으면_좀비에게_쓰러지고_모두_쓰러지면_바로_좀비_승리로_끝난다() {
		FakeConnection a = join("a", "형진");
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);

		// 첫 웨이브(5초) 전에는 좀비가 없다
		ticks((long) (Rules.FIRST_WAVE_AT * Room.TICK_RATE) - 2);
		JsonNode before = a.last("snap");
		assertThat(before.get("z").size()).isZero();
		assertThat(before.get("wave").asInt()).isZero();
		assertThat(before.get("exit").asBoolean()).isFalse();
		assertThat(before.get("ex").asInt()).isEqualTo(-1);
		assertThat(before.get("p").get(0).get("hp").asInt()).isEqualTo(Rules.PLAYER_HP);

		// 웨이브가 와서 좀비가 시작 지점까지 걸어와 네 번 때릴 시간을 넉넉히 준다
		for (int i = 0; i < 120 * Room.TICK_RATE && room.phase() != RoomPhase.RESULT; i++) {
			room.tick();
		}
		assertThat(room.phase()).isEqualTo(RoomPhase.RESULT);
		assertThat(a.received).anyMatch(m -> m.get("t").asString().equals("event")
				&& m.get("kind").asString().equals("wave") && m.get("wave").asInt() == 1
				&& m.get("count").asInt() == 3);
		assertThat(a.last("snap").get("wave").asInt()).isPositive();
		JsonNode died = a.received.stream()
				.filter(m -> m.get("t").asString().equals("event") && m.get("kind").asString().equals("died"))
				.findFirst().orElseThrow();
		assertThat(died.get("player").asInt()).isEqualTo(a.last("welcome").get("you").asInt());
		JsonNode result = a.last("result");
		assertThat(result.get("winner").asString()).isEqualTo("ZOMBIES");
		assertThat(result.get("players").get(0).get("outcome").asString()).isEqualTo("DEAD");

		ticks(Room.RESULT_TICKS);
		assertThat(room.phase()).isEqualTo(RoomPhase.LOBBY);
	}

	@Test
	void 점프_입력을_보내면_뛰고_스냅숏에_높이가_실린다() {
		FakeConnection a = join("a", "형진");
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);
		JsonNode before = a.last("snap").get("p").get(0);
		assertThat(before.get("z").asDouble()).isZero();
		assertThat(before.get("vz").asDouble()).isZero();
		assertThat(before.get("gr").asInt()).isEqualTo(1);

		// 스페이스를 누르고 있는 입력(j). 보던 시각·조준 거리는 없이
		room.offer(new Command.Input(a, 1, 0, 0, 0, false, Double.NaN, Double.NaN, true));
		room.tick();
		JsonNode air = a.last("snap").get("p").get(0);
		assertThat(air.get("z").asDouble()).isEqualTo(0.27); // (6.5 - 22 × 0.05) × 0.05
		assertThat(air.get("vz").asDouble()).isEqualTo(5.4);
		assertThat(air.get("gr").asInt()).isZero();

		room.offer(new Command.Input(a, 2, 0, 0, 0, false)); // 스페이스를 떼면 한 번만 뛰고 내려온다
		ticks(15);
		JsonNode landed = a.last("snap").get("p").get(0);
		assertThat(landed.get("z").asDouble()).isZero();
		assertThat(landed.get("gr").asInt()).isEqualTo(1);
	}

	@Test
	void 스냅숏의_좀비는_한_마리에_여섯_개씩_실리고_마지막이_높이다() {
		FakeConnection a = startSolo();
		room.worldForTest().placeZombie(20.5, 16.5, 0);
		room.tick();

		JsonNode z = a.last("snap").get("z");
		assertThat(z.size()).isEqualTo(6); // [id, x, y, 종류, 상태, 높이]
		assertThat(z.get(1).asDouble()).isEqualTo(20.5);
		assertThat(z.get(2).asDouble()).isEqualTo(16.5);
		assertThat(z.get(3).asInt()).isZero();
		assertThat(z.get(5).asDouble()).isZero(); // 창고는 높이가 없는 맵
	}

	// ---------------------------------------------------------------- 5일 차: 크레딧, 총 구매, 탈락 시 총 잃기

	private FakeConnection startSolo() {
		FakeConnection a = join("a", "형진");
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);
		return a;
	}

	@Test
	void 입장하면_내_크레딧_기록과_맵_규칙을_받는다() {
		FakeConnection a = join("a", "형진");

		JsonNode me = a.last("me");
		assertThat(me.get("credits").asInt()).isZero();
		JsonNode welcome = a.last("welcome");
		assertThat(welcome.get("profile").asString()).isNotBlank();
		assertThat(welcome.get("rules").get("guns").size()).isEqualTo(Gun.values().length);
		assertThat(welcome.get("rules").get("items").size()).isEqualTo(ItemType.values().length);
		assertThat(welcome.get("maps").get(0).get("exits").size()).isEqualTo(4);
		assertThat(a.last("lobby").get("map").asString()).isEqualTo("warehouse");
	}

	@Test
	void 좀비를_죽이면_크레딧을_받고_저장_큐에_들어간다() throws Exception {
		FakeConnection a = startSolo();
		World world = room.worldForTest();
		Human h = world.humans().iterator().next();
		world.giveGun(h.playerId(), Gun.RIFLE);
		world.placeZombie(h.x() + 3, h.y(), 0, ZombieType.NORMAL, 1); // 한 발에 쓰러지는 좀비
		room.offer(new Command.Input(a, 1, 0, 0, 0, true)); // 오른쪽으로 발사

		room.tick();

		assertThat(a.last("me").get("credits").asInt()).isEqualTo(Rules.CREDITS_PER_KILL);
		String profile = a.last("welcome").get("profile").asString();
		profiles.shutdown(); // 저장 스레드가 끝날 때까지 기다린다
		assertThat(store.find(profile).orElseThrow().credits()).isEqualTo(Rules.CREDITS_PER_KILL);
	}

	private FakeConnection joinWithCredits(String connId, String name, int credits) {
		FakeConnection conn = new FakeConnection(connId);
		room.offer(new Command.Join(conn, name, null, new ProfileData(UUID.randomUUID().toString(), credits)));
		room.tick();
		return conn;
	}

	@Test
	void 크레딧이_모자라면_총을_살_수_없다() {
		FakeConnection a = startSolo();

		room.offer(new Command.Weapon(a, Gun.SMG));
		room.tick();

		assertThat(a.last("error").get("code").asString()).isEqualTo("NOT_ENOUGH_CREDITS");
		assertThat(a.last("snap").get("p").get(0).get("g").asString()).isEqualTo("PISTOL");
	}

	@Test
	void 게임_중에_사면_바로_들고_쓰러지면_잃는다() {
		FakeConnection a = joinWithCredits("a", "형진", 1200);
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);

		room.offer(new Command.Weapon(a, Gun.SMG));
		room.tick();
		JsonNode me = a.last("snap").get("p").get(0);
		assertThat(me.get("g").asString()).isEqualTo("SMG");
		assertThat(me.get("o").asInt()).isEqualTo(0b11); // 권총 + 기관단총
		assertThat(a.last("me").get("credits").asInt()).isEqualTo(1200 - Gun.SMG.price());

		room.offer(new Command.Weapon(a, Gun.PISTOL)); // 가진 총으로 바꾸기는 공짜
		room.offer(new Command.Weapon(a, Gun.SMG));
		room.tick();
		assertThat(a.last("me").get("credits").asInt()).isEqualTo(1200 - Gun.SMG.price());

		Human h = room.worldForTest().humans().iterator().next();
		room.worldForTest().placeZombie(h.x(), h.y(), 0);
		for (int i = 0; i < 10 * Room.TICK_RATE && h.isTargetable(); i++) {
			room.tick();
		}
		assertThat(h.owns(Gun.SMG)).isFalse();
	}

	@Test
	void 대기실에서_산_총은_다음_판_시작_때_들고_들어간다() {
		FakeConnection a = joinWithCredits("a", "형진", 1000);

		room.offer(new Command.Weapon(a, Gun.RIFLE));
		room.tick();
		JsonNode me = a.last("me");
		assertThat(me.get("credits").asInt()).isZero();
		assertThat(me.get("loadout").get(0).asString()).isEqualTo("RIFLE");

		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);
		JsonNode p = a.last("snap").get("p").get(0);
		assertThat(p.get("g").asString()).isEqualTo("RIFLE");
		assertThat(a.last("me").get("loadout").size()).isZero(); // 이번 판에 들려 줬으니 비운다
	}

	@Test
	void 주운_총은_바로_든다() {
		FakeConnection a = startSolo();
		Human h = room.worldForTest().humans().iterator().next();
		room.worldForTest().placeItem(ItemType.SMG, h.x(), h.y());
		room.tick();
		assertThat(a.last("snap").get("p").get(0).get("g").asString()).isEqualTo("SMG");
	}

	@Test
	void 좀비를_쓰러뜨리면_팀원_모두가_같은_크레딧을_받는다() {
		FakeConnection a = join("a", "형진");
		FakeConnection b = join("b", "민수");
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);
		World world = room.worldForTest();
		Human shooter = world.human(1);
		world.giveGun(1, Gun.RIFLE);
		world.placeZombie(shooter.x() + 3, shooter.y(), 0, ZombieType.NORMAL, 1);
		world.placeZombie(shooter.x() + 5, shooter.y(), 0, ZombieType.NORMAL, 1); // 소총은 관통하므로 한 발에 둘
		room.offer(new Command.Input(a, 1, 0, 0, 0, true)); // 오른쪽으로 발사

		room.tick();

		long kills = a.received.stream()
				.filter(m -> m.get("t").asString().equals("event") && m.get("kind").asString().equals("killed"))
				.count();
		assertThat(kills).isEqualTo(2);
		assertThat(a.last("me").get("credits").asInt()).isEqualTo(kills * Rules.CREDITS_PER_KILL);
		assertThat(b.last("me").get("credits").asInt()).isEqualTo(kills * Rules.CREDITS_PER_KILL); // 쏘지 않은 팀원도
	}

	@Test
	void 총을_가지고_탈출하면_그_총의_가격만큼_그_사람만_크레딧을_받고_인간_승리로_끝난다() {
		FakeConnection a = join("a", "형진");
		FakeConnection b = join("b", "민수");
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);
		World world = room.worldForTest();
		world.giveGun(1, Gun.SMG);
		world.giveGun(1, Gun.RIFLE);
		// 셔터가 열릴 때까지 시간을 보낸다(좀비는 바로 지워 아무도 다치지 않게)
		for (int i = 0; i < Rules.EXIT_OPEN_AT * Room.TICK_RATE + 1; i++) {
			room.tick();
			world.zombies().clear();
		}
		JsonNode open = a.last("snap");
		assertThat(open.get("exit").asBoolean()).isTrue();
		assertThat(open.get("ex").asInt()).isEqualTo(world.exitIndex());
		assertThat(a.received).anyMatch(m -> m.get("t").asString().equals("event")
				&& m.get("kind").asString().equals("exitOpened") && m.get("count").asInt() == world.exitIndex());
		int beforeA = a.last("me").get("credits").asInt();
		int beforeB = b.last("me").get("credits").asInt();
		Human h = world.human(1);
		world.teleport(1, world.exitZone().cx(), world.exitZone().cy()); // 탈출구 위로
		room.tick();
		world.zombies().clear();
		room.tick(); // 크레딧 알림(me)은 다음 틱에 나간다
		world.zombies().clear();

		int reward = Rules.CREDITS_ESCAPE_BONUS + Gun.SMG.price() + Gun.RIFLE.price();
		assertThat(h.isEscaped()).isTrue();
		assertThat(a.received).anyMatch(m -> m.get("t").asString().equals("event")
				&& m.get("kind").asString().equals("escaped") && m.get("player").asInt() == 1);
		JsonNode me = a.last("snap").get("p").get(0);
		assertThat(me.get("id").asInt()).isEqualTo(1);
		assertThat(me.get("s").asString()).isEqualTo("E");
		assertThat(a.last("me").get("credits").asInt() - beforeA).isEqualTo(reward);
		assertThat(b.last("me").get("credits").asInt()).isEqualTo(beforeB); // 팀원은 받지 않는다

		// 민수는 탈출하지 못한 채 시간이 끝난다 → 한 명이라도 탈출했으므로 인간 승리
		int guard = 0;
		while (room.phase() == RoomPhase.PLAYING && guard++ < Room.ROUND_TICKS + 10) {
			world.zombies().clear();
			room.tick();
		}
		assertThat(room.phase()).isEqualTo(RoomPhase.RESULT);
		JsonNode result = a.last("result");
		assertThat(result.get("winner").asString()).isEqualTo("HUMANS");
		assertThat(result.get("players").get(0).get("outcome").asString()).isEqualTo("ESCAPED");
		assertThat(result.get("players").get(0).get("earned").asInt()).isEqualTo(reward);
		assertThat(result.get("players").get(1).get("outcome").asString()).isEqualTo("TRAPPED");
		assertThat(result.get("players").get(1).get("earned").asInt()).isZero();
	}

	@Test
	void 방장이_중간에_끝내면_탈출한_사람이_없으므로_좀비_승리이고_보상도_없다() {
		FakeConnection a = join("a", "형진");
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS + 20);
		int before = a.last("me").get("credits").asInt();

		room.offer(new Command.Abort(a));
		ticks(2);

		JsonNode result = a.last("result");
		assertThat(result.get("winner").asString()).isEqualTo("ZOMBIES");
		assertThat(result.get("players").get(0).get("outcome").asString()).isEqualTo("TRAPPED");
		assertThat(a.last("me").get("credits").asInt()).isEqualTo(before);
	}

	@Test
	void 산성액과_좀비_상태는_스냅숏에_실린다() {
		FakeConnection a = join("a", "형진");
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS + 5);
		World world = room.worldForTest();
		double now = a.last("snap").get("time").asDouble();
		GameMap.ExitZone spot = MAP.exitZones().get(0); // 사람에게서 먼 곳
		world.placeAcid(spot.cx(), spot.cy(), now + Rules.ACID_SECONDS);

		ticks(2);

		JsonNode ac = a.last("snap").get("ac");
		assertThat(ac.size()).isEqualTo(3); // [x, y, 남은 초]
		assertThat(ac.get(0).asDouble()).isEqualTo(spot.cx());
		assertThat(ac.get(1).asDouble()).isEqualTo(spot.cy());
		assertThat(ac.get(2).asDouble()).isBetween(Rules.ACID_SECONDS - 0.3, Rules.ACID_SECONDS);

		ticks((long) (Rules.ACID_SECONDS * Room.TICK_RATE) + 2);
		assertThat(a.last("snap").get("ac").size()).isZero(); // 8초 뒤 사라진다
	}

	@Test
	void 채팅은_방_전원에게_가고_나중에_온_사람은_최근_글을_받는다() {
		FakeConnection a = join("a", "형진");
		FakeConnection b = join("b", "민수");

		room.offer(new Command.Chat(a, "  안녕 하세요  "));
		room.tick();
		JsonNode chat = b.last("chat");
		assertThat(chat.get("from").asInt()).isEqualTo(1);
		assertThat(chat.get("name").asString()).isEqualTo("형진");
		assertThat(chat.get("text").asString()).isEqualTo("안녕 하세요"); // 제어 문자·앞뒤 공백 정리

		FakeConnection c = join("c", "지수");
		List<String> texts = c.received.stream().filter(m -> m.get("t").asString().equals("chat"))
				.map(m -> m.get("text").asString()).toList();
		assertThat(texts).contains("형진님이 들어왔습니다", "안녕 하세요", "지수님이 들어왔습니다");
	}

	@Test
	void 채팅을_너무_빨리_보내면_거절하고_긴_글은_100자로_자른다() {
		FakeConnection a = join("a", "형진");

		room.offer(new Command.Chat(a, "가".repeat(150)));
		room.offer(new Command.Chat(a, "또"));
		room.tick();
		assertThat(a.last("chat").get("text").asString()).hasSize(ChatText.MAX_CODE_POINTS);
		assertThat(a.last("error").get("code").asString()).isEqualTo("CHAT_TOO_FAST");

		ticks(Room.CHAT_INTERVAL_TICKS);
		room.offer(new Command.Chat(a, "또"));
		room.tick();
		assertThat(a.last("chat").get("text").asString()).isEqualTo("또");
	}

	@Test
	void 방장이_멈추면_시간과_움직임이_멈추고_다시_시작하면_이어서_간다() {
		FakeConnection a = join("a", "형진");
		FakeConnection b = join("b", "민수");
		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS + 20);

		room.offer(new Command.Pause(b, true)); // 방장이 아니면 못 멈춘다
		room.tick();
		assertThat(b.last("error").get("code").asString()).isEqualTo("NOT_HOST");

		room.offer(new Command.Pause(a, true));
		room.tick();
		JsonNode before = a.last("snap");
		assertThat(before.get("pa").asBoolean()).isTrue();
		double y0 = before.get("p").get(0).get("y").asDouble();
		room.offer(new Command.Input(a, 1, 0, -1, 0, false)); // 멈춘 동안 걸어도
		ticks(40);
		JsonNode during = a.last("snap");
		assertThat(during.get("time").asDouble()).isEqualTo(before.get("time").asDouble());
		assertThat(during.get("p").get(0).get("y").asDouble()).isEqualTo(y0);

		room.offer(new Command.Pause(a, false));
		ticks(20);
		JsonNode after = a.last("snap");
		assertThat(after.get("pa").asBoolean()).isFalse();
		assertThat(after.get("time").asDouble()).isGreaterThan(before.get("time").asDouble());
	}

	@Test
	void 방장이_판을_그만두면_결과_뒤_대기실로_간다() {
		FakeConnection a = startSolo();

		room.offer(new Command.Abort(a));
		room.tick();

		assertThat(a.last("result")).isNotNull();
		assertThat(room.phase()).isEqualTo(RoomPhase.RESULT);
		ticks(Room.RESULT_TICKS + 1);
		assertThat(room.phase()).isEqualTo(RoomPhase.LOBBY);
	}

	@Test
	void 마우스로_고른_칸에_바리케이드를_세우되_멀면_거절한다() {
		FakeConnection a = startSolo();
		Human h = room.worldForTest().humans().iterator().next();
		room.worldForTest().giveBarricades(h.playerId(), 2);
		int tx = (int) Math.floor(h.x());
		int ty = (int) Math.floor(h.y()) - 2; // 위로 2칸(시작 지점 위는 비어 있음)

		room.offer(new Command.Build(a, tx, ty));
		room.tick();
		assertThat(room.worldForTest().terrain().isBarricade(tx, ty)).isTrue();

		room.offer(new Command.Build(a, tx + 10, ty)); // 너무 멀다
		room.tick();
		assertThat(a.last("error").get("code").asString()).isEqualTo("BUILD_BLOCKED");
	}

	@Test
	void 바리케이드가_없으면_세울_수_없다고_알려_준다() {
		FakeConnection a = startSolo();

		room.offer(new Command.Build(a));
		room.tick();
		assertThat(a.last("error").get("code").asString()).isEqualTo("NO_BARRICADE");

		Human h = room.worldForTest().humans().iterator().next();
		room.worldForTest().giveBarricades(h.playerId(), 2);
		room.offer(new Command.Input(a, 1, 0, 0, -Math.PI / 2, false)); // 위를 본다(시작 지점 위는 비어 있음)
		room.offer(new Command.Build(a));
		room.tick();
		JsonNode snap = a.last("snap");
		assertThat(snap.get("b").size()).isEqualTo(3); // [tx, ty, 체력%]
		assertThat(snap.get("b").get(2).asInt()).isEqualTo(100);
		assertThat(snap.get("p").get(0).get("w").asInt()).isEqualTo(1);
	}

	@Test
	void 층이_있는_맵만_welcome에_levels를_싣는다() {
		GameMap villa = MapLoader.loadResource("maps/villa.json");
		room = new Room("LEVELS", false, new MessageCodec(), List.of(MAP, villa), profiles, closedRooms::add);
		FakeConnection a = join("a", "형진");

		JsonNode maps = a.last("welcome").get("maps");
		assertThat(maps.get(0).has("levels")).isFalse(); // 물류창고: 층 없음 → 필드 자체가 없다
		JsonNode levels = maps.get(1).get("levels");
		assertThat(levels.size()).isEqualTo(44);
		assertThat(levels.get(12).asString()).hasSize(64).contains("1"); // 발코니 줄
		assertThat(levels.get(23).asString().substring(40, 42)).isEqualTo("ss"); // 계단
	}

	@Test
	void 저장된_적_없는_프로필_토큰으로_들어와도_같은_토큰을_쓰고_번_크레딧이_남는다() throws Exception {
		String token = UUID.randomUUID().toString(); // 브라우저에 남아 있던 토큰(서버 저장소에는 없음)
		FakeConnection a = new FakeConnection("a");
		room.offer(new Command.Join(a, "형진", null, profiles.loadOrCreate(token)));
		room.tick();
		assertThat(a.last("welcome").get("profile").asString()).isEqualTo(token);

		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);
		World world = room.worldForTest();
		Human shooter = world.human(1);
		world.placeZombie(shooter.x() + 3, shooter.y(), 0, ZombieType.NORMAL, 1);
		world.giveGun(1, Gun.RIFLE);
		room.offer(new Command.Input(a, 1, 0, 0, 0, true));
		room.tick();
		assertThat(a.last("me").get("credits").asInt()).isEqualTo(Rules.CREDITS_PER_KILL);

		room.close("SERVER_RESTART", "서버가 다시 시작됩니다"); // 재배포: 방이 닫힌다
		profiles.shutdown();

		// 서버가 다시 뜬 뒤 같은 브라우저(같은 토큰)로 새 방에 들어온다
		ProfileService restarted = new ProfileService(store);
		Room next = new Room("NEXT22", new MessageCodec(), MAP, restarted, closedRooms::add);
		FakeConnection b = new FakeConnection("b");
		next.offer(new Command.Join(b, "형진", null, restarted.loadOrCreate(token)));
		next.tick();
		assertThat(b.last("welcome").get("profile").asString()).isEqualTo(token);
		assertThat(b.last("me").get("credits").asInt()).isEqualTo(Rules.CREDITS_PER_KILL);
	}

	@Test
	void 맵은_방장만_대기실에서_바꿀_수_있다() {
		GameMap subway = MapLoader.loadResource("maps/flat-subway.json");
		room = new Room("MAPS22", false, new MessageCodec(), List.of(MAP, subway), profiles, closedRooms::add);
		FakeConnection a = join("a", "형진");
		FakeConnection b = join("b", "민수");
		assertThat(a.last("welcome").get("maps").size()).isEqualTo(2);

		room.offer(new Command.SelectMap(b, "subway"));
		room.tick();
		assertThat(b.last("error").get("code").asString()).isEqualTo("NOT_HOST");

		room.offer(new Command.SelectMap(a, "subway"));
		room.tick();
		assertThat(b.last("lobby").get("map").asString()).isEqualTo("subway");

		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);
		assertThat(room.worldForTest().map().id()).isEqualTo("subway");
	}

	@Test
	void 플레이어마다_겹치지_않는_색을_받는다() {
		join("a", "형진");
		join("b", "민수");
		FakeConnection c = join("c", "지수");

		JsonNode players = c.last("lobby").get("players");
		assertThat(players.get(0).get("color").asInt()).isZero();
		assertThat(players.get(1).get("color").asInt()).isEqualTo(1);
		assertThat(players.get(2).get("color").asInt()).isEqualTo(2);
	}

	@Test
	void 난이도는_방장만_대기실에서_바꿀_수_있고_전원에게_알린다() {
		FakeConnection a = join("a", "형진");
		FakeConnection b = join("b", "민수");
		assertThat(b.last("lobby").get("difficulty").asString()).isEqualTo("NORMAL");

		room.offer(new Command.SetDifficulty(b, com.hyeongjin.shutterrun.game.Difficulty.HARD));
		room.tick();
		assertThat(b.last("error").get("code").asString()).isEqualTo("NOT_HOST");

		room.offer(new Command.SetDifficulty(a, com.hyeongjin.shutterrun.game.Difficulty.VERY_HARD));
		room.tick();
		assertThat(b.last("lobby").get("difficulty").asString()).isEqualTo("VERY_HARD");

		room.offer(new Command.Start(a));
		ticks(1 + Room.COUNTDOWN_TICKS);
		assertThat(room.worldForTest().difficulty()).isEqualTo(com.hyeongjin.shutterrun.game.Difficulty.VERY_HARD);
	}

	@Test
	void 혼자용_방에는_한_명만_들어갈_수_있다() {
		Room solo = new Room("SOLO22", true, new MessageCodec(), MAP, profiles, closedRooms::add);
		FakeConnection a = new FakeConnection("a");
		FakeConnection b = new FakeConnection("b");
		solo.offer(new Command.Join(a, "형진", null, ProfileData.fresh(UUID.randomUUID().toString())));
		solo.offer(new Command.Join(b, "민수", null, ProfileData.fresh(UUID.randomUUID().toString())));
		solo.tick();

		assertThat(a.last("welcome").get("solo").asBoolean()).isTrue();
		assertThat(b.last("error").get("code").asString()).isEqualTo("ROOM_FULL");
	}

	@Test
	void 같은_프로필로_두_명이_들어오면_뒤에_온_사람은_새_프로필을_받는다() {
		ProfileData shared = new ProfileData(UUID.randomUUID().toString(), 100);
		FakeConnection a = new FakeConnection("a");
		FakeConnection b = new FakeConnection("b");
		room.offer(new Command.Join(a, "형진", null, shared));
		room.offer(new Command.Join(b, "민수", null, shared));
		room.tick();

		assertThat(a.last("welcome").get("profile").asString()).isEqualTo(shared.token());
		assertThat(b.last("welcome").get("profile").asString()).isNotEqualTo(shared.token());
		assertThat(b.last("me").get("credits").asInt()).isZero();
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
		room.offer(new Command.Input(a, 500, 0, 0, 0, false));
		room.tick();

		FakeConnection a2 = join("a2", "형진", token);
		double y0 = a2.last("snap").get("p").get(0).get("y").asDouble();
		room.offer(new Command.Input(a2, 1, 0, -1, 0, false)); // 새 페이지는 1부터 센다
		ticks(5);

		assertThat(a2.last("snap").get("p").get(0).get("y").asDouble()).isLessThan(y0);
	}
}
