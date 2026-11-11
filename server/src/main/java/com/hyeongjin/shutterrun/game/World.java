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
 * 한 틱(step)의 순서:
 * 인간 이동 → 탈출 판정 → 발사(명중·넉백·처치) → 셔터·웨이브 → 흐름장 갱신 → 좀비 이동 → 좀비 공격(피해)
 * - 발사를 좀비 이동보다 먼저 두는 이유: 플레이어가 화면에서 본 위치(직전 스냅숏)에 더 가까운 상태로 판정하기 위해서.
 * - 피해 판정을 좀비 이동 뒤에 두는 이유: 이번 틱에 실제로 닿은 결과를 바로 반영하기 위해서.
 * - 탈출 판정을 피해 판정보다 먼저 두어서, 셔터에 들어간 같은 틱에 좀비에게 닿으면 탈출을 인정한다(플레이어에게 관대한 쪽).
 */
public final class World {

	/** 좀비끼리 겹침을 풀어 주는 힘의 세기. 클수록 좀비가 덜 뭉친다. */
	private static final double SEPARATION_WEIGHT = 1.5;
	/** 레이캐스트 한 걸음(타일). 좀비 반지름(0.35)보다 충분히 작아야 사이로 빠져나가지 않는다. */
	private static final double RAY_STEP = 0.1;

	private final GameMap map;
	private final Random random;
	private final Map<Integer, Human> humans = new LinkedHashMap<>();
	private final List<Zombie> zombies = new ArrayList<>();
	private final List<GameEvent> events = new ArrayList<>();
	private final SpatialGrid grid;
	private final FlowFieldSteering steering;
	private Difficulty difficulty = Difficulty.NORMAL;
	private WaveDirector waves;
	private boolean exitOpen;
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
		this.waves = new WaveDirector(difficulty, random);
	}

	/** 난이도를 정하고 웨이브를 처음부터 다시 센다. 판을 시작할 때(clear 뒤) 부른다. */
	public void setDifficulty(Difficulty difficulty) {
		this.difficulty = difficulty;
		this.waves = new WaveDirector(difficulty, random);
	}

	public Difficulty difficulty() {
		return difficulty;
	}

	/** 가장 가까운 인간까지의 걸음 수(흐름장). 갈 수 없으면 FlowField.UNREACHABLE */
	int flowDistance(int tx, int ty) {
		return steering.field().distAt(tx, ty);
	}

	public GameMap map() {
		return map;
	}

	public boolean isExitOpen() {
		return exitOpen;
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
		waves = new WaveDirector(difficulty, random);
		exitOpen = false;
		nextZombieId = 1;
	}

	/**
	 * 입력 반영. 클라이언트 값은 믿지 않는다:
	 * 숫자가 아니면 0, 방향 벡터 길이가 1보다 크면 1로 줄인다. 그래서 속도는 항상 서버의 PLAYER_SPEED 이하다.
	 * 시퀀스 번호가 이전 것보다 작거나 같으면 무시한다(늦게 도착한 오래된 입력).
	 */
	public void setInput(int playerId, long seq, double mx, double my, double aim, boolean fire) {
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
		h.fire = fire;
		if (Double.isFinite(aim)) {
			h.aim = Math.IEEEremainder(aim, 2 * Math.PI);
		}
	}

	/** 3일 차 테스트 호환용: 방아쇠를 당기지 않은 입력 */
	public void setInput(int playerId, long seq, double mx, double my, double aim) {
		setInput(playerId, seq, mx, my, aim, false);
	}

	/** 들고 있는 총 바꾸기. 보유 여부(크레딧·구매)는 Room이 확인한 뒤 부른다. 바꾸면 하던 재장전은 취소된다. */
	public void equip(int playerId, Gun gun) {
		Human h = humans.get(playerId);
		if (h != null && h.gun != gun) {
			h.gun = gun;
			h.reloadUntil = 0;
		}
	}

	/** 재장전 요청(R 키). 실제 시작은 다음 step에서 탄창·예비 탄을 보고 정한다. */
	public void reload(int playerId) {
		Human h = humans.get(playerId);
		if (h != null) {
			h.reloadRequested = true;
		}
	}

	/** 연결이 끊긴 플레이어는 그 자리에 멈춰 있게 한다(설계 문서 4.4). 방아쇠도 놓는다. */
	public void stop(int playerId) {
		Human h = humans.get(playerId);
		if (h != null) {
			h.mx = 0;
			h.my = 0;
			h.fire = false;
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
			h.fire = false;
		}
	}

	// ---------------------------------------------------------------- 좀비

	public List<Zombie> zombies() {
		return zombies;
	}

	public int wave() {
		return waves.wave();
	}

	/** 출현 위치(타일 중심)에서 조금 흩어서 만든다. 완전히 같은 위치면 서로 밀어낼 방향을 정할 수 없기 때문이다. */
	Zombie spawnZombie(double x, double y, double speed, ZombieType type) {
		double jx = (random.nextDouble() - 0.5) * 0.3;
		double jy = (random.nextDouble() - 0.5) * 0.3;
		Zombie z = new Zombie(nextZombieId++, type, x + jx, y + jy, speed);
		zombies.add(z);
		return z;
	}

	/** 테스트·측정용: 원하는 위치에 좀비를 직접 놓는다. */
	public Zombie placeZombie(double x, double y, double speed) {
		return placeZombie(x, y, speed, ZombieType.NORMAL);
	}

	public Zombie placeZombie(double x, double y, double speed, ZombieType type) {
		Zombie z = new Zombie(nextZombieId++, type, x, y, speed);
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
		checkEscape();
		grid.rebuild(zombies);
		fire(time);
		if (!exitOpen && time >= Rules.EXIT_OPEN_AT) {
			exitOpen = true;
			emit(GameEvent.exitOpened());
			waves.startFinalWave(this);
		}
		waves.update(time, this);
		grid.rebuild(zombies);
		steering.prepare(this);
		moveZombies(time);
		grid.rebuild(zombies);
		if (time >= Rules.SPAWN_PROTECTION_SECONDS) {
			attackHumans(time);
		}
		zombies.removeIf(z -> z.dead); // 부머 자폭 등으로 이번 틱에 죽은 좀비
	}

	/** 들고 있는 총에 따라 속도가 달라진다(미니건 50%). */
	private void moveHumans() {
		for (Human h : humans.values()) {
			if (!h.isTargetable() || (h.mx == 0 && h.my == 0)) {
				continue;
			}
			double step = Rules.PLAYER_SPEED * h.gun.moveMultiplier() * Rules.DT;
			double[] p = TileCollider.move(map, h.x, h.y, Rules.PLAYER_RADIUS, h.mx * step, h.my * step);
			h.x = p[0];
			h.y = p[1];
		}
	}

	/** 셔터가 열린 뒤 탈출 타일(E)에 발이 닿으면 탈출. 맵에서 빠지고 더는 공격받지 않는다. */
	private void checkEscape() {
		if (!exitOpen) {
			return;
		}
		for (Human h : humans.values()) {
			if (h.isTargetable() && isExitTile((int) Math.floor(h.x), (int) Math.floor(h.y))) {
				h.escaped = true;
				h.mx = 0;
				h.my = 0;
				h.fire = false;
				emit(GameEvent.escaped(h.playerId));
			}
		}
	}

	private boolean isExitTile(int tx, int ty) {
		for (GameMap.Tile t : map.exits()) {
			if (t.x() == tx && t.y() == ty) {
				return true;
			}
		}
		return false;
	}

	/**
	 * 탄약 규칙: 한 발 쏠 때마다 탄창에서 1 빠진다. 탄창이 비면 자동으로 재장전을 시작하고,
	 * 재장전 시간 동안은 쏠 수 없다. 재장전은 예비 탄에서 채우며 권총은 예비 탄이 무한이다.
	 * 예비 탄까지 다 쓴 총은 더 쏠 수 없다(다른 총으로 바꿔야 한다).
	 *
	 * 방아쇠를 당기고 있고 연사 간격이 지났고 탄창에 탄이 있으면 한 발 쏜다.
	 * 레이캐스트: 조준 방향으로 RAY_STEP씩 나아가며 벽에 막히거나 사거리가 끝날 때까지,
	 * 주변 칸(공간 격자)의 좀비 중 원 안에 들어온 첫 좀비를 맞힌다. 관통은 없다.
	 * 플레이어에게 반동은 없고, 맞은 좀비만 넉백·잠깐 멈춤을 받는다.
	 */
	private void fire(double time) {
		boolean killedAny = false;
		for (Human h : humans.values()) {
			if (!h.isTargetable()) {
				continue;
			}
			if (h.reloadUntil > 0 && time >= h.reloadUntil) {
				finishReload(h);
			}
			if (h.reloadRequested) {
				h.reloadRequested = false;
				startReload(h, time);
			}
			if (!h.fire || time < h.nextFireAt || h.reloadUntil > 0) {
				continue;
			}
			Gun gun = h.gun;
			int gi = gun.ordinal();
			if (h.mag[gi] == 0) {
				startReload(h, time);
				continue;
			}
			h.mag[gi]--;
			h.nextFireAt = time + gun.interval();
			if (h.mag[gi] == 0) {
				startReload(h, time); // 마지막 탄을 쏘면 바로 재장전 시작
			}
			double angle = h.aim + (gun.spread() > 0 ? (random.nextDouble() * 2 - 1) * gun.spread() : 0);
			double dx = Math.cos(angle);
			double dy = Math.sin(angle);

			Zombie hit = null;
			double ex = h.x;
			double ey = h.y;
			for (double d = RAY_STEP; d <= gun.range(); d += RAY_STEP) {
				double px = h.x + dx * d;
				double py = h.y + dy * d;
				if (map.isWall((int) Math.floor(px), (int) Math.floor(py))) {
					break;
				}
				ex = px;
				ey = py;
				hit = zombieAt(px, py);
				if (hit != null) {
					break;
				}
			}
			emit(GameEvent.shot(h.playerId, round2(h.x), round2(h.y), round2(ex), round2(ey),
					hit == null ? null : hit.id));
			if (hit != null) {
				hit.hp -= gun.damage();
				double kv = Rules.knockbackSpeed(gun.knockback()) * hit.type.knockbackTaken();
				hit.kvx += dx * kv;
				hit.kvy += dy * kv;
				hit.stunUntil = time + Rules.ZOMBIE_STUN_SECONDS;
				if (hit.hp <= 0 && !hit.dead) {
					hit.dead = true;
					killedAny = true;
					emit(GameEvent.killed(h.playerId, hit.id, hit.type));
					if (hit.type == ZombieType.BOOMER) {
						explode(hit, time); // 쏴서 쓰러뜨려도 터진다. 가까이서 쏘면 휘말린다.
					}
				}
			}
		}
		if (killedAny) {
			zombies.removeIf(z -> z.dead);
		}
	}

	/** 탄창이 가득하거나, 이미 재장전 중이거나, 예비 탄이 없으면 시작하지 않는다. */
	private void startReload(Human h, double time) {
		Gun gun = h.gun;
		int gi = gun.ordinal();
		if (h.reloadUntil > 0 || h.mag[gi] >= gun.magazine() || h.reserve[gi] == 0) {
			return;
		}
		h.reloadUntil = time + gun.reloadSeconds();
	}

	private void finishReload(Human h) {
		Gun gun = h.gun;
		int gi = gun.ordinal();
		int need = gun.magazine() - h.mag[gi];
		int take = h.reserve[gi] == Gun.INFINITE ? need : Math.min(need, h.reserve[gi]);
		h.mag[gi] += take;
		if (h.reserve[gi] != Gun.INFINITE) {
			h.reserve[gi] -= take;
		}
		h.reloadUntil = 0;
	}

	/** (x, y)가 몸 안에 들어 있는 살아 있는 좀비. 주변 3×3 칸만 본다. */
	private Zombie zombieAt(double x, double y) {
		int cx = (int) Math.floor(x);
		int cy = (int) Math.floor(y);
		double r2 = Rules.ZOMBIE_RADIUS * Rules.ZOMBIE_RADIUS;
		for (int gy = cy - 1; gy <= cy + 1; gy++) {
			for (int gx = cx - 1; gx <= cx + 1; gx++) {
				for (int j = grid.first(gx, gy); j != SpatialGrid.NONE; j = grid.next(j)) {
					Zombie z = zombies.get(j);
					if (!z.dead && (z.x - x) * (z.x - x) + (z.y - y) * (z.y - y) <= r2) {
						return z;
					}
				}
			}
		}
		return null;
	}

	/**
	 * 원하는 방향(흐름장) + 주변 좀비와 겹치지 않으려는 힘(분리)을 더해서 움직인다.
	 * 분리 힘을 위치 보정이 아니라 방향에 더하는 이유: 위치를 직접 밀면 벽 안으로 밀려 들어갈 수 있는데,
	 * 방향에 섞으면 이동은 항상 TileCollider를 거치므로 벽을 뚫지 않는다.
	 * 넉백 중인 좀비는 넉백 속도로만 움직이고, 멈춤 시간 동안은 추적하지 않는다.
	 */
	private void moveZombies(double time) {
		double minDist = Rules.ZOMBIE_RADIUS * 2;
		for (int i = 0; i < zombies.size(); i++) {
			Zombie z = zombies.get(i);

			if (z.kvx != 0 || z.kvy != 0) {
				double[] p = TileCollider.move(map, z.x, z.y, Rules.ZOMBIE_RADIUS, z.kvx * Rules.DT, z.kvy * Rules.DT);
				z.x = p[0];
				z.y = p[1];
				z.kvx *= Rules.KNOCKBACK_DECAY;
				z.kvy *= Rules.KNOCKBACK_DECAY;
				if (Math.hypot(z.kvx, z.kvy) < 0.05) {
					z.kvx = 0;
					z.kvy = 0;
				}
			}
			if (time < z.stunUntil) {
				continue;
			}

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

	/**
	 * 좀비 공격: 인간(최대 8명)마다 주변 3×3 칸의 좀비만 본다. 원 두 개가 겹치면 그 좀비의 피해만큼 체력 감소
	 * (일반·러너·부머 1, 탱커 2). 맞은 뒤 1초는 다시 맞지 않는다(겹친 채로 순식간에 여러 번 맞지 않게).
	 * 부머는 닿는 순간 자폭해서 반경 안의 모두에게 피해를 준다.
	 */
	private void attackHumans(double time) {
		double contact = Rules.PLAYER_RADIUS + Rules.ZOMBIE_RADIUS;
		for (Human h : humans.values()) {
			if (!h.isTargetable() || time < h.hurtUntil) {
				continue;
			}
			Zombie attacker = touchingZombie(h, contact);
			if (attacker == null) {
				continue;
			}
			if (attacker.type == ZombieType.BOOMER) {
				attacker.dead = true;
				explode(attacker, time);
			} else {
				damage(h, attacker.type.damage(), attacker.id, time);
			}
		}
	}

	/** 부머 폭발: 반경 안의 살아 있는 인간에게 1 피해(맞은 뒤 무적 시간 중이면 무시) */
	private void explode(Zombie boomer, double time) {
		emit(GameEvent.exploded(boomer.id, round2(boomer.x), round2(boomer.y)));
		for (Human h : humans.values()) {
			if (h.isTargetable() && time >= h.hurtUntil && time >= Rules.SPAWN_PROTECTION_SECONDS
					&& Math.hypot(h.x - boomer.x, h.y - boomer.y) <= ZombieType.BOOMER_RADIUS) {
				damage(h, 1, boomer.id, time);
			}
		}
	}

	private void damage(Human h, int amount, int zombieId, double time) {
		h.hp = Math.max(0, h.hp - amount);
		h.hurtUntil = time + Rules.HURT_INVULNERABLE_SECONDS;
		emit(GameEvent.hurt(h.playerId, h.hp));
		if (h.hp <= 0) {
			h.dead = true;
			h.mx = 0;
			h.my = 0;
			h.fire = false;
			emit(GameEvent.died(h.playerId, zombieId));
		}
	}

	private Zombie touchingZombie(Human h, double contact) {
		int cx = (int) Math.floor(h.x);
		int cy = (int) Math.floor(h.y);
		for (int gy = cy - 1; gy <= cy + 1; gy++) {
			for (int gx = cx - 1; gx <= cx + 1; gx++) {
				for (int j = grid.first(gx, gy); j != SpatialGrid.NONE; j = grid.next(j)) {
					Zombie z = zombies.get(j);
					if (!z.dead && Math.hypot(h.x - z.x, h.y - z.y) < contact) {
						return z;
					}
				}
			}
		}
		return null;
	}

	private static double round2(double v) {
		return Math.round(v * 100) / 100.0;
	}
}
