package com.hyeongjin.shutterrun.web;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import com.hyeongjin.shutterrun.game.Difficulty;
import com.hyeongjin.shutterrun.game.Gun;
import com.hyeongjin.shutterrun.profile.ProfileData;
import com.hyeongjin.shutterrun.profile.ProfileService;
import com.hyeongjin.shutterrun.protocol.ClientMessage;
import com.hyeongjin.shutterrun.protocol.MessageCodec;
import com.hyeongjin.shutterrun.protocol.ServerMessage;
import com.hyeongjin.shutterrun.room.Command;
import com.hyeongjin.shutterrun.room.Room;
import com.hyeongjin.shutterrun.room.RoomManager;

/**
 * /ws 엔드포인트. 하는 일은 "JSON을 읽어서 방의 입력 큐에 넣기"뿐이고 방 상태는 건드리지 않는다.
 * 예외: ping은 방 상태를 바꾸지 않으므로 여기서 바로 pong을 보낸다.
 * 방 큐를 거치면 다음 틱까지 최대 50ms를 기다리게 되어 왕복 시간이 실제보다 크게 측정되기 때문이다.
 */
@Component
public class GameWebSocketHandler extends TextWebSocketHandler {

	private static final Logger log = LoggerFactory.getLogger(GameWebSocketHandler.class);

	private final RoomManager roomManager;
	private final MessageCodec codec;
	private final ProfileService profiles;
	private final Map<String, SessionState> sessions = new ConcurrentHashMap<>();

	/** 세션별 상태. 한 세션의 메시지는 컨테이너가 순서대로 하나씩 넘겨주지만, 다른 스레드에서 읽을 수 있어 volatile로 둔다. */
	private static final class SessionState {
		final WsConnection conn;
		volatile Room room;

		SessionState(WsConnection conn) {
			this.conn = conn;
		}
	}

	public GameWebSocketHandler(RoomManager roomManager, MessageCodec codec, ProfileService profiles) {
		this.roomManager = roomManager;
		this.codec = codec;
		this.profiles = profiles;
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession session) {
		sessions.put(session.getId(), new SessionState(new WsConnection(session)));
	}

	@Override
	protected void handleTextMessage(WebSocketSession session, TextMessage message) {
		SessionState state = sessions.get(session.getId());
		if (state == null) {
			return;
		}
		ClientMessage msg;
		try {
			msg = codec.decode(message.getPayload());
		} catch (MessageCodec.BadMessageException e) {
			sendError(state, "BAD_MESSAGE", "알 수 없는 메시지입니다");
			return;
		}
		switch (msg) {
			case ClientMessage.Join join -> handleJoin(state, join);
			case ClientMessage.Start start -> {
				Room room = state.room;
				if (room != null) {
					room.offer(new Command.Start(state.conn));
				}
			}
			case ClientMessage.Input in -> {
				Room room = state.room;
				if (room != null) {
					double vt = in.vt() == null ? Double.NaN : in.vt();
					double ad = in.ad() == null ? Double.NaN : in.ad();
					room.offer(new Command.Input(state.conn, in.seq(), in.mx(), in.my(), in.aim(), in.fire(), vt, ad,
							Boolean.TRUE.equals(in.j())));
				}
			}
			case ClientMessage.Weapon w -> {
				Room room = state.room;
				if (room != null) {
					room.offer(new Command.Weapon(state.conn, Gun.parse(w.gun())));
				}
			}
			case ClientMessage.Reload r -> {
				Room room = state.room;
				if (room != null) {
					room.offer(new Command.Reload(state.conn));
				}
			}
			case ClientMessage.SetDifficulty d -> {
				Room room = state.room;
				if (room != null) {
					room.offer(new Command.SetDifficulty(state.conn, Difficulty.parse(d.level())));
				}
			}
			case ClientMessage.SelectMap m -> {
				Room room = state.room;
				if (room != null) {
					room.offer(new Command.SelectMap(state.conn, m.map()));
				}
			}
			case ClientMessage.Build b -> {
				Room room = state.room;
				if (room != null) {
					room.offer(new Command.Build(state.conn, b.tx(), b.ty()));
				}
			}
			case ClientMessage.Chat c -> {
				Room room = state.room;
				if (room != null) {
					room.offer(new Command.Chat(state.conn, c.text()));
				}
			}
			case ClientMessage.Skin sk -> {
				Room room = state.room;
				if (room != null) {
					room.offer(new Command.Skin(state.conn, sk.skin()));
				}
			}
			case ClientMessage.Pause pz -> {
				Room room = state.room;
				if (room != null) {
					room.offer(new Command.Pause(state.conn, pz.on()));
				}
			}
			case ClientMessage.Abort ab -> {
				Room room = state.room;
				if (room != null) {
					room.offer(new Command.Abort(state.conn));
				}
			}
			case ClientMessage.Ping ping -> {
				Room room = state.room;
				double serverTime = room == null ? 0 : room.serverTimeSeconds();
				state.conn.send(codec.encode(new ServerMessage.Pong(ping.c(), serverTime)));
			}
		}
	}

	private void handleJoin(SessionState state, ClientMessage.Join join) {
		if (state.room != null) {
			sendError(state, "ALREADY_JOINED", "이미 방에 들어와 있습니다");
			return;
		}
		Optional<Room> room = roomManager.find(join.room());
		if (room.isEmpty()) {
			sendError(state, "ROOM_NOT_FOUND", "방이 없거나 이미 닫혔습니다");
			state.conn.close("ROOM_NOT_FOUND");
			return;
		}
		state.room = room.get();
		// 프로필(크레딧·보유 총)은 여기서(핸들러 스레드) 미리 읽는다. Redis 접속 같은 I/O를 방의 틱 스레드에서 하지 않기 위해서다.
		ProfileData profile = profiles.loadOrCreate(join.profile());
		if (profiles.isTransient(profile.token())) {
			// 저장소를 못 읽어 0 크레딧 임시 프로필로 들어간다. 사라진 것이 아님을 알려 준다
			sendError(state, "PROFILE_UNAVAILABLE",
					"크레딧 정보를 불러오지 못했습니다. 크레딧은 그대로 보관돼 있으니 잠시 뒤 다시 들어와 주세요(이번 접속에서 번 크레딧은 저장되지 않습니다)");
		}
		room.get().offer(new Command.Join(state.conn, join.name(), join.token(), profile, join.skin()));
	}

	@Override
	public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
		SessionState state = sessions.remove(session.getId());
		if (state != null && state.room != null) {
			state.room.offer(new Command.Disconnected(state.conn));
		}
		log.debug("ws closed id={} status={}", session.getId(), status);
	}

	private void sendError(SessionState state, String code, String msg) {
		state.conn.send(codec.encode(new ServerMessage.ErrorMessage(code, msg)));
	}
}
