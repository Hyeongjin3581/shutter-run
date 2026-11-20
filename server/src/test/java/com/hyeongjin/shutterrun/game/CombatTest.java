package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/** 총·넉백·처치·특수좀비(규칙서 docs/stage-spec.md) */
class CombatTest {

	/** 긴 복도: 인간(2,2)이 오른쪽을 보고 쏜다. (6,1)~(6,3)에는 벽이 없고, E는 오른쪽 끝 */
	private static final GameMap HALL = MapLoader.parse(new MapLoader.MapFile("t", "hall", 20, 5, List.of(
			"####################",
			"#.................Z#",
			"#S................E#",
			"#..................#",
			"####################")));

	/** 시작 보호 시간이 지났고, 좀비가 나오기 시작하기(40초) 전인 시각 */
	private static final double T = 3.5;

	private World worldWithShooter(Gun gun) {
		World w = new World(HALL, new Random(1));
		Human h = w.spawn(1); // (1.5, 2.5)
		w.giveGun(1, gun);
		w.setInput(1, 1, 0, 0, 0, true); // 오른쪽(각도 0)으로 방아쇠
		assertThat(h.gun()).isEqualTo(gun);
		return w;
	}

	@ParameterizedTest(name = "{0}은 {1}발에 좀비를 죽인다")
	@CsvSource({ "PISTOL, 3", "SMG, 2", "RIFLE, 1", "MINIGUN, 2", "BAZOOKA, 1" })
	void 총마다_좀비를_죽이는_데_필요한_발수가_다르다(Gun gun, int shots) {
		World w = worldWithShooter(gun);
		// 가까이 둔다: 탄이 퍼지는 총이 있어도 빗나가지 않는 거리(발수만 확인)
		Zombie z = w.placeZombie(3.0, 2.5, 0);

		int fired = 0;
		double t = T;
		while (w.zombies().contains(z) && fired < 10) {
			w.step(t);
			fired = (int) w.drainEvents().stream().filter(e -> e.kind().equals("shot")).count() + fired;
			t += gun.interval();
			z.kvx = 0; // 넉백으로 사거리 밖으로 밀려나지 않게 고정(발수만 확인)
			z.kvy = 0;
		}

		assertThat(w.zombies()).doesNotContain(z);
		assertThat(fired).isEqualTo(shots);
	}

	@Test
	void 소총은_줄지어_선_좀비를_세_마리까지_관통한다() {
		World w = worldWithShooter(Gun.RIFLE);
		Zombie a = w.placeZombie(4.5, 2.5, 0, ZombieType.NORMAL, 1); // 한 발에 쓰러지는 좀비
		Zombie b = w.placeZombie(7.5, 2.5, 0, ZombieType.NORMAL, 1);
		Zombie c = w.placeZombie(10.5, 2.5, 0, ZombieType.NORMAL, 1);

		w.step(T);

		assertThat(w.zombies()).doesNotContain(a, b, c); // 한 발에 셋 다
		List<GameEvent> events = w.drainEvents();
		assertThat(events.stream().filter(e -> e.kind().equals("shot")).count()).isEqualTo(1);
		assertThat(events.stream().filter(e -> e.kind().equals("killed")).count()).isEqualTo(3);
		assertThat(events.stream().filter(e -> e.kind().equals("hit")).count()).isEqualTo(2); // 첫 좀비는 shot에 실림
	}

	@Test
	void 소총_탄은_두_번_뚫고_세_번째_좀비에서_멈춘다() {
		World w = worldWithShooter(Gun.RIFLE);
		Zombie a = w.placeZombie(4.5, 2.5, 0, ZombieType.NORMAL, 1); // 한 발에 쓰러지는 좀비
		Zombie b = w.placeZombie(7.5, 2.5, 0, ZombieType.NORMAL, 1);
		Zombie c = w.placeZombie(10.5, 2.5, 0, ZombieType.NORMAL, 1);
		Zombie d = w.placeZombie(13.5, 2.5, 0); // 네 번째: 맞지 않는다

		w.step(T);

		assertThat(Gun.PIERCE_LIMIT).isEqualTo(2);
		assertThat(Gun.RIFLE.maxHits()).isEqualTo(3);
		assertThat(Gun.SMG.maxHits()).isEqualTo(1);
		assertThat(w.zombies()).doesNotContain(a, b, c).contains(d);
		assertThat(d.hp()).isEqualTo(ZombieType.NORMAL.hp());
		List<GameEvent> events = w.drainEvents();
		assertThat(events.stream().filter(e -> e.kind().equals("killed")).count()).isEqualTo(3);
		assertThat(events.stream().filter(e -> e.kind().equals("hit")).count()).isEqualTo(2);
		// 궤적은 세 번째 좀비에 닿은 곳(중심 10.5 − 반지름 0.35)에서 끝난다
		GameEvent shot = events.stream().filter(e -> e.kind().equals("shot")).findFirst().orElseThrow();
		assertThat(shot.x2()).isCloseTo(10.5 - Rules.ZOMBIE_RADIUS, within(0.02));
	}

	@Test
	void 소총_탄이_세_마리보다_적게_맞으면_벽이나_사거리_끝까지_간다() {
		World w = worldWithShooter(Gun.RIFLE);
		w.placeZombie(4.5, 2.5, 0);
		w.placeZombie(7.5, 2.5, 0);

		w.step(T);

		GameEvent shot = w.drainEvents().stream().filter(e -> e.kind().equals("shot")).findFirst().orElseThrow();
		assertThat(shot.x2()).isGreaterThan(15.0); // 사거리 16: 쏜 곳 1.5 + 16 = 17.5, 벽은 x = 19
	}

	@Test
	void 관통하지_않는_총은_첫_좀비에서_멈춘다() {
		World w = worldWithShooter(Gun.SMG);
		Zombie a = w.placeZombie(3.5, 2.5, 0);
		Zombie b = w.placeZombie(5.5, 2.5, 0);

		w.step(T);

		assertThat(a.hp()).isEqualTo(ZombieType.NORMAL.hp() - Gun.SMG.damage());
		assertThat(b.hp()).isEqualTo(ZombieType.NORMAL.hp());
	}

	@Test
	void 예비_탄은_권총만_무한이고_나머지는_탄창_8개_분량이다() {
		assertThat(Gun.PISTOL.reserve()).isEqualTo(Gun.INFINITE);
		assertThat(Gun.RIFLE.magazine()).isEqualTo(8);
		for (Gun g : List.of(Gun.SMG, Gun.RIFLE, Gun.MINIGUN)) {
			assertThat(g.reserve()).isEqualTo(g.magazine() * 8);
		}
	}

	@Test
	void 연사_간격보다_빨리_쏠_수_없다() {
		World w = worldWithShooter(Gun.PISTOL);

		for (int i = 0; i < 20; i++) { // 1초 동안 매 틱 방아쇠
			w.step(T + i * Rules.DT);
		}

		long shots = w.drainEvents().stream().filter(e -> e.kind().equals("shot")).count();
		assertThat(shots).isEqualTo((long) Math.ceil(1.0 / Gun.PISTOL.interval()));
	}

	@Test
	void 맞은_좀비는_뒤로_밀려나고_쏜_사람은_움직이지_않는다() {
		World w = worldWithShooter(Gun.RIFLE);
		Human h = w.human(1);
		w.setInput(1, 2, 0, 0, 0, false);
		Zombie z = w.placeZombie(6.5, 2.5, 0);
		z.hp = 100; // 죽지 않게
		w.setInput(1, 3, 0, 0, 0, true);
		double hx = h.x();

		w.step(T);
		for (int i = 1; i <= 10; i++) {
			w.step(T + i * Rules.DT);
			w.setInput(1, 3 + i, 0, 0, 0, false);
		}

		assertThat(z.x()).isGreaterThan(6.5 + Gun.RIFLE.knockback() * 0.9);
		assertThat(h.x()).isEqualTo(hx); // 반동 없음
	}

	@Test
	void 벽_뒤의_좀비는_맞지_않는다() {
		GameMap walled = MapLoader.parse(new MapLoader.MapFile("t", "walled", 12, 5, List.of(
				"############",
				"#.....#...Z#",
				"#S....#...E#",
				"#..........#",
				"############")));
		World w = new World(walled, new Random(1));
		w.spawn(1);
		w.setInput(1, 1, 0, 0, 0, true);
		Zombie z = w.placeZombie(8.5, 2.5, 0);

		w.step(T);

		GameEvent shot = w.drainEvents().stream().filter(e -> e.kind().equals("shot")).findFirst().orElseThrow();
		assertThat(shot.zombie()).isNull();
		assertThat(shot.x2()).isLessThan(6.0); // 탄은 벽 앞에서 멈춘다
		assertThat(z.hp()).isEqualTo(ZombieType.NORMAL.hp());
	}

	@Test
	void 처치하면_killed_이벤트에_쏜_사람이_들어간다() {
		World w = worldWithShooter(Gun.RIFLE);
		Zombie z = w.placeZombie(6.5, 2.5, 0);
		z.hp = Gun.RIFLE.damage(); // 한 발 남음

		w.step(T);

		assertThat(w.drainEvents()).contains(GameEvent.killed(1, z.id(), ZombieType.NORMAL));
	}

	// ---------------------------------------------------------------- 탄창·재장전·MG3

	/** 방아쇠를 당긴 채 duration초 동안 매 틱 진행하고 쏜 발수를 센다(좀비 없음) */
	private long holdTrigger(World w, double from, double duration) {
		long shots = 0;
		for (double t = from; t < from + duration; t += Rules.DT) {
			w.step(t);
			shots += w.drainEvents().stream().filter(e -> e.kind().equals("shot")).count();
		}
		return shots;
	}

	@Test
	void 탄창을_다_쓰면_재장전_시간_동안_쏘지_못하고_예비_탄에서_채운다() {
		World w = worldWithShooter(Gun.RIFLE); // 탄창 8, 예비 64, 재장전 2초, 연사 0.25초
		Human h = w.human(1);
		int mag = Gun.RIFLE.magazine();

		long first = holdTrigger(w, T, mag * Gun.RIFLE.interval());
		assertThat(first).isEqualTo(mag);
		assertThat(h.magazine()).isZero();
		assertThat(h.isReloading()).isTrue();

		// 마지막 탄을 쏜 순간부터 재장전이 시작된다.
		double lastShot = T + (mag - 1) * Gun.RIFLE.interval();
		double reloadEnd = lastShot + Gun.RIFLE.reloadSeconds();
		double from = T + mag * Gun.RIFLE.interval();
		long during = holdTrigger(w, from, reloadEnd - from - 0.1);
		assertThat(during).isZero();

		// 틱(0.05초) 단위로 진행하므로 실제 발사·재장전 완료 시각이 한두 틱 늦을 수 있어 여유를 둔다.
		holdTrigger(w, reloadEnd - 0.1, 0.5);
		assertThat(h.reserveAmmo()).isEqualTo(Gun.RIFLE.reserve() - Gun.RIFLE.magazine());
	}

	@Test
	void 권총은_예비_탄이_무한이다() {
		World w = worldWithShooter(Gun.PISTOL);
		Human h = w.human(1);

		holdTrigger(w, T, 30);

		assertThat(h.reserveAmmo()).isEqualTo(Gun.INFINITE);
		assertThat(h.magazine() + (h.isReloading() ? Gun.PISTOL.magazine() : 0)).isPositive();
	}

	@Test
	void 예비_탄까지_다_쓰면_그_총은_더_쏠_수_없다() {
		World w = worldWithShooter(Gun.RIFLE);
		Human h = w.human(1);
		h.mag[Gun.RIFLE.ordinal()] = 1;
		h.reserve[Gun.RIFLE.ordinal()] = 0;

		long shots = holdTrigger(w, T, 5);

		assertThat(shots).isEqualTo(1);
		assertThat(h.isReloading()).isFalse();
	}

	@Test
	void R키_재장전은_탄창이_덜_찼을_때만_시작한다() {
		World w = worldWithShooter(Gun.SMG);
		Human h = w.human(1);
		w.setInput(1, 2, 0, 0, 0, false);

		w.reload(1);
		w.step(T);
		assertThat(h.isReloading()).isFalse(); // 가득 차 있음

		h.mag[Gun.SMG.ordinal()] = 10;
		w.reload(1);
		w.step(T + Rules.DT);
		assertThat(h.isReloading()).isTrue();

		w.equip(1, Gun.PISTOL); // 총을 바꾸면 재장전 취소
		assertThat(h.isReloading()).isFalse();
	}

	@Test
	void 어떤_총을_들어도_이동속도는_같다() {
		World normal = new World(HALL, new Random(1));
		Human a = normal.spawn(1);
		World heavy = new World(HALL, new Random(1));
		Human b = heavy.spawn(1);
		heavy.giveGun(1, Gun.MINIGUN);
		normal.setInput(1, 1, 1, 0, 0, false);
		heavy.setInput(1, 1, 1, 0, 0, false);
		double x0 = a.x();

		for (int i = 0; i < 10; i++) {
			normal.step(i * Rules.DT);
			heavy.step(i * Rules.DT);
		}

		assertThat(b.x() - x0).isCloseTo(a.x() - x0, within(1e-9));
		assertThat(a.x() - x0).isCloseTo(Rules.PLAYER_SPEED * 10 * Rules.DT, within(1e-9));
	}

	@Test
	void 없는_총으로는_바꿀_수_없다() {
		World w = new World(HALL, new Random(1));
		Human h = w.spawn(1);

		assertThat(w.equip(1, Gun.RIFLE)).isFalse();
		assertThat(h.gun()).isEqualTo(Gun.PISTOL);
		assertThat(h.ownedMask()).isEqualTo(1);
	}

	// ---------------------------------------------------------------- 난이도

	@ParameterizedTest(name = "{0}: 좀비 체력 × {1}")
	@CsvSource({ "NORMAL, 1.0", "HARD, 1.15", "VERY_HARD, 1.3" })
	void 어려울수록_좀비_체력이_많다(Difficulty d, double factor) {
		World w = new World(HALL, new Random(1));
		w.setDifficulty(d);
		assertThat(d.hpFactor()).isEqualTo(factor);
		for (ZombieType type : ZombieType.values()) {
			Zombie z = w.placeZombie(10.5, 2.5, 0, type);
			assertThat(z.hp()).isEqualTo(d.zombieHp(type));
		}
		assertThat(Difficulty.HARD.zombieHp(ZombieType.TANK)).isEqualTo(35); // 34.5 → 35
		assertThat(Difficulty.VERY_HARD.zombieHp(ZombieType.TANK)).isEqualTo(39);
		assertThat(Difficulty.HARD.zombieHp(ZombieType.NORMAL)).isEqualTo(7); // 6.9 → 7
		assertThat(Difficulty.VERY_HARD.zombieHp(ZombieType.NORMAL)).isEqualTo(8); // 7.8 → 8
		assertThat(Difficulty.VERY_HARD.zombieHp(ZombieType.RUNNER)).isEqualTo(5); // 5.2 → 5
	}

	@Test
	void 좀비_체력은_규칙서_v3의_값이고_원피스는_러너와_같다() {
		assertThat(ZombieType.NORMAL.hp()).isEqualTo(6);
		assertThat(ZombieType.ONEPIECE.hp()).isEqualTo(ZombieType.RUNNER.hp());
		assertThat(ZombieType.RUNNER.hp()).isEqualTo(4);
		assertThat(ZombieType.SPITTER.hp()).isEqualTo(5);
		assertThat(ZombieType.SCREAMER.hp()).isEqualTo(5);
		assertThat(ZombieType.BOOMER.hp()).isEqualTo(10);
		assertThat(ZombieType.CHARGER.hp()).isEqualTo(14);
		assertThat(ZombieType.TANK.hp()).isEqualTo(30);
		// 처음 나오는 웨이브
		assertThat(ZombieType.NORMAL.firstWave()).isEqualTo(1);
		assertThat(ZombieType.ONEPIECE.firstWave()).isEqualTo(2);
		assertThat(ZombieType.RUNNER.firstWave()).isEqualTo(2);
		assertThat(ZombieType.SPITTER.firstWave()).isEqualTo(3);
		assertThat(ZombieType.BOOMER.firstWave()).isEqualTo(3);
		assertThat(ZombieType.SCREAMER.firstWave()).isEqualTo(4);
		assertThat(ZombieType.TANK.firstWave()).isEqualTo(4);
		assertThat(ZombieType.CHARGER.firstWave()).isEqualTo(5);
		assertThat(ZombieType.values()).hasSize(8);
		assertThat(ZombieType.ONEPIECE.ordinal()).isEqualTo(7); // 스냅숏 type 7 = 그림 번호 8
	}

	@ParameterizedTest(name = "{0}: 좀비는 화면 밖 무작위 위치에서 나온다")
	@CsvSource({ "NORMAL", "VERY_HARD" })
	void 좀비는_사람_화면_밖_무작위_위치에서_나온다(Difficulty d) {
		GameMap warehouse = MapLoader.loadResource("maps/flat-warehouse.json");
		World w = new World(warehouse, new Random(7));
		Human h = w.spawn(1);
		w.setDifficulty(d);

		// 새로 생긴 좀비를 생긴 틱에 바로 본다. 사람은 제자리에 있다.
		int seen = 0;
		java.util.Set<String> tiles = new java.util.HashSet<>();
		for (double t = 0; t <= d.firstWaveAt() + 3 * d.waveInterval() + Rules.WAVE_SPAWN_SECONDS; t += Rules.DT) {
			w.step(t);
			for (Zombie z : w.zombies()) {
				if (z.id() <= seen) {
					continue;
				}
				// 화면(카메라 범위) 밖이고, 길로 정해진 걸음 수 이상 떨어져 있다
				boolean outside = Math.abs(z.x() - h.x()) > Rules.VIEW_HALF_WIDTH - 0.5
						|| Math.abs(z.y() - h.y()) > Rules.VIEW_HALF_HEIGHT - 0.5;
				assertThat(outside).as("zombie %d at %.1f,%.1f", z.id(), z.x(), z.y()).isTrue();
				tiles.add((int) Math.floor(z.x()) + "," + (int) Math.floor(z.y()));
			}
			seen = w.zombies().stream().mapToInt(Zombie::id).max().orElse(seen);
			w.zombies().removeIf(z -> true); // 출현 위치만 본다(사람에게 오지 않게)
		}

		assertThat(seen).isPositive();
		// 정해진 출현 지점(Z 6곳)보다 훨씬 다양한 곳에서 나온다
		assertThat(tiles.size()).isGreaterThan(warehouse.zombieSpawns().size());
	}

	// ---------------------------------------------------------------- 특수좀비

	@Test
	void 탱커는_소총_5발에_쓰러지고_넉백을_4분의_1만_받는다() {
		World w = worldWithShooter(Gun.RIFLE);
		Zombie tank = w.placeZombie(6.5, 2.5, 0, ZombieType.TANK);

		w.step(T);
		double pushed = 0;
		for (int i = 1; i <= 10; i++) {
			w.setInput(1, 10 + i, 0, 0, 0, false);
			w.step(T + i * Rules.DT);
		}
		pushed = tank.x() - 6.5;
		assertThat(tank.hp()).isEqualTo(ZombieType.TANK.hp() - Gun.RIFLE.damage());
		assertThat(pushed).isLessThan(Gun.RIFLE.knockback() * 0.3);

		// 방어하지 않을 때: 소총(피해 6) 5발
		Zombie plain = new Zombie(900, ZombieType.TANK, 0, 0, 0);
		int shots = 0;
		while (plain.hp() > 0) {
			plain.takeDamage(Gun.RIFLE.damage(), T);
			shots++;
		}
		assertThat(shots).isEqualTo(5);
	}

	@Test
	void 방어_중인_탱커는_피해를_0_6배만_받아_소총이_더_많이_든다() {
		World w = worldWithShooter(Gun.RIFLE);
		Zombie tank = w.placeZombie(6.5, 2.5, 0, ZombieType.TANK);
		tank.guardUntil = 1000; // 계속 방어

		w.step(T);
		assertThat(tank.flags(T) & 8).isEqualTo(8);
		assertThat(tank.hp()).isEqualTo(ZombieType.TANK.hp() - 3); // 6 × 0.6 = 3.6 → 3 (0.6은 모아 둔다)

		Zombie guarded = new Zombie(901, ZombieType.TANK, 0, 0, 0);
		guarded.guardUntil = 1000;
		int shots = 0;
		while (guarded.hp() > 0) {
			guarded.takeDamage(Gun.RIFLE.damage(), T);
			shots++;
		}
		assertThat(shots).isEqualTo(9); // 30 / 3.6 = 8.3 → 9발
		assertThat(shots).isGreaterThan(5);
	}

	@Test
	void 탱커는_12초마다_3초_동안_방어한다() {
		World w = new World(HALL, new Random(1));
		w.spawn(1);
		Zombie tank = w.placeZombie(15.5, 2.5, 0, ZombieType.TANK);
		boolean guardedEarly = false;
		boolean guardedLater = false;
		boolean guardedAfter = false;
		for (double t = T; t < T + 18; t += Rules.DT) {
			w.step(t);
			boolean g = (tank.flags(t) & 8) != 0;
			if (t < T + 11.9) {
				guardedEarly |= g;
			} else if (t > T + 12.1 && t < T + 14.9) {
				guardedLater |= g;
			} else if (t > T + 15.2) {
				guardedAfter |= g;
			}
		}
		assertThat(guardedEarly).isFalse();
		assertThat(guardedLater).isTrue();
		assertThat(guardedAfter).isFalse();
	}

	@Test
	void 좀비에게_닿으면_체력_33을_잃고_1초는_다시_맞지_않는다() {
		World w = new World(HALL, new Random(1));
		Human h = w.spawn(1);
		w.placeZombie(h.x(), h.y(), 0, ZombieType.TANK);

		w.step(T);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - 33);
		w.step(T + 0.5);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - 33);
		w.step(T + 1.0);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - 66);
	}

	@Test
	void 부머는_닿아도_자폭하지_않고_쓰러진_자리에_산성액을_남긴다() {
		World w = new World(HALL, new Random(1));
		Human h = w.spawn(1);
		Zombie touching = w.placeZombie(h.x(), h.y(), 0, ZombieType.BOOMER);
		w.step(T);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - Rules.ZOMBIE_DAMAGE); // 닿으면 다른 좀비와 똑같이 33
		assertThat(w.zombies()).contains(touching);
		assertThat(w.acids()).isEmpty();

		World w2 = worldWithShooter(Gun.RIFLE);
		Human shooter = w2.human(1);
		Zombie boomer = w2.placeZombie(7.5, 2.5, 0, ZombieType.BOOMER);
		boomer.hp = Gun.RIFLE.damage();

		w2.step(T);

		List<GameEvent> events = w2.drainEvents();
		assertThat(events).contains(GameEvent.killed(1, boomer.id(), ZombieType.BOOMER));
		assertThat(events).contains(GameEvent.acid(7.5, 2.5));
		assertThat(w2.acids()).hasSize(1);
		assertThat(w2.acids().get(0).remaining(T)).isEqualTo(Rules.ACID_SECONDS);
		assertThat(shooter.hp()).isEqualTo(Rules.PLAYER_HP);
	}

	@Test
	void 산성액을_밟으면_들어선_순간과_1초마다_체력_5가_닳고_5초_뒤_사라진다() {
		World w = new World(HALL, new Random(1));
		Human h = w.spawn(1);
		w.placeAcid(h.x(), h.y(), T + Rules.ACID_SECONDS);
		assertThat(Rules.ACID_DAMAGE).isEqualTo(5);
		assertThat(Rules.ACID_SECONDS).isEqualTo(5.0);
		assertThat(Rules.ACID_RADIUS).isEqualTo(1.1);

		w.step(T);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - Rules.ACID_DAMAGE);
		for (int i = 1; i <= 19; i++) {
			w.step(T + i * Rules.DT);
		}
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - Rules.ACID_DAMAGE); // 아직 1초가 안 됐다
		w.step(T + 1.0);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - 2 * Rules.ACID_DAMAGE);

		w.step(T + Rules.ACID_SECONDS);
		assertThat(w.acids()).isEmpty();
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - 2 * Rules.ACID_DAMAGE);
	}

	@Test
	void 산성액_밖에서는_피해가_없다() {
		World w = new World(HALL, new Random(1));
		Human h = w.spawn(1);
		w.placeAcid(h.x() + Rules.ACID_RADIUS + 0.5, h.y(), 100);
		w.step(T);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP);
	}

	@Test
	void 특수좀비_종류는_등장_웨이브가_된_것_중에서_고른다() {
		assertThat(ZombieType.pickSpecial(1, 0.0)).isEqualTo(ZombieType.NORMAL); // 1웨이브엔 특수좀비 없음
		// 2웨이브: 러너(30)·원피스(20)
		assertThat(ZombieType.pickSpecial(2, 0.0)).isEqualTo(ZombieType.RUNNER);
		assertThat(ZombieType.pickSpecial(2, 0.999)).isEqualTo(ZombieType.ONEPIECE);
		// 3웨이브: 러너(30)·부머(18)·스피터(18)·원피스(20)
		java.util.Set<ZombieType> third = java.util.EnumSet.noneOf(ZombieType.class);
		for (int i = 0; i < 100; i++) {
			third.add(ZombieType.pickSpecial(3, i / 100.0));
		}
		assertThat(third).containsExactlyInAnyOrder(ZombieType.RUNNER, ZombieType.BOOMER, ZombieType.SPITTER, ZombieType.ONEPIECE);
		// 5웨이브부터 일곱 종 모두. 일반은 특수좀비로 뽑히지 않는다
		java.util.Set<ZombieType> all = java.util.EnumSet.noneOf(ZombieType.class);
		for (int i = 0; i < 1000; i++) {
			all.add(ZombieType.pickSpecial(5, i / 1000.0));
		}
		assertThat(all).hasSize(7).doesNotContain(ZombieType.NORMAL);
		assertThat(ZombieType.pickSpecial(4, 0.999)).isNotEqualTo(ZombieType.CHARGER); // 돌격은 5웨이브부터
	}
}
