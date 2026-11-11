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
		w.equip(1, gun);
		w.setInput(1, 1, 0, 0, 0, true); // 오른쪽(각도 0)으로 방아쇠
		assertThat(h.gun()).isEqualTo(gun);
		return w;
	}

	@ParameterizedTest(name = "{0}은 {1}발에 좀비를 죽인다")
	@CsvSource({ "PISTOL, 3", "SMG, 2", "RIFLE, 1", "MINIGUN, 2" })
	void 총마다_좀비를_죽이는_데_필요한_발수가_다르다(Gun gun, int shots) {
		World w = worldWithShooter(gun);
		Zombie z = w.placeZombie(6.5, 2.5, 0);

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

	// ---------------------------------------------------------------- 탄창·재장전·미니건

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
		World w = worldWithShooter(Gun.RIFLE); // 탄창 5, 예비 40, 재장전 2초, 연사 0.45초
		Human h = w.human(1);

		long first = holdTrigger(w, T, 5 * Gun.RIFLE.interval());
		assertThat(first).isEqualTo(Gun.RIFLE.magazine());
		assertThat(h.magazine()).isZero();
		assertThat(h.isReloading()).isTrue();

		// 마지막(5번째) 탄을 쏜 순간부터 재장전이 시작된다.
		double lastShot = T + 4 * Gun.RIFLE.interval();
		double reloadEnd = lastShot + Gun.RIFLE.reloadSeconds();
		double from = T + 5 * Gun.RIFLE.interval();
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
	void 미니건을_들면_이동속도가_절반이다() {
		World normal = new World(HALL, new Random(1));
		Human a = normal.spawn(1);
		World slow = new World(HALL, new Random(1));
		Human b = slow.spawn(1);
		slow.equip(1, Gun.MINIGUN);
		normal.setInput(1, 1, 1, 0, 0, false);
		slow.setInput(1, 1, 1, 0, 0, false);
		double x0 = a.x();

		for (int i = 0; i < 10; i++) {
			normal.step(i * Rules.DT);
			slow.step(i * Rules.DT);
		}

		assertThat(b.x() - x0).isCloseTo((a.x() - x0) * Gun.MINIGUN.moveMultiplier(), within(1e-9));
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
		assertThat(wave.count()).isEqualTo((int) Math.round(Rules.waveSize(1, 1) * d.sizeFactor()));
	}

	@Test
	void 어려울수록_웨이브가_자주_나온다() {
		assertThat(Difficulty.HARD.waveInterval()).isLessThan(Difficulty.NORMAL.waveInterval());
		assertThat(Difficulty.VERY_HARD.waveInterval()).isLessThan(Difficulty.HARD.waveInterval());
	}

	@Test
	void 매우_어려움에서는_일부_좀비가_인간_근처_매복_위치에서_나온다() {
		GameMap warehouse = MapLoader.loadResource("maps/warehouse.json");
		World w = new World(warehouse, new Random(7));
		w.spawn(1);
		w.setDifficulty(Difficulty.VERY_HARD);
		java.util.Set<String> zTiles = new java.util.HashSet<>();
		warehouse.zombieSpawns().forEach(t -> zTiles.add(t.x() + "," + t.y()));

		// 새로 생긴 좀비를 생긴 틱에 바로 본다(한 틱 이동량 0.2타일 미만이라 같은 타일에 있다).
		Human h = w.humans().iterator().next();
		int seen = 0;
		int ambush = 0;
		int spawned = 0;
		for (double t = 0; t <= Difficulty.VERY_HARD.firstWaveAt() + Rules.WAVE_SPAWN_SECONDS; t += Rules.DT) {
			w.step(t);
			for (Zombie z : w.zombies()) {
				if (z.id() <= seen) {
					continue;
				}
				spawned++;
				if (!zTiles.contains((int) Math.floor(z.x()) + "," + (int) Math.floor(z.y()))) {
					ambush++;
					// 매복 위치도 인간 바로 옆은 아니다(길로 8걸음 이상)
					assertThat(Math.hypot(z.x() - h.x(), z.y() - h.y())).isGreaterThan(5);
				}
			}
			seen = w.zombies().stream().mapToInt(Zombie::id).max().orElse(seen);
		}

		assertThat(spawned).isPositive();
		assertThat(ambush).isPositive().isLessThan(spawned);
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
	void 특수좀비는_정해진_웨이브부터_섞인다() {
		assertThat(ZombieType.pick(1, 1.0, 0.0)).isEqualTo(ZombieType.NORMAL);
		assertThat(ZombieType.pick(2, 1.0, 0.0)).isEqualTo(ZombieType.RUNNER);
		assertThat(ZombieType.pick(2, 1.0, 0.99)).isEqualTo(ZombieType.NORMAL);
		// 4웨이브부터 러너(0.15)·부머(0.08)·탱커(0.05) 순으로 확률 구간이 쌓인다
		assertThat(ZombieType.pick(4, 1.0, 0.16)).isIn(ZombieType.TANK, ZombieType.BOOMER);
		// 매우 어려움(배율 2)에서는 특수좀비 비율이 두 배
		assertThat(ZombieType.pick(4, 2.0, 0.5)).isNotEqualTo(ZombieType.NORMAL);
	}

	@Test
	void 셔터는_2분_30초에_열리고_마지막_웨이브가_2배로_나온다() {
		World w = new World(HALL, new Random(1));
		w.spawn(1);

		w.step(Rules.EXIT_OPEN_AT - Rules.DT);
		assertThat(w.isExitOpen()).isFalse();
		w.drainEvents();

		w.step(Rules.EXIT_OPEN_AT);
		List<GameEvent> events = w.drainEvents();
		assertThat(w.isExitOpen()).isTrue();
		assertThat(events).contains(GameEvent.exitOpened());
		GameEvent wave = events.stream().filter(e -> e.kind().equals("wave")).findFirst().orElseThrow();
		assertThat(wave.count()).isEqualTo(Rules.waveSize(wave.wave(), 1) * 2);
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
