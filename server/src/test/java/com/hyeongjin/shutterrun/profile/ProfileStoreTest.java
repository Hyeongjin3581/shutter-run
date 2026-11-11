package com.hyeongjin.shutterrun.profile;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.hyeongjin.shutterrun.game.Gun;

class ProfileStoreTest {

	@Test
	void 토큰이_없거나_형식이_틀리면_새_프로필을_만든다() {
		ProfileService service = new ProfileService(new InMemoryProfileStore());

		ProfileData a = service.loadOrCreate(null);
		ProfileData b = service.loadOrCreate("../../etc/passwd");

		assertThat(a.token()).isNotEqualTo(b.token());
		assertThat(a.credits()).isZero();
		assertThat(a.owned()).containsExactly(Gun.PISTOL);
	}

	@Test
	void 저장한_프로필을_같은_토큰으로_다시_읽는다() throws Exception {
		InMemoryProfileStore store = new InMemoryProfileStore();
		ProfileService service = new ProfileService(store);
		String token = UUID.randomUUID().toString();

		service.saveAsync(new ProfileData(token, 120, EnumSet.of(Gun.SMG)));
		service.shutdown();

		ProfileData loaded = new ProfileService(store).loadOrCreate(token);
		assertThat(loaded.credits()).isEqualTo(120);
		assertThat(loaded.owned()).containsExactlyInAnyOrder(Gun.PISTOL, Gun.SMG); // 권총은 항상 보유
	}

	@Test
	void 저장소가_실패해도_새_프로필로_게임은_계속된다() {
		ProfileStore broken = new ProfileStore() {
			@Override
			public java.util.Optional<ProfileData> find(String token) {
				throw new IllegalStateException("redis down");
			}

			@Override
			public void save(ProfileData profile) {
				throw new IllegalStateException("redis down");
			}
		};
		ProfileService service = new ProfileService(broken);

		ProfileData p = service.loadOrCreate(UUID.randomUUID().toString());
		service.saveAsync(p); // 예외가 밖으로 나오지 않는다

		assertThat(p.credits()).isZero();
	}

	/** CI(GitHub Actions)에서는 Redis 컨테이너를 띄우고 REDIS_URL을 넣어 실제 Redis로 확인한다. 로컬에 Redis가 없으면 건너뛴다. */
	@Test
	@EnabledIfEnvironmentVariable(named = "REDIS_URL", matches = "redis://.+")
	void Redis에_저장하고_다시_읽는다() {
		java.net.URI uri = java.net.URI.create(System.getenv("REDIS_URL"));
		LettuceConnectionFactory factory = new LettuceConnectionFactory(
				new RedisStandaloneConfiguration(uri.getHost(), uri.getPort() == -1 ? 6379 : uri.getPort()));
		factory.afterPropertiesSet();
		try {
			StringRedisTemplate template = new StringRedisTemplate(factory);
			RedisProfileStore store = new RedisProfileStore(template);
			String token = UUID.randomUUID().toString();

			store.save(new ProfileData(token, 340, EnumSet.of(Gun.RIFLE)));

			ProfileData loaded = store.find(token).orElseThrow();
			assertThat(loaded.credits()).isEqualTo(340);
			assertThat(loaded.owned()).containsExactlyInAnyOrder(Gun.PISTOL, Gun.RIFLE);
			assertThat(template.getExpire(RedisProfileStore.KEY_PREFIX + token)).isPositive();
			assertThat(store.find(UUID.randomUUID().toString())).isEmpty();
		} finally {
			factory.destroy();
		}
	}
}
