package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/** 총·넉백·처치·탈출 셔터 */
class CombatTest {

	/** 긴 복도: 인간(2,2)이 오른쪽을 보고 쏜다. (6,1)~(6,3)에는 벽이 없고, E는 오른쪽 끝 */
	private static final GameMap HALL = MapLoader.parse(new MapLoader.MapFile("t", "hall", 20, 5, List.of(
			"####################",
			"#.................Z#",
			"#S................E#",
			"#..................#",
			"####################")));

	/** 보호 시간·웨이브와 겹치지 않는 시각(첫 웨이브 5초 전) */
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
		Zombie a = w.placeZombie(4.5, 2.5, 0);
		Zombie b = w.placeZombie(7.5, 2.5, 0);
		Zombie c = w.placeZombie(10.5, 2.5, 0);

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
		Zombie a = w.placeZombie(4.5, 2.5, 0);
		Zombie b = w.placeZombie(7.5, 2.5, 0);
		Zombie c = w.placeZombie(10.5, 2.5, 0);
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
		assertThat(z.hp()).isEqualTo(Rules.ZOMBIE_HP);
	}

	@Test
	void 처치하면_killed_이벤트에_쏜_사람이_들어간다() {
		World w = worldWithShooter(Gun.RIFLE);
		Zombie z = w.placeZombie(6.5, 2.5, 0);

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

	@ParameterizedTest(name = "{0}: 첫 웨이브 시각과 크기")
	@CsvSource({ "NORMAL", "HARD", "VERY_HARD" })
	void 난이도마다_첫_웨이브_시각과_크기가_다르다(Difficulty d) {
		World w = new World(HALL, new Random(1));
		w.spawn(1);
		w.setDifficulty(d);

		w.step(d.firstWaveAt() - Rules.DT);
		assertThat(w.drainEvents()).noneMatch(e -> e.kind().equals("wave"));

		w.step(d.firstWaveAt());
		GameEvent wave = w.drainEvents().stream().filter(e -> e.kind().equals("wave")).findFirst().orElseThrow();
		assertThat(wave.count()).isEqualTo(d.perWave()); // 혼자: 1웨이브 = 증가량 × 1
	}

	@ParameterizedTest(name = "{0}: 웨이브 k의 크기 = 증가량 × k × 인원")
	@CsvSource({ "NORMAL, 3", "HARD, 4", "VERY_HARD, 5" })
	void 웨이브_크기는_난이도_증가량_곱하기_웨이브_곱하기_인원이다(Difficulty d, int perWave) {
		assertThat(d.perWave()).isEqualTo(perWave);
		assertThat(Rules.waveSize(1, d.perWave(), 1)).isEqualTo(perWave);
		assertThat(Rules.waveSize(3, d.perWave(), 1)).isEqualTo(perWave * 3);
		assertThat(Rules.waveSize(3, d.perWave(), 4)).isEqualTo(perWave * 3 * 4); // 멀티 = 싱글 × 인원
	}

	@ParameterizedTest(name = "{0}: 일반 {1}마리마다 특수좀비 1마리")
	@CsvSource({ "NORMAL, 6", "HARD, 5", "VERY_HARD, 4" })
	void 특수좀비는_난이도별_비율로_섞인다(Difficulty d, int every) {
		GameMap warehouse = MapLoader.loadResource("maps/warehouse.json");
		World w = new World(warehouse, new Random(3));
		w.spawn(1);
		w.setDifficulty(d);
		int normal = 0;
		int special = 0;
		int seen = 0;
		for (double t = 0; t < 200; t += Rules.DT) {
			w.step(t);
			for (Zombie z : w.zombies()) {
				if (z.id() > seen && w.wave() >= 2) {
					if (z.type() == ZombieType.NORMAL) {
						normal++;
					} else {
						special++;
					}
				}
			}
			seen = w.zombies().stream().mapToInt(Zombie::id).max().orElse(seen);
			w.zombies().clear(); // 나온 것만 센다
		}
		assertThat(special).isPositive();
		assertThat((double) normal / special).isCloseTo(every, org.assertj.core.data.Offset.offset(0.5));
	}

	@Test
	void 어려울수록_웨이브가_자주_나온다() {
		assertThat(Difficulty.HARD.waveInterval()).isLessThan(Difficulty.NORMAL.waveInterval());
		assertThat(Difficulty.VERY_HARD.waveInterval()).isLessThan(Difficulty.HARD.waveInterval());
	}

	@ParameterizedTest(name = "{0}: 좀비는 화면 밖 무작위 위치에서 나온다")
	@CsvSource({ "NORMAL", "VERY_HARD" })
	void 좀비는_사람_화면_밖_무작위_위치에서_나온다(Difficulty d) {
		GameMap warehouse = MapLoader.loadResource("maps/warehouse.json");
		World w = new World(warehouse, new Random(7));
		Human h = w.spawn(1);
		w.setDifficulty(d);

		// 새로 생긴 좀비를 생긴 틱에 바로 본다. 사람은 제자리에 있다.
		int seen = 0;
		java.util.Set<String> tiles = new java.util.HashSet<>();
		for (double t = 0; t <= d.firstWaveAt() + d.waveInterval() + Rules.WAVE_SPAWN_SECONDS; t += Rules.DT) {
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
	void 탱커는_소총_4발을_버티고_넉백을_4분의_1만_받는다() {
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
		assertThat(ZombieType.TANK.hp() / Gun.RIFLE.damage()).isEqualTo(4);
	}

	@Test
	void 탱커에게_닿으면_체력_2칸을_잃는다() {
		World w = new World(HALL, new Random(1));
		Human h = w.spawn(1);
		w.placeZombie(h.x(), h.y(), 0, ZombieType.TANK);

		w.step(T);

		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - 2);
	}

	@Test
	void 부머는_닿으면_자폭해서_반경_안의_모두에게_피해를_주고_사라진다() {
		World w = new World(HALL, new Random(1));
		Human a = w.spawn(1);
		Human b = w.spawn(2);
		b.x = a.x + 1.5; // 반경 2타일 안
		b.y = a.y;
		Zombie boomer = w.placeZombie(a.x(), a.y(), 0, ZombieType.BOOMER);

		w.step(T);

		assertThat(a.hp()).isEqualTo(Rules.PLAYER_HP - 1);
		assertThat(b.hp()).isEqualTo(Rules.PLAYER_HP - 1);
		assertThat(w.zombies()).doesNotContain(boomer);
		assertThat(w.drainEvents()).anyMatch(e -> e.kind().equals("exploded"));
	}

	@Test
	void 부머를_멀리서_쏴서_쓰러뜨리면_터지지만_쏜_사람은_다치지_않고_보상을_받는다() {
		World w = worldWithShooter(Gun.RIFLE);
		Human h = w.human(1);
		Zombie boomer = w.placeZombie(7.5, 2.5, 0, ZombieType.BOOMER);

		w.step(T);

		List<GameEvent> events = w.drainEvents();
		assertThat(events).contains(GameEvent.killed(1, boomer.id(), ZombieType.BOOMER));
		assertThat(events).anyMatch(e -> e.kind().equals("exploded"));
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP);
	}

	@Test
	void 특수좀비_종류는_등장_웨이브가_된_것_중에서_고른다() {
		assertThat(ZombieType.pickSpecial(1, 0.0)).isEqualTo(ZombieType.NORMAL); // 1웨이브엔 특수좀비 없음
		// 2웨이브: 러너(0.12)와 스피터(0.06)만 → 러너 2/3, 스피터 1/3
		assertThat(ZombieType.pickSpecial(2, 0.0)).isEqualTo(ZombieType.RUNNER);
		assertThat(ZombieType.pickSpecial(2, 0.7)).isEqualTo(ZombieType.SPITTER);
		assertThat(ZombieType.pickSpecial(2, 0.999)).isEqualTo(ZombieType.SPITTER);
		// 4웨이브부터 여섯 종 모두
		java.util.Set<ZombieType> seen = java.util.EnumSet.noneOf(ZombieType.class);
		for (int i = 0; i < 100; i++) {
			seen.add(ZombieType.pickSpecial(4, i / 100.0));
		}
		assertThat(seen).hasSize(6).doesNotContain(ZombieType.NORMAL);
	}

	@Test
	void 셔터는_2분_30초에_열리고_그_뒤로는_좀비가_점점_많이_나온다() {
		GameMap warehouse = MapLoader.loadResource("maps/warehouse.json");
		World w = new World(warehouse, new Random(3));
		w.spawn(1);

		w.step(Rules.EXIT_OPEN_AT - Rules.DT);
		assertThat(w.isExitOpen()).isFalse();
		w.drainEvents();

		w.step(Rules.EXIT_OPEN_AT);
		assertThat(w.isExitOpen()).isTrue();
		assertThat(w.drainEvents()).contains(GameEvent.exitOpened(w.exitIndex()));

		// 열린 직후 20초와 마지막 20초에 새로 나온 좀비 수를 센다(나온 좀비는 바로 지워서 상한에 걸리지 않게)
		int early = countSpawned(w, Rules.EXIT_OPEN_AT + Rules.DT, Rules.EXIT_OPEN_AT + 20);
		int late = countSpawned(w, Rules.ROUND_SECONDS - 20, Rules.ROUND_SECONDS);
		assertThat(early).isPositive();
		assertThat(late).isGreaterThan(early * 2);
		assertThat(w.drainEvents()).noneMatch(e -> e.kind().equals("wave")); // 웨이브 알림 대신 연속 출현
	}

	private static int countSpawned(World w, double from, double to) {
		int count = 0;
		for (double t = from; t < to; t += Rules.DT) {
			w.step(t);
			count += w.zombies().size();
			w.zombies().clear();
		}
		return count;
	}

	@Test
	void 탈출구는_후보_중_이번_판에_정해진_한_곳만_열린다() {
		GameMap warehouse = MapLoader.loadResource("maps/warehouse.json");
		assertThat(warehouse.exitZones()).hasSize(4);
		World w = new World(warehouse, new Random(1));
		Human h = w.spawn(1);
		w.setExitIndex(0);
		GameMap.ExitZone other = warehouse.exitZones().get(1);
		h.x = other.cx();
		h.y = other.cy();

		w.step(Rules.EXIT_OPEN_AT);
		assertThat(h.isEscaped()).isFalse(); // 다른 후보 위에 있으면 탈출이 아니다

		GameMap.ExitZone open = warehouse.exitZones().get(0);
		h.x = open.cx();
		h.y = open.cy();
		w.step(Rules.EXIT_OPEN_AT + Rules.DT);
		assertThat(h.isEscaped()).isTrue();
	}

	@Test
	void 셔터가_열린_뒤_탈출_타일에_닿으면_탈출하고_더는_공격받지_않는다() {
		World w = new World(HALL, new Random(1));
		Human h = w.spawn(1);
		h.x = 17.5; // 탈출 타일 (18,2) 바로 왼쪽
		w.setInput(1, 1, 1, 0, 0, false);

		w.step(Rules.EXIT_OPEN_AT - 1); // 닫혀 있으면 들어가도 탈출 아님
		for (int i = 0; i < 10; i++) {
			w.step(Rules.EXIT_OPEN_AT - 1 + i * Rules.DT);
		}
		assertThat(h.isEscaped()).isFalse();

		w.step(Rules.EXIT_OPEN_AT);
		w.step(Rules.EXIT_OPEN_AT + Rules.DT);

		assertThat(h.isEscaped()).isTrue();
		assertThat(h.isTargetable()).isFalse();
		assertThat(w.drainEvents()).contains(GameEvent.escaped(1));
	}
}
