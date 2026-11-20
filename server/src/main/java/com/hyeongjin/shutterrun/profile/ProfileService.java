package com.hyeongjin.shutterrun.profile;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.annotation.PreDestroy;

/**
 * 프로필 읽기·저장. 핵심은 "방의 틱 스레드에서 네트워크 I/O를 하지 않는다"이다.
 * <ul>
 *   <li>읽기: 입장할 때 WebSocket 핸들러 스레드에서 미리 읽어 Join 명령에 담아 넘긴다.</li>
 *   <li>저장: 틱 스레드는 불변 ProfileData를 저장 큐에 넣기만 하고, 전용 스레드 하나가 순서대로 저장한다.</li>
 * </ul>
 * Redis가 느리거나 끊겨도 게임 루프(50ms 틱)는 영향을 받지 않는다. 저장에 실패하면 로그만 남긴다.
 * 저장 스레드가 하나라서 같은 프로필의 저장 순서가 뒤바뀌지 않는다.
 *
 * 토큰 규칙(크레딧이 사라지지 않게 하는 핵심):
 * <ul>
 *   <li>브라우저는 처음 받은 프로필 토큰을 localStorage에 남기고 계속 그 토큰으로 들어온다(이미 있으면 새로 받은 토큰으로 바꾸지 않는다).</li>
 *   <li>그래서 형식이 맞는 토큰이 저장소에 없을 때(처음 프로필이 저장되기 전에 나갔거나, 메모리 저장소가 재시작됐거나, 30일이 지나 지워진 경우)
 *       새 무작위 토큰을 주면 안 된다. 그러면 그 뒤로 들어올 때마다 "없는 토큰 → 0 크레딧짜리 새 프로필"이 되풀이된다.
 *       같은 토큰으로 새 프로필을 만들어 주어야 그 토큰에 크레딧이 쌓인다.</li>
 *   <li>저장소를 읽지 못했을 때(Redis 장애)는 진짜 프로필이 있을 수 있으므로 같은 토큰을 쓰지 않는다. 0 크레딧으로 덮어쓰지 않도록
 *       저장하지 않는 임시 프로필(새 토큰)을 준다. 브라우저는 원래 토큰을 그대로 갖고 있어서 다음에 들어오면 원래 크레딧이 보인다.</li>
 * </ul>
 */
public class ProfileService {

	private static final Logger log = LoggerFactory.getLogger(ProfileService.class);
	private static final Pattern TOKEN = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

	/** 저장소를 읽지 못해 준 임시 프로필의 토큰을 이만큼까지 기억한다(넘으면 비운다 — 그때는 무작위 토큰으로 저장될 뿐 해가 없다). */
	private static final int MAX_TRANSIENT = 10_000;
	/** 입장할 때 프로필 읽기를 몇 번까지, 몇 ms 간격으로 다시 시도하는가 */
	static final int LOAD_ATTEMPTS = 4;
	static final long LOAD_RETRY_MILLIS = 300;

	private final ProfileStore store;
	private final ExecutorService writer;
	/** 저장하지 않는 임시 프로필의 토큰 */
	private final Set<String> transientTokens = ConcurrentHashMap.newKeySet();

	public ProfileService(ProfileStore store) {
		this.store = store;
		this.writer = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "profile-writer");
			t.setDaemon(true);
			return t;
		});
	}

	/**
	 * 입장할 때의 프로필.
	 * - 토큰이 없거나 형식이 틀리면: 새 토큰의 새 프로필.
	 * - 형식이 맞는 토큰이면: 저장된 프로필, 저장소에 없으면 <b>같은 토큰</b>의 새 프로필(클래스 설명의 토큰 규칙).
	 * - 저장소를 읽지 못하면(잠깐씩 쉬며 네 번 시도한 뒤): 저장하지 않는 임시 프로필(새 토큰). 게임은 계속된다.
	 */
	public ProfileData loadOrCreate(String token) {
		if (token == null || !TOKEN.matcher(token).matches()) {
			return ProfileData.fresh(UUID.randomUUID().toString());
		}
		// 재배포 직후처럼 저장소 연결이 막 올라오는 순간에는 첫 읽기가 실패할 수 있다. 잠깐씩 쉬며 네 번까지 다시 읽는다(최대 약 1초)
		for (int attempt = 1; attempt <= LOAD_ATTEMPTS; attempt++) {
			try {
				return store.find(token).orElseGet(() -> ProfileData.fresh(token));
			} catch (RuntimeException e) {
				log.warn("profile load failed (attempt {}): {}", attempt, e.toString());
			}
			if (attempt < LOAD_ATTEMPTS) {
				try {
					Thread.sleep(LOAD_RETRY_MILLIS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					break;
				}
			}
		}
		ProfileData temporary = ProfileData.fresh(UUID.randomUUID().toString());
		if (transientTokens.size() >= MAX_TRANSIENT) {
			transientTokens.clear();
		}
		transientTokens.add(temporary.token());
		log.warn("profile store unavailable, using a temporary profile that will not be saved");
		return temporary;
	}

	/** 저장소 종류("memory" 또는 "redis") */
	public String storeKind() {
		return store.kind();
	}

	/** 저장소를 지금 쓸 수 있는가 */
	public boolean storeHealthy() {
		try {
			return store.healthy();
		} catch (RuntimeException e) {
			return false;
		}
	}

	/** 저장소를 읽지 못해 준 임시 프로필인가(크레딧이 0으로 보이지만 진짜 프로필은 그대로 있다) */
	public boolean isTransient(String token) {
		return transientTokens.contains(token);
	}

	/**
	 * 크레딧을 "얼마로"가 아니라 "얼마만큼" 바꿔 저장한다(산 스킨은 합친다). 저장 스레드가 그 순간의 저장값을 읽어 더하므로,
	 * 같은 프로필이 방 두 곳에 걸쳐 있어도(다른 탭, 나간 뒤 유예 시간 동안 남아 있는 예전 방) 한쪽의 오래된 값이 다른 쪽에서 번 크레딧을 덮어쓰지 않는다.
	 * 읽기에 실패하면 저장하지 않는다(0에서 더해 덮어쓰면 안 된다).
	 */
	public void addAsync(String token, int creditDelta, int skins) {
		addAsync(token, creditDelta, skins, -1);
	}

	/** fallbackCredits: 저장소에 이 프로필의 기록이 아직 없을 때 대신 저장할 전체 크레딧(없으면 -1 = 0에서 더한다) */
	public void addAsync(String token, int creditDelta, int skins, int fallbackCredits) {
		if (transientTokens.contains(token) || (creditDelta == 0 && skins == 0)) {
			return;
		}
		writer.execute(() -> {
			try {
				java.util.Optional<ProfileData> found = store.find(token);
				if (found.isEmpty() && fallbackCredits >= 0) {
					store.save(new ProfileData(token, fallbackCredits, skins)); // 첫 저장: 방이 알고 있는 값 그대로
					return;
				}
				ProfileData current = found.orElseGet(() -> ProfileData.fresh(token));
				store.save(new ProfileData(token, current.credits() + creditDelta, current.skins() | skins));
			} catch (RuntimeException e) {
				log.warn("profile update failed token={}... delta={}: {}", token.substring(0, 8), creditDelta, e.toString());
			}
		});
	}

	public void saveAsync(ProfileData profile) {
		if (transientTokens.contains(profile.token())) {
			return; // 저장소를 읽지 못해 준 임시 프로필은 남기지 않는다
		}
		writer.execute(() -> {
			try {
				store.save(profile);
			} catch (RuntimeException e) {
				log.warn("profile save failed token={}...: {}", profile.token().substring(0, 8), e.toString());
			}
		});
	}

	/**
	 * 서버 종료(재배포) 때 저장 큐에 남은 것을 마무리한다.
	 * RoomManager가 이 서비스에 의존하므로 Spring은 RoomManager를 먼저 닫고(방마다 남은 변경을 큐에 넣음) 그다음 여기를 부른다.
	 */
	@PreDestroy
	public void shutdown() throws InterruptedException {
		writer.shutdown();
		if (!writer.awaitTermination(5, TimeUnit.SECONDS)) {
			log.warn("profile writer did not finish in time; some saves may be lost");
		}
	}
}
