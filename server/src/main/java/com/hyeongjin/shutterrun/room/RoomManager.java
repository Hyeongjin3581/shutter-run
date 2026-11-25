package com.hyeongjin.shutterrun.room;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.hyeongjin.shutterrun.game.GameMap;
import com.hyeongjin.shutterrun.game.MapLoader;
import com.hyeongjin.shutterrun.profile.ProfileService;
import com.hyeongjin.shutterrun.protocol.MessageCodec;

import jakarta.annotation.PreDestroy;

/**
 * 방 목록과 게임 루프 실행기.
 * 모든 방이 스레드 1~2개짜리 ScheduledExecutorService 하나를 공유한다.
 * 방마다 스레드를 두지 않는 이유: Render 무료 인스턴스는 CPU가 매우 작아서 스레드가 많으면 문맥 교환만 늘어난다.
 * scheduleAtFixedRate는 같은 작업을 동시에 두 번 실행하지 않으므로, 어느 스레드에서 돌든 한 방의 tick은 하나씩 실행된다.
 */
@Component
public class RoomManager {

	private static final Logger log = LoggerFactory.getLogger(RoomManager.class);

	private final MessageCodec codec;
	private final ProfileService profiles;
	private final int maxRooms;
	private final List<GameMap> maps;
	private final ScheduledExecutorService ticker;
	private final Map<String, Entry> rooms = new ConcurrentHashMap<>();

	private static final class Entry {
		final Room room;
		volatile ScheduledFuture<?> future;

		Entry(Room room) {
			this.room = room;
		}
	}

	public RoomManager(MessageCodec codec, ProfileService profiles, @Value("${app.rooms.max:10}") int maxRooms,
			@Value("${app.maps:maps/warehouse.json,maps/subway.json,maps/villa.json,maps/italy.json,maps/rooftops.json,maps/yard.json,maps/mine.json,maps/harbor.json,maps/bazaar.json,maps/rampart.json,maps/highrise.json}") String mapResources) {
		this.codec = codec;
		this.profiles = profiles;
		this.maxRooms = maxRooms;
		// 맵은 서버가 뜰 때 한 번 읽고 검증한다. 잘못된 맵이면 여기서 예외가 나서 서버가 뜨지 않는다.
		// GameMap은 불변이라 모든 방이 같은 객체를 공유한다. 첫 번째 맵이 방의 기본 맵이다.
		this.maps = Arrays.stream(mapResources.split(",")).map(String::trim).filter(s -> !s.isEmpty())
				.map(MapLoader::loadResource).toList();
		int threads = Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors()));
		this.ticker = Executors.newScheduledThreadPool(threads, namedDaemonThreads("room-tick-"));
	}

	/**
	 * 새 방을 만들고 게임 루프를 시작한다.
	 * synchronized인 이유: "방 수 확인 → 추가"가 한 덩어리여야 상한을 넘지 않는다. 방 만들기는 드물어서 비용이 문제되지 않는다.
	 */
	public Room create() {
		return create(false);
	}

	/** solo=true면 싱글플레이용 혼자 방(정원 1명) */
	public synchronized Room create(boolean solo) {
		if (rooms.size() >= maxRooms) {
			throw new TooManyRoomsException();
		}
		String code;
		do {
			code = RoomCodes.generate();
		} while (rooms.containsKey(code));

		Room room = new Room(code, solo, codec, maps, profiles, this::onRoomClosed);
		Entry entry = new Entry(room);
		rooms.put(code, entry);
		entry.future = ticker.scheduleAtFixedRate(room::tick, Room.TICK_MILLIS, Room.TICK_MILLIS, TimeUnit.MILLISECONDS);
		log.info("room {} created ({} rooms)", code, rooms.size());
		return room;
	}

	public Optional<Room> find(String rawCode) {
		return RoomCodes.normalize(rawCode)
				.map(rooms::get)
				.map(e -> e.room)
				.filter(r -> !r.isClosed());
	}

	public int roomCount() {
		return rooms.size();
	}

	/** 도감용: 고를 수 있는 맵 */
	public List<GameMap> maps() {
		return maps;
	}

	/** Room.close()에서 불린다(틱 스레드). 자기 자신의 반복 실행을 취소하는 것은 안전하다. */
	private void onRoomClosed(Room room) {
		Entry entry = rooms.remove(room.id());
		if (entry != null && entry.future != null) {
			entry.future.cancel(false);
		}
		log.info("room {} closed ({} rooms)", room.id(), rooms.size());
	}

	/**
	 * 서버 종료(재배포 포함) 때: 틱을 먼저 멈추고, 완전히 멈춘 뒤에 각 방을 닫는다.
	 * awaitTermination이 끝나면 틱 스레드가 쓴 상태가 이 스레드에 보이는 것이 보장되므로 여기서 방 상태를 만져도 안전하다.
	 */
	@PreDestroy
	public void shutdown() throws InterruptedException {
		ticker.shutdown();
		if (!ticker.awaitTermination(2, TimeUnit.SECONDS)) {
			ticker.shutdownNow();
		}
		for (Entry entry : rooms.values()) {
			entry.room.close("SERVER_RESTART", "서버가 다시 시작됩니다. 잠시 뒤 다시 들어와 주세요");
		}
	}

	private static ThreadFactory namedDaemonThreads(String prefix) {
		AtomicInteger seq = new AtomicInteger(1);
		return r -> {
			Thread t = new Thread(r, prefix + seq.getAndIncrement());
			t.setDaemon(true);
			return t;
		};
	}

	public static class TooManyRoomsException extends RuntimeException {
		public TooManyRoomsException() {
			super("too many rooms");
		}
	}
}
