package com.hyeongjin.shutterrun.room;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.hyeongjin.shutterrun.game.GameEvent;
import com.hyeongjin.shutterrun.game.GameMap;
import com.hyeongjin.shutterrun.game.Human;
import com.hyeongjin.shutterrun.game.Zombie;
import com.hyeongjin.shutterrun.game.Rules;
import com.hyeongjin.shutterrun.game.World;
import com.hyeongjin.shutterrun.protocol.MessageCodec;
import com.hyeongjin.shutterrun.protocol.ServerMessage;

/**
 * 방 하나. 동시성 규칙(설계 문서 4.3):
 * <ul>
 *   <li>방의 상태(players, phase, world 등)는 {@link #tick()} 안에서만 읽고 쓴다. tick은 실행기가 한 번에 하나씩만 부른다.</li>
 *   <li>다른 스레드(WebSocket 핸들러)는 {@link #offer(Command)}로 입력 큐에 넣기만 한다.</li>
 *   <li>그래서 상태 필드에는 락이 없다. 다른 스레드가 읽어야 하는 값 몇 개만 volatile로 따로 내보낸다.</li>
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
	static final int MAX_CONSECUTIVE_FAILURES = 3;

	private static final Logger log = LoggerFactory.getLogger(Room.class);

	private final String id;
	private final MessageCodec codec;
	private final Consumer<Room> onClose;
	private final Queue<Command> inbox = new ConcurrentLinkedQueue<>();
	private final ServerMessage.MapView mapView;
	private final ServerMessage.RulesView rulesView;

	// 다른 스레드에서 읽는 값 (쓰기는 틱 스레드 또는 close 한 번)
	private volatile boolean closed;
	private volatile long currentTick;
	private volatile int playerCountView;
	private volatile RoomPhase phaseView = RoomPhase.LOBBY;

	// 틱 스레드 전용 상태
	private final Map<Integer, Player> players = new LinkedHashMap<>(); // 입장 순서 유지 → 방장 승계 순서
	private final World world;
	private RoomPhase phase = RoomPhase.LOBBY;
	private long playStartTick; // PLAYING이 시작되는(카운트다운이 끝나는) 틱
	private int hostId;
	private int nextPlayerId = 1;
	private boolean lobbyDirty;
	private long emptySinceTick = 0;
	private int consecutiveFailures;

	public Room(String id, MessageCodec codec, GameMap map, Consumer<Room> onClose) {
		this.id = id;
		this.codec = codec;
		this.onClose = onClose;
		this.world = new World(map);
		this.mapView = new ServerMessage.MapView(map.id(), map.name(), map.width(), map.height(), map.rows());
		this.rulesView = new ServerMessage.RulesView(TICK_RATE, Rules.PLAYER_RADIUS, Rules.PLAYER_SPEED,
				Rules.ROUND_SECONDS);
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
			if (phase == RoomPhase.PLAYING) {
				world.step(roundTime());
			}
			if (lobbyDirty) {
				broadcast(lobbyMessage());
				lobbyDirty = false;
			}
			if (phase == RoomPhase.COUNTDOWN || phase == RoomPhase.PLAYING) {
				for (GameEvent e : world.drainEvents()) {
					broadcast(new ServerMessage.Event(currentTick, e.kind(), e.player(), e.by(), e.wave(), e.count()));
				}
				broadcast(snapshot());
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
				world.resetInput(returning.id);
				send(conn, welcome(returning));
				lobbyDirty = true;
				return;
			}
			// 토큰이 만료(유예 시간 초과로 제거)됐으면 새 플레이어로 입장시킨다.
		}

		if (players.size() >= MAX_PLAYERS) {
			reject(conn, "ROOM_FULL", "방이 가득 찼습니다 (최대 " + MAX_PLAYERS + "명)");
			return;
		}
		var name = Nicknames.sanitize(join.name());
		if (name.isEmpty()) {
			reject(conn, "NAME_INVALID", "닉네임을 1~" + Nicknames.MAX_CODE_POINTS + "자로 입력해 주세요");
			return;
		}

		List<String> taken = players.values().stream().map(p -> p.name).toList();
		Player player = new Player(nextPlayerId++, Nicknames.uniquify(name.get(), taken),
				UUID.randomUUID().toString(), conn);
		players.put(player.id, player);
		if (hostId == 0) {
			hostId = player.id;
		}
		// 게임 중에 들어온 사람은 캐릭터 없이 관전하다가 다음 판부터 참여한다.
		send(conn, welcome(player));
		lobbyDirty = true;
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
		// 지금 접속 중인 사람만 캐릭터를 만든다.
		world.clear();
		for (Player each : players.values()) {
			if (each.isConnected()) {
				world.spawn(each.id);
			}
		}
		phase = RoomPhase.COUNTDOWN;
		playStartTick = currentTick + COUNTDOWN_TICKS;
		lobbyDirty = true;
	}

	/** 카운트다운 중의 입력도 받아 둔다(조준 방향). 이동은 PLAYING부터 world.step()에서 반영된다. */
	private void handleInput(Command.Input in) {
		Player p = findByConn(in.conn());
		if (p != null) {
			world.setInput(p.id, in.seq(), in.mx(), in.my(), in.aim());
		}
	}

	private void updatePhase() {
		if (phase == RoomPhase.COUNTDOWN && currentTick >= playStartTick) {
			phase = RoomPhase.PLAYING;
			lobbyDirty = true;
		}
		if (phase == RoomPhase.COUNTDOWN || phase == RoomPhase.PLAYING) {
			boolean timeUp = currentTick - playStartTick >= ROUND_TICKS;
			// 모두 감염(또는 이탈)되면 좀비 승리로 끝난다.
			boolean nobodyLeft = world.targetableHumanCount() == 0;
			if (timeUp || nobodyLeft) {
				endRound();
			}
		}
	}

	/** 라운드 시작 후 초(카운트다운 중에는 음수) */
	private double roundTime() {
		return (currentTick - playStartTick) / (double) TICK_RATE;
	}

	/** 아직 결과 화면 없이 대기실로 돌아간다. 점수와 결과(RESULT)는 5일 차에 붙는다. */
	private void endRound() {
		world.clear();
		phase = RoomPhase.LOBBY;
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
				hostRemoved |= p.id == hostId;
				lobbyDirty = true;
			}
		}
		if (hostRemoved) {
			hostId = pickNextHost();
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
		return new ServerMessage.Welcome(p.id, p.token, id, hostId, mapView, rulesView);
	}

	private ServerMessage.Lobby lobbyMessage() {
		List<ServerMessage.LobbyPlayer> list = new ArrayList<>(players.size());
		for (Player p : players.values()) {
			list.add(new ServerMessage.LobbyPlayer(p.id, p.name, p.isConnected()));
		}
		return new ServerMessage.Lobby(phase.name(), hostId, list);
	}

	private ServerMessage.Snapshot snapshot() {
		List<ServerMessage.SnapPlayer> list = new ArrayList<>(world.humans().size());
		for (Human h : world.humans()) {
			Player p = players.get(h.playerId());
			String state = h.isInfected() ? "I" : p != null && p.isConnected() ? "A" : "D";
			list.add(new ServerMessage.SnapPlayer(h.playerId(), round2(h.x()), round2(h.y()), round2(h.aim()), state));
		}
		List<Number> z = new ArrayList<>(world.zombies().size() * 3);
		for (Zombie zombie : world.zombies()) {
			z.add(zombie.id());
			z.add(round2(zombie.x()));
			z.add(round2(zombie.y()));
		}
		return new ServerMessage.Snapshot(currentTick, phase.name(), round2(roundTime()), world.wave(), list, z);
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
