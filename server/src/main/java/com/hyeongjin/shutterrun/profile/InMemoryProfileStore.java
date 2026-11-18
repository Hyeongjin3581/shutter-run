package com.hyeongjin.shutterrun.profile;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** 기본 저장소. 서버가 재시작하면 사라진다(Render 무료 플랜에서는 잠들 때마다 재시작된다). */
public class InMemoryProfileStore implements ProfileStore {

	private final Map<String, ProfileData> profiles = new ConcurrentHashMap<>();

	@Override
	public Optional<ProfileData> find(String token) {
		return Optional.ofNullable(profiles.get(token));
	}

	@Override
	public void save(ProfileData profile) {
		profiles.put(profile.token(), profile);
	}

	@Override
	public String kind() {
		return "memory";
	}
}
