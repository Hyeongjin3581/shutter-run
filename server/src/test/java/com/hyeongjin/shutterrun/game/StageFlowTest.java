package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 한 판의 흐름(규칙서 docs/stage-spec.md 1·3장): 웨이브 → 150초에 탈출 셔터 → 탈출 러시 → 탈출 */
class StageFlowTest {

	/** 긴 복도. E는 오른쪽 끝 (18,2) */
	private static final GameMap HALL = MapLoader.parse(new MapLoader.MapFile("t", "hall", 20, 5, List.of(
			"####################",
			"#.................Z#",
			"#S................E#",
			"#..................#",
			"####################")));

	private static void sturdy(Human h) {
		h.hp = 1_000_000;
		h.hurtUntil = 1e9;
		h.safeUntil = 1e9;
	}

	@Test
	void 규칙서_v3의_시간_값() {
		assertThat(Rules.ROUND_SECONDS).isEqualTo(240);
		assertThat(Rules.EXIT_OPEN_AT).isEqualTo(150.0);
		assertThat(Rules.PLAYER_HP).isEqualTo(100);
		assertThat(Rules.ZOMBIE_DAMAGE).isEqualTo(33);
		assertThat(Rules.REVIVE_HP).isEqualTo(40);
		assertThat(Rules.MEDKIT_HEAL).isEqualTo(50);
		assertThat(Rules.BOMB_DAMAGE).isEqualTo(5);
		assertThat(Rules.BOMB_PUSH).isEqualTo(0.8);
		assertThat(World.SPIT_COOLDOWN).isEqualTo(3.5);
		assertThat(World.GUARD_EVERY).isEqualTo(12.0);
		assertThat(World.GUARD_SECONDS).isEqualTo(3.0);
		assertThat(World.TANK_GUARD_FACTOR).isEqualTo(0.6);
	}

	@ParameterizedTest(name = "{0}: 첫 웨이브 시각과 크기")
	@CsvSource({ "NORMAL, 5.0, 20.0, 3", "HARD, 4.0, 15.0, 4", "VERY_HARD, 3.0, 12.0, 5" })
	void 난이도마다_첫_웨이브_시각과_간격과_크기가_다르다(Difficulty d, double first, double interval, int perWave) {
		assertThat(d.firstWaveAt()).isEqualTo(first);
		assertThat(d.waveInterval()).isEqualTo(interval);
		assertThat(d.perWave()).isEqualTo(perWave);
		assertThat(Rules.waveSize(1, d.perWave(), 1)).isEqualTo(perWave);
		assertThat(Rules.waveSize(3, d.perWave(), 1)).isEqualTo(perWave * 3);
		assertThat(Rules.waveSize(3, d.perWave(), 4)).isEqualTo(perWave * 3 * 4); // 멀티 = 싱글 × 인원

		World w = new World(HALL, new Random(1));
		w.spawn(1);
		w.setDifficulty(d);

		w.step(d.firstWaveAt() - Rules.DT);
		assertThat(w.drainEvents()).noneMatch(e -> e.kind().equals("wave"));

		w.step(d.firstWaveAt());
		GameEvent wave = w.drainEvents().stream().filter(e -> e.kind().equals("wave")).findFirst().orElseThrow();
		assertThat(wave.wave()).isEqualTo(1);
		assertThat(wave.count()).isEqualTo(perWave); // 혼자: 1웨이브 = 증가량 × 1
	}

	@ParameterizedTest(name = "{0}: 일반 {1}마리마다 특수좀비 1마리, 일반의 절반쯤은 원피스")
	@CsvSource({ "NORMAL, 6", "HARD, 5", "VERY_HARD, 4" })
	void 특수좀비는_2웨이브부터_난이도별_비율로_섞이고_일반_자리의_절반쯤은_원피스다(Difficulty d, int every) {
		assertThat(d.specialEvery()).isEqualTo(every);
		GameMap warehouse = MapLoader.loadResource("maps/warehouse.json");
		World w = new World(warehouse, new Random(3));
		sturdy(w.spawn(1));
		sturdy(w.spawn(2));
		w.setDifficulty(d);

		int lastId = 0;
		int fromSecond = 0; // 2웨이브부터 나온 좀비 수
		int specials = 0;
		int plain = 0;
		int onepiece = 0;
		for (double t = 0; t < Rules.EXIT_OPEN_AT - 1; t += Rules.DT) {
			w.step(t);
			for (Zombie z : w.zombies()) {
				if (z.id() <= lastId) {
					continue;
				}
				lastId = z.id();
				ZombieType type = z.type();
				if (w.wave() >= 2) {
					fromSecond++;
				}
				if (type.plain()) {
					plain++;
					onepiece += type == ZombieType.ONEPIECE ? 1 : 0;
				} else {
					specials++;
					assertThat(w.wave()).isGreaterThanOrEqualTo(type.firstWave()); // 아직 나올 때가 아닌 종류는 없다
				}
				z.dead = true; // 바로 치워 상한(전체·탱커·돌격)에 걸리지 않게
			}
		}
		assertThat(fromSecond).isGreaterThan(100);
		assertThat(specials).isEqualTo(fromSecond / (every + 1));
		assertThat((double) onepiece / plain).isBetween(0.4, 0.6);
	}

	@Test
	void 새로_나오는_좀비는_웨이브가_오를수록_빠르고_종류별_배수가_곱해진다() {
		GameMap warehouse = MapLoader.loadResource("maps/warehouse.json");
		World w = new World(warehouse, new Random(5));
		sturdy(w.spawn(1));
		w.setDifficulty(Difficulty.HARD);

		int lastId = 0;
		int checked = 0;
		for (double t = 0; t < 100; t += Rules.DT) {
			w.step(t);
			for (Zombie z : w.zombies()) {
				if (z.id() <= lastId) {
					continue;
				}
				lastId = z.id();
				double expected = (Rules.zombieSpeed(w.wave()) + 0.1) * z.type().speedFactor();
				assertThat(z.speed).isCloseTo(expected, org.assertj.core.data.Offset.offset(1e-9));
				checked++;
				z.dead = true;
			}
		}
		assertThat(checked).isGreaterThan(50);
	}

	@Test
	void 셔터는_2분_30초에_열리고_그_뒤로는_좀비가_점점_많이_나온다() {
		GameMap warehouse = MapLoader.loadResource("maps/warehouse.json");
		World w = new World(warehouse, new Random(3));
		sturdy(w.spawn(1));

		w.step(Rules.EXIT_OPEN_AT - Rules.DT);
		assertThat(w.isExitOpen()).isFalse();
		w.drainEvents();

		w.step(Rules.EXIT_OPEN_AT);
		assertThat(w.isExitOpen()).isTrue();
		assertThat(w.drainEvents()).contains(GameEvent.exitOpened(w.exitIndex()));
		w.zombies().clear();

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
		w.zombies().clear();

		w.step(Rules.EXIT_OPEN_AT);
		w.step(Rules.EXIT_OPEN_AT + Rules.DT);

		assertThat(h.isEscaped()).isTrue();
		assertThat(h.isTargetable()).isFalse();
		assertThat(w.targetableHumanCount()).isZero();
		assertThat(w.drainEvents()).contains(GameEvent.escaped(1));

		// 탈출한 뒤에는 좀비가 겹쳐도 다치지 않고 움직이지도 않는다
		int hp = h.hp();
		double x = h.x();
		w.zombies().clear();
		w.placeZombie(h.x(), h.y(), 0);
		w.setInput(1, 2, -1, 0, 0, false);
		for (int i = 2; i < 30; i++) {
			w.step(Rules.EXIT_OPEN_AT + i * Rules.DT);
		}
		assertThat(h.hp()).isEqualTo(hp);
		assertThat(h.x()).isEqualTo(x);
	}
}
