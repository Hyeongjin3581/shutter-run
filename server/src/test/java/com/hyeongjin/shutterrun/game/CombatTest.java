package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;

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
	@CsvSource({ "PISTOL, 3", "SMG, 2", "RIFLE, 1" })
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

		assertThat(w.drainEvents()).contains(GameEvent.killed(1, z.id()));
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
