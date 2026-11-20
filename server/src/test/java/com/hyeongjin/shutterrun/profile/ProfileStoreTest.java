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
	}

	@Test
	void 저장한_프로필을_같은_토큰으로_다시_읽는다() throws Exception {
		InMemoryProfileStore store = new InMemoryProfileStore();
		ProfileService service = new ProfileService(store);
		String token = UUID.randomUUID().toString();

		service.saveAsync(new ProfileData(token, 120));
		service.shutdown();

		ProfileData loaded = new ProfileService(store).loadOrCreate(token);
		assertThat(loaded.credits()).isEqualTo(120);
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

			@Override
			public String kind() {
				return "broken";
			}
		};
		ProfileService service = new ProfileService(broken);

		ProfileData p = service.loadOrCreate(UUID.randomUUID().toString());
		service.saveAsync(p); // 예외가 밖으로 나오지 않는다

		assertThat(p.credits()).isZero();
	}

	/**
	 * 브라우저는 처음 받은 토큰을 계속 쓴다. 저장소에 그 토큰이 없다고 새 토큰을 주면 들어올 때마다 0 크레딧에서 다시 시작하게 된다
	 * (서버 재시작 뒤 크레딧이 사라지던 원인).
	 */
	@Test
	void 저장소에_없는_토큰은_같은_토큰으로_새_프로필을_만든다() throws Exception {
		InMemoryProfileStore store = new InMemoryProfileStore();
		ProfileService service = new ProfileService(store);
		String token = UUID.randomUUID().toString();

		ProfileData first = service.loadOrCreate(token);
		assertThat(first.token()).isEqualTo(token);
		assertThat(first.credits()).isZero();

		// 그 토큰으로 번 크레딧을 저장하면 다음에 들어올 때 보인다
		service.saveAsync(new ProfileData(token, first.credits() + 70, 0));
		service.shutdown();
		assertThat(new ProfileService(store).loadOrCreate(token).credits()).isEqualTo(70);
	}

	@Test
	void 저장소가_재시작돼_비어도_같은_토큰에_다시_쌓인다() throws Exception {
		String token = UUID.randomUUID().toString();
		InMemoryProfileStore before = new InMemoryProfileStore();
		before.save(new ProfileData(token, 500));

		InMemoryProfileStore after = new InMemoryProfileStore(); // 메모리 저장소로 서버가 재시작된 상황
		ProfileService service = new ProfileService(after);
		ProfileData p = service.loadOrCreate(token);
		assertThat(p.token()).isEqualTo(token); // 크레딧은 잃었지만 토큰은 그대로
		service.saveAsync(new ProfileData(token, 30));
		service.shutdown();

		assertThat(new ProfileService(after).loadOrCreate(token).credits()).isEqualTo(30); // 다음 방에서도 유지
	}

	/** 읽지 못했을 뿐 진짜 프로필이 있을 수 있다. 같은 토큰의 0 크레딧 프로필을 저장하면 진짜 크레딧을 덮어쓴다. */
	@Test
	void 저장소를_읽지_못하면_저장하지_않는_임시_프로필을_준다() throws Exception {
		java.util.List<ProfileData> saved = new java.util.concurrent.CopyOnWriteArrayList<>();
		java.util.concurrent.atomic.AtomicInteger finds = new java.util.concurrent.atomic.AtomicInteger();
		ProfileStore flaky = new ProfileStore() {
			@Override
			public java.util.Optional<ProfileData> find(String token) {
				finds.incrementAndGet();
				throw new IllegalStateException("redis down");
			}

			@Override
			public void save(ProfileData profile) {
				saved.add(profile);
			}

			@Override
			public String kind() {
				return "flaky";
			}

			@Override
			public boolean healthy() {
				throw new IllegalStateException("redis down");
			}
		};
		ProfileService service = new ProfileService(flaky);
		String token = UUID.randomUUID().toString();

		ProfileData p = service.loadOrCreate(token);
		service.saveAsync(new ProfileData(p.token(), 90)); // 이 판에서 번 크레딧
		service.shutdown();

		assertThat(finds.get()).isEqualTo(ProfileService.LOAD_ATTEMPTS); // 한 번 더 시도했다
		assertThat(p.token()).isNotEqualTo(token);
		assertThat(p.credits()).isZero();
		assertThat(saved).isEmpty(); // 진짜 프로필도, 임시 프로필도 건드리지 않는다
		assertThat(service.storeHealthy()).isFalse(); // 상태 확인도 예외 없이 false
		assertThat(service.storeKind()).isEqualTo("flaky");
	}

	@Test
	void 한_번_읽기에_실패해도_다시_읽어_진짜_프로필을_찾는다() {
		String token = UUID.randomUUID().toString();
		java.util.concurrent.atomic.AtomicInteger finds = new java.util.concurrent.atomic.AtomicInteger();
		ProfileStore once = new ProfileStore() {
			@Override
			public java.util.Optional<ProfileData> find(String t) {
				if (finds.incrementAndGet() == 1) {
					throw new IllegalStateException("timeout");
				}
				return java.util.Optional.of(new ProfileData(t, 340));
			}

			@Override
			public void save(ProfileData profile) {
			}

			@Override
			public String kind() {
				return "once";
			}
		};

		ProfileData p = new ProfileService(once).loadOrCreate(token);

		assertThat(p.token()).isEqualTo(token);
		assertThat(p.credits()).isEqualTo(340);
	}

	@Test
	void 저장소_종류와_상태를_알려준다() {
		ProfileService service = new ProfileService(new InMemoryProfileStore());

		assertThat(service.storeKind()).isEqualTo("memory");
		assertThat(service.storeHealthy()).isTrue();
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

			store.save(new ProfileData(token, 340));

			ProfileData loaded = store.find(token).orElseThrow();
			assertThat(loaded.credits()).isEqualTo(340);
			assertThat(template.getExpire(RedisProfileStore.KEY_PREFIX + token)).isPositive();
			assertThat(store.find(UUID.randomUUID().toString())).isEmpty();
			assertThat(store.kind()).isEqualTo("redis");
			assertThat(store.healthy()).isTrue();
		} finally {
			factory.destroy();
		}
	}

	@Test
	void 같은_프로필을_두_곳에서_저장해도_번_크레딧이_덮어써지지_않는다() throws Exception {
		InMemoryProfileStore store = new InMemoryProfileStore();
		String token = java.util.UUID.randomUUID().toString();
		store.save(new ProfileData(token, 100, 1));
		ProfileService service = new ProfileService(store);
		// 방 A와 방 B가 둘 다 100일 때 들어왔다. A에서 1500을 벌고, 그 뒤 B(오래된 100을 들고 있음)에서 10을 번다
		service.addAsync(token, 1500, 0);
		service.addAsync(token, 10, 2);
		service.addAsync(token, -500, 0); // 총을 샀다
		service.addAsync(token, 0, 0);    // 바뀐 것이 없으면 아무것도 하지 않는다
		service.shutdown();
		ProfileData loaded = new ProfileService(store).loadOrCreate(token);
		assertThat(loaded.credits()).isEqualTo(1110);
		assertThat(loaded.skins()).isEqualTo(3);
	}
}
