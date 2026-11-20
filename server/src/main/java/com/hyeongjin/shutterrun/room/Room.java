package com.hyeongjin.shutterrun.room;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.hyeongjin.shutterrun.game.Acid;
import com.hyeongjin.shutterrun.game.Difficulty;
import com.hyeongjin.shutterrun.game.GameEvent;
import com.hyeongjin.shutterrun.game.GameMap;
import com.hyeongjin.shutterrun.game.Gun;
import com.hyeongjin.shutterrun.game.Human;
import com.hyeongjin.shutterrun.game.Item;
import com.hyeongjin.shutterrun.game.ItemType;
import com.hyeongjin.shutterrun.game.Rules;
import com.hyeongjin.shutterrun.game.Spit;
import com.hyeongjin.shutterrun.game.Terrain;
import com.hyeongjin.shutterrun.game.World;
import com.hyeongjin.shutterrun.game.Zombie;
import com.hyeongjin.shutterrun.game.ZombieType;
import com.hyeongjin.shutterrun.profile.ProfileData;
import com.hyeongjin.shutterrun.profile.ProfileService;
import com.hyeongjin.shutterrun.protocol.MessageCodec;
import com.hyeongjin.shutterrun.protocol.ServerMessage;

/**
 * 방 하나. 동시성 규칙(설계 문서 4.3):
 * <ul>
 *   <li>방의 상태(players, phase, world 등)는 {@link #tick()} 안에서만 읽고 쓴다. tick은 실행기가 한 번에 하나씩만 부른다.</li>
 *   <li>다른 스레드(WebSocket 핸들러)는 {@link #offer(Command)}로 입력 큐에 넣기만 한다.</li>
 *   <li>그래서 상태 필드에는 락이 없다. 다른 스레드가 읽어야 하는 값 몇 개만 volatile로 따로 내보낸다.</li>
 *   <li>프로필 저장(Redis 등)은 틱 스레드에서 하지 않고 ProfileService의 저장 큐에 넘긴다.</li>
 * </ul>
 * 시간은 모두 틱 수로 센다(20틱 = 1초). 실제 시계 대신 틱을 쓰면 테스트에서 tick()을 원하는 만큼 불러
 * "15초 뒤"를 즉시 만들 수 있고, 결과가 매번 같다.
 */
public final class Room {

	public static final int TICK_RATE = Rules.TICK_RATE;
	public static final long TICK_MILLIS = 1000 / TICK_RATE;
	public static final int MAX_PLAYERS = 8;
	static final long RECONNECT_GRACE_TICKS = 15L * TICK_RATE;
	static final long EMPTY_ROOM_TTL_TICKS = 60L * TICK_RATE;
	static final long COUNTDOWN_TICKS = (long) Rules.COUNTDOWN_SECONDS * TICK_RATE;
	static final long ROUND_TICKS = (long) Rules.ROUND_SECONDS * TICK_RATE;
	static final long RESULT_TICKS = (long) Rules.RESULT_SECONDS * TICK_RATE;
	static final int MAX_CONSECUTIVE_FAILURES = 3;
	/** 채팅: 한 사람이 이 틱 간격(0.5초)보다 자주 보내면 거절, 새로 들어온 사람에게 보여 줄 최근 글 수 */
	static final long CHAT_INTERVAL_TICKS = TICK_RATE / 2;
	static final int CHAT_HISTORY = 30;

	private static final Logger log = LoggerFactory.getLogger(Room.class);

	private final String id;
	/** 싱글플레이(혼자용 방): 정원 1명. 링크로 다른 사람이 들어올 수 없다. */
	private final boolean solo;
	private final int capacity;
	private final MessageCodec codec;
	private final ProfileService profiles;
	private final Consumer<Room> onClose;
	private final Queue<Command> inbox = new ConcurrentLinkedQueue<>();
	private final List<GameMap> maps;
	private final List<ServerMessage.MapView> mapViews;
	private final ServerMessage.RulesView rulesView;

	// 다른 스레드에서 읽는 값 (쓰기는 틱 스레드 또는 close 한 번)
	private volatile boolean closed;
	private volatile long currentTick;
	private volatile int playerCountView;
	private volatile RoomPhase phaseView = RoomPhase.LOBBY;

	// 틱 스레드 전용 상태
	private final Map<Integer, Player> players = new LinkedHashMap<>(); // 입장 순서 유지 → 방장 승계 순서
	/** 지금 고른 맵의 게임 상태. 방장이 대기실에서 맵을 바꾸면 새로 만든다. */
	private World world;
	private RoomPhase phase = RoomPhase.LOBBY;
	private Difficulty difficulty = Difficulty.NORMAL;
	private long playStartTick; // PLAYING이 시작되는(카운트다운이 끝나는) 틱
	private long resultEndTick;
	private int hostId;
	private int nextPlayerId = 1;
	private boolean lobbyDirty;
	/** 방장이 일시정지했는가. 멈춘 동안은 world.step을 부르지 않고 시작 틱을 한 틱씩 미뤄 라운드 시각도 멈춘다 */
	private boolean paused;
	private long emptySinceTick = 0;
	private int consecutiveFailures;
	private final Set<Player> profileDirty = new HashSet<>();
	private final java.util.ArrayDeque<ServerMessage.Chat> chatHistory = new java.util.ArrayDeque<>();

	public Room(String id, MessageCodec codec, GameMap map, ProfileService profiles, Consumer<Room> onClose) {
		this(id, false, codec, List.of(map), profiles, onClose);
	}

	public Room(String id, boolean solo, MessageCodec codec, GameMap map, ProfileService profiles,
			Consumer<Room> onClose) {
		this(id, solo, codec, List.of(map), profiles, onClose);
	}

	/** maps: 고를 수 있는 맵(첫 번째가 기본) */
	public Room(String id, boolean solo, MessageCodec codec, List<GameMap> maps, ProfileService profiles,
			Consumer<Room> onClose) {
		this.id = id;
		this.solo = solo;
		this.capacity = solo ? 1 : MAX_PLAYERS;
		this.codec = codec;
		this.profiles = profiles;
		this.onClose = onClose;
		this.maps = List.copyOf(maps);
		this.world = new World(this.maps.get(0));
		this.world.setJumpEnabled(false); // 점프 없음(계단·사다리로만 오른다)
		this.mapViews = this.maps.stream().map(Room::mapView).toList();
		this.rulesView = new ServerMessage.RulesView(TICK_RATE, Rules.PLAYER_RADIUS, Rules.PLAYER_SPEED,
				Rules.ROUND_SECONDS, Rules.PLAYER_HP, ZombieType.NORMAL.hp(), Rules.EXIT_OPEN_AT, Rules.REVIVE_RADIUS,
				Rules.REVIVE_SECONDS, Rules.MAX_BARRICADES_HELD,
				Arrays.stream(Gun.values())
						.map(g -> new ServerMessage.GunView(g.name(), g.label(), g.price(), g.damage(), g.interval(),
								g.range(), g.magazine(), g.reserve(), g.reloadSeconds(), g.pierce(), g.moveFactor(),
									g.maxHits(), g.knockback()))
						.toList(),
				Arrays.stream(ItemType.values())
						.map(t -> new ServerMessage.ItemView(t.name(), t.label(), t.description(), t.chance()))
						.toList(),
				Arrays.stream(Difficulty.values())
						.map(d -> new ServerMessage.DifficultyView(d.name(), d.label()))
						.toList());
	}

	// ---------------------------------------------------------------- 다른 스레드에서 부르는 메서드

	/**
	 * 명령을 입력 큐에 넣는다. 어느 스레드에서 불러도 된다.
	 * 방이 막 닫힌 순간에 들어온 입장 요청이 아무 응답도 못 받는 일을 막기 위해,
	 * 넣은 뒤에 닫힘 여부를 다시 보고 닫혔으면 남은 요청을 직접 거절한다.
	 * (close는 closed=true를 먼저 쓰고 큐를 비우므로, 어느 쪽이든 한 번은 처리된다. 두 번 거절될 수는 있지만 빠지지는 않는다.)
	 */
	public void offer(Command command) {
		inbox.offer(command);
		if (closed) {
			rejectPending();
		}
	}

	public String id() {
		return id;
	}

	public boolean isSolo() {
		return solo;
	}

	public int capacity() {
		return capacity;
	}

	public boolean isClosed() {
		return closed;
	}

	/** 방의 서버 시각(초). pong 응답용 */
	public double serverTimeSeconds() {
		return currentTick / (double) TICK_RATE;
	}

	public int playerCount() {
		return playerCountView;
	}

	public RoomPhase phase() {
		return phaseView;
	}

	/** 테스트 전용: 틱 스레드 밖에서 부르면 안 된다(테스트는 tick()을 직접 부르므로 같은 스레드다). */
	World worldForTest() {
		return world;
	}

	// ---------------------------------------------------------------- 틱 (한 번에 하나만 실행됨)

	/**
	 * 한 틱 처리. 예외를 밖으로 던지지 않는다.
	 * scheduleAtFixedRate에 등록한 작업이 예외를 던지면 이후 실행이 조용히 멈추기 때문이다.
	 * 연속으로 여러 번 실패하면 이 방만 닫는다(다른 방에는 영향 없음).
	 */
	public void tick() {
		if (closed) {
			return;
		}
		try {
			currentTick++;
			drainInbox();
			expireDisconnected();
			updatePhase();
			List<GameEvent> events = List.of();
			if (phase == RoomPhase.PLAYING) {
				if (paused) {
					playStartTick++; // 라운드 시각(roundTime)이 그대로 머문다
				} else {
					world.step(roundTime());
					events = world.drainEvents();
					applyEvents(events);
				}
			}
			if (lobbyDirty) {
				broadcast(lobbyMessage());
				lobbyDirty = false;
			}
			if (phase == RoomPhase.COUNTDOWN || phase == RoomPhase.PLAYING) {
				for (GameEvent e : events) {
					broadcast(new ServerMessage.Event(currentTick, e.kind(), e.player(), e.zombie(), e.hp(), e.wave(),
							e.count(), e.x1(), e.y1(), e.x2(), e.y2(), e.type(), e.by(), e.sec()));
				}
				broadcast(snapshot());
			}
			flushProfiles();
			if (phase == RoomPhase.PLAYING) {
				checkRoundEnd();
			}
			publishViews();
			closeIfEmptyTooLong();
			consecutiveFailures = 0;
		} catch (RuntimeException e) {
			consecutiveFailures++;
			log.error("room {} tick {} failed ({} in a row)", id, currentTick, consecutiveFailures, e);
			if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
				close("ROOM_ERROR", "서버 오류로 방이 닫혔습니다");
			}
		}
	}

	private void drainInbox() {
		Command command;
		while ((command = inbox.poll()) != null) {
			switch (command) {
				case Command.Join join -> handleJoin(join);
				case Command.Disconnected d -> handleDisconnected(d.conn());
				case Command.Start s -> handleStart(s.conn());
				case Command.Input in -> handleInput(in);
				case Command.Weapon w -> handleWeapon(w);
				case Command.Reload r -> {
					Player p = findByConn(r.conn());
					if (p != null) {
						world.reload(p.id);
					}
				}
				case Command.SetDifficulty d -> handleDifficulty(d);
				case Command.SelectMap m -> handleMap(m);
				case Command.Build b -> handleBuild(b);
				case Command.Chat c -> handleChat(c);
				case Command.Skin sk -> handleSkin(sk);
				case Command.Pause pz -> handlePause(pz);
				case Command.Abort ab -> handleAbort(ab);
			}
		}
	}

	private void handleJoin(Command.Join join) {
		ClientConnection conn = join.conn();

		// 재접속: 토큰이 맞는 플레이어가 있으면 같은 플레이어로 다시 붙인다.
		if (join.token() != null) {
			Player returning = findByToken(join.token());
			if (returning != null) {
				if (returning.conn != null && returning.conn != conn) {
					// 같은 토큰으로 다른 탭이 들어온 경우: 이전 연결을 끊고 새 연결로 바꾼다.
					returning.conn.close("replaced");
				}
				returning.conn = conn;
				returning.disconnectedAtTick = Player.CONNECTED;
				if (validSkin(join.skin()) && returning.ownsSkin(join.skin())) {
					returning.skin = join.skin();
				}
				world.resetInput(returning.id);
				send(conn, welcome(returning));
				send(conn, me(returning));
				sendChatHistory(conn);
				lobbyDirty = true;
				return;
			}
			// 토큰이 만료(유예 시간 초과로 제거)됐으면 새 플레이어로 입장시킨다.
		}

		if (players.size() >= capacity) {
			reject(conn, "ROOM_FULL", solo ? "혼자용 방이라 들어갈 수 없습니다" : "방이 가득 찼습니다 (최대 " + capacity + "명)");
			return;
		}
		var name = Nicknames.sanitize(join.name());
		if (name.isEmpty()) {
			reject(conn, "NAME_INVALID", "닉네임을 1~" + Nicknames.MAX_CODE_POINTS + "자로 입력해 주세요");
			return;
		}

		// 같은 브라우저의 탭 두 개는 localStorage를 함께 쓰므로 같은 프로필 토큰으로 들어온다.
		// 한 방에서 같은 프로필을 두 명이 쓰면 크레딧이 섞이므로, 뒤에 온 사람에게는 새 프로필을 준다.
		ProfileData profile = join.profile();
		if (players.values().stream().anyMatch(p -> p.profileToken.equals(join.profile().token()))) {
			profile = ProfileData.fresh(UUID.randomUUID().toString());
		}

		List<String> taken = players.values().stream().map(p -> p.name).toList();
		Player player = new Player(nextPlayerId++, Nicknames.uniquify(name.get(), taken),
				UUID.randomUUID().toString(), freeColor(), conn, profile);
		if (validSkin(join.skin()) && player.ownsSkin(join.skin())) {
			player.skin = join.skin(); // 안 산 유료 스킨이면 기본(무료) 스킨 그대로
		}
		players.put(player.id, player);
		if (hostId == 0) {
			hostId = player.id;
		}
		// 게임 중에 들어온 사람은 캐릭터 없이 관전하다가 다음 판부터 참여한다.
		send(conn, welcome(player));
		send(conn, me(player));
		sendChatHistory(conn);
		systemChat(player.name + "님이 들어왔습니다");
		lobbyDirty = true;
	}

	private static boolean validSkin(Integer skin) {
		return skin != null && skin >= 0 && skin < Rules.SKIN_COUNT && Rules.skinReleased(skin);
	}

	/**
	 * 캐릭터 그림 바꾸기: 언제든 된다(능력치와 무관). 대기실 목록으로 모두에게 알린다.
	 * 안 산 유료 스킨이면 크레딧으로 바로 산다(프로필에 저장). 크레딧이 모자라면 SKIN_LOCKED.
	 */
	private void handleSkin(Command.Skin sk) {
		Player p = findByConn(sk.conn());
		if (p == null || p.skin == sk.skin()) {
			return;
		}
		if (!validSkin(sk.skin())) {
			if (sk.skin() >= 0 && sk.skin() < Rules.SKIN_COUNT) {
				send(p.conn, new ServerMessage.ErrorMessage("SKIN_NOT_READY", "아직 준비 중인 캐릭터입니다"));
			}
			return;
		}
		int s = sk.skin();
		if (!p.ownsSkin(s)) {
			int price = Rules.skinPrice(s);
			if (p.credits < price) {
				send(p.conn, new ServerMessage.ErrorMessage("SKIN_LOCKED",
						"크레딧이 부족합니다 (필요 " + price + ", 보유 " + p.credits + ")"));
				return;
			}
			p.credits -= price;
			p.ownedSkins |= 1 << s;
			profileDirty.add(p); // 저장하고 바뀐 크레딧·스킨 목록(me)을 보낸다
		}
		p.skin = s;
		lobbyDirty = true;
	}

	// ---------------------------------------------------------------- 채팅

	/**
	 * 채팅 한 줄: 정리(ChatText)하고 방 전원에게 보낸다. 한 사람이 0.5초보다 자주 보내면 거절한다(도배 방지).
	 * 대기실·게임 중·결과 화면 어디서든 된다.
	 */
	private void handleChat(Command.Chat c) {
		Player p = findByConn(c.conn());
		if (p == null) {
			return;
		}
		var text = ChatText.sanitize(c.text());
		if (text.isEmpty()) {
			return;
		}
		if (currentTick < p.nextChatTick) {
			send(p.conn, new ServerMessage.ErrorMessage("CHAT_TOO_FAST", "채팅은 0.5초에 한 번만 보낼 수 있습니다"));
			return;
		}
		p.nextChatTick = currentTick + CHAT_INTERVAL_TICKS;
		addChat(new ServerMessage.Chat(p.id, p.name, p.color, text.get()));
	}

	/** 방 알림(들어옴·나감)을 채팅에 남긴다. */
	private void systemChat(String text) {
		addChat(new ServerMessage.Chat(0, "", 0, text));
	}

	private void addChat(ServerMessage.Chat chat) {
		chatHistory.addLast(chat);
		while (chatHistory.size() > CHAT_HISTORY) {
			chatHistory.removeFirst();
		}
		broadcast(chat);
	}

	/** 새로 들어온(또는 다시 들어온) 사람에게 최근 채팅을 순서대로 보낸다. */
	private void sendChatHistory(ClientConnection conn) {
		for (ServerMessage.Chat chat : chatHistory) {
			send(conn, chat);
		}
	}

	/**
	 * 연결이 끊긴 플레이어를 바로 지우지 않고 표시만 해 둔다(재접속 유예).
	 * 이미 새 연결로 재접속한 뒤에 이전 연결의 끊김 알림이 늦게 도착할 수 있으므로,
	 * 지금 연결과 같은 객체일 때만 끊김으로 처리한다.
	 * 게임 중이면 캐릭터는 그 자리에 멈춘다(무적이 아님 — 일부러 끊는 악용을 막기 위해).
	 */
	private void handleDisconnected(ClientConnection conn) {
		Player p = findByConn(conn);
		if (p != null) {
			p.conn = null;
			p.disconnectedAtTick = currentTick;
			world.stop(p.id);
			lobbyDirty = true;
		}
	}

	private void handleStart(ClientConnection conn) {
		Player p = findByConn(conn);
		if (p == null) {
			return;
		}
		if (p.id != hostId) {
			send(conn, new ServerMessage.ErrorMessage("NOT_HOST", "방장만 시작할 수 있습니다"));
			return;
		}
		if (phase != RoomPhase.LOBBY) {
			return;
		}
		// 지금 접속 중인 사람만 캐릭터를 만든다. 권총 + 대기실에서 미리 산 총을 들고 시작한다(산 총은 이번 판 동안만).
		world.clear();
		world.setDifficulty(difficulty);
		for (Player each : players.values()) {
			each.kills = 0;
			each.earned = 0;
			if (each.isConnected()) {
				world.spawn(each.id);
				if (world.isEscape()) {
					world.setKit(each.id, each.kit); // 좀비탈출: 고른 총 하나만. 미리 산 총은 쓰지 않고 남겨 둔다
					continue;
				}
				for (Gun g : each.loadout) {
					world.giveGun(each.id, g);
				}
				if (!each.loadout.isEmpty()) {
					each.loadout.clear();
					send(each.conn, me(each));
				}
			}
		}
		phase = RoomPhase.COUNTDOWN;
		playStartTick = currentTick + COUNTDOWN_TICKS;
		lobbyDirty = true;
	}

	/** 카운트다운 중의 입력도 받아 둔다(조준 방향). 이동·발사는 PLAYING부터 world.step()에서 반영된다. */
	private void handleInput(Command.Input in) {
		Player p = findByConn(in.conn());
		if (p != null) {
			world.setInput(p.id, in.seq(), in.mx(), in.my(), in.aim(), in.fire(), in.viewTime(), in.aimDist(),
					in.jump());
		}
	}

	/**
	 * 총 고르기(1~4 키, 대기실 상점). 가진 총이면 바꿔 들고, 없으면 크레딧으로 산다.
	 * - 캐릭터가 살아 있으면(게임 중) 산 총을 바로 든다. 쓰러지거나 판이 끝나면 잃는다(주운 총과 같음).
	 * - 캐릭터가 없으면(대기실·관전·쓰러짐) 다음 판 시작 때 들려 준다.
	 */
	private void handleWeapon(Command.Weapon w) {
		Player p = findByConn(w.conn());
		if (p == null || w.gun() == null) {
			return;
		}
		Gun gun = w.gun();
		if (world.isEscape() || gun.escape()) {
			// 좀비탈출: 총은 사지 않고 고른다. 대기실과 카운트다운 중에만 바꿀 수 있다
			if (world.isEscape() && gun.escape() && (phase == RoomPhase.LOBBY || phase == RoomPhase.COUNTDOWN)
					&& p.kit != gun) {
				p.kit = gun;
				world.setKit(p.id, gun);
				lobbyDirty = true;
			}
			return;
		}
		Human h = world.human(p.id);
		boolean alive = phase != RoomPhase.LOBBY && phase != RoomPhase.RESULT && h != null && h.isTargetable();
		if (alive && world.equip(p.id, gun)) {
			return;
		}
		if (gun == Gun.PISTOL || (!alive && p.loadout.contains(gun))) {
			return; // 권총은 항상 있음, 다음 판 총은 이미 삼
		}
		if (p.credits < gun.price()) {
			send(p.conn, new ServerMessage.ErrorMessage("NOT_ENOUGH_CREDITS",
					gun.label() + "은(는) " + gun.price() + " 크레딧이 필요합니다 (보유 " + p.credits + ")"));
			return;
		}
		p.credits -= gun.price();
		if (alive) {
			world.giveGun(p.id, gun);
		} else {
			p.loadout.add(gun);
		}
		profileDirty.add(p);
	}

	/** 바리케이드 세우기. 못 세우면 이유를 알려 준다. */
	private void handleBuild(Command.Build b) {
		Player p = findByConn(b.conn());
		if (p == null || phase != RoomPhase.PLAYING) {
			return;
		}
		Human h = world.human(p.id);
		if (h == null || !h.isTargetable()) {
			return;
		}
		if (paused) {
			return;
		}
		if (h.barricades() <= 0) {
			send(p.conn, new ServerMessage.ErrorMessage("NO_BARRICADE", "바리케이드가 없습니다 — 좀비가 떨어뜨린 것을 주우세요"));
			return;
		}
		boolean placed = b.tx() == null || b.ty() == null ? world.placeBarricade(p.id)
				: world.placeBarricadeAt(p.id, b.tx(), b.ty());
		if (!placed) {
			send(p.conn, new ServerMessage.ErrorMessage("BUILD_BLOCKED",
					"그 자리에는 세울 수 없습니다(내 위치에서 " + (int) Rules.BARRICADE_BUILD_RANGE + "칸 안의 빈 바닥만)"));
		}
	}

	/** 일시정지·재개: 방장만, 게임 중(PLAYING)에만. 멈춘 동안 모두에게 스냅숏 pa=true가 간다 */
	private void handlePause(Command.Pause pz) {
		Player p = findByConn(pz.conn());
		if (p == null) {
			return;
		}
		if (p.id != hostId) {
			send(p.conn, new ServerMessage.ErrorMessage("NOT_HOST", "방장만 게임을 멈출 수 있습니다"));
			return;
		}
		if (phase != RoomPhase.PLAYING || paused == pz.on()) {
			return;
		}
		paused = pz.on();
		if (!paused) {
			// 멈춘 동안 눌러 둔 방향·방아쇠가 다시 시작하자마자 반영되지 않게 모두 놓는다
			for (Human h : world.humans()) {
				world.stop(h.playerId());
			}
		}
		systemChat(paused ? p.name + "님이 게임을 멈췄습니다" : p.name + "님이 게임을 다시 시작했습니다");
	}

	/** 이번 판 그만두기: 방장만. 결과(시간 초과 처리) 뒤 모두 대기실로 */
	private void handleAbort(Command.Abort ab) {
		Player p = findByConn(ab.conn());
		if (p == null || p.id != hostId) {
			return;
		}
		if (phase != RoomPhase.PLAYING && phase != RoomPhase.COUNTDOWN) {
			return;
		}
		systemChat(p.name + "님이 이번 판을 끝냈습니다");
		endRound();
	}

	/** 맵은 방장만, 대기실에서만 바꿀 수 있다. 바꾸면 그 맵으로 게임 상태를 새로 만든다. */
	private void handleMap(Command.SelectMap m) {
		Player p = findByConn(m.conn());
		if (p == null) {
			return;
		}
		if (p.id != hostId) {
			send(p.conn, new ServerMessage.ErrorMessage("NOT_HOST", "방장만 맵을 바꿀 수 있습니다"));
			return;
		}
		if (phase != RoomPhase.LOBBY) {
			return;
		}
		for (GameMap map : maps) {
			if (map.id().equals(m.mapId()) && map != world.map()) {
				world = new World(map);
				world.setJumpEnabled(false);
				lobbyDirty = true;
			}
		}
	}

	/** 난이도는 방장만, 대기실에서만 바꿀 수 있다. */
	private void handleDifficulty(Command.SetDifficulty d) {
		Player p = findByConn(d.conn());
		if (p == null) {
			return;
		}
		if (p.id != hostId) {
			send(p.conn, new ServerMessage.ErrorMessage("NOT_HOST", "방장만 난이도를 바꿀 수 있습니다"));
			return;
		}
		if (phase != RoomPhase.LOBBY || d.level() == null) {
			return;
		}
		difficulty = d.level();
		lobbyDirty = true;
	}

	/**
	 * 이번 틱 게임 이벤트의 후처리: 크레딧 지급. 바뀐 프로필은 틱 끝에 한 번에 저장 큐로 보낸다.
	 * 좀비를 쓰러뜨리면 이번 판에 참가한 팀원 모두(쓰러진 사람 포함)가 같은 크레딧을 받는다. 처치 수는 쏜 사람만 센다.
	 */
	private void applyEvents(List<GameEvent> events) {
		for (GameEvent e : events) {
			Player p = e.player() == null ? null : players.get(e.player());
			if (p == null) {
				continue;
			}
			switch (e.kind()) {
				case "killed" -> {
					p.kills++;
					for (Human member : world.humans()) {
						Player mate = players.get(member.playerId());
						if (mate != null) {
							mate.credits += Rules.CREDITS_PER_KILL;
							mate.earned += Rules.CREDITS_PER_KILL;
							profileDirty.add(mate);
						}
					}
				}
				case "escaped" -> {
					int reward = world.isEscape() ? world.difficulty().escapeReward() : escapeReward(world.human(p.id));
					p.credits += reward;
					p.earned += reward;
					profileDirty.add(p);
				}
				default -> {
				}
			}
		}
	}

	/**
	 * 탈출 보상(탈출한 사람만): 기본 보너스 + 들고 나간 총(권총 말고)의 상점 가격을 모두 더한 값.
	 * 사거나 주운 총을 끝까지 지켜서 탈출하면 그 값어치를 크레딧으로 돌려받는다.
	 */
	static int escapeReward(Human h) {
		int reward = Rules.CREDITS_ESCAPE_BONUS;
		if (h != null) {
			for (Gun g : Gun.values()) {
				if (g != Gun.PISTOL && !g.escape() && h.owns(g)) {
					reward += g.price();
				}
			}
		}
		return reward;
	}

	/** 바뀐 만큼만 저장한다(ProfileService.addAsync): 다른 방에서 번 크레딧을 이 방의 오래된 값으로 덮어쓰지 않는다 */
	private void saveProfile(Player p) {
		int delta = p.credits - p.savedCredits;
		p.savedCredits = p.credits;
		profiles.addAsync(p.profileToken, delta, p.ownedSkins, p.credits);
	}

	private void flushProfiles() {
		if (profileDirty.isEmpty()) {
			return;
		}
		for (Player p : profileDirty) {
			saveProfile(p);
			if (p.conn != null) {
				send(p.conn, me(p));
			}
		}
		profileDirty.clear();
	}

	private void updatePhase() {
		if (phase == RoomPhase.COUNTDOWN && currentTick >= playStartTick) {
			phase = RoomPhase.PLAYING;
			lobbyDirty = true;
		}
		if (phase == RoomPhase.RESULT && currentTick >= resultEndTick) {
			phase = RoomPhase.LOBBY;
			lobbyDirty = true;
		}
		if (phase == RoomPhase.COUNTDOWN && world.targetableHumanCount() == 0) {
			endRound(); // 카운트다운 중에 모두 나간 경우
		}
	}

	/** 시간이 다 됐거나, 맵에 남은(쓰러지지도 탈출하지도 않은) 사람이 없으면 라운드 종료 */
	private void checkRoundEnd() {
		boolean timeUp = currentTick - playStartTick >= (long) world.map().roundSeconds() * TICK_RATE;
		if (timeUp || world.targetableHumanCount() == 0) {
			endRound();
		}
	}

	/** 라운드 시작 후 초(카운트다운 중에는 음수) */
	private double roundTime() {
		return (currentTick - playStartTick) / (double) TICK_RATE;
	}

	/**
	 * 결과를 보내고 RESULT 단계로. RESULT_SECONDS 뒤 대기실로 돌아간다.
	 * 한 명이라도 탈출했으면 인간 팀 승리. 탈출 보상은 탈출한 순간(escaped 이벤트) 이미 줬다.
	 */
	private void endRound() {
		List<ServerMessage.ResultPlayer> rows = new ArrayList<>();
		boolean anyEscaped = false;
		for (Human h : world.humans()) {
			Player p = players.get(h.playerId());
			if (p == null) {
				continue;
			}
			String outcome = h.isEscaped() ? "ESCAPED" : h.isDead() ? "DEAD" : "TRAPPED";
			anyEscaped |= h.isEscaped();
			rows.add(new ServerMessage.ResultPlayer(p.id, p.name, outcome, p.kills, p.earned));
		}
		paused = false;
		broadcast(new ServerMessage.Result(anyEscaped ? "HUMANS" : "ZOMBIES", rows));
		world.clear();
		phase = RoomPhase.RESULT;
		resultEndTick = currentTick + RESULT_TICKS;
		lobbyDirty = true;
	}

	private void expireDisconnected() {
		Iterator<Player> it = players.values().iterator();
		boolean hostRemoved = false;
		while (it.hasNext()) {
			Player p = it.next();
			if (!p.isConnected() && currentTick - p.disconnectedAtTick >= RECONNECT_GRACE_TICKS) {
				it.remove();
				world.remove(p.id);
				if (profileDirty.remove(p)) {
					saveProfile(p); // 아직 저장 전인 변경이 있으면(직전 틱이 실패한 경우) 버리지 않고 저장한다
				}
				hostRemoved |= p.id == hostId;
				lobbyDirty = true;
				systemChat(p.name + "님이 나갔습니다");
			}
		}
		if (hostRemoved) {
			hostId = pickNextHost();
			paused = false; // 멈춘 방장이 나가 버리면 아무도 풀 수 없으므로 다시 시작한다
		}
	}

	/** 접속 중인 사람 중 가장 먼저 들어온 사람. 모두 끊겨 있으면 가장 먼저 들어온 사람. 아무도 없으면 0 */
	private int pickNextHost() {
		return players.values().stream().filter(Player::isConnected).findFirst()
				.or(() -> players.values().stream().findFirst())
				.map(p -> p.id)
				.orElse(0);
	}

	private void closeIfEmptyTooLong() {
		if (!players.isEmpty()) {
			emptySinceTick = -1;
			return;
		}
		if (emptySinceTick < 0) {
			emptySinceTick = currentTick;
		}
		if (currentTick - emptySinceTick >= EMPTY_ROOM_TTL_TICKS) {
			close("ROOM_CLOSED", "방이 닫혔습니다");
		}
	}

	private void publishViews() {
		playerCountView = players.size();
		phaseView = phase;
	}

	// ---------------------------------------------------------------- 닫기

	/** 틱 스레드에서, 또는 틱이 완전히 멈춘 뒤(서버 종료)에만 부른다. */
	void close(String code, String msg) {
		if (closed) {
			return;
		}
		closed = true;
		// 아직 저장 큐에 넣지 않은 프로필 변경(크레딧·스킨)을 남기고 닫는다. 서버 종료(재배포) 때도 이 길로 온다.
		for (Player p : profileDirty) {
			saveProfile(p);
		}
		profileDirty.clear();
		String json = codec.encode(new ServerMessage.ErrorMessage(code, msg));
		for (Player p : players.values()) {
			if (p.conn != null) {
				p.conn.send(json);
				p.conn.close("room closed");
			}
		}
		players.clear();
		world.clear();
		publishViews();
		rejectPending();
		onClose.accept(this);
	}

	private void rejectPending() {
		Command command;
		while ((command = inbox.poll()) != null) {
			if (command instanceof Command.Join join) {
				reject(join.conn(), "ROOM_NOT_FOUND", "방이 없거나 이미 닫혔습니다");
			}
		}
	}

	// ---------------------------------------------------------------- 메시지 만들기·보내기

	private ServerMessage.Welcome welcome(Player p) {
		return new ServerMessage.Welcome(p.id, p.token, p.profileToken, id, solo, hostId, mapViews, rulesView);
	}

	static ServerMessage.MapView mapView(GameMap map) {
		List<int[]> exits = map.exitZones().stream().map(z -> new int[] { z.x(), z.y(), z.w(), z.h() }).toList();
		return new ServerMessage.MapView(map.id(), map.name(), map.width(), map.height(), map.rows(), exits,
				map.levels(), map.isEscape() ? map.mode() : null,
				map.roundSeconds() == Rules.ROUND_SECONDS ? null : map.roundSeconds(),
				map.gates().isEmpty() ? null : map.gates(), map.zones().isEmpty() ? null : map.zones());
	}

	private ServerMessage.Me me(Player p) {
		return new ServerMessage.Me(p.credits, p.loadoutNames(), p.ownedSkinList());
	}

	/** 방에 있는 사람이 쓰지 않는 가장 작은 색 번호 */
	private int freeColor() {
		for (int c = 0; c < MAX_PLAYERS; c++) {
			final int color = c;
			if (players.values().stream().noneMatch(p -> p.color == color)) {
				return c;
			}
		}
		return 0;
	}

	private ServerMessage.Lobby lobbyMessage() {
		List<ServerMessage.LobbyPlayer> list = new ArrayList<>(players.size());
		for (Player p : players.values()) {
			list.add(new ServerMessage.LobbyPlayer(p.id, p.name, p.isConnected(), p.color, p.skin, p.kit.name()));
		}
		return new ServerMessage.Lobby(phase.name(), hostId, difficulty.name(), world.map().id(), list);
	}

	private ServerMessage.Snapshot snapshot() {
		List<ServerMessage.SnapPlayer> list = new ArrayList<>(world.humans().size());
		for (Human h : world.humans()) {
			Player p = players.get(h.playerId());
			String state = h.isEscaped() ? "E" : h.isDead() ? "I" : p != null && p.isConnected() ? "A" : "D";
			int revive = h.isDead() ? (int) Math.round(h.reviveProgress() / Rules.REVIVE_SECONDS * 100) : 0;
			list.add(new ServerMessage.SnapPlayer(h.playerId(), round2(h.x()), round2(h.y()), round2(h.aim()), state,
					h.hp(), h.gun().name(), h.magazine(), h.reserveAmmo(), h.isReloading() ? 1 : 0, h.lastSeq(),
					h.ownedMask(), h.barricades(), revive, round2(h.z()), round2(h.vz()), h.isGrounded() ? 1 : 0));
		}
		double time = roundTime();
		List<Number> z = new ArrayList<>(world.zombies().size() * 6);
		for (Zombie zombie : world.zombies()) {
			z.add(zombie.id());
			z.add(round2(zombie.x()));
			z.add(round2(zombie.y()));
			z.add(zombie.type().ordinal());
			z.add(zombie.flags(time));
			z.add(round2(zombie.z()));
		}
		List<Number> it = new ArrayList<>(world.items().size() * 4);
		for (Item item : world.items()) {
			it.add(item.id());
			it.add(item.x());
			it.add(item.y());
			it.add(item.type().ordinal());
		}
		Terrain terrain = world.terrain();
		int w = world.map().width();
		List<Integer> b = new ArrayList<>(terrain.barricades().size() * 3);
		for (int index : terrain.barricades()) {
			b.add(index % w);
			b.add(index / w);
			b.add((int) Math.ceil(terrain.barricadeHealth(index) * 100));
		}
		// 좀비탈출의 닫힌 철문: 바리케이드와 같은 칸 목록에 체력 200(닫힘) 또는 200 + 남은 초(버티는 중)로 싣는다
		List<GameMap.Gate> gates = world.map().gates();
		for (int i = 0; i < gates.size(); i++) {
			int code = world.gateCode(i, time);
			if (code == 0) {
				continue;
			}
			GameMap.Gate g = gates.get(i);
			for (int gy = g.y(); gy < g.y() + g.h(); gy++) {
				for (int gx = g.x(); gx < g.x() + g.w(); gx++) {
					b.add(gx);
					b.add(gy);
					b.add(code);
				}
			}
		}
		List<Integer> gs = new ArrayList<>(gates.size());
		for (int i = 0; i < gates.size(); i++) {
			gs.add(world.gateState(i));
		}
		List<Double> sp = new ArrayList<>(world.spits().size() * 2);
		for (Spit s : world.spits()) {
			sp.add(round2(s.x()));
			sp.add(round2(s.y()));
		}
		List<Double> ac = new ArrayList<>(world.acids().size() * 3);
		for (Acid a : world.acids()) {
			ac.add(round2(a.x()));
			ac.add(round2(a.y()));
			ac.add(Math.round(a.remaining(time) * 10) / 10.0);
		}
		return new ServerMessage.Snapshot(currentTick, phase.name(), round2(time), world.wave(), world.isExitOpen(),
				world.isExitOpen() ? world.exitIndex() : -1, paused, list, z, it, b, sp, ac, gs);
	}

	/** 전송량을 줄이기 위해 소수 둘째 자리까지만 보낸다(설계 문서 5.2). */
	private static double round2(double v) {
		return Math.round(v * 100) / 100.0;
	}

	/** 한 번만 직렬화해서 접속 중인 모두에게 같은 문자열을 보낸다. */
	private void broadcast(ServerMessage message) {
		String json = codec.encode(message);
		for (Player p : players.values()) {
			if (p.conn != null) {
				p.conn.send(json);
			}
		}
	}

	private void send(ClientConnection conn, ServerMessage message) {
		conn.send(codec.encode(message));
	}

	private void reject(ClientConnection conn, String code, String msg) {
		send(conn, new ServerMessage.ErrorMessage(code, msg));
		conn.close(code);
	}

	private Player findByToken(String token) {
		for (Player p : players.values()) {
			if (p.token.equals(token)) {
				return p;
			}
		}
		return null;
	}

	private Player findByConn(ClientConnection conn) {
		for (Player p : players.values()) {
			if (p.conn == conn) {
				return p;
			}
		}
		return null;
	}
}
