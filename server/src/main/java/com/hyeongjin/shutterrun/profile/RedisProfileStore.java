package com.hyeongjin.shutterrun.profile;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis 저장소. 프로필 하나를 해시 하나로 저장한다.
 * key = shutter-run:profile:{token}, field = credits, skins(산 유료 스킨 비트 묶음. 없으면 0)
 * (예전 버전이 남긴 owned 필드는 읽지 않는다. 총은 이제 판마다 주워서 쓴다.)
 * 30일 동안 접속이 없으면 자동으로 지워지도록 TTL을 건다(저장할 때마다 다시 30일).
 */
public class RedisProfileStore implements ProfileStore {

	static final String KEY_PREFIX = "shutter-run:profile:";
	static final Duration TTL = Duration.ofDays(30);

	private final StringRedisTemplate redis;

	public RedisProfileStore(StringRedisTemplate redis) {
		this.redis = redis;
	}

	@Override
	public Optional<ProfileData> find(String token) {
		Map<Object, Object> hash = redis.opsForHash().entries(KEY_PREFIX + token);
		if (hash.isEmpty()) {
			return Optional.empty();
		}
		return Optional.of(new ProfileData(token, parseInt(hash.get("credits")), parseInt(hash.get("skins"))));
	}

	@Override
	public void save(ProfileData profile) {
		String key = KEY_PREFIX + profile.token();
		redis.opsForHash().putAll(key, Map.of(
				"credits", Integer.toString(profile.credits()),
				"skins", Integer.toString(profile.skins())));
		redis.expire(key, TTL);
	}

	@Override
	public String kind() {
		return "redis";
	}

	/** PING에 PONG이 돌아오는가 */
	@Override
	public boolean healthy() {
		try {
			String pong = redis.execute((org.springframework.data.redis.core.RedisCallback<String>) c -> c.ping());
			return "PONG".equalsIgnoreCase(pong);
		} catch (RuntimeException e) {
			return false;
		}
	}

	private static int parseInt(Object v) {
		try {
			return v == null ? 0 : Integer.parseInt(v.toString());
		} catch (NumberFormatException e) {
			return 0;
		}
	}
}
