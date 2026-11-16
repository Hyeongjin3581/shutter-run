package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

/** 드롭 아이템, 바리케이드, 소생, 특수좀비 능력(스피터·비명·돌격) */
class FeatureTest {

	/** 넓은 방(20×9). 인간 시작 (2,4) */
	private static final GameMap ROOM = MapLoader.parse(new MapLoader.MapFile("r", "room", 20, 9, List.of(
			"####################",
			"#.................Z#",
			"#..................#",
			"#..................#",
			"#S.................#",
			"#..................#",
			"#..................#",
			"#.................E#",
			"####################")));

	/**
	 * 가운데 벽에 통로가 하나(9,4)뿐인 방. 그 칸을 바리케이드로 막으면 좀비는 부수고 와야 한다.
	 */
	private static final GameMap GATE = MapLoader.parse(new MapLoader.MapFile("g", "gate", 20, 9, List.of(
			"####################",
			"#........#.......Z.#",
			"#........#.........#",
			"#........#.........#",
			"#S.................#",
			"#........#.........#",
			"#........#.........#",
			"#........#........E#",
			"####################")));

	/** 보호 시간이 지났고 첫 웨이브 전인 시각 */
	private static final double T = 3.5;

	// ---------------------------------------------------------------- 드롭·줍기

	@Test
	void 드롭_확률은_아이템마다_정해진_구간을_쓴다() {
		assertThat(ItemType.roll(0.0, 1)).isEqualTo(ItemType.SMG);
		assertThat(ItemType.roll(0.00499, 1)).isEqualTo(ItemType.SMG); // 0.5%
		assertThat(ItemType.roll(0.00501, 1)).isEqualTo(ItemType.RIFLE); // 다음 0.2%
		assertThat(ItemType.roll(0.00715, 1)).isEqualTo(ItemType.MINIGUN); // 0.03%
		assertThat(ItemType.roll(0.00735, 1)).isEqualTo(ItemType.BAZOOKA); // 0.02%
		assertThat(ItemType.roll(0.0076, 1)).isEqualTo(ItemType.MEDKIT); // 0.4%
		assertThat(ItemType.roll(0.0116, 1)).isEqualTo(ItemType.AMMO); // 0.1%
		assertThat(ItemType.roll(0.5, 1)).isNull(); // 나머지는 아무것도 떨어뜨리지 않음
		assertThat(ItemType.roll(0.0105, 2)).isEqualTo(ItemType.RIFLE); // 특수좀비(2배)는 구간이 두 배
		// 탄창보다 총이 훨씬 잘 떨어진다
		assertThat(ItemType.SMG.chance()).isGreaterThan(ItemType.AMMO.chance() * 4);
	}

	@Test
	void 총을_주우면_바로_들고_이미_있으면_탄을_채운다() {
		World w = new World(ROOM, new Random(1));
		Human h = w.spawn(1);
		w.placeItem(ItemType.RIFLE, h.x() + 0.3, h.y());

		w.step(T);
		assertThat(h.owns(Gun.RIFLE)).isTrue();
		assertThat(h.gun()).isEqualTo(Gun.RIFLE);
		assertThat(w.drainEvents()).contains(GameEvent.pickup(1, ItemType.RIFLE));
		assertThat(w.items()).isEmpty();

		h.reserve[Gun.RIFLE.ordinal()] = 3;
		w.placeItem(ItemType.RIFLE, h.x(), h.y());
		w.step(T + Rules.DT);
		assertThat(h.reserveAmmo()).isEqualTo(Gun.RIFLE.reserve());
	}

	@Test
	void 구급상자는_다쳤을_때만_줍는다() {
		World w = new World(ROOM, new Random(1));
		Human h = w.spawn(1);
		w.placeItem(ItemType.MEDKIT, h.x(), h.y());

		w.step(T);
		assertThat(w.items()).hasSize(1); // 체력이 가득해서 남겨 둔다

		h.hp = 1;
		w.step(T + Rules.DT);
		assertThat(h.hp()).isEqualTo(2);
		assertThat(w.items()).isEmpty();
	}

	@Test
	void 탄창은_가진_총의_예비_탄을_탄창_2개만큼_채운다() {
		World w = new World(ROOM, new Random(1));
		Human h = w.spawn(1);
		w.giveGun(1, Gun.SMG);
		h.reserve[Gun.SMG.ordinal()] = 0;
		w.placeItem(ItemType.AMMO, h.x(), h.y());

		w.step(T);
		assertThat(h.reserve[Gun.SMG.ordinal()]).isEqualTo(Gun.SMG.magazine() * 2);
	}

	@Test
	void 좀비를_쓰러뜨리면_가끔_아이템이_떨어진다() {
		World w = new World(ROOM, new Random(5));
		Human h = w.spawn(1);
		w.giveGun(1, Gun.RIFLE);
		w.setInput(1, 1, 0, 0, 0, true);
		int drops = 0;
		for (int i = 0; i < 4000; i++) {
			w.placeZombie(h.x() + 3, h.y(), 0);
			double t = T + i * Gun.RIFLE.interval() * 2;
			w.step(t);
			h.mag[Gun.RIFLE.ordinal()] = Gun.RIFLE.magazine(); // 탄 걱정 없이
			drops += w.items().size();
			w.items().clear();
			w.zombies().clear();
		}
		// 일반 좀비 드롭 확률 합 1.33% → 4000마리면 평균 53개
		assertThat(drops).isBetween(30, 80);
	}

	@Test
	void 권총만_가진_사람이_처치하면_탄창은_떨어지지_않는다() {
		World w = new World(ROOM, new Random(5));
		Human h = w.spawn(1);
		w.setInput(1, 1, 0, 0, 0, true);
		int drops = 0;
		for (int i = 0; i < 3000; i++) {
			Zombie z = w.placeZombie(h.x() + 3, h.y(), 0);
			z.hp = 1; // 권총 한 발에 쓰러지게
			w.step(T + i * Gun.PISTOL.interval() * 2);
			drops += w.items().size();
			assertThat(w.items()).noneMatch(it -> it.type() == ItemType.AMMO);
			w.items().clear();
			w.zombies().clear();
		}
		assertThat(drops).isPositive(); // 다른 아이템은 떨어진다
	}

	// ---------------------------------------------------------------- 바리케이드

	@Test
	void 바리케이드는_바라보는_칸에_서고_사람을_막지만_총알은_통과한다() {
		World w = new World(ROOM, new Random(1));
		Human h = w.spawn(1); // (1.5, 4.5)
		w.giveBarricades(1, 5);
		w.giveGun(1, Gun.RIFLE);
		w.setInput(1, 1, 0, 0, 0, false); // 오른쪽을 본다

		assertThat(w.placeBarricade(1)).isTrue();
		assertThat(w.terrain().isBarricade(2, 4)).isTrue();
		assertThat(h.barricades()).isEqualTo(4);
		assertThat(w.placeBarricade(1)).isFalse(); // 같은 칸에 또 세울 수 없다

		// 오른쪽으로 걸어가도 바리케이드에 막힌다
		w.setInput(1, 2, 1, 0, 0, false);
		for (int i = 0; i < 10; i++) {
			w.step(i * Rules.DT);
		}
		assertThat(h.x()).isLessThan(2 - Rules.PLAYER_RADIUS + 1e-3);

		// 바리케이드 너머 좀비를 쏠 수 있다
		Zombie z = w.placeZombie(5.5, 4.5, 0);
		w.setInput(1, 3, 0, 0, 0, true);
		w.step(T);
		assertThat(w.zombies()).doesNotContain(z);
	}

	@Test
	void 바리케이드는_사람이나_좀비가_있는_칸에는_세울_수_없다() {
		World w = new World(ROOM, new Random(1));
		Human h = w.spawn(1);
		w.giveBarricades(1, 5);
		w.setInput(1, 1, 0, 0, 0, false);
		w.placeZombie(2.5, 4.5, 0);

		assertThat(w.placeBarricade(1)).isFalse();
		assertThat(h.barricades()).isEqualTo(5);
	}

	@Test
	void 길이_완전히_막히면_좀비가_바리케이드를_부수고_온다() {
		World w = new World(GATE, new Random(1));
		Human h = w.spawn(1); // (1.5, 4.5)
		h.x = 8.5;
		w.giveBarricades(1, 1);
		w.setInput(1, 1, 0, 0, 0, false); // 오른쪽 = 통로 (9,4)
		assertThat(w.placeBarricade(1)).isTrue();
		h.x = 3.5;
		w.placeZombie(12.5, 4.5, 3.0);

		boolean broken = false;
		for (int i = 0; i < 20 * 15 && !broken; i++) {
			w.step(T + i * Rules.DT);
			broken = w.drainEvents().stream().anyMatch(e -> e.kind().equals("broken"));
		}
		assertThat(broken).isTrue();
		assertThat(w.terrain().isBarricade(9, 4)).isFalse();
	}

	@Test
	void 다른_길이_있으면_좀비는_바리케이드를_돌아간다() {
		World w = new World(ROOM, new Random(1));
		Human h = w.spawn(1);
		w.giveBarricades(1, 1);
		w.setInput(1, 1, 0, 0, 0, false);
		assertThat(w.placeBarricade(1)).isTrue(); // (2,4) — 위아래로 돌아갈 수 있다
		Zombie z = w.placeZombie(6.5, 4.5, 3.0);

		for (int i = 0; i < 60; i++) {
			w.step(T + i * Rules.DT);
			if (h.hp() < Rules.PLAYER_HP) {
				break;
			}
		}
		assertThat(h.hp()).isLessThan(Rules.PLAYER_HP); // 돌아와서 닿았다
		assertThat(w.terrain().isBarricade(2, 4)).isTrue();
		assertThat(w.terrain().barricadeHealth(4 * ROOM.width() + 2)).isEqualTo(1.0); // 때리지 않았다
		assertThat(z.hp()).isEqualTo(ZombieType.NORMAL.hp());
	}

	// ---------------------------------------------------------------- 소생

	private static void knockDown(World w, Human h, double time) {
		h.hp = 1;
		Zombie z = w.placeZombie(h.x(), h.y(), 0);
		w.step(time);
		w.zombies().remove(z);
		assertThat(h.isDead()).isTrue();
	}

	@Test
	void 쓰러진_동료_곁에_5초_있으면_살아난다() {
		World w = new World(ROOM, new Random(1));
		Human a = w.spawn(1);
		Human b = w.spawn(2);
		b.x = 10.5;
		b.y = 4.5;
		w.giveGun(1, Gun.SMG);
		knockDown(w, a, T);
		assertThat(a.owns(Gun.SMG)).isFalse(); // 쓰러지면 주운 총을 잃는다
		w.drainEvents();

		b.x = a.x() + 1.0; // 곁에 선다
		b.y = a.y();
		int ticks = 0;
		while (a.isDead() && ticks < 200) {
			w.step(T + ++ticks * Rules.DT);
		}
		assertThat(a.isDead()).isFalse();
		assertThat(ticks).isEqualTo((int) Math.round(Rules.REVIVE_SECONDS * Rules.TICK_RATE));
		assertThat(a.hp()).isEqualTo(Rules.REVIVE_HP);
		assertThat(a.gun()).isEqualTo(Gun.PISTOL);
		assertThat(w.drainEvents()).contains(GameEvent.revived(1, 2));
	}

	@Test
	void 소생_중에_자리를_비우면_처음부터_다시_해야_한다() {
		World w = new World(ROOM, new Random(1));
		Human a = w.spawn(1);
		Human b = w.spawn(2);
		b.x = 10.5;
		knockDown(w, a, T);

		b.x = a.x() + 1.0;
		b.y = a.y();
		for (int i = 1; i <= 60; i++) { // 3초
			w.step(T + i * Rules.DT);
		}
		assertThat(a.reviveProgress()).isGreaterThan(2.9);
		b.x = a.x() + 5; // 떠남
		w.step(T + 61 * Rules.DT);
		assertThat(a.reviveProgress()).isZero();
		assertThat(a.isDead()).isTrue();
	}

	// ---------------------------------------------------------------- 바리케이드 부수기·바주카포

	@Test
	void 바리케이드를_겨누고_쏘면_총마다_정해진_발수에_부서진다() {
		World w = new World(ROOM, new Random(1));
		Human h = w.spawn(1); // (1.5, 4.5)
		w.giveBarricades(1, 1);
		w.setInput(1, 1, 0, 0, 0, false);
		assertThat(w.placeBarricade(1)).isTrue(); // (2,4)
		w.giveGun(1, Gun.SMG);
		h.mag[Gun.SMG.ordinal()] = 100; // 탄창 걱정 없이

		int shots = 0;
		double t = T;
		for (long seq = 2; w.terrain().isBarricade(2, 4) && shots < 30; seq++) {
			w.setInput(1, seq, 0, 0, 0, true, Double.NaN, 1.0); // 조준점 = 바리케이드 칸 (2.5, 4.5)
			w.step(t);
			shots += (int) w.drainEvents().stream().filter(e -> e.kind().equals("shot")).count();
			t += Gun.SMG.interval();
		}
		assertThat(shots).isEqualTo(Gun.SMG.barricadeShots()); // 15발
	}

	@Test
	void 바리케이드_너머를_겨누면_총알은_통과하고_바리케이드는_멀쩡하다() {
		World w = new World(ROOM, new Random(1));
		Human h = w.spawn(1);
		w.giveBarricades(1, 1);
		w.setInput(1, 1, 0, 0, 0, false);
		assertThat(w.placeBarricade(1)).isTrue();
		w.giveGun(1, Gun.RIFLE);
		Zombie z = w.placeZombie(6.5, 4.5, 0);

		w.setInput(1, 2, 0, 0, 0, true, Double.NaN, 5.0); // 조준점 = 좀비
		w.step(T);

		assertThat(w.zombies()).doesNotContain(z);
		assertThat(w.terrain().barricadeHealth(4 * ROOM.width() + 2)).isEqualTo(1.0);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP);
	}

	@Test
	void 바주카포는_맞은_곳_6x6_안의_좀비를_모두_맞힌다() {
		World w = new World(ROOM, new Random(1));
		w.spawn(1); // (1.5, 4.5)
		w.giveGun(1, Gun.BAZOOKA);
		Zombie first = w.placeZombie(8.5, 4.5, 0); // 오른쪽으로 쏘면 이 좀비에서 터진다(터진 곳 y = 4.5)
		Zombie inside = w.placeZombie(9.5, 6.0, 0); // 맞은 곳에서 가로 약 1.4, 세로 1.5 → 범위 안
		Zombie far = w.placeZombie(9.0, 7.3, 0); // 세로 2.8 → 6×6(±3) 안
		Zombie tank = w.placeZombie(7.0, 3.0, 0, ZombieType.TANK); // 범위 안이지만 체력 24
		Zombie outside = w.placeZombie(9.0, 1.2, 0); // 세로 3.3 → 범위 밖

		w.setInput(1, 1, 0, 0, 0, true);
		w.step(T);

		assertThat(Gun.BAZOOKA.magazine()).isEqualTo(3);
		assertThat(Gun.BAZOOKA.blastHalf()).isEqualTo(3.0);
		assertThat(w.zombies()).doesNotContain(first, inside, far).contains(tank, outside);
		assertThat(tank.hp()).isEqualTo(ZombieType.TANK.hp() - Gun.BAZOOKA.damage());
		assertThat(outside.hp()).isEqualTo(ZombieType.NORMAL.hp());
		assertThat(w.drainEvents()).anyMatch(e -> e.kind().equals("blast"));
	}

	@Test
	void 탄은_퍼지지_않고_사거리는_기관단총_미니건_소총_순이다() {
		for (Gun g : Gun.values()) {
			assertThat(g.spread()).isZero();
		}
		assertThat(Gun.SMG.range()).isGreaterThan(Gun.PISTOL.range());
		assertThat(Gun.MINIGUN.range()).isGreaterThan(Gun.SMG.range());
		assertThat(Gun.RIFLE.range()).isGreaterThan(Gun.MINIGUN.range());
		assertThat(Gun.BAZOOKA.magazine() + Gun.BAZOOKA.reserve()).isEqualTo(16);
		assertThat(Gun.BAZOOKA.interval()).isGreaterThan(Gun.RIFLE.interval());
	}

	// ---------------------------------------------------------------- 사격 판정 지연 보정

	/**
	 * 좀비가 조준선(y=4.5) 위에 onLineTicks 동안 있다가 옆(y=6.5)으로 비켜 offLineTicks 동안 있은 뒤,
	 * 쏜 사람이 viewAgo초 전 화면을 보며 오른쪽으로 쏜다. 맞았으면 true
	 */
	private static boolean shootAfterDodge(int onLineTicks, int offLineTicks, double viewAgo) {
		World w = new World(ROOM, new Random(1));
		w.spawn(1); // (1.5, 4.5)
		w.giveGun(1, Gun.RIFLE);
		Zombie z = w.placeZombie(6.5, 4.5, 0);
		double t = T;
		for (int i = 0; i < onLineTicks; i++, t += Rules.DT) {
			w.step(t);
		}
		z.y = 6.5; // 비킴
		for (int i = 0; i < offLineTicks; i++, t += Rules.DT) {
			w.step(t);
		}
		w.setInput(1, 1, 0, 0, 0, true, Double.isNaN(viewAgo) ? Double.NaN : t - viewAgo);
		w.step(t);
		return w.drainEvents().stream().anyMatch(e -> e.kind().equals("shot") && e.zombie() != null);
	}

	@Test
	void 쏜_사람이_보던_시각의_좀비_위치로_명중을_판정한다() {
		// 0.16초 전 화면에서는 좀비가 조준선 위에 있었다(비키기 전 두 프레임 사이) → 맞는다(지금은 비켜 있어도)
		assertThat(shootAfterDodge(10, 2, 0.16)).isTrue();
		// 보던 시각을 모르면 지금 위치로 판정 → 빗나간다
		assertThat(shootAfterDodge(10, 2, Double.NaN)).isFalse();
		// 지금 화면(0초 전)에서도 비켜 있으면 빗나간다
		assertThat(shootAfterDodge(10, 2, 0)).isFalse();
	}

	@Test
	void 너무_먼_과거로는_되돌리지_않는다() {
		// 1초 전 화면을 봤다고 해도 0.4초 전까지만 되돌린다. 좀비는 0.6초 전부터 비켜 있었으므로 빗나간다
		assertThat(shootAfterDodge(20, 12, 1.0)).isFalse();
	}

	// ---------------------------------------------------------------- 특수좀비

	@Test
	void 스피터는_멈춰서_침을_뱉고_맞으면_체력이_준다() {
		World w = new World(ROOM, new Random(1));
		Human h = w.spawn(1); // (1.5, 4.5)
		Zombie s = w.placeZombie(6.5, 4.5, 2.0, ZombieType.SPITTER); // 5타일 앞

		w.step(T);
		assertThat(w.spits()).hasSize(1);
		assertThat(s.x()).isEqualTo(6.5); // 침을 뱉는 동안은 걷지 않는다
		for (int i = 1; i <= 20 && h.hp() == Rules.PLAYER_HP; i++) {
			w.step(T + i * Rules.DT);
		}
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - 1);
		assertThat(w.spits()).isEmpty();
	}

	@Test
	void 침은_바리케이드에_막힌다() {
		World w = new World(ROOM, new Random(1));
		Human h = w.spawn(1);
		w.giveBarricades(1, 1);
		w.setInput(1, 1, 0, 0, 0, false);
		assertThat(w.placeBarricade(1)).isTrue();
		w.placeZombie(6.5, 4.5, 0, ZombieType.SPITTER);

		for (int i = 0; i < 40; i++) {
			w.step(T + i * Rules.DT);
		}
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP);
	}

	@Test
	void 비명_좀비는_주변_좀비를_빠르게_만든다() {
		World w = new World(ROOM, new Random(1));
		w.spawn(1);
		w.placeZombie(8.5, 2.5, 0, ZombieType.SCREAMER);
		Zombie near = w.placeZombie(10.5, 2.5, 1.0);
		Zombie far = w.placeZombie(18.5, 7.5, 1.0); // 비명 반경(7) 밖

		w.step(T);
		assertThat(w.drainEvents()).anyMatch(e -> e.kind().equals("scream"));
		assertThat(near.flags(T) & 1).isEqualTo(1);
		assertThat(far.flags(T) & 1).isZero();
	}

	@Test
	void 돌격_좀비는_움츠렸다가_돌진하고_맞으면_2칸을_잃는다() {
		World w = new World(ROOM, new Random(1));
		Human h = w.spawn(1); // (1.5, 4.5)
		Zombie c = w.placeZombie(6.5, 4.5, 1.0, ZombieType.CHARGER);

		w.step(T);
		assertThat(c.flags(T) & 2).isEqualTo(2); // 움츠림
		double t = T;
		for (int i = 1; i <= 30 && h.hp() == Rules.PLAYER_HP; i++) {
			t = T + i * Rules.DT;
			w.step(t);
		}
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - World.CHARGE_DAMAGE);
		assertThat(t - T).isGreaterThanOrEqualTo(World.CHARGE_WINDUP); // 움츠리는 동안 피할 시간이 있다
	}
}
