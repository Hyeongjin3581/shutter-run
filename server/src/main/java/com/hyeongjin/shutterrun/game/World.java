package com.hyeongjin.shutterrun.game;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 한 판의 게임 상태와 규칙. Spring·네트워크에 의존하지 않는 순수 자바 클래스라서
 * 테스트와 2주 차 측정 실행기에서 그대로 돌릴 수 있다(설계 문서 4.6).
 * 방의 틱 스레드에서만 호출된다.
 *
 * 한 틱(step)의 순서(설계 문서 4.2):
 * 인간 이동 → 웨이브(좀비 생성) → 흐름장 갱신 → 좀비 이동 → 감염 판정
 * 감염 판정을 좀비 이동 뒤에 두는 이유: 이번 틱에 실제로 닿은 결과를 바로 반영하기 위해서.
 */
public final class World {

	/** 좀비끼리 겹침을 풀어 주는 힘의 세기. 클수록 좀비가 덜 뭉친다. */
	private static final double SEPARATION_WEIGHT = 1.5;

	private final GameMap map;
	private final Random random;
	private final Map<Integer, Human> humans = new LinkedHashMap<>();
	private final List<Zombie> zombies = new ArrayList<>();
	private final List<GameEvent> events = new ArrayList<>();
	private final SpatialGrid grid;
	private final ZombieSteering steering;
	private WaveDirector waves = new WaveDirector();
	private int nextZombieId = 1;
	private final double[] dir = new double[2];

	public World(GameMap map) {
		this(map, new Random());
	}

	/** 테스트에서는 시드를 고정한 Random을 넣어 결과를 매번 같게 만든다. */
	public World(GameMap map, Random random) {
		this.map = map;
		this.random = random;
		this.grid = new SpatialGrid(map.width(), map.height());
		this.steering = new FlowFieldSteering(map);
	}

	public GameMap map() {
		return map;
	}

	// ---------------------------------------------------------------- 인간

	/**
	 * 시작 지점(S 타일)을 하나씩 배정한다. 바로 옆 칸부터 채우면 캐릭터와 이름표가 겹쳐 보이므로
	 * 3칸씩 건너뛰며 고른다(S가 8칸이면 0, 3, 6, 1, 4, 7, 2, 5 순서 — 3과 8이 서로소라 모든 칸을 한 번씩 쓴다).
	 */
	public Human spawn(int playerId) {
		List<GameMap.Tile> spawns = map.humanSpawns();
		int n = spawns.size();
		int index = (humans.size() * 3) % n;
		if (n % 3 == 0) {
			index = humans.size() % n; // 3의 배수 개수면 건너뛰기로 모든 칸을 돌 수 없으므로 순서대로
		}
		GameMap.Tile tile = spawns.get(index);
		Human h = new Human(playerId, tile.cx(), tile.cy());
		humans.put(playerId, h);
		return h;
	}

	public void remove(int playerId) {
		humans.remove(playerId);
	}

	public Human human(int playerId) {
		return humans.get(playerId);
	}

	public Collection<Human> humans() {
		return humans.values();
	}

	public int targetableHumanCount() {
		int n = 0;
		for (Human h : humans.values()) {
			if (h.isTargetable()) {
				n++;
			}
		}
		return n;
	}

	public Human nearestTargetableHuman(double x, double y) {
		Human best = null;
		double bestD = Double.MAX_VALUE;
		for (Human h : humans.values()) {
			if (!h.isTargetable()) {
				continue;
			}
			double d = (h.x - x) * (h.x - x) + (h.y - y) * (h.y - y);
			if (d < bestD) {
				bestD = d;
				best = h;
			}
		}
		return best;
	}

	/** 한 판을 새로 시작할 때 */
	public void clear() {
		humans.clear();
		zombies.clear();
		events.clear();
		waves = new WaveDirector();
		nextZombieId = 1;
	}

	/**
	 * 이동 입력 반영. 클라이언트 값은 믿지 않는다:
	 * 숫자가 아니면 0, 방향 벡터 길이가 1보다 크면 1로 줄인다. 그래서 속도는 항상 서버의 PLAYER_SPEED 이하다.
	 * 시퀀스 번호가 이전 것보다 작거나 같으면 무시한다(늦게 도착한 오래된 입력).
	 */
	public void setInput(int playerId, long seq, double mx, double my, double aim) {
		Human h = humans.get(playerId);
		if (h == null || seq <= h.lastSeq) {
			return;
		}
		h.lastSeq = seq;
		if (!Double.isFinite(mx) || !Double.isFinite(my)) {
			mx = 0;
			my = 0;
		}
		double len = Math.hypot(mx, my);
		if (len > 1) {
			mx /= len;
			my /= len;
		}
		h.mx = mx;
		h.my = my;
		if (Double.isFinite(aim)) {
			h.aim = Math.IEEEremainder(aim, 2 * Math.PI);
		}
	}

	/** 연결이 끊긴 플레이어는 그 자리에 멈춰 있게 한다(설계 문서 4.4). */
	public void stop(int playerId) {
		Human h = humans.get(playerId);
		if (h != null) {
			h.mx = 0;
			h.my = 0;
		}
	}

	/**
	 * 재접속 시 입력 번호를 처음부터 다시 받는다.
	 * 새로고침한 페이지는 seq를 0부터 다시 세므로, 이전 번호를 기억하고 있으면 새 입력이 모두 "오래된 입력"으로 무시된다.
	 */
	public void resetInput(int playerId) {
		Human h = humans.get(playerId);
		if (h != null) {
			h.lastSeq = -1;
			h.mx = 0;
			h.my = 0;
		}
	}

	// ---------------------------------------------------------------- 좀비

	public List<Zombie> zombies() {
		return zombies;
	}

	public int wave() {
		return waves.wave();
	}

	/** 출현 지점 중심에서 조금 흩어서 만든다. 완전히 같은 위치면 서로 밀어낼 방향을 정할 수 없기 때문이다. */
	Zombie spawnZombie(GameMap.Tile tile, double speed) {
		double jx = (random.nextDouble() - 0.5) * 0.3;
		double jy = (random.nextDouble() - 0.5) * 0.3;
		Zombie z = new Zombie(nextZombieId++, tile.cx() + jx, tile.cy() + jy, speed);
		zombies.add(z);
		return z;
	}

	/** 테스트·측정용: 원하는 위치에 좀비를 직접 놓는다. */
	public Zombie placeZombie(double x, double y, double speed) {
		Zombie z = new Zombie(nextZombieId++, x, y, speed);
		zombies.add(z);
		return z;
	}

	// ---------------------------------------------------------------- 이벤트

	void emit(GameEvent event) {
		events.add(event);
	}

	/** 이번 틱에 생긴 이벤트를 꺼내고 비운다. */
	public List<GameEvent> drainEvents() {
		if (events.isEmpty()) {
			return List.of();
		}
		List<GameEvent> out = List.copyOf(events);
		events.clear();
		return out;
	}

	// ---------------------------------------------------------------- 한 틱

	/** @param time 라운드 시작 후 초 */
	public void step(double time) {
		moveHumans();
		waves.update(time, this);
		grid.rebuild(zombies);
		steering.prepare(this);
		moveZombies();
		grid.rebuild(zombies);
		if (time >= Rules.SPAWN_PROTECTION_SECONDS) {
			infect();
		}
	}

	private void moveHumans() {
		double step = Rules.PLAYER_SPEED * Rules.DT;
		for (Human h : humans.values()) {
			if (h.infected || (h.mx == 0 && h.my == 0)) {
				continue;
			}
			double[] p = TileCollider.move(map, h.x, h.y, Rules.PLAYER_RADIUS, h.mx * step, h.my * step);
			h.x = p[0];
			h.y = p[1];
		}
	}

	/**
	 * 원하는 방향(흐름장) + 주변 좀비와 겹치지 않으려는 힘(분리)을 더해서 움직인다.
	 * 분리 힘을 위치 보정이 아니라 방향에 더하는 이유: 위치를 직접 밀면 벽 안으로 밀려 들어갈 수 있는데,
	 * 방향에 섞으면 이동은 항상 TileCollider를 거치므로 벽을 뚫지 않는다.
	 */
	private void moveZombies() {
		double minDist = Rules.ZOMBIE_RADIUS * 2;
		for (int i = 0; i < zombies.size(); i++) {
			Zombie z = zombies.get(i);
			steering.desiredDirection(z, this, dir);

			double sx = 0;
			double sy = 0;
			int cx = (int) Math.floor(z.x);
			int cy = (int) Math.floor(z.y);
			for (int gy = cy - 1; gy <= cy + 1; gy++) {
				for (int gx = cx - 1; gx <= cx + 1; gx++) {
					for (int j = grid.first(gx, gy); j != SpatialGrid.NONE; j = grid.next(j)) {
						if (j == i) {
							continue;
						}
						Zombie o = zombies.get(j);
						double dx = z.x - o.x;
						double dy = z.y - o.y;
						double d = Math.hypot(dx, dy);
						if (d < minDist && d > 1e-9) {
							double push = (minDist - d) / minDist;
							sx += dx / d * push;
							sy += dy / d * push;
						}
					}
				}
			}

			double mx = dir[0] + sx * SEPARATION_WEIGHT;
			double my = dir[1] + sy * SEPARATION_WEIGHT;
			double len = Math.hypot(mx, my);
			if (len < 1e-9) {
				continue;
			}
			if (len > 1) {
				mx /= len;
				my /= len;
			}
			double step = z.speed * Rules.DT;
			double[] p = TileCollider.move(map, z.x, z.y, Rules.ZOMBIE_RADIUS, mx * step, my * step);
			z.x = p[0];
			z.y = p[1];
		}
	}

	/** 감염 판정: 인간(최대 8명)마다 주변 3×3 칸의 좀비만 본다. 원 두 개가 겹치면 감염. */
	private void infect() {
		double contact = Rules.PLAYER_RADIUS + Rules.ZOMBIE_RADIUS;
		for (Human h : humans.values()) {
			if (!h.isTargetable()) {
				continue;
			}
			int cx = (int) Math.floor(h.x);
			int cy = (int) Math.floor(h.y);
			search:
			for (int gy = cy - 1; gy <= cy + 1; gy++) {
				for (int gx = cx - 1; gx <= cx + 1; gx++) {
					for (int j = grid.first(gx, gy); j != SpatialGrid.NONE; j = grid.next(j)) {
						Zombie z = zombies.get(j);
						if (Math.hypot(h.x - z.x, h.y - z.y) < contact) {
							h.infected = true;
							h.mx = 0;
							h.my = 0;
							emit(GameEvent.infected(h.playerId, z.id));
							break search;
						}
					}
				}
			}
		}
	}
}
