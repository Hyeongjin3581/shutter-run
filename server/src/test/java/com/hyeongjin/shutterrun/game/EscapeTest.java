package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

/** 좀비탈출 모드(규칙서 docs/escape-spec.md): 죽지 않는 러너, 고른 총, 철문, 처음부터 열린 탈출구 */
class EscapeTest {

	/** 긴 복도. 가운데(x = 12)에 철문, 그 앞 3칸(x = 9~11)이 발판, 오른쪽 끝이 탈출구 */
	private static final List<String> ROWS = List.of(
			"########################",
			"#S.Z.......#...........#",
			"#S.Z..................E#",
			"#S.Z.......#...........#",
			"########################");

	private static final GameMap HALL = MapLoader.parse(new MapLoader.MapFile("e", "hall", "", 24, 5, ROWS, null,
			"escape", List.of(new GameMap.Gate(11, 2, 1, 1, 8, 1, 3, 3, 5.0))));

	private static World world() {
		World w = new World(HALL, new Random(7));
		w.spawn(1);
		return w;
	}

	private static void run(World w, double from, double to) {
		for (double t = from; t < to - 1e-9; t += Rules.DT) {
			w.step(t);
		}
	}

	@Test
	void 좀비탈출_맵_두_개는_맵_규칙을_지키고_철문이_있다() {
		GameMap mine = MapLoader.loadResource("maps/mine.json");
		GameMap harbor = MapLoader.loadResource("maps/harbor.json");
		assertThat(mine.isEscape()).isTrue();
		assertThat(harbor.isEscape()).isTrue();
		assertThat(mine.gates()).hasSize(17); // 시작 철창 네 면 + 장치 13
		assertThat(mine.gates().get(0).kind()).isEqualTo("start"); // 시작 철창
		assertThat(mine.zones()).extracting(GameMap.Zone::kind).contains("mud", "steam", "wire", "trap", "boost", "tele", "ammo", "rail");
		assertThat(harbor.zones()).extracting(GameMap.Zone::kind).contains("heal", "gas", "ammo");
		assertThat(mine.roundSeconds()).isEqualTo(360);
		assertThat(mine.gates()).extracting(GameMap.Gate::kind).contains("hold", "shut", "collapse", "break", "ladder", "cycle");
		assertThat(mine.hasRoofs()).isTrue();
		assertThat(harbor.gates()).hasSize(15);
		assertThat(mine.exitZones()).hasSize(1);
		assertThat(harbor.exitZones()).hasSize(1);
		assertThat(MapLoader.loadResource("maps/flat-warehouse.json").isEscape()).isFalse();
	}

	@Test
	void 철문_칸이_바닥이_아니거나_모드가_틀리면_거절한다() {
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("e", "hall", "", 24, 5, ROWS, null, "escape",
				List.of(new GameMap.Gate(11, 1, 1, 1, 8, 1, 3, 3, 5.0)))))
				.isInstanceOf(MapLoader.InvalidMapException.class);
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("e", "hall", "", 24, 5, ROWS, null, "race",
				List.of()))).isInstanceOf(MapLoader.InvalidMapException.class);
	}

	@Test
	void 좀비는_먼저_달아날_시간이_지난_뒤에_러너만_풀려난다() {
		World w = world();
		run(w, 0, Rules.ESCAPE_HEAD_START - 0.1);
		assertThat(w.zombies()).isEmpty();
		w.teleport(1, 20.5, 2.5 - 1); // 화면 안이어도 시작 지점 쪽에서 나온다
		run(w, Rules.ESCAPE_HEAD_START - 0.1, Rules.ESCAPE_HEAD_START + 1);
		assertThat(w.zombies()).hasSize(Rules.ESCAPE_BASE_ZOMBIES + Rules.ESCAPE_ZOMBIES_PER_HUMAN);
		assertThat(w.zombies()).allMatch(z -> z.type() == ZombieType.RUNNER);
		assertThat(w.wave()).isZero();
	}

	@Test
	void 시간이_지나면_좀비가_인원_수만큼씩_늘어난다() {
		World w = world();
		int first = w.escapeZombieTarget(Rules.ESCAPE_HEAD_START);
		assertThat(w.escapeZombieTarget(Rules.ESCAPE_HEAD_START + Rules.ESCAPE_REINFORCE_EVERY + 0.1)).isEqualTo(first + 1);
		assertThat(w.escapeZombieTarget(10_000)).isEqualTo(Rules.ESCAPE_MAX_ZOMBIES);
	}

	@Test
	void 좀비는_맞아도_죽지_않고_밀려나기만_한다() {
		World w = world();
		w.setEscapeZombies(false);
		w.teleport(1, 3.5, 2.5);
		Zombie z = w.placeZombie(7.5, 2.5, 0, ZombieType.RUNNER);
		int hp = z.hp();
		for (int i = 0; i < 100; i++) {
			w.setInput(1, i, 0, 0, 0, true);
			w.step(20 + i * Rules.DT);
		}
		assertThat(w.zombies()).contains(z);
		assertThat(z.hp()).isEqualTo(hp);
		assertThat(z.x()).isGreaterThan(8.5); // 기관단총 넉백으로 밀려났다
		assertThat(w.drainEvents()).noneMatch(e -> e.kind().equals("killed"));
	}

	@Test
	void 총은_기관단총_하나뿐이고_이동_속도는_115퍼센트() {
		World w = world();
		w.setEscapeZombies(false);
		Human h = w.human(1);
		assertThat(h.gun()).isEqualTo(Gun.E_SMG);
		assertThat(h.owns(Gun.PISTOL)).isFalse();
		w.setKit(1, Gun.RIFLE); // 다른 모드의 총은 받지 않는다
		assertThat(h.gun()).isEqualTo(Gun.E_SMG);
		w.teleport(1, 1.5, 1.5);
		for (int i = 0; i < 20; i++) {
			w.setInput(1, 1000L + i, 1, 0, 0, false);
			w.step(1 + i * Rules.DT);
		}
		assertThat(h.x() - 1.5).isCloseTo(Rules.PLAYER_SPEED * 1.15, org.assertj.core.data.Offset.offset(0.01));
		// 탈출 모드의 총은 기관단총뿐이다(마샬·권총·미니건은 없앴다)
		assertThat(java.util.Arrays.stream(Gun.values()).filter(Gun::escape)).containsExactly(Gun.E_SMG);
		assertThat(Gun.parse("E_MARSHAL")).isNull();
		assertThat(Gun.parse("E_PISTOL")).isNull();
		assertThat(Gun.parse("E_MINIGUN")).isNull();
	}

	@Test
	void 철문은_발판을_밟고_버틴_뒤에_열린다() {
		World w = world();
		w.setEscapeZombies(false);
		assertThat(w.terrain().isWall(11, 2)).isTrue();
		w.teleport(1, 6.5, 2.5);
		run(w, 0, 2);
		assertThat(w.gateState(0)).isEqualTo(World.GATE_CLOSED);
		w.teleport(1, 9.5, 2.5);
		w.step(2);
		assertThat(w.gateState(0)).isEqualTo(World.GATE_COUNTING);
		assertThat(w.drainEvents()).anyMatch(e -> e.kind().equals("gate") && e.sec() == 5.0 && "hold".equals(e.type()));
		// 닫힌 동안은 밀어도 못 지나간다
		for (int i = 0; i < 40; i++) {
			w.setInput(1, i, 1, 0, 0, false);
			w.step(2.05 + i * Rules.DT);
		}
		assertThat(w.human(1).x()).isLessThan(11);
		assertThat(w.gateRemaining(0, 4.0)).isCloseTo(3.0, org.assertj.core.data.Offset.offset(0.01));
		run(w, 4.05, 7.1);
		assertThat(w.gateState(0)).isEqualTo(World.GATE_OPEN);
		assertThat(w.terrain().isWall(11, 2)).isFalse();
		assertThat(w.drainEvents()).anyMatch(e -> e.kind().equals("gateOpen"));
		w.clear(); // 새 판에서는 다시 닫힌다
		assertThat(w.terrain().isWall(11, 2)).isTrue();
		assertThat(w.gateState(0)).isEqualTo(World.GATE_CLOSED);
	}

	@Test
	void 탈출구는_처음부터_열려_있고_세_번_맞으면_쓰러진다() {
		World w = world();
		w.setEscapeZombies(false);
		assertThat(w.isExitOpen()).isTrue();
		w.teleport(1, 22.5, 2.5);
		w.step(1);
		assertThat(w.human(1).isEscaped()).isTrue();

		World w2 = world();
		w2.setEscapeZombies(false);
		w2.teleport(1, 15.5, 2.5);
		w2.placeZombie(15.6, 2.5, 0, ZombieType.RUNNER);
		w2.step(10);
		assertThat(w2.human(1).hp()).isEqualTo(Rules.PLAYER_HP - Rules.ESCAPE_ZOMBIE_DAMAGE);
		run(w2, 10.05, 12.2);
		assertThat(w2.human(1).isDead()).isTrue();
		assertThat(w2.human(1).gun()).isEqualTo(Gun.E_SMG); // 쓰러져도 고른 총은 그대로
	}

	/** 발판(8~10, 1~3) 위에서 상호작용 키를 누른 채(use) 또는 놓은 채 seconds초 흐른다 */
	private static double hold(World w, double from, double seconds, boolean use, long[] seq) {
		double t = from;
		for (int i = 0; i < Math.round(seconds / Rules.DT); i++) {
			w.setInput(1, seq[0]++, 0, 0, 0, false, Double.NaN, Double.NaN, use);
			w.step(t);
			t += Rules.DT;
		}
		return t;
	}

	@Test
	void 꾹_누르는_장치는_누르는_동안만_진행되고_손을_놓으면_종류대로_유지_되감김_초기화된다() {
		double[] afterRelease = new double[3];
		String[] kinds = { "crank", "winch", "latch" };
		for (int k = 0; k < 3; k++) {
			GameMap map = MapLoader.parse(new MapLoader.MapFile("e", "hall", "", 24, 5, ROWS, null, "escape",
					List.of(new GameMap.Gate(11, 2, 1, 1, 8, 1, 3, 3, 4.0, kinds[k]))));
			World w = new World(map, new Random(7));
			w.setEscapeZombies(false);
			w.setJumpEnabled(false);
			w.spawn(1);
			long[] seq = { 1 };
			w.teleport(1, 9.5, 2.5);
			assertThat(w.terrain().isWall(11, 2)).isTrue(); // 닫힌 채로 시작한다
			double t = hold(w, 0, 3.0, false, seq); // 발판에 서 있기만 해서는 열리지 않는다
			assertThat(w.gateProgress(0)).isZero();
			assertThat(w.gateState(0)).isEqualTo(World.GATE_CLOSED);
			t = hold(w, t, 2.0, true, seq); // 2초 누른다(절반)
			assertThat(w.gateProgress(0)).isCloseTo(0.5, org.assertj.core.data.Offset.offset(0.02));
			assertThat(w.gateState(0)).isEqualTo(World.GATE_COUNTING);
			assertThat(w.gateCode(0, t)).isEqualTo(202);
			assertThat(w.drainEvents()).anyMatch(e -> e.kind().equals("gate") && kinds[0].length() > 0);
			t = hold(w, t, 1.0, false, seq); // 1초 놓는다
			afterRelease[k] = w.gateProgress(0);
			assertThat(w.gateState(0)).isEqualTo(World.GATE_CLOSED);
			assertThat(w.terrain().isWall(11, 2)).isTrue();
			t = hold(w, t, 4.05, true, seq); // 다시 끝까지 누른다
			assertThat(w.gateState(0)).isEqualTo(World.GATE_OPEN);
			assertThat(w.terrain().isWall(11, 2)).isFalse();
			assertThat(w.drainEvents()).anyMatch(e -> e.kind().equals("gateOpen"));
			hold(w, t, 1.0, false, seq); // 열린 뒤에는 손을 놓아도 열려 있다
			assertThat(w.terrain().isWall(11, 2)).isFalse();
		}
		assertThat(afterRelease[0]).isCloseTo(0.5, org.assertj.core.data.Offset.offset(0.02)); // 유지
		assertThat(afterRelease[1]).isCloseTo(0.375, org.assertj.core.data.Offset.offset(0.02)); // 절반 속도로 되감김
		assertThat(afterRelease[2]).isZero(); // 초기화
	}

	@Test
	void 꾹_누르는_장치는_발판_밖에서는_눌러도_소용없고_쓰러지면_멈춘다() {
		GameMap map = MapLoader.parse(new MapLoader.MapFile("e", "hall", "", 24, 5, ROWS, null, "escape",
				List.of(new GameMap.Gate(11, 2, 1, 1, 8, 1, 3, 3, 4.0, "crank"))));
		World w = new World(map, new Random(7));
		w.setEscapeZombies(false);
		w.setJumpEnabled(false);
		w.spawn(1);
		long[] seq = { 1 };
		w.teleport(1, 5.5, 2.5); // 발판 밖
		double t = hold(w, 0, 2.0, true, seq);
		assertThat(w.gateProgress(0)).isZero();
		w.teleport(1, 9.5, 2.5);
		t = hold(w, t, 1.0, true, seq);
		double before = w.gateProgress(0);
		assertThat(before).isGreaterThan(0.2);
		w.human(1).hp = 0; // 쓰러졌다: 손을 놓은 것과 같다
		hold(w, t, 1.0, true, seq);
		assertThat(w.gateProgress(0)).isEqualTo(before);
	}

	@Test
	void 셔터는_발판을_밟으면_닫혔다가_다시_열리고_좀비를_막는다() {
		GameMap map = MapLoader.parse(new MapLoader.MapFile("e", "hall", "", 24, 5, ROWS, null, "escape",
				List.of(new GameMap.Gate(11, 2, 1, 1, 13, 1, 2, 3, 4.0, "shut"))));
		World w = new World(map, new Random(7));
		w.setEscapeZombies(false);
		w.spawn(1);
		assertThat(w.terrain().isWall(11, 2)).isFalse(); // 열린 채로 시작한다
		assertThat(w.gateCode(0, 0)).isZero();
		Zombie z = w.placeZombie(8.5, 2.5, 3.0, ZombieType.RUNNER);
		w.teleport(1, 13.5, 2.5);
		w.step(5);
		assertThat(w.terrain().isWall(11, 2)).isTrue();
		assertThat(w.gateCode(0, 5)).isEqualTo(204);
		assertThat(w.drainEvents()).anyMatch(e -> e.kind().equals("gate") && "shut".equals(e.type()));
		run(w, 5.05, 8.5);
		assertThat(z.x()).isLessThan(11); // 셔터 앞에서 막혔다
		assertThat(w.human(1).hp()).isEqualTo(Rules.PLAYER_HP);
		run(w, 8.5, 9.2);
		assertThat(w.terrain().isWall(11, 2)).isFalse();
		assertThat(w.gateState(0)).isEqualTo(World.GATE_OPEN);
		w.teleport(1, 14.5, 2.5); // 다시 밟아도 한 번뿐이다
		w.step(9.2);
		assertThat(w.terrain().isWall(11, 2)).isFalse();
	}

	@Test
	void 다리는_발판을_밟고_나면_무너져_끝까지_막히고_사람이_서_있으면_기다린다() {
		GameMap map = MapLoader.parse(new MapLoader.MapFile("e", "hall", "", 24, 5, ROWS, null, "escape",
				List.of(new GameMap.Gate(11, 2, 1, 1, 13, 1, 2, 3, 2.0, "collapse"))));
		World w = new World(map, new Random(7));
		w.setEscapeZombies(false);
		w.spawn(1);
		w.spawn(2);
		w.teleport(1, 13.5, 2.5);
		w.teleport(2, 11.5, 2.5); // 다리 위에 서 있는 동료
		w.step(5);
		assertThat(w.gateCode(0, 5)).isEqualTo(302); // 지나갈 수 있지만 2초 뒤 무너진다
		assertThat(w.terrain().isWall(11, 2)).isFalse();
		run(w, 5.05, 8);
		assertThat(w.terrain().isWall(11, 2)).isFalse(); // 사람이 서 있어서 기다린다
		w.teleport(2, 15.5, 2.5);
		w.step(8);
		assertThat(w.terrain().isWall(11, 2)).isTrue();
		assertThat(w.gateState(0)).isEqualTo(World.GATE_FALLEN);
		assertThat(w.gateCode(0, 100)).isEqualTo(200);
		assertThat(w.drainEvents()).anyMatch(e -> e.kind().equals("gateOpen") && "collapse".equals(e.type()));
	}

	@Test
	void 여닫이_문은_박자에_맞춰_열렸다_닫혔다_하고_사다리_장치는_사다리_칸에만_놓는다() {
		GameMap map = MapLoader.parse(new MapLoader.MapFile("e", "hall", "", 24, 5, ROWS, null, "escape",
				List.of(new GameMap.Gate(11, 2, 1, 1, 11, 2, 1, 1, 2.0, "cycle"))));
		World w = new World(map, new Random(7));
		w.setEscapeZombies(false);
		w.spawn(1);
		w.step(0.5);
		assertThat(w.terrain().isWall(11, 2)).isFalse();
		w.step(2.5);
		assertThat(w.terrain().isWall(11, 2)).isTrue();
		assertThat(w.gateCode(0, 2.5)).isEqualTo(200);
		w.step(4.5);
		assertThat(w.terrain().isWall(11, 2)).isFalse();
		w.teleport(1, 11.5, 2.5); // 문 칸에 서 있으면 닫히지 않는다
		w.step(6.5);
		assertThat(w.terrain().isWall(11, 2)).isFalse();
		assertThat(w.gateState(0)).isEqualTo(World.GATE_OPEN);
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("e", "hall", "", 24, 5, ROWS, null, "escape",
				List.of(new GameMap.Gate(11, 2, 1, 1, 8, 1, 3, 3, 5.0, "ladder")))))
				.isInstanceOf(MapLoader.InvalidMapException.class);
		assertThat(Gun.E_SMG.reserve()).isEqualTo(225);
		assertThat(Gun.E_SMG.magazine()).isEqualTo(30);
		assertThat(Gun.parse("E_FLAMER")).isNull(); // 화염방사기는 없앴다
	}

	@Test
	void 시작_철창은_저절로_열리고_좀비는_그만큼_늦게_풀려난다() {
		GameMap map = MapLoader.parse(new MapLoader.MapFile("e", "hall", "", 24, 5, ROWS, null, "escape",
				List.of(new GameMap.Gate(11, 2, 1, 1, 11, 2, 1, 1, 6.0, "start"))));
		World w = new World(map, new Random(7));
		w.spawn(1);
		w.step(0);
		assertThat(w.terrain().isWall(11, 2)).isTrue();
		assertThat(w.gateState(0)).isEqualTo(World.GATE_COUNTING);
		assertThat(w.drainEvents()).anyMatch(e -> e.kind().equals("gate") && "start".equals(e.type()) && e.sec() == 6.0);
		run(w, 0.05, 5.9);
		assertThat(w.terrain().isWall(11, 2)).isTrue();
		run(w, 5.9, 6.1);
		assertThat(w.terrain().isWall(11, 2)).isFalse();
		assertThat(w.escapeZombieTarget(6 + Rules.ESCAPE_HEAD_START - 0.1)).isZero();
		assertThat(w.escapeZombieTarget(6 + Rules.ESCAPE_HEAD_START)).isGreaterThan(0);
	}

	// ---------------------------------------------------------------- 구역 효과

	private static World zoneWorld(GameMap.Zone... zones) {
		GameMap map = MapLoader.parse(new MapLoader.MapFile("e", "hall", "", 24, 5, ROWS, null, "escape", List.of(), null,
				List.of(zones)));
		World w = new World(map, new Random(7));
		w.setEscapeZombies(false);
		w.spawn(1);
		return w;
	}

	private static double walkEast(World w, double fromX, int ticks) {
		w.teleport(1, fromX, 2.5);
		long seq = w.human(1).lastSeq() + 1;
		for (int i = 0; i < ticks; i++) {
			w.setInput(1, seq + i, 1, 0, 0, false);
			w.step(20 + i * Rules.DT);
		}
		return w.human(1).x() - fromX;
	}

	@Test
	void 진흙은_느리게_가속_레일은_빠르게_철조망은_좀비를_느리게_한다() {
		World w = zoneWorld(new GameMap.Zone(4, 1, 3, 3, "mud", 0, 0), new GameMap.Zone(12, 1, 4, 3, "boost", 0, 0),
				new GameMap.Zone(17, 1, 3, 3, "wire", 0, 0));
		assertThat(walkEast(w, 4.5, 10)).isCloseTo(Rules.PLAYER_SPEED * 1.15 * 0.5 * World.ZONE_MUD, org.assertj.core.data.Offset.offset(0.01));
		assertThat(walkEast(w, 12.5, 10)).isCloseTo(Rules.PLAYER_SPEED * 1.15 * 0.5 * World.ZONE_BOOST, org.assertj.core.data.Offset.offset(0.01));
		Human h = w.human(1);
		w.teleport(1, 18.5, 2.5);
		assertThat(w.zoneSpeed(h, true)).isEqualTo(World.ZONE_WIRE_HUMAN);
		Zombie z = w.placeZombie(18.5, 1.5, 3.0, ZombieType.RUNNER);
		assertThat(w.zoneSpeed(z, false)).isEqualTo(World.ZONE_WIRE_ZOMBIE);
		h.z = 0.8; // 상자 위처럼 높이 있으면 걸리지 않는다
		assertThat(w.zoneSpeed(h, true)).isEqualTo(1.0);
	}

	@Test
	void 덫은_주변_좀비를_멈추고_집라인은_사람을_옮기고_보급은_한_번만_된다() {
		World w = zoneWorld(new GameMap.Zone(6, 2, 1, 1, "trap", 5, 4), new GameMap.Zone(14, 2, 1, 1, "tele", 20, 2),
				new GameMap.Zone(9, 2, 1, 1, "ammo", 0, 0), new GameMap.Zone(16, 2, 1, 1, "heal", 0, 0),
				new GameMap.Zone(17, 2, 1, 1, "gas", 0, 8));
		Human h = w.human(1);
		Zombie near = w.placeZombie(9.5, 1.5, 3.0, ZombieType.RUNNER);
		w.teleport(1, 6.5, 2.5);
		w.step(10);
		assertThat(w.drainEvents()).anyMatch(e -> e.kind().equals("zone") && "trap".equals(e.type()));
		double x = near.x();
		run(w, 10.05, 13);
		assertThat(near.x()).isEqualTo(x); // 4초 동안 멈춰 있다
		assertThat(w.zoneCooldown(0, 13)).isEqualTo(12);

		w.zombies().clear();
		w.setInput(1, 1, 0, 0, 0, true);
		w.teleport(1, 3.5, 2.5);
		run(w, 20, 22);
		assertThat(h.magazine()).isLessThan(Gun.E_SMG.magazine());
		w.setInput(1, 2, 0, 0, 0, false);
		w.teleport(1, 9.5, 2.5);
		w.step(22);
		assertThat(h.magazine()).isEqualTo(Gun.E_SMG.magazine());

		w.teleport(1, 14.5, 2.5);
		w.step(23);
		assertThat(h.x()).isEqualTo(20.5);

		w.teleport(1, 17.5, 2.5);
		w.step(24);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP - 8); // 가스
		w.teleport(1, 16.5, 2.5);
		w.step(25);
		assertThat(h.hp()).isEqualTo(Rules.PLAYER_HP); // 구급 상자(+34, 100까지)
		assertThat(World.steamOn(new GameMap.Zone(0, 0, 1, 1, "steam", 2, 12), 1.0)).isTrue();
		assertThat(World.steamOn(new GameMap.Zone(0, 0, 1, 1, "steam", 2, 12), 3.0)).isFalse();
	}

	@Test
	void 높은_층_가장자리에서_뛰어도_좀비는_그_층으로_찾아온다() {
		// 왼쪽 절반은 2층, 오른쪽은 1층. 2층 가장자리에 걸터 서서(몸 중심은 1층 칸 위) 제자리에서 뛴다
		List<String> rows = List.of("##########", "#S......E#", "#.......Z#", "#........#", "##########");
		List<String> levels = List.of("0000000000", "0011100000", "00b1100000", "0000000000", "0000000000");
		GameMap map = MapLoader.parse(new MapLoader.MapFile("p", "perch", 10, 5, rows, levels));
		World w = new World(map, new Random(1));
		w.spawn(1);
		Human h = w.human(1);
		h.x = 5.2;
		h.y = 1.5;
		h.z = GameMap.UPPER_HEIGHT;
		h.grounded = true;
		int tiles = map.width() * map.height();
		w.setInput(1, 1, 0, 0, 0, false, Double.NaN, Double.NaN, true);
		int upperTile = 1 * map.width() + 4;
		for (int i = 0; i < 12; i++) {
			w.step(5 + i * Rules.DT);
			assertThat(h.supportNode % tiles).as("틱 " + i).isEqualTo(upperTile);
		}
	}

	@Test
	void 난간이_있는_다리에서는_옆으로_떨어지지_않고_다리_끝으로만_나간다() {
		// 가로 길(y = 2) 위를 세로 다리(x = 5, 지붕 칸 u)가 건넌다. 다리 칸에 난간(rail)이 있다
		List<String> rows = List.of("#########", "#S...#.Z#", "#......E#", "#....#..#", "#########");
		List<String> levels = List.of("000000000", "000010000", "0000u0000", "000010000", "000000000");
		GameMap map = MapLoader.parse(new MapLoader.MapFile("r", "rail", "", 9, 5, rows, levels, "escape", List.of(), null,
				List.of(new GameMap.Zone(4, 2, 1, 1, "rail", 0, 0))));
		World w = new World(map, new Random(1));
		w.setEscapeZombies(false);
		w.spawn(1);
		Human h = w.human(1);
		int tiles = map.width() * map.height();
		assertThat(map.canMove(4, 2, true, 3, 2, false)).isFalse();   // 길찾기도 다리 옆으로는 내려가지 않는다
		assertThat(map.canMove(4, 2, true, 4, 3, false)).isTrue();    // 다리 끝(같은 높이)으로는 간다
		assertThat(tiles).isEqualTo(45);
		for (int dir : new int[] { -1, 1 }) {
			h.x = 4.5;
			h.y = 2.5;
			h.z = GameMap.UPPER_HEIGHT;
			h.vz = 0;
			h.grounded = true;
			long seq = h.lastSeq() + 1;
			for (int i = 0; i < 30; i++) {
				w.setInput(1, seq + i, dir, 0, 0, false, Double.NaN, Double.NaN, i % 2 == 0);
				w.step(1 + i * Rules.DT);
			}
			assertThat(h.x()).as("옆으로 밀어도 다리 위").isBetween(4.0, 5.0);
			assertThat(h.z()).isGreaterThanOrEqualTo(GameMap.UPPER_HEIGHT - 0.01);
		}
		long seq = h.lastSeq() + 1;
		for (int i = 0; i < 20; i++) {
			w.setInput(1, seq + i, 0, 1, 0, false);
			w.step(5 + i * Rules.DT);
		}
		assertThat(h.y()).as("다리 끝으로는 나간다").isGreaterThan(3.0);
	}

	// ---------------------------------------------------------------- 실제 맵을 끝까지 달려 본다

	/**
	 * 탈출구까지의 걸음 수(철문은 열린 것으로 본다). 길이 = 칸 수 × 2: 앞쪽 절반은 아래 겹(바닥·건물 안), 뒤쪽 절반은 위 겹(지붕 위).
	 */
	private static int[] exitDistance(GameMap map) {
		return exitDistance(map, false);
	}

	/** soloGround: 다른 층의 발판으로 여는 문(동료가 열어 주는 지름길)을 닫힌 것으로 본다 — 혼자서도 갈 수 있는 길만 */
	private static int[] exitDistance(GameMap map, boolean soloGround) {
		int w = map.width();
		int tiles = w * map.height();
		int[] dist = new int[tiles * 2];
		Arrays.fill(dist, -1);
		// 아직 안 내려온 사다리는 길로 치지 않는다(먼저 가는 사람은 상자 계단으로 오른다)
		boolean[] closedLadder = new boolean[tiles];
		for (GameMap.Gate g : map.gates()) {
			// 시간이 지나야 열리는 측면 문(선택형, 1층 발판)은 사람이 지나는 길로 치지 않는다 — 좀비의 진입로다
			boolean sideDoor = Boolean.TRUE.equals(g.opt()) && g.isHold() && map.levelAt(g.tx(), g.ty()) == GameMap.LEVEL_GROUND;
			if (GameMap.Gate.LADDER.equals(g.kind()) || sideDoor
					|| (soloGround && Boolean.TRUE.equals(g.opt()) && g.opens() && map.tileFloor(g.tx(), g.ty()) > 1.0)) {
				for (int y = g.y(); y < g.y() + g.h(); y++) {
					for (int x = g.x(); x < g.x() + g.w(); x++) {
						closedLadder[y * w + x] = true;
					}
				}
			}
		}
		ArrayDeque<Integer> queue = new ArrayDeque<>();
		for (GameMap.Tile t : map.exits()) {
			dist[t.y() * w + t.x()] = 0;
			queue.add(t.y() * w + t.x());
		}
		int[][] dirs = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
		while (!queue.isEmpty()) {
			int node = queue.poll();
			boolean up = node >= tiles;
			int tile = up ? node - tiles : node;
			for (int[] d : dirs) {
				int nx = tile % w + d[0];
				int ny = tile / w + d[1];
				if (map.isWall(nx, ny) || closedLadder[ny * w + nx]) {
					continue;
				}
				for (int layer = 0; layer < 2; layer++) {
					int from = ny * w + nx + layer * tiles;
					if (dist[from] < 0 && map.canMove(nx, ny, layer == 1, tile % w, tile / w, up)) {
						dist[from] = dist[node] + 1;
						queue.add(from);
					}
				}
			}
		}
		return dist;
	}

	/** 탈출구 쪽 이웃 칸으로 걷는 사람(늘 뛰면서). 철문 앞에서는 열릴 때까지 민다. @return 탈출한 시각(못 하면 -1) */
	private static double runToExit(World w, GameMap map, double limit) {
		return runToExit(w, map, limit, exitDistance(map));
	}

	private static double runToExit(World w, GameMap map, double limit, int[] dist) {
		int width = map.width();
		int tiles = width * map.height();
		int[][] dirs = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
		Human h = w.human(1);
		long seq = 0;
		for (double t = 0; t < limit; t += Rules.DT) {
			int tx = (int) Math.floor(h.x());
			int ty = (int) Math.floor(h.y());
			boolean up = map.roofAt(tx, ty) > 0 && !map.isUnder(h.x(), h.y(), h.z());
			int here = ty * width + tx + (up ? tiles : 0);
			int best = dist[here] < 0 ? Integer.MAX_VALUE : dist[here];
			double gx = tx + 0.5;
			double gy = ty + 0.5;
			for (int[] d : dirs) {
				int nx = tx + d[0];
				int ny = ty + d[1];
				if (map.isWall(nx, ny)) {
					continue;
				}
				for (int layer = 0; layer < 2; layer++) {
					int next = ny * width + nx + layer * tiles;
					if (dist[next] >= 0 && dist[next] < best && map.canMove(tx, ty, up, nx, ny, layer == 1)) {
						best = dist[next];
						gx = nx + 0.5;
						gy = ny + 0.5;
					}
				}
			}
			double dx = gx - h.x();
			double dy = gy - h.y();
			double len = Math.hypot(dx, dy);
			// 상호작용 키는 늘 누르고 있다(꾹 누르는 장치 앞에 서면 저절로 돌린다. 점프는 꺼져 있다)
			w.setInput(1, seq++, len > 1e-6 ? dx / len : 0, len > 1e-6 ? dy / len : 0, 0, false, Double.NaN, Double.NaN,
					true);
			w.step(t);
			if (h.isEscaped()) {
				return t;
			}
		}
		int sx = (int) Math.floor(h.x());
		int sy = (int) Math.floor(h.y());
		System.out.println("STUCK " + map.id() + " at " + h.x() + "," + h.y() + " z=" + h.z() + " wall=" + map.isWall(sx, sy) + " level=" + map.levelAt(sx, sy) + " gate=" + w.terrain().isGate(sx, sy) + " dist=" + dist[sy * width + sx] + "/" + dist[sy * width + sx + tiles] + " nb=" + dist[sy * width + sx + 1] + "," + dist[sy * width + sx - 1] + "," + dist[(sy + 1) * width + sx] + "," + dist[(sy - 1) * width + sx] + " grounded=" + h.isGrounded());
		return -1;
	}

	@Test
	void 층을_오가는_맵_세_개는_동료가_열어_준_길로도_혼자_가는_길로도_탈출할_수_있다() {
		for (String id : List.of("bazaar", "rampart", "highrise")) {
			GameMap map = MapLoader.loadResource("maps/" + id + ".json");
			assertThat(map.isEscape()).isTrue();
			assertThat(map.gates()).extracting(GameMap.Gate::kind).contains("start", "hold");
			// 1) 동료가 다른 층의 발판을 밟아 준 경우: 그 문들은 열려 있다
			World w = new World(map, new Random(3));
			w.setEscapeZombies(false);
			w.setJumpEnabled(false);
			w.spawn(1);
			for (int i = 0; i < map.gates().size(); i++) {
				GameMap.Gate g = map.gates().get(i);
				if (Boolean.TRUE.equals(g.opt()) && g.opens() && map.tileFloor(g.tx(), g.ty()) > 1.0) {
					w.openGate(i);
				}
			}
			double helped = runToExit(w, map, map.roundSeconds());
			assertThat(helped).as(id + " 도움받은 탈출 시각").isBetween(20.0, map.roundSeconds() - 60.0);
			// 2) 혼자: 다른 층 발판으로 여는 문은 끝까지 닫혀 있다. 돌아가는 길로 탈출한다
			World solo = new World(map, new Random(3));
			solo.setEscapeZombies(false);
			solo.setJumpEnabled(false);
			solo.spawn(1);
			double alone = runToExit(solo, map, map.roundSeconds(), exitDistance(map, true));
			assertThat(alone).as(id + " 혼자 탈출 시각").isBetween(20.0, map.roundSeconds() - 60.0);
			System.out.println("LAYER " + id + " helped=" + helped + " alone=" + alone);
		}
	}

	@Test
	void 두_맵_모두_시작에서_탈출구까지_철문을_거쳐_달릴_수_있다() {
		for (String id : List.of("mine", "harbor")) {
			GameMap map = MapLoader.loadResource("maps/" + id + ".json");
			World w = new World(map, new Random(3));
			w.setEscapeZombies(false);
			w.setJumpEnabled(false); // 실제 게임처럼 점프 없이(계단·사다리로만) 끝까지 갈 수 있어야 한다
			w.spawn(1);
			// 발판이 2층 단 위에 있는 문(높은 레버)은 시험 주자가 올라가 밟지 못하므로 미리 열어 둔다
			for (int i = 0; i < map.gates().size(); i++) {
				GameMap.Gate g = map.gates().get(i);
				if (g.opens() && map.levelAt(g.tx(), g.ty()) != GameMap.LEVEL_GROUND) {
					w.openGate(i);
				}
			}
			double at = runToExit(w, map, map.roundSeconds());
			assertThat(at).as(id + " 탈출 시각").isBetween(90.0, map.roundSeconds() - 80.0);
			for (int i = 0; i < map.gates().size(); i++) {
				// 버티는 철문은 열렸고, 셔터는 다시 열렸고, 다리는 무너졌다
				boolean bridge = map.gates().get(i).falls();
				if (w.gateState(i) == World.GATE_COUNTING) {
					continue; // 탈출 직전에 밟은 장치는 아직 세는 중일 수 있다
				}
				assertThat(w.gateState(i)).as(id + " 장치 " + i).isEqualTo(bridge ? World.GATE_FALLEN : World.GATE_OPEN);
			}
		}
	}

	// ---------------------------------------------------------------- 길목 통행 규칙: "갈 수 있다"와 "아직 갈 수 없다"

	/** (fromX, fromY)에서 걸어서 닿는 칸(두 겹). closed에 든 장치의 칸은 벽으로 본다. 그 밖의 장치는 열린 것으로 본다 */
	private static boolean[] reach(GameMap map, java.util.Set<Integer> closed, int fromX, int fromY) {
		int w = map.width();
		int tiles = w * map.height();
		boolean[] wall = new boolean[tiles];
		for (int i : closed) {
			GameMap.Gate g = map.gates().get(i);
			for (int y = g.y(); y < g.y() + g.h(); y++) {
				for (int x = g.x(); x < g.x() + g.w(); x++) {
					wall[y * w + x] = true;
				}
			}
		}
		boolean[] seen = new boolean[tiles * 2];
		ArrayDeque<Integer> queue = new ArrayDeque<>();
		seen[fromY * w + fromX] = true;
		queue.add(fromY * w + fromX);
		int[][] dirs = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
		while (!queue.isEmpty()) {
			int node = queue.poll();
			boolean up = node >= tiles;
			int tile = up ? node - tiles : node;
			for (int[] d : dirs) {
				int nx = tile % w + d[0];
				int ny = tile / w + d[1];
				if (map.isWall(nx, ny) || wall[ny * w + nx]) {
					continue;
				}
				for (int layer = 0; layer < 2; layer++) {
					int next = ny * w + nx + layer * tiles;
					if (!seen[next] && map.canMove(tile % w, tile / w, up, nx, ny, layer == 1)) {
						seen[next] = true;
						queue.add(next);
					}
				}
			}
		}
		return seen;
	}

	private static boolean reaches(GameMap map, boolean[] seen, int x0, int y0, int w, int h) {
		int tiles = map.width() * map.height();
		for (int y = y0; y < y0 + h; y++) {
			for (int x = x0; x < x0 + w; x++) {
				if (seen[y * map.width() + x] || seen[y * map.width() + x + tiles]) {
					return true;
				}
			}
		}
		return false;
	}

	@Test
	void 세_맵의_막힌_길은_실제로_막혀_있고_열리면_지나갈_수_있다() {
		for (String id : List.of("bazaar", "rampart", "highrise")) {
			provePassages(id);
		}
	}

	private static void provePassages(String id) {
		GameMap map = MapLoader.loadResource("maps/" + id + ".json");
		GameMap.Tile s = map.humanSpawns().get(0);
		GameMap.ExitZone exit = map.exitZones().get(0);
		int shutter = -1;
		int firstDoor = -1;
		java.util.Set<Integer> late = new java.util.HashSet<>(); // 뒤늦게 열리는 문·동료가 내려 주는 사다리(처음에는 닫혀 있다)
		for (int i = 0; i < map.gates().size(); i++) {
			GameMap.Gate g = map.gates().get(i);
			if (g.cranks()) {
				shutter = i;
			} else if (g.isHold() && !Boolean.TRUE.equals(g.opt()) && firstDoor < 0) {
				firstDoor = i;
			} else if (Boolean.TRUE.equals(g.opt()) && g.opens()) {
				late.add(i);
			}
		}
		GameMap.Gate chain = map.gates().get(shutter);
		// 1) 체인 셔터가 닫혀 있으면, 다른 문이 모두 열려 있어도 시작에서 탈출 칸까지 가는 길은 없다
		boolean[] before = reach(map, java.util.Set.of(shutter), s.x(), s.y());
		assertThat(reaches(map, before, exit.x(), exit.y(), exit.w(), exit.h())).as(id + " " + "셔터가 닫힌 동안 탈출 칸").isFalse();
		assertThat(reaches(map, before, chain.tx(), chain.ty(), chain.tw(), chain.th())).as(id + " " + "체인 자리까지는 간다").isTrue();
		// 2) 셔터가 열리면 체인 자리에서 탈출 칸에 닿는다(조작자도 자기 발로 나간다)
		boolean[] after = reach(map, java.util.Set.of(), chain.tx(), chain.ty());
		assertThat(reaches(map, after, exit.x(), exit.y(), exit.w(), exit.h())).as(id + " " + "셔터가 열린 뒤 탈출 칸").isTrue();
		// 3) 첫 철문이 닫혀 있는 동안에는 2층·3층으로 돌아도 그 너머(체인 자리)로 못 간다 — 건너뛰는 길이 없다
		java.util.Set<Integer> closed = new java.util.HashSet<>(late);
		closed.add(firstDoor);
		closed.add(shutter);
		boolean[] held = reach(map, closed, s.x(), s.y());
		GameMap.Gate door = map.gates().get(firstDoor);
		assertThat(reaches(map, held, door.tx(), door.ty(), door.tw(), door.th())).as(id + " " + "첫 철문의 발판까지는 간다").isTrue();
		assertThat(reaches(map, held, chain.tx(), chain.ty(), chain.tw(), chain.th())).as(id + " " + "첫 철문이 닫힌 동안 체인 자리").isFalse();
		// 4) 뒤늦게 열리는 문·사다리가 닫혀 있어도(처음 상태) 본선으로 끝까지 간다 — 지름길은 없어도 된다
		boolean[] main = reach(map, late, s.x(), s.y());
		assertThat(reaches(map, main, exit.x(), exit.y(), exit.w(), exit.h())).as(id + " " + "지름길 없이 탈출 칸").isTrue();
	}

	/**
	 * 같은 판에서 선두와 후발 생존자(선두보다 delay초 늦게 출발)가 달리고 좀비가 쫓는다. 사람은 쏘지 않고 다치지 않는다(닿은 시각만 적는다).
	 * @return [A 선두가 첫 철문 발판, B 후발대가 첫 철문 발판, C 좀비가 그 구역에서 처음 닿음, D 첫 철문 열림,
	 *          A2 선두가 최종 장치, B2 후발대가 최종 장치, C2 최종 구역에서 처음 닿음, D2 최종 장치 열림, 선두 탈출, 후발대 탈출]. 없으면 -1
	 */
	private static double[] measure(GameMap map, double delay, Difficulty difficulty, boolean shoot) {
		return measure(map, delay, difficulty, shoot, 2, false);
	}

	/** people: 사람 수(1 또는 2). mortal: 다치게 둔다(쓰러지면 거기서 끝 — 탈출 시각이 -1로 남는다). shoot이면 길에서 벗어난 다리 발판도 밟는다 */
	private static double[] measure(GameMap map, double delay, Difficulty difficulty, boolean shoot, int people, boolean mortal) {
		World w = new World(map, new Random(11));
		w.setJumpEnabled(false);
		w.setDifficulty(difficulty);
		for (int id = 1; id <= people; id++) {
			w.spawn(id);
		}
		int[] dist = exitDistance(map);
		int width = map.width();
		int tiles = width * map.height();
		int first = -1;
		int last = -1;
		for (int i = 0; i < map.gates().size(); i++) {
			GameMap.Gate g = map.gates().get(i);
			if (g.cranks()) {
				last = i;
			} else if (g.isHold() && !Boolean.TRUE.equals(g.opt()) && first < 0) {
				first = i;
			}
		}
		double[] out = new double[10];
		Arrays.fill(out, -1);
		double cage = map.gates().stream().filter(g -> GameMap.Gate.START.equals(g.kind())).mapToDouble(GameMap.Gate::hold).max()
				.orElse(0);
		int[][] dirs = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
		long seq = 0;
		for (double t = 0; t < map.roundSeconds(); t += Rules.DT) {
			for (int id = 1; id <= people; id++) {
				Human h = w.human(id);
				if (h.isEscaped() || h.hp() <= 0) {
					continue;
				}
				int tx = (int) Math.floor(h.x());
				int ty = (int) Math.floor(h.y());
				boolean up = map.roofAt(tx, ty) > 0 && !map.isUnder(h.x(), h.y(), h.z());
				int here = ty * width + tx + (up ? tiles : 0);
				int best = dist[here] < 0 ? Integer.MAX_VALUE : dist[here];
				double gx = tx + 0.5;
				double gy = ty + 0.5;
				for (int[] d : dirs) {
					int nx = tx + d[0];
					int ny = ty + d[1];
					if (map.isWall(nx, ny)) {
						continue;
					}
					for (int layer = 0; layer < 2; layer++) {
						int next = ny * width + nx + layer * tiles;
						if (dist[next] >= 0 && dist[next] < best && map.canMove(tx, ty, up, nx, ny, layer == 1)) {
							best = dist[next];
							gx = nx + 0.5;
							gy = ny + 0.5;
						}
					}
				}
				double dx = gx - h.x();
				double dy = gy - h.y();
				double len = Math.hypot(dx, dy);
				boolean go = id == 1 || t >= cage + delay; // 후발대는 철창이 열리고 delay초 뒤에 출발한다
				// shoot: 8칸 안의 가장 가까운 좀비를 겨눠 쏜다(걸으면서. 맞은 좀비는 밀려나고 잠깐 멈춘다)
				double aim = 0;
				boolean fire = false;
				if (shoot) {
					double near = 8.0;
					for (Zombie z : w.zombies()) {
						double zd = Math.hypot(z.x() - h.x(), z.y() - h.y());
						if (zd < near) {
							near = zd;
							aim = Math.atan2(z.y() - h.y(), z.x() - h.x());
							fire = true;
						}
					}
				}
				w.setInput(id, seq, go && len > 1e-6 ? dx / len : 0, go && len > 1e-6 ? dy / len : 0, aim, fire, Double.NaN, Double.NaN,
						true);
				for (int k = 0; k < 2; k++) {
					int gi = k == 0 ? first : last;
					if (gi >= 0 && map.gates().get(gi).triggers(tx, ty) && out[k * 4 + (id - 1)] < 0) {
						out[k * 4 + (id - 1)] = t;
					}
				}
			}
			seq++;
			// 익숙한 팀(shoot): 마지막 사람이 널다리를 건너면 옆의 발판을 밟아 다리를 무너뜨린다
			if (shoot) {
				for (int i = 0; i < map.gates().size(); i++) {
					GameMap.Gate g = map.gates().get(i);
					boolean lever = GameMap.Gate.COLLAPSE.equals(g.kind())
							|| (GameMap.Gate.SHUT.equals(g.kind()) && Boolean.TRUE.equals(g.opt()));
					if (!lever || w.gateState(i) != World.GATE_CLOSED) {
						continue;
					}
					boolean all = true;
					for (int id = 1; id <= people; id++) {
						Human h = w.human(id);
						int here = (int) Math.floor(h.y()) * width + (int) Math.floor(h.x());
						all &= h.isEscaped() || h.hp() <= 0 || (dist[here] >= 0 && dist[here] < dist[g.y() * width + g.x()] - g.h() - g.w());
					}
					if (all) {
						w.tripGate(i, t);
					}
				}
			}
			w.step(t);
			for (int id = 1; id <= people; id++) {
				Human h = w.human(id);
				if (h.hp() < Rules.PLAYER_HP) {
					// 닿았다: 첫 철문이 아직 닫혀 있으면 첫 방어 구역, 최종 장치에 누가 도착한 다음이면 최종 구역
					if (out[2] < 0 && out[0] >= 0 && first >= 0 && w.gateState(first) != World.GATE_OPEN) {
						out[2] = t;
					} else if (out[6] < 0 && out[4] >= 0) {
						out[6] = t;
					}
					if (!mortal) {
						h.hp = Rules.PLAYER_HP;
					}
				}
				if (h.isEscaped() && out[8 + id - 1] < 0) {
					out[8 + id - 1] = t;
				}
			}
			if (first >= 0 && out[3] < 0 && w.gateState(first) == World.GATE_OPEN) {
				out[3] = t;
			}
			if (last >= 0 && out[7] < 0 && w.gateState(last) == World.GATE_OPEN) {
				out[7] = t;
			}
			if (out[8] >= 0 && (people < 2 || out[9] >= 0)) {
				break;
			}
		}
		return out;
	}

	@Test
	void 세_맵에서_후발대는_좀비가_닿기_전에_자리를_잡고_마지막_조작자도_탈출한다() {
		for (String id : List.of("bazaar", "rampart", "highrise")) {
			measureMap(id);
		}
	}

	private static void measureMap(String id) {
		GameMap map = MapLoader.loadResource("maps/" + id + ".json");
		for (Difficulty d : Difficulty.values()) {
			double[] f = measure(map, 5.0, d, true);
			System.out.println(String.format("MEASURE " + id + " %s 사격 | 첫 철문: A=%.1f B=%.1f C=%.1f D=%.1f | 최종: A=%.1f B=%.1f C=%.1f D=%.1f | 탈출 선두=%.1f 후발=%.1f",
					d, f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7], f[8], f[9]));
			double[] m = measure(map, 5.0, d, false);
			System.out.println(String.format(
					"MEASURE " + id + " %s | 첫 철문: A=%.1f B=%.1f C=%.1f D=%.1f (C-B=%.1f, D-C=%.1f) | 최종: A=%.1f B=%.1f C=%.1f D=%.1f | 탈출 선두=%.1f 후발=%.1f",
					d, m[0], m[1], m[2], m[3], m[2] - m[1], m[3] - m[2], m[4], m[5], m[6], m[7], m[8], m[9]));
			// 혼자·둘이서 실제로 다치면서(쏘고, 다리를 무너뜨리며) 끝까지 가 본다
			double[] solo = measure(map, 0, d, true, 1, true);
			double[] duo = measure(map, 5.0, d, true, 2, true);
			System.out.println(String.format("MEASURE " + id + " %s 실전 | 혼자: 최종 A=%.1f C=%.1f D=%.1f 탈출=%.1f | 둘: 최종 A=%.1f C=%.1f D=%.1f 탈출 선두=%.1f 후발=%.1f",
					d, solo[4], solo[6], solo[7], solo[8], duo[4], duo[6], duo[7], duo[8], duo[9]));
			if (d == Difficulty.NORMAL) {
				assertThat(m[1]).as(id + " " + "후발대가 첫 방어 위치에 도착").isGreaterThan(0);
				assertThat(solo[8]).as(id + " " + "혼자 남아도 셔터를 올리고 탈출한다").isGreaterThan(solo[7]);
				assertThat(duo[8]).as(id + " " + "둘: 조작자 탈출").isGreaterThan(0);
				assertThat(duo[9]).as(id + " " + "둘: 후발대 탈출").isGreaterThan(0);
				// 좀비가 닿지 않았으면(-1) 문이 먼저 열린 것이다 — 그러면 방어가 생기지 않으므로 실패로 본다
				assertThat(m[2]).as(id + " " + "첫 방어 구역에서 좀비가 닿은 시각").isGreaterThan(0);
				assertThat(m[2] - m[1]).as(id + " " + "후발대의 준비 여유 C - B").isBetween(8.0, 12.0);
				assertThat(m[3]).as(id + " " + "문은 첫 접촉 뒤에 열린다(D > C)").isGreaterThan(m[2]);
				assertThat(m[8]).as(id + " " + "선두(조작자) 탈출").isGreaterThan(m[7]);
				assertThat(m[9]).as(id + " " + "후발대 탈출").isGreaterThan(0);
			}
		}
	}

	/** 진단(합격·불합격을 가르지 않고 적기만 한다): 개편 전 시장 골목과 아직 개편하지 않은 두 맵을 같은 자로 잰다 */
	@Test
	void 진단_개편_전_맵과_나머지_맵을_같은_방법으로_잰다() {
		for (String id : List.of("old-bazaar", "bazaar", "old-rampart", "rampart", "old-highrise", "highrise")) {
			GameMap map = MapLoader.loadResource("maps/" + id + ".json");
			GameMap.Tile s = map.humanSpawns().get(0);
			GameMap.ExitZone exit = map.exitZones().get(0);
			int shutter = -1;
			int firstDoor = -1;
			java.util.Set<Integer> late = new java.util.HashSet<>();
			for (int i = 0; i < map.gates().size(); i++) {
				GameMap.Gate g = map.gates().get(i);
				if (g.cranks()) {
					shutter = i;
				} else if (g.isHold() && !Boolean.TRUE.equals(g.opt()) && firstDoor < 0) {
					firstDoor = i;
				} else if (Boolean.TRUE.equals(g.opt()) && g.opens()) {
					late.add(i);
				}
			}
			String sealed = "최종 장치 없음";
			String bypass = "첫 철문 없음";
			if (shutter >= 0) {
				boolean[] before = reach(map, java.util.Set.of(shutter), s.x(), s.y());
				sealed = reaches(map, before, exit.x(), exit.y(), exit.w(), exit.h()) ? "뚫려 있음(실패)" : "막혀 있음";
			}
			if (firstDoor >= 0) {
				java.util.Set<Integer> closed = new java.util.HashSet<>(late);
				closed.add(firstDoor);
				boolean[] held = reach(map, closed, s.x(), s.y());
				bypass = reaches(map, held, exit.x(), exit.y(), exit.w(), exit.h()) ? "건너뛰는 길 있음(실패)" : "건너뛸 수 없음";
			}
			World w = new World(map, new Random(3));
			w.spawn(1);
			int steps = w.progressAt(exit.cx(), exit.cy());
			double[] m = measure(map, 5.0, Difficulty.NORMAL, false);
			System.out.println(String.format(
					"DIAG %s %dx%d | 탈출 칸까지 %d걸음(순수 이동 %.0f초) | 최종 장치 닫힌 동안 탈출 칸: %s | 첫 철문: %s | 첫 방어 A=%.1f B=%.1f C=%.1f D=%.1f (C-B=%.1f) | 최종 A=%.1f C=%.1f D=%.1f | 탈출 %.1f",
					id, map.width(), map.height(), steps, steps / (Rules.PLAYER_SPEED * 1.15), sealed, bypass, m[0], m[1], m[2], m[3],
					m[2] < 0 ? Double.NaN : m[2] - m[1], m[4], m[6], m[7], m[8]));
		}
	}

	@Test
	void 층을_오가는_맵의_최종_장치는_꾹_눌러야_열리고_발판까지의_걸음_수를_잰다() {
		for (String id : List.of("bazaar", "rampart", "highrise")) {
			GameMap map = MapLoader.loadResource("maps/" + id + ".json");
			World w = new World(map, new Random(3));
			w.spawn(1);
			StringBuilder sb = new StringBuilder("TIMING " + id);
			int cranks = 0;
			for (int i = 0; i < map.gates().size(); i++) {
				GameMap.Gate g = map.gates().get(i);
				if (GameMap.Gate.START.equals(g.kind()) || g.cycles()) {
					continue;
				}
				cranks += g.cranks() ? 1 : 0;
				// 발판 칸 가운데 시작에서 가장 가까운 칸까지의 걸음 수(철문은 열린 것으로 본다)
				int best = Integer.MAX_VALUE;
				for (int y = g.ty(); y < g.ty() + g.th(); y++) {
					for (int x = g.tx(); x < g.tx() + g.tw(); x++) {
						int p = w.progressAt(x + 0.5, y + 0.5);
						if (p >= 0) {
							best = Math.min(best, p);
						}
					}
				}
				sb.append(" | ").append(g.kind()).append(Boolean.TRUE.equals(g.opt()) ? "(선택)" : "").append(" 발판=").append(best)
						.append("걸음 ").append(g.hold()).append("초");
			}
			GameMap.Tile e = map.exits().get(0);
			sb.append(" | 탈출구=").append(w.progressAt(e.cx(), e.cy())).append("걸음");
			System.out.println(sb);
			assertThat(cranks).as(id + " 꾹 누르는 최종 장치").isEqualTo(1);
		}
	}

	@Test
	void 층을_오가는_맵에서_좀비는_3층까지_쫓아오고_떨어진_사람은_다시_합류한다() {
		for (String id : List.of("bazaar", "rampart", "highrise")) {
			GameMap map = MapLoader.loadResource("maps/" + id + ".json");
			// 1) 3층 바닥 한가운데에 서 있는 사람에게 좀비가 사다리를 타고 올라와 닿는다
			int tx = -1;
			int ty = -1;
			for (int y = 1; y < map.height() - 1 && tx < 0; y++) {
				for (int x = 1; x < map.width() - 1 && tx < 0; x++) {
					if (!map.isWall(x, y) && map.tileFloor(x, y) > 3.0 && !map.isWall(x + 1, y) && map.tileFloor(x + 1, y) > 3.0
							&& !map.isWall(x, y + 1) && map.tileFloor(x, y + 1) > 3.0) {
						tx = x;
						ty = y;
					}
				}
			}
			assertThat(tx).as(id + " 3층 바닥").isGreaterThan(0);
			World w = new World(map, new Random(5));
			w.setJumpEnabled(false);
			w.spawn(1);
			w.openAllGates();
			w.teleport(1, tx + 1.0, ty + 1.0);
			double hitAt = -1;
			for (double t = 0; t < 200 && hitAt < 0; t += Rules.DT) {
				w.step(t);
				if (w.human(1).hp() < Rules.PLAYER_HP) {
					hitAt = t;
				}
			}
			assertThat(hitAt).as(id + " 3층의 사람에게 좀비가 닿은 시각").isGreaterThan(Rules.ESCAPE_HEAD_START);
			assertThat(w.human(1).z()).as(id + " 사람은 3층에 있다").isGreaterThan(3.0);

			// 2) 높은 곳에서 떨어져 1층 한가운데에 선 사람도 탈출구까지 간다(되돌아 올라가는 길이 있다)
			int[] dist = exitDistance(map, true);
			int far = 0;
			for (int i = 0; i < dist.length / 2; i++) {
				far = Math.max(far, dist[i]);
			}
			int fallen = -1;
			for (int i = 0; i < dist.length / 2 && fallen < 0; i++) {
				int x = i % map.width();
				int y = i / map.width();
				// 길의 가운데쯤이고, 2층·3층 바닥 바로 옆의 1층 칸(뛰어내리면 닿는 자리)
				boolean high = false; // 2층·3층 바닥이나 지붕과 맞닿아 있는가
				for (int[] d : new int[][] { { 0, -1 }, { -1, 0 }, { 1, 0 }, { 0, 1 } }) {
					int hx = x + d[0];
					int hy = y + d[1];
					high |= !map.isWall(hx, hy) && (map.tileFloor(hx, hy) > 1.5 || map.roofAt(hx, hy) > 0);
				}
				if (dist[i] > far / 4 && dist[i] < far * 3 / 4 && map.levelAt(x, y) == GameMap.LEVEL_GROUND && map.roofAt(x, y) == 0 && high) {
					fallen = i;
				}
			}
			assertThat(fallen).as(id + " 뛰어내리는 자리").isGreaterThan(0);
			World back = new World(map, new Random(3));
			back.setEscapeZombies(false);
			back.setJumpEnabled(false);
			back.spawn(1);
			for (int i = 0; i < map.gates().size(); i++) {
				if (GameMap.Gate.START.equals(map.gates().get(i).kind())) {
					back.openGate(i);
				}
			}
			back.teleport(1, fallen % map.width() + 0.5, fallen / map.width() + 0.5);
			double at = runToExit(back, map, map.roundSeconds(), dist);
			assertThat(at).as(id + " 떨어진 뒤 탈출 시각").isGreaterThan(0);
			System.out.println("LAYER " + id + " zombieOn3F=" + hitAt + " fallen=(" + fallen % map.width() + "," + fallen / map.width() + ") back=" + at);
		}
	}

	@Test
	void 좀비는_큰_맵에서도_사람을_끝까지_쫓아와_닿는다() {
		for (String id : List.of("mine", "harbor", "bazaar", "rampart", "highrise")) {
			GameMap map = MapLoader.loadResource("maps/" + id + ".json");
			World w = new World(map, new Random(5));
			w.setJumpEnabled(false); // 좀비도 뛰지 않는다
			w.spawn(1);
			w.openAllGates();
			int[] dist = exitDistance(map);
			int at = 0;
			for (int i = 0; i < dist.length / 2; i++) {
				if (dist[i] == 8) {
					at = i;
				}
			}
			w.teleport(1, at % map.width() + 0.5, at / map.width() + 0.5); // 탈출구 바로 앞에 서 있는 사람
			double hitAt = -1;
			for (double t = 0; t < 350 && hitAt < 0; t += Rules.DT) {
				w.step(t);
				if (w.human(1).hp() < Rules.PLAYER_HP) {
					hitAt = t;
				}
			}
			if (hitAt < 0) {
				StringBuilder sb = new StringBuilder("CHASE " + id + " human=" + w.progressAt(w.human(1).x(), w.human(1).y()) + " zombies:");
				for (Zombie z : w.zombies()) {
					sb.append(String.format(" (%.1f,%.1f z=%.1f p=%d)", z.x(), z.y(), z.z(), w.progressAt(z.x(), z.y())));
				}
				System.out.println(sb);
			}
			assertThat(hitAt).as(id + " 좀비가 닿은 시각").isGreaterThan(Rules.ESCAPE_HEAD_START);
		}
	}

	@Test
	void 뒤처진_좀비는_화면_밖의_사람_뒤쪽_출현_지점에서_다시_나온다() {
		GameMap map = MapLoader.loadResource("maps/mine.json");
		World w = new World(map, new Random(5));
		w.spawn(1);
		w.openAllGates();
		int[] dist = exitDistance(map);
		int far = 0;
		for (int d : dist) {
			far = Math.max(far, d);
		}
		int at = 0;
		for (int i = 0; i < dist.length / 2; i++) {
			if (dist[i] == far * 2 / 5 && map.levelAt(i % map.width(), i / map.width()) == GameMap.LEVEL_GROUND) {
				at = i;
			}
		}
		double hx = at % map.width() + 0.5;
		double hy = at / map.width() + 0.5;
		w.teleport(1, hx, hy); // 길의 뒷부분
		run(w, 0, Rules.ESCAPE_HEAD_START + 40);
		int rear = w.progressAt(hx, hy);
		assertThat(w.zombies()).isNotEmpty();
		// 처음 무리는 시작 지점에서 나오지만, 너무 뒤처지면 사람 뒤쪽의 가까운 출현 지점으로 옮겨 온다
		assertThat(w.zombies()).anyMatch(z -> w.progressAt(z.x(), z.y()) > rear - 200);
	}
}
