package com.hyeongjin.shutterrun.profile;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * app.store 값으로 저장소를 고른다.
 * - memory(기본): 별도 인프라 없이 동작. 서버가 재시작하면 크레딧·총이 사라진다.
 * - redis: REDIS_URL(spring.data.redis.url)로 접속. Render에서는 같은 지역의 Key Value 인스턴스 내부 주소를 넣는다.
 */
@Configuration
public class ProfileConfig {

	private static final Logger log = LoggerFactory.getLogger(ProfileConfig.class);

	@Bean
	public ProfileStore profileStore(@Value("${app.store:memory}") String type,
			ObjectProvider<StringRedisTemplate> redis) {
		if ("redis".equalsIgnoreCase(type)) {
			log.info("profile store: redis");
			return new RedisProfileStore(redis.getObject());
		}
		log.info("profile store: memory");
		return new InMemoryProfileStore();
	}

	@Bean
	public ProfileService profileService(ProfileStore store) {
		return new ProfileService(store);
	}
}
