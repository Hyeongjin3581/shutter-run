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
		assertThat(mine.gates()).hasSize(14); // 기믹 14곳(여닫이 문·상자와 사다리는 장치가 둘씩)
		assertThat(mine.roundSeconds()).isEqualTo(420);
		assertThat(mine.gates()).extracting(GameMap.Gate::kind).contains("hold", "shut", "collapse", "break", "ladder", "cycle");
		assertThat(mine.hasRoofs()).isTrue();
		assertThat(harbor.gates()).hasSize(16);
		assertThat(mine.exitZones()).hasSize(1);
		assertThat(harbor.exitZones()).hasSize(1);
		assertThat(MapLoader.loadResource("maps/warehouse.json").isEscape()).isFalse();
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
	void 고른_총_하나만_들고_총마다_이동_속도가_다르다() {
		World w = world();
		w.setEscapeZombies(false);
		Human h = w.human(1);
		assertThat(h.gun()).isEqualTo(Gun.E_SMG);
		assertThat(h.owns(Gun.PISTOL)).isFalse();
		w.setKit(1, Gun.RIFLE); // 다른 모드의 총은 받지 않는다
		assertThat(h.gun()).isEqualTo(Gun.E_SMG);
		double[] moved = new double[2];
		Gun[] kits = { Gun.E_MARSHAL, Gun.E_MINIGUN };
		for (int k = 0; k < 2; k++) {
			w.setKit(1, kits[k]);
			w.teleport(1, 1.5, 1.5);
			for (int i = 0; i < 20; i++) {
				w.setInput(1, 1000L * (k + 1) + i, 1, 0, 0, false);
				w.step(1 + i * Rules.DT);
			}
			moved[k] = h.x() - 1.5;
		}
		assertThat(moved[0]).isCloseTo(Rules.PLAYER_SPEED * 1.3, org.assertj.core.data.Offset.offset(0.01));
		assertThat(moved[1]).isCloseTo(Rules.PLAYER_SPEED * 0.7, org.assertj.core.data.Offset.offset(0.01));
		assertThat(Gun.E_FLAMER.maxHits()).isEqualTo(3);
		assertThat(Gun.E_MARSHAL.maxHits()).isEqualTo(1);
		assertThat(Gun.E_PISTOL.magazine() + Gun.E_PISTOL.reserve())
				.isLessThan(Gun.E_SMG.magazine() + Gun.E_SMG.reserve());
		assertThat(Gun.E_MINIGUN.interval()).isLessThan(Gun.E_SMG.interval());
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
		assertThat(Gun.E_SMG.reserve()).isEqualTo(150);
		assertThat(Gun.E_MINIGUN.magazine()).isEqualTo(100);
		assertThat(Gun.E_FLAMER.reserve()).isEqualTo(100);
	}

	// ---------------------------------------------------------------- 실제 맵을 끝까지 달려 본다

	/** 칸마다 탈출구까지의 걸음 수(철문은 열린 것으로 본다) */
	private static int[] exitDistance(GameMap map) {
		int w = map.width();
		int[] dist = new int[w * map.height()];
		Arrays.fill(dist, -1);
		// 아직 안 내려온 사다리는 길로 치지 않는다(먼저 가는 사람은 상자 계단으로 오른다)
		boolean[] closedLadder = new boolean[dist.length];
		for (GameMap.Gate g : map.gates()) {
			if (GameMap.Gate.LADDER.equals(g.kind())) {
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
			int i = queue.poll();
			for (int[] d : dirs) {
				int nx = i % w + d[0];
				int ny = i / w + d[1];
				if (!map.isWall(nx, ny) && !closedLadder[ny * w + nx] && dist[ny * w + nx] < 0
						&& map.canMove(nx, ny, i % w, i / w)) {
					dist[ny * w + nx] = dist[i] + 1;
					queue.add(ny * w + nx);
				}
			}
		}
		return dist;
	}

	/** 탈출구 쪽 이웃 칸으로 걷는 사람(늘 뛰면서). 철문 앞에서는 열릴 때까지 민다. @return 탈출한 시각(못 하면 -1) */
	private static double runToExit(World w, GameMap map, double limit) {
		int[] dist = exitDistance(map);
		int width = map.width();
		int[][] dirs = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
		Human h = w.human(1);
		long seq = 0;
		for (double t = 0; t < limit; t += Rules.DT) {
			int tx = (int) Math.floor(h.x());
			int ty = (int) Math.floor(h.y());
			int best = dist[ty * width + tx];
			double gx = tx + 0.5;
			double gy = ty + 0.5;
			for (int[] d : dirs) {
				int nx = tx + d[0];
				int ny = ty + d[1];
				if (!map.isWall(nx, ny) && dist[ny * width + nx] >= 0 && dist[ny * width + nx] < best
						&& map.canMove(tx, ty, nx, ny)) {
					best = dist[ny * width + nx];
					gx = nx + 0.5;
					gy = ny + 0.5;
				}
			}
			double dx = gx - h.x();
			double dy = gy - h.y();
			double len = Math.hypot(dx, dy);
			w.setInput(1, seq++, len > 1e-6 ? dx / len : 0, len > 1e-6 ? dy / len : 0, 0, false, Double.NaN, Double.NaN,
					true);
			w.step(t);
			if (h.isEscaped()) {
				return t;
			}
		}
		System.out.println("STUCK " + map.id() + " at " + h.x() + "," + h.y() + " z=" + h.z() + " left=" + dist[(int) Math.floor(h.y()) * width + (int) Math.floor(h.x())]);
		return -1;
	}

	@Test
	void 두_맵_모두_시작에서_탈출구까지_철문을_거쳐_달릴_수_있다() {
		for (String id : List.of("mine", "harbor")) {
			GameMap map = MapLoader.loadResource("maps/" + id + ".json");
			World w = new World(map, new Random(3));
			w.setEscapeZombies(false);
			w.spawn(1);
			double at = runToExit(w, map, map.roundSeconds());
			assertThat(at).as(id + " 탈출 시각").isBetween(100.0, map.roundSeconds() - 100.0);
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

	@Test
	void 좀비는_큰_맵에서도_사람을_끝까지_쫓아와_닿는다() {
		for (String id : List.of("mine", "harbor")) {
			GameMap map = MapLoader.loadResource("maps/" + id + ".json");
			World w = new World(map, new Random(5));
			w.spawn(1);
			w.openAllGates();
			int[] dist = exitDistance(map);
			int at = 0;
			for (int i = 0; i < dist.length; i++) {
				if (dist[i] == 8) {
					at = i;
				}
			}
			w.teleport(1, at % map.width() + 0.5, at / map.width() + 0.5); // 탈출구 바로 앞에 서 있는 사람
			double hitAt = -1;
			for (double t = 0; t < 410 && hitAt < 0; t += Rules.DT) {
				w.step(t);
				if (w.human(1).hp() < Rules.PLAYER_HP) {
					hitAt = t;
				}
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
		for (int i = 0; i < dist.length; i++) {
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
