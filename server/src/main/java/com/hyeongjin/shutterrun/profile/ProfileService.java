package com.hyeongjin.shutterrun.profile;

import java.util.UUID;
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
 */
public class ProfileService {

	private static final Logger log = LoggerFactory.getLogger(ProfileService.class);
	private static final Pattern TOKEN = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

	private final ProfileStore store;
	private final ExecutorService writer;

	public ProfileService(ProfileStore store) {
		this.store = store;
		this.writer = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "profile-writer");
			t.setDaemon(true);
			return t;
		});
	}

	/** 토큰이 없거나 형식이 틀리거나 저장소에 없으면 새 프로필(새 토큰)을 만든다. 저장소 오류여도 새 프로필로 진행한다. */
	public ProfileData loadOrCreate(String token) {
		if (token != null && TOKEN.matcher(token).matches()) {
			try {
				var found = store.find(token);
				if (found.isPresent()) {
					return found.get();
				}
			} catch (RuntimeException e) {
				log.warn("profile load failed, using a fresh profile: {}", e.toString());
			}
		}
		return ProfileData.fresh(UUID.randomUUID().toString());
	}

	public void saveAsync(ProfileData profile) {
		writer.execute(() -> {
			try {
				store.save(profile);
			} catch (RuntimeException e) {
				log.warn("profile save failed token={}...: {}", profile.token().substring(0, 8), e.toString());
			}
		});
	}

	/** 서버 종료 때 남은 저장을 마무리한다. */
	@PreDestroy
	public void shutdown() throws InterruptedException {
		writer.shutdown();
		writer.awaitTermination(3, TimeUnit.SECONDS);
	}
}
