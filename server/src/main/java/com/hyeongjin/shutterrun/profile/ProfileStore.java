package com.hyeongjin.shutterrun.profile;

import java.util.Optional;

/**
 * 프로필 저장소. 메모리 구현과 Redis 구현이 있고 설정(app.store)으로 고른다.
 * 게임 코드는 이 인터페이스만 알기 때문에 저장 방식을 바꿔도 게임 로직은 그대로다.
 */
public interface ProfileStore {

	Optional<ProfileData> find(String token);

	void save(ProfileData profile);

	/** 저장소 종류("memory" 또는 "redis"). 상태 주소(/api/status)에 보여 준다. */
	String kind();

	/** 지금 저장소를 쓸 수 있는가(Redis면 접속 확인). 예외를 던지지 않는다. */
	default boolean healthy() {
		return true;
	}
}
