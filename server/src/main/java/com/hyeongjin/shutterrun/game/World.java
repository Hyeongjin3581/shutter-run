package com.hyeongjin.shutterrun.game;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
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
 * 인간 이동 → 탈출 판정 → 아이템 줍기 → 발사(명중·넉백·처치·드롭) → 셔터·웨이브 → 흐름장 갱신 → 좀비 이동·능력
 * → 침 이동 → 좀비 공격(피해) → 소생
 * - 발사를 좀비 이동보다 먼저 두는 이유: 플레이어가 화면에서 본 위치(직전 스냅숏)에 더 가까운 상태로 판정하기 위해서.
 * - 피해 판정을 좀비 이동 뒤에 두는 이유: 이번 틱에 실제로 닿은 결과를 바로 반영하기 위해서.
 * - 탈출 판정을 피해 판정보다 먼저 두어서, 셔터에 들어간 같은 틱에 좀비에게 닿으면 탈출을 인정한다(플레이어에게 관대한 쪽).
 *
 * 층(1층·2층·계단)이 있는 맵의 규칙(GameMap.levels):
 * - 이동: 움직이는 것의 층은 움직이기 전 중심이 놓인 칸의 층이다. 1층에 있으면 2층 칸이, 2층에 있으면 1층 칸이 벽처럼 막고,
 *   계단 위에서는 진짜 벽·바리케이드만 막는다(Terrain.forPosition). 그래서 두 층은 계단으로만 오간다. 좀비 길찾기(흐름장)도 같다.
 * - 사격: 2층에서 쏜 탄은 1층·계단 위를 지나가며 어느 층의 좀비든 맞힌다. 1층(계단 포함)에서 쏜 탄은 2층 칸에서 막히고
 *   2층 위의 좀비를 맞히지 못한다. 좀비의 침·시야도 같은 원칙이다.
 * - 접촉 피해·부머 폭발·아이템 줍기·소생은 두 쪽의 층이 맞을 때(같은 층이거나 한쪽이 계단)만 일어난다.
 * 층이 없는 맵에서는 이 규칙이 모두 꺼져서 예전과 똑같이 동작한다.
 */
public final class World {

	/** 좀비끼리 겹침을 풀어 주는 힘의 세기. 클수록 좀비가 덜 뭉친다. */
	private static final double SEPARATION_WEIGHT = 1.5;
	/**
	 * 시각 비교 여유(초). 연사 간격(예: 소총 0.25초 = 5틱)이 틱의 정확한 배수일 때, 0.05를 더해 가며 만든 시각이
	 * 부동소수점 오차로 아주 조금 모자라 한 틱 늦게 쏘는 일을 막는다.
	 */
	private static final double TIME_EPS = 1e-6;
	/** 레이캐스트 한 걸음(타일). 좀비 반지름(0.35)보다 충분히 작아야 사이로 빠져나가지 않는다. */
	private static final double RAY_STEP = 0.1;

	// 특수좀비 능력 수치(설명은 ZombieType의 description과 같다)
	static final double SPIT_SIGHT = 6.0;
	static final double SPIT_COOLDOWN = 2.5;
	static final double SCREAM_SIGHT = 8.0;
	static final double SCREAM_RADIUS = 7.0;
	static final double SCREAM_COOLDOWN = 8.0;
	static final double SCREAM_BOOST_SECONDS = 3.0;
	static final double SCREAM_BOOST = 1.5;
	static final double CHARGE_SIGHT = 6.0;
	static final double CHARGE_WINDUP = 0.7;
	static final double CHARGE_SECONDS = 0.8;
	static final double CHARGE_SPEED = 9.0;
	static final double CHARGE_COOLDOWN = 4.0;
	static final double CHARGE_WALL_STUN = 1.5;
	static final int CHARGE_DAMAGE = 2;

	private final GameMap map;
	private final Terrain terrain;
	private final Random random;
	private final Map<Integer, Human> humans = new LinkedHashMap<>();
	private final List<Zombie> zombies = new ArrayList<>();
	private final List<Item> items = new ArrayList<>();
	private final List<Spit> spits = new ArrayList<>();
	private final List<GameEvent> events = new ArrayList<>();
	private final SpatialGrid grid;
	private final FlowFieldSteering steering;
	private Difficulty difficulty = Difficulty.NORMAL;
	private WaveDirector waves;
	private boolean exitOpen;
	/** 이번 판에 열릴 탈출구 후보 번호(map.exitZones()). 셔터가 열리기 전에는 클라이언트에 알려 주지 않는다. */
	private int exitIndex;
	private int nextZombieId = 1;
	private int nextItemId = 1;
	private final double[] dir = new double[2];
	/** 한 발에 맞은 좀비(관통이면 여러 마리)와 맞은 거리. 매 발 비워서 다시 쓴다. */
	private final List<Zombie> hits = new ArrayList<>();
	private final List<Double> hitDist = new ArrayList<>();
	private final double[] pos = new double[2];

	/** 좀비 위치를 기억하는 프레임 수(틱). 0.05초 × 10 = 0.5초로 LAG_COMP_MAX_SECONDS보다 길게 둔다. */
	static final int HISTORY = 10;
	/** 프레임(틱 끝)마다의 라운드 시각. 원형 버퍼 */
	private final double[] frameTimes = new double[HISTORY];
	/** 지금까지 기록한 프레임 수 */
	private long frameCount;

	public World(GameMap map) {
		this(map, new Random());
	}

	/** 테스트에서는 시드를 고정한 Random을 넣어 결과를 매번 같게 만든다. */
	public World(GameMap map, Random random) {
		this.map = map;
		this.terrain = new Terrain(map);
		this.random = random;
		this.grid = new SpatialGrid(map.width(), map.height());
		this.steering = new FlowFieldSteering(terrain);
		this.waves = new WaveDirector(difficulty, random);
		this.exitIndex = random.nextInt(map.exitZones().size());
	}

	/** 난이도를 정하고 웨이브를 처음부터 다시 센다. 판을 시작할 때(clear 뒤) 부른다. */
	public void setDifficulty(Difficulty difficulty) {
		this.difficulty = difficulty;
		this.waves = new WaveDirector(difficulty, random);
	}

	public Difficulty difficulty() {
		return difficulty;
	}

	/** 가장 가까운 인간까지의 걸음 수(고정 벽만 본 흐름장). 갈 수 없으면 FlowField.UNREACHABLE */
	int spawnDistance(int tx, int ty) {
		return steering.bashField().distAt(tx, ty);
	}

	public GameMap map() {
		return map;
	}

	public Terrain terrain() {
		return terrain;
	}

	public boolean isExitOpen() {
		return exitOpen;
	}

	public int exitIndex() {
		return exitIndex;
	}

	/** 테스트용: 열릴 탈출구 후보를 정한다. */
	public void setExitIndex(int index) {
		this.exitIndex = index;
	}

	public GameMap.ExitZone exitZone() {
		return map.exitZones().get(exitIndex);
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

	/**
	 * (x, y)에 있는 것이 걸어가서 닿을 수 있는 층(같은 층이거나 한쪽이 계단)의 사람 중 가장 가까운 사람.
	 * 층이 없는 맵에서는 nearestTargetableHuman과 같다.
	 */
	public Human nearestReachableHuman(double x, double y) {
		if (!map.hasLevels()) {
			return nearestTargetableHuman(x, y);
		}
		Human best = null;
		double bestD = Double.MAX_VALUE;
		for (Human h : humans.values()) {
			if (!h.isTargetable() || !map.levelsMeet(h.x, h.y, x, y)) {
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

	/** 이번 판에 남아 있는 사람 수(탈출한 사람은 뺀다. 쓰러진 사람은 살아날 수 있으므로 센다) */
	int activeHumans() {
		int n = 0;
		for (Human h : humans.values()) {
			if (!h.escaped) {
				n++;
			}
		}
		return n;
	}

	/** (x, y)가 탈출하지 않은 누군가의 화면 안에 들어오는가(카메라 범위 + 여유). 좀비 출현 위치를 고를 때 쓴다. */
	boolean visibleToAnyHuman(double x, double y) {
		for (Human h : humans.values()) {
			if (!h.escaped && Math.abs(h.x - x) <= Rules.VIEW_HALF_WIDTH && Math.abs(h.y - y) <= Rules.VIEW_HALF_HEIGHT) {
				return true;
			}
		}
		return false;
	}

	/** 한 판을 새로 시작할 때. 이번 판에 열릴 탈출구도 새로 고른다. */
	public void clear() {
		humans.clear();
		zombies.clear();
		items.clear();
		spits.clear();
		events.clear();
		terrain.clear();
		waves = new WaveDirector(difficulty, random);
		exitOpen = false;
		exitIndex = random.nextInt(map.exitZones().size());
		nextZombieId = 1;
		nextItemId = 1;
		frameCount = 0;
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

	/**
	 * 입력 + 그 순간 화면이 그리던 라운드 시각(viewTime). 사격 판정을 이 시각의 좀비 위치로 한다(지연 보정).
	 * 숫자가 아니면 보정 없이 판정한다. 값은 fire()에서 LAG_COMP_MAX_SECONDS 안으로 잘라서 쓴다.
	 */
	public void setInput(int playerId, long seq, double mx, double my, double aim, boolean fire, double viewTime) {
		setInput(playerId, seq, mx, my, aim, fire, viewTime, Double.NaN);
	}

	/** aimDist: 조준점까지의 거리. 바리케이드 칸을 직접 겨누고 쏘면 그 바리케이드를 깎는다(fire 참고). */
	public void setInput(int playerId, long seq, double mx, double my, double aim, boolean fire, double viewTime,
			double aimDist) {
		Human h = humans.get(playerId);
		if (h == null || seq <= h.lastSeq) {
			return;
		}
		setInput(playerId, seq, mx, my, aim, fire);
		h.viewTime = viewTime;
		h.aimDist = Double.isFinite(aimDist) ? aimDist : Double.NaN;
	}

	/** 3일 차 테스트 호환용: 방아쇠를 당기지 않은 입력 */
	public void setInput(int playerId, long seq, double mx, double my, double aim) {
		setInput(playerId, seq, mx, my, aim, false);
	}

	/** 가진 총으로 바꿔 든다. 없는 총이면 false. 바꾸면 하던 재장전은 취소된다. */
	public boolean equip(int playerId, Gun gun) {
		Human h = humans.get(playerId);
		if (h == null || gun == null || !h.owns(gun)) {
			return false;
		}
		switchGun(h, gun);
		return true;
	}

	private static void switchGun(Human h, Gun gun) {
		if (h.gun != gun) {
			h.gun = gun;
			h.reloadUntil = 0;
		}
	}

	/** 테스트·측정용: 총을 주고(탄 가득) 바로 든다. */
	public void giveGun(int playerId, Gun gun) {
		Human h = humans.get(playerId);
		if (h != null) {
			h.owned[gun.ordinal()] = true;
			h.refill(gun);
			switchGun(h, gun);
		}
	}

	/** 테스트·측정용: 사람을 원하는 위치로 옮긴다. */
	public void teleport(int playerId, double x, double y) {
		Human h = humans.get(playerId);
		if (h != null) {
			h.x = x;
			h.y = y;
		}
	}

	/** 테스트·측정용: 바리케이드 개수를 정한다. */
	public void giveBarricades(int playerId, int count) {
		Human h = humans.get(playerId);
		if (h != null) {
			h.barricades = count;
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

	// ---------------------------------------------------------------- 바리케이드

	/**
	 * 바라보는 방향으로 BARRICADE_PLACE_DISTANCE 떨어진 칸에 바리케이드를 세운다(6 키).
	 * 빈 바닥이어야 하고, 사람(쓰러진 사람 포함)·좀비·아이템과 겹치지 않아야 하며, 탈출구 후보 칸에는 세울 수 없다.
	 *
	 * @return 세웠으면 true
	 */
	public boolean placeBarricade(int playerId) {
		Human h = humans.get(playerId);
		if (h == null) {
			return false;
		}
		int tx = (int) Math.floor(h.x + Math.cos(h.aim) * Rules.BARRICADE_PLACE_DISTANCE);
		int ty = (int) Math.floor(h.y + Math.sin(h.aim) * Rules.BARRICADE_PLACE_DISTANCE);
		return placeBarricadeAt(playerId, tx, ty);
	}

	/**
	 * 마우스로 고른 칸(tx, ty)에 바리케이드를 세운다(6 키 → 설치 모드 → 클릭).
	 * 그 칸 중심이 내 위치에서 BARRICADE_BUILD_RANGE 안이어야 하고, 내가 서 있는 칸이 아니어야 하며, 빈 바닥이어야 한다.
	 */
	public boolean placeBarricadeAt(int playerId, int tx, int ty) {
		Human h = humans.get(playerId);
		if (h == null || !h.isTargetable() || h.barricades <= 0) {
			return false;
		}
		if (Math.hypot(tx + 0.5 - h.x, ty + 0.5 - h.y) > Rules.BARRICADE_BUILD_RANGE) {
			return false;
		}
		if ((tx == (int) Math.floor(h.x) && ty == (int) Math.floor(h.y)) || !tileClear(tx, ty)) {
			return false;
		}
		if (!terrain.place(tx, ty)) {
			return false;
		}
		h.barricades--;
		emit(GameEvent.built(h.playerId, tx, ty));
		return true;
	}

	/** 타일 (tx, ty)에 사람·좀비·아이템이 걸쳐 있지 않은가 */
	private boolean tileClear(int tx, int ty) {
		for (Human o : humans.values()) {
			if (!o.escaped && overlapsTile(o.x, o.y, Rules.PLAYER_RADIUS, tx, ty)) {
				return false;
			}
		}
		for (Zombie z : zombies) {
			if (overlapsTile(z.x, z.y, Rules.ZOMBIE_RADIUS, tx, ty)) {
				return false;
			}
		}
		for (Item it : items) {
			if ((int) Math.floor(it.x) == tx && (int) Math.floor(it.y) == ty) {
				return false;
			}
		}
		return true;
	}

	private static boolean overlapsTile(double x, double y, double r, int tx, int ty) {
		return x + r > tx && x - r < tx + 1 && y + r > ty && y - r < ty + 1;
	}

	// ---------------------------------------------------------------- 좀비·아이템·침

	public List<Zombie> zombies() {
		return zombies;
	}

	public List<Item> items() {
		return items;
	}

	public List<Spit> spits() {
		return spits;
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

	/** 테스트용: 아이템을 바닥에 놓는다. */
	public Item placeItem(ItemType type, double x, double y) {
		Item it = new Item(nextItemId++, type, x, y, Double.MAX_VALUE);
		items.add(it);
		return it;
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
		pickupItems();
		grid.rebuild(zombies);
		fire(time);
		if (!exitOpen && time >= Rules.EXIT_OPEN_AT) {
			exitOpen = true;
			emit(GameEvent.exitOpened(exitIndex));
			waves.startRush(time);
		}
		waves.update(time, this);
		grid.rebuild(zombies);
		steering.prepare(this);
		moveZombies(time);
		grid.rebuild(zombies);
		moveSpits(time);
		if (time >= Rules.SPAWN_PROTECTION_SECONDS) {
			attackHumans(time);
		}
		updateRevives(time);
		zombies.removeIf(z -> z.dead); // 부머 자폭 등으로 이번 틱에 죽은 좀비
		items.removeIf(it -> time >= it.expiresAt);
		recordHistory(time);
	}

	// ---------------------------------------------------------------- 사격 판정 지연 보정

	/**
	 * 틱 끝의 좀비 위치를 기록한다. 이 위치가 같은 틱 스냅숏으로 나가므로, 화면이 보간해서 그리는 위치와 같은 기준이다.
	 */
	private void recordHistory(double time) {
		int i = (int) (frameCount % HISTORY);
		frameTimes[i] = time;
		for (Zombie z : zombies) {
			z.histX[i] = z.x;
			z.histY[i] = z.y;
			z.histFrame[i] = frameCount;
		}
		frameCount++;
	}

	/**
	 * 좀비가 라운드 시각 t에 있던 위치(기록된 두 프레임 사이를 선형 보간 — 화면의 보간과 같은 방식).
	 * t가 마지막 기록 이후거나, 그 시각에 아직 없던 좀비면 지금 위치.
	 */
	private void positionAt(Zombie z, double t, double[] out) {
		out[0] = z.x;
		out[1] = z.y;
		if (frameCount == 0 || Double.isNaN(t)) {
			return;
		}
		long newest = frameCount - 1;
		long oldest = Math.max(0, frameCount - HISTORY);
		if (t >= frameTimes[(int) (newest % HISTORY)]) {
			return;
		}
		long a = oldest;
		for (long f = newest; f >= oldest; f--) {
			if (frameTimes[(int) (f % HISTORY)] <= t) {
				a = f;
				break;
			}
		}
		long b = Math.min(a + 1, newest);
		int ia = (int) (a % HISTORY);
		int ib = (int) (b % HISTORY);
		if (z.histFrame[ia] != a || z.histFrame[ib] != b) {
			return; // 그때는 없던 좀비
		}
		double ta = frameTimes[ia];
		double tb = frameTimes[ib];
		double k = tb > ta ? Math.min(1, Math.max(0, (t - ta) / (tb - ta))) : 0;
		out[0] = z.histX[ia] + (z.histX[ib] - z.histX[ia]) * k;
		out[1] = z.histY[ia] + (z.histY[ib] - z.histY[ia]) * k;
	}

	/** 쏜 사람이 보던 시각을 지금 기준으로 최대 LAG_COMP_MAX_SECONDS 전까지만 인정한다. */
	private static double rewindTime(Human h, double time) {
		if (Double.isNaN(h.viewTime)) {
			return Double.NaN;
		}
		return Math.min(time, Math.max(time - Rules.LAG_COMP_MAX_SECONDS, h.viewTime));
	}

	/** 총과 상관없이 같은 속도로 움직인다. 바리케이드에도 막힌다. 층이 있는 맵에서는 다른 층 칸에도 막힌다(계단으로만 오간다). */
	private void moveHumans() {
		double step = Rules.PLAYER_SPEED * Rules.DT;
		for (Human h : humans.values()) {
			if (!h.isTargetable() || (h.mx == 0 && h.my == 0)) {
				continue;
			}
			double[] p = TileCollider.move(terrain.forPosition(h.x, h.y), h.x, h.y, Rules.PLAYER_RADIUS, h.mx * step,
					h.my * step);
			h.x = p[0];
			h.y = p[1];
		}
	}

	/** 셔터가 열린 뒤 이번 판의 탈출구 타일에 발이 닿으면 탈출. 맵에서 빠지고 더는 공격받지 않는다. */
	private void checkEscape() {
		if (!exitOpen) {
			return;
		}
		GameMap.ExitZone zone = exitZone();
		for (Human h : humans.values()) {
			if (h.isTargetable() && zone.contains((int) Math.floor(h.x), (int) Math.floor(h.y))) {
				h.escaped = true;
				h.mx = 0;
				h.my = 0;
				h.fire = false;
				emit(GameEvent.escaped(h.playerId));
			}
		}
	}

	// ---------------------------------------------------------------- 아이템

	/** 아이템 가까이 가면 줍는다. 쓸모없는 아이템(체력이 가득할 때 구급상자 등)은 남겨 둔다(동료가 주울 수 있게). */
	private void pickupItems() {
		if (items.isEmpty()) {
			return;
		}
		for (Human h : humans.values()) {
			if (!h.isTargetable()) {
				continue;
			}
			Iterator<Item> it = items.iterator();
			while (it.hasNext()) {
				Item item = it.next();
				if (Math.hypot(item.x - h.x, item.y - h.y) <= Rules.PICKUP_RADIUS
						&& map.levelsMeet(item.x, item.y, h.x, h.y) && apply(h, item.type)) {
					it.remove();
					emit(GameEvent.pickup(h.playerId, item.type));
				}
			}
		}
	}

	/** 아이템 효과를 적용한다. 쓸모가 없으면 false(줍지 않음) */
	private static boolean apply(Human h, ItemType type) {
		switch (type) {
			case SMG, RIFLE, MINIGUN -> {
				Gun g = type.gun();
				int gi = g.ordinal();
				if (!h.owned[gi]) {
					h.owned[gi] = true;
					h.refill(g);
					switchGun(h, g); // 새 총은 바로 든다
					return true;
				}
				if (h.mag[gi] < g.magazine() || h.reserve[gi] < g.reserve()) {
					h.refill(g);
					return true;
				}
				return false;
			}
			case MEDKIT -> {
				if (h.hp >= Rules.PLAYER_HP) {
					return false;
				}
				h.hp++;
				return true;
			}
			case AMMO -> {
				boolean any = false;
				for (Gun g : Gun.values()) {
					int gi = g.ordinal();
					if (h.owned[gi] && g.reserve() != Gun.INFINITE && h.reserve[gi] < g.reserve()) {
						h.reserve[gi] = Math.min(g.reserve(), h.reserve[gi] + g.magazine() * 2);
						any = true;
					}
				}
				return any;
			}
			case BARRICADE -> {
				if (h.barricades >= Rules.MAX_BARRICADES_HELD) {
					return false;
				}
				h.barricades = Math.min(Rules.MAX_BARRICADES_HELD, h.barricades + ItemType.BARRICADES_PER_PICKUP);
				return true;
			}
		}
		return false;
	}

	/**
	 * 쓰러진 좀비가 아이템을 떨어뜨릴지 정한다. 바닥에 너무 많으면 가장 오래된 것부터 지운다.
	 * 탄창은 처치한 사람이 탄을 쓰는 총(권총 말고)을 가졌을 때만 떨어진다. 권총만 있으면 아무도 못 줍고 바닥에 쌓이기 때문이다.
	 */
	private void maybeDrop(Zombie z, Human killer, double time) {
		ItemType type = ItemType.roll(random.nextDouble(), z.type.dropFactor());
		if (type == null || (type == ItemType.AMMO && !usesAmmo(killer))) {
			return;
		}
		if (items.size() >= Rules.MAX_ITEMS) {
			items.remove(0);
		}
		items.add(new Item(nextItemId++, type, round2(z.x), round2(z.y), time + Rules.ITEM_LIFETIME));
	}

	/** 예비 탄이 무한이 아닌 총(권총 말고)을 가졌는가 */
	private static boolean usesAmmo(Human h) {
		for (Gun g : Gun.values()) {
			if (h.owned[g.ordinal()] && g.reserve() != Gun.INFINITE) {
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- 발사

	/**
	 * 탄약 규칙: 한 발 쏠 때마다 탄창에서 1 빠진다. 탄창이 비면 자동으로 재장전을 시작하고,
	 * 재장전 시간 동안은 쏠 수 없다. 재장전은 예비 탄에서 채우며 권총은 예비 탄이 무한이다.
	 * 예비 탄까지 다 쓴 총은 더 쏠 수 없다(다른 총으로 바꾸거나 탄창 아이템을 주워야 한다).
	 *
	 * 방아쇠를 당기고 있고 연사 간격이 지났고 탄창에 탄이 있으면 한 발 쏜다.
	 * 판정: 조준 방향으로 RAY_STEP씩 나아가며 고정 벽까지의 거리(또는 사거리)를 구하고, 그 안에서 광선이 처음 닿는 좀비 원을 맞힌다.
	 * 바리케이드는 통과한다. 좀비 위치는 쏜 사람이 보던 시각으로 되돌린 위치를 쓴다(지연 보정, positionAt). 넉백·피해는 지금의 좀비에 준다.
	 * 관통 총(소총)은 첫 좀비에서 멈추지 않고 줄지어 선 좀비를 최대 Gun.PIERCE_LIMIT번 뚫는다(한 발에 최대 3마리, 한 마리에 한 번씩).
	 * 마지막으로 맞은 좀비에서 탄이 멈춘다. 그보다 적게 맞으면 벽·사거리 끝까지 간다.
	 * 층이 있는 맵: 2층에서 쏜 탄은 1층 위를 지나가며 어느 층의 좀비든 맞히고, 1층(계단 포함)에서 쏜 탄은 2층 칸에서 벽처럼 막힌다.
	 * 플레이어에게 반동은 없고, 맞은 좀비만 넉백·잠깐 멈춤을 받는다.
	 */
	private void fire(double time) {
		boolean killedAny = false;
		for (Human h : humans.values()) {
			if (!h.isTargetable()) {
				continue;
			}
			if (h.reloadUntil > 0 && time + TIME_EPS >= h.reloadUntil) {
				finishReload(h);
			}
			if (h.reloadRequested) {
				h.reloadRequested = false;
				startReload(h, time);
			}
			if (!h.fire || time + TIME_EPS < h.nextFireAt || h.reloadUntil > 0) {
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

			// 1) 벽(고정 벽)이나 사거리 끝까지 갈 수 있는 거리. 가는 길에 바리케이드가 있고, 쏜 사람이 그 칸을 직접 겨눴으면
			//    탄은 그 바리케이드에서 멈춘다(겨누지 않았으면 지금처럼 통과 — 뒤에서 좀비를 쏠 수 있게).
			int shotLevel = map.shotLevelAt(h.x, h.y);
			double free = 0;
			int bx = Integer.MIN_VALUE;
			int by = Integer.MIN_VALUE;
			for (double d = RAY_STEP; d <= gun.range(); d += RAY_STEP) {
				int tx = (int) Math.floor(h.x + dx * d);
				int ty = (int) Math.floor(h.y + dy * d);
				if (map.isWall(tx, ty) || blocksShot(shotLevel, tx, ty)) {
					break; // 고정 벽, 또는 1층에서 쏜 탄이 2층 칸(난간 아래 벽)에 닿음
				}
				if (bx == Integer.MIN_VALUE && terrain.isBarricade(tx, ty) && aimsAtTile(h, tx, ty)) {
					bx = tx;
					by = ty;
					break;
				}
				free = d;
			}
			// 2) 그 안에서 광선이 닿는 좀비(보던 시각의 위치), 가까운 순
			double rewind = rewindTime(h, time);
			collectHits(h.x, h.y, dx, dy, free, rewind, shotLevel);
			// 한 발이 맞힐 수 있는 좀비 수: 보통 1마리, 관통 총은 1 + PIERCE_LIMIT마리. 그만큼 맞히면 탄은 마지막 좀비에서 멈춘다.
			int maxHits = gun.maxHits();
			if (hits.size() > maxHits) {
				hits.subList(maxHits, hits.size()).clear();
				hitDist.subList(maxHits, hitDist.size()).clear();
			}
			boolean stopped = hits.size() == maxHits;
			double end = stopped ? hitDist.get(maxHits - 1) : free;
			double ex = h.x + dx * end;
			double ey = h.y + dy * end;
			emit(GameEvent.shot(h.playerId, round2(h.x), round2(h.y), round2(ex), round2(ey),
					hits.isEmpty() ? null : hits.get(0).id));
			// 3) 좀비에 막히지 않고 겨눈 바리케이드까지 갔으면 바리케이드를 깎는다(총마다 정해진 발수에 부서짐)
			boolean hitBarricade = bx != Integer.MIN_VALUE && !stopped;
			if (hitBarricade) {
				emit(GameEvent.barricadeHit(h.playerId, bx, by));
				if (terrain.damage(bx, by, Rules.BARRICADE_HP / gun.barricadeShots() + 1e-9)) {
					emit(GameEvent.broken(bx, by));
				}
			}
			// 4) 범위 공격(바주카포): 터진 곳 ±blastHalf 타일 안의 좀비 모두. 직접 맞은 좀비도 여기서 한 번만 맞는다.
			if (gun.blastHalf() > 0) {
				emit(GameEvent.blast(h.playerId, round2(ex), round2(ey)));
				collectBlast(ex, ey, gun.blastHalf(), rewind, shotLevel);
			}
			for (int k = 0; k < hits.size(); k++) {
				Zombie hit = hits.get(k);
				if (k > 0 || gun.blastHalf() > 0) {
					emit(GameEvent.hit(hit.id));
				}
				hit.hp -= gun.damage();
				double kv = Rules.knockbackSpeed(gun.knockback()) * hit.type.knockbackTaken();
				double kx = dx;
				double ky = dy;
				if (gun.blastHalf() > 0) { // 폭발: 중심에서 바깥쪽으로 밀린다
					double ox = hit.x - ex;
					double oy = hit.y - ey;
					double ol = Math.hypot(ox, oy);
					if (ol > 1e-6) {
						kx = ox / ol;
						ky = oy / ol;
					}
				}
				hit.kvx += kx * kv;
				hit.kvy += ky * kv;
				hit.stunUntil = Math.max(hit.stunUntil, time + Rules.ZOMBIE_STUN_SECONDS);
				if (hit.hp <= 0 && !hit.dead) {
					hit.dead = true;
					killedAny = true;
					emit(GameEvent.killed(h.playerId, hit.id, hit.type));
					maybeDrop(hit, h, time);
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

	/** 쏜 사람이 마우스로 그 타일을 가리키고 있는가(조준점이 타일 안, 0.3타일 여유) */
	private static boolean aimsAtTile(Human h, int tx, int ty) {
		if (Double.isNaN(h.aimDist)) {
			return false;
		}
		double ax = h.x + Math.cos(h.aim) * h.aimDist;
		double ay = h.y + Math.sin(h.aim) * h.aimDist;
		double m = 0.3;
		return ax >= tx - m && ax <= tx + 1 + m && ay >= ty - m && ay <= ty + 1 + m;
	}

	/** 1층(계단 포함)에서 쏜 탄은 2층 칸을 지나가지 못한다. 2층에서 쏜 탄은 층에 막히지 않는다. */
	private boolean blocksShot(int shotLevel, int tx, int ty) {
		return shotLevel != GameMap.LEVEL_UPPER && map.levelAt(tx, ty) == GameMap.LEVEL_UPPER;
	}

	/** 사격 층 shotLevel에서 쏜 것이 (x, y)에 있는 대상을 맞힐 수 있는가: 1층에서는 2층 칸 위의 대상을 맞히지 못한다. */
	private boolean canHitAt(int shotLevel, double x, double y) {
		return shotLevel == GameMap.LEVEL_UPPER || map.levelAt(x, y) != GameMap.LEVEL_UPPER;
	}

	/**
	 * 범위 공격: (cx, cy) 중심 가로·세로 ±half 안의 좀비(보던 시각의 위치)를 hits에 담는다. 넉백은 폭발 중심에서 바깥쪽으로.
	 * 1층에서 쏜 폭발은 2층 위의 좀비에게 닿지 않는다.
	 */
	private void collectBlast(double cx, double cy, double half, double t, int shotLevel) {
		hits.clear();
		hitDist.clear();
		for (Zombie z : zombies) {
			if (z.dead) {
				continue;
			}
			positionAt(z, t, pos);
			if (Math.abs(pos[0] - cx) <= half && Math.abs(pos[1] - cy) <= half && canHitAt(shotLevel, pos[0], pos[1])) {
				hits.add(z);
				hitDist.add(0.0);
			}
		}
	}

	/**
	 * (ox, oy)에서 (dx, dy) 방향으로 maxDist까지 가는 광선이 닿는 좀비를 가까운 순으로 hits·hitDist에 담는다.
	 * 좀비 위치는 라운드 시각 t의 위치(positionAt). 원(반지름 ZOMBIE_RADIUS)과 광선의 교차를 직접 계산한다.
	 * shotLevel: 쏜 사람의 사격 층(canHitAt).
	 */
	private void collectHits(double ox, double oy, double dx, double dy, double maxDist, double t, int shotLevel) {
		hits.clear();
		hitDist.clear();
		double r2 = Rules.ZOMBIE_RADIUS * Rules.ZOMBIE_RADIUS;
		for (Zombie z : zombies) {
			if (z.dead) {
				continue;
			}
			positionAt(z, t, pos);
			if (!canHitAt(shotLevel, pos[0], pos[1])) {
				continue; // 1층에서 쏜 탄은 2층 위의 좀비를 맞히지 못한다
			}
			double cx = pos[0] - ox;
			double cy = pos[1] - oy;
			double along = cx * dx + cy * dy; // 광선 방향으로 좀비 중심까지
			double perp2 = cx * cx + cy * cy - along * along; // 광선에서 중심까지 거리의 제곱
			if (perp2 > r2) {
				continue;
			}
			double half = Math.sqrt(r2 - perp2);
			double entry = along - half;
			double exit = along + half;
			if (exit < RAY_STEP || entry > maxDist) {
				continue;
			}
			double d = Math.max(0, entry);
			int k = 0;
			while (k < hitDist.size() && hitDist.get(k) <= d) {
				k++;
			}
			hits.add(k, z);
			hitDist.add(k, d);
		}
	}

	// ---------------------------------------------------------------- 좀비 이동·능력

	/**
	 * 원하는 방향(흐름장) + 주변 좀비와 겹치지 않으려는 힘(분리)을 더해서 움직인다.
	 * 분리 힘을 위치 보정이 아니라 방향에 더하는 이유: 위치를 직접 밀면 벽 안으로 밀려 들어갈 수 있는데,
	 * 방향에 섞으면 이동은 항상 TileCollider를 거치므로 벽을 뚫지 않는다.
	 * 넉백 중인 좀비는 넉백 속도로만 움직이고, 멈춤 시간 동안은 추적하지 않는다.
	 * 가려는 칸이 바리케이드면 때린다(바리케이드로 완전히 막혔을 때만 그쪽으로 간다 — FlowFieldSteering 참고).
	 */
	private void moveZombies(double time) {
		double minDist = Rules.ZOMBIE_RADIUS * 2;
		for (int i = 0; i < zombies.size(); i++) {
			Zombie z = zombies.get(i);
			if (z.dead) {
				continue;
			}

			if (z.kvx != 0 || z.kvy != 0) {
				double[] p = TileCollider.move(terrain.forPosition(z.x, z.y), z.x, z.y, Rules.ZOMBIE_RADIUS,
						z.kvx * Rules.DT, z.kvy * Rules.DT);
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
			if (useAbility(z, time)) {
				continue; // 이번 틱은 능력을 쓰느라(침, 움츠림, 돌진) 걷지 않는다.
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
			double speed = z.speed * (time < z.boostUntil ? SCREAM_BOOST : 1);
			double step = speed * Rules.DT;
			double[] p = TileCollider.move(terrain.forPosition(z.x, z.y), z.x, z.y, Rules.ZOMBIE_RADIUS, mx * step,
					my * step);
			z.x = p[0];
			z.y = p[1];
			bashBarricade(z, time);
		}
	}

	/** 좀비가 가려는 방향 바로 앞 칸이 바리케이드면 때린다. 부서지면 broken 이벤트 */
	private void bashBarricade(Zombie z, double time) {
		if (dir[0] == 0 && dir[1] == 0) {
			return;
		}
		double reach = Rules.ZOMBIE_RADIUS + 0.25;
		int bx = (int) Math.floor(z.x + dir[0] * reach);
		int by = (int) Math.floor(z.y + dir[1] * reach);
		if (terrain.isBarricade(bx, by) && terrain.damage(bx, by, z.type.wallDamage() * Rules.DT)) {
			emit(GameEvent.broken(bx, by));
		}
	}

	/**
	 * 특수좀비 능력. 이번 틱에 걷지 않아야 하면 true.
	 * - 스피터: 6타일 안에 사람이 보이면 멈춰 서서 2.5초마다 침을 뱉는다.
	 * - 비명 좀비: 8타일 안에 사람이 보이면 8초마다 비명. 주변 7타일 좀비가 3초 동안 1.5배 빨라진다(걷기는 계속).
	 * - 돌격 좀비: 6타일 안에 사람이 보이면 0.7초 움츠렸다가 0.8초 동안 직선으로 돌진. 벽에 부딪히면 1.5초 기절.
	 * "보인다" = 두 점 사이에 고정 벽이 없다(바리케이드 너머는 보인다).
	 */
	private boolean useAbility(Zombie z, double time) {
		switch (z.type) {
			case SPITTER -> {
				Human t = nearestTargetableHuman(z.x, z.y);
				if (t == null || Math.hypot(t.x - z.x, t.y - z.y) > SPIT_SIGHT || !lineOfSight(z.x, z.y, t.x, t.y)) {
					return false;
				}
				if (time >= z.actionAt) {
					double d = Math.hypot(t.x - z.x, t.y - z.y);
					spits.add(new Spit(z.id, z.x, z.y, (t.x - z.x) / d, (t.y - z.y) / d, map.shotLevelAt(z.x, z.y)));
					z.actionAt = time + SPIT_COOLDOWN;
				}
				return true;
			}
			case SCREAMER -> {
				if (time < z.actionAt) {
					return false;
				}
				Human t = nearestTargetableHuman(z.x, z.y);
				if (t != null && Math.hypot(t.x - z.x, t.y - z.y) <= SCREAM_SIGHT && lineOfSight(z.x, z.y, t.x, t.y)) {
					for (Zombie o : zombies) {
						if (o != z && !o.dead && Math.hypot(o.x - z.x, o.y - z.y) <= SCREAM_RADIUS) {
							o.boostUntil = time + SCREAM_BOOST_SECONDS;
						}
					}
					z.actionAt = time + SCREAM_COOLDOWN;
					emit(GameEvent.scream(z.id, round2(z.x), round2(z.y)));
				}
				return false;
			}
			case CHARGER -> {
				return charge(z, time);
			}
			default -> {
				return false;
			}
		}
	}

	private boolean charge(Zombie z, double time) {
		if (z.mode == Zombie.MODE_WINDUP) {
			if (time >= z.modeUntil) {
				z.mode = Zombie.MODE_CHARGE;
				z.modeUntil = time + CHARGE_SECONDS;
			}
			return true;
		}
		if (z.mode == Zombie.MODE_CHARGE) {
			double step = CHARGE_SPEED * Rules.DT;
			double[] p = TileCollider.move(terrain.forPosition(z.x, z.y), z.x, z.y, Rules.ZOMBIE_RADIUS, z.cdx * step,
					z.cdy * step);
			double moved = Math.hypot(p[0] - z.x, p[1] - z.y);
			z.x = p[0];
			z.y = p[1];
			if (moved < step * 0.5) {
				// 벽(또는 바리케이드)에 부딪힘: 기절. 바리케이드면 크게 깎는다.
				int bx = (int) Math.floor(z.x + z.cdx * (Rules.ZOMBIE_RADIUS + 0.25));
				int by = (int) Math.floor(z.y + z.cdy * (Rules.ZOMBIE_RADIUS + 0.25));
				if (terrain.isBarricade(bx, by) && terrain.damage(bx, by, Rules.BARRICADE_HP / 2)) {
					emit(GameEvent.broken(bx, by));
				}
				z.mode = Zombie.MODE_NORMAL;
				z.stunUntil = time + CHARGE_WALL_STUN;
				z.actionAt = time + CHARGE_COOLDOWN;
			} else if (time >= z.modeUntil) {
				z.mode = Zombie.MODE_NORMAL;
				z.actionAt = time + CHARGE_COOLDOWN;
			}
			return true;
		}
		if (time < z.actionAt) {
			return false;
		}
		Human t = nearestTargetableHuman(z.x, z.y);
		if (t == null) {
			return false;
		}
		double d = Math.hypot(t.x - z.x, t.y - z.y);
		if (d > CHARGE_SIGHT || d < 1e-6 || !lineOfSight(z.x, z.y, t.x, t.y)) {
			return false;
		}
		// 움츠리기 시작할 때 방향을 정한다. 그동안 옆으로 비키면 피할 수 있다.
		z.mode = Zombie.MODE_WINDUP;
		z.modeUntil = time + CHARGE_WINDUP;
		z.cdx = (t.x - z.x) / d;
		z.cdy = (t.y - z.y) / d;
		return true;
	}

	/**
	 * (x1, y1)에서 (x2, y2)가 보이는가: 두 점 사이에 고정 벽이 없다(0.25타일 간격으로 확인).
	 * 층이 있는 맵: 1층(계단 포함)에서 볼 때는 2층 칸이 시야를 막고, 2층 위의 대상은 보이지 않는다. 2층에서는 아래가 다 보인다.
	 */
	boolean lineOfSight(double x1, double y1, double x2, double y2) {
		int fromLevel = map.shotLevelAt(x1, y1);
		if (!canHitAt(fromLevel, x2, y2)) {
			return false;
		}
		double d = Math.hypot(x2 - x1, y2 - y1);
		int n = (int) Math.ceil(d / 0.25);
		for (int i = 1; i < n; i++) {
			double t = i / (double) n;
			int tx = (int) Math.floor(x1 + (x2 - x1) * t);
			int ty = (int) Math.floor(y1 + (y2 - y1) * t);
			if (map.isWall(tx, ty) || blocksShot(fromLevel, tx, ty)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * 침 이동: 한 틱을 두 번에 나눠 움직여(0.175타일씩) 사람을 건너뛰지 않게 한다.
	 * 침은 뱉은 좀비의 층을 가진다: 1층 침은 2층 칸에 막히고 2층 사람을 맞히지 못한다. 2층 침은 아래로 날아가 누구든 맞힌다.
	 */
	private void moveSpits(double time) {
		Iterator<Spit> it = spits.iterator();
		while (it.hasNext()) {
			Spit s = it.next();
			boolean gone = false;
			for (int sub = 0; sub < 2 && !gone; sub++) {
				s.x += s.vx * Rules.DT / 2;
				s.y += s.vy * Rules.DT / 2;
				s.traveled += Spit.SPEED * Rules.DT / 2;
				int stx = (int) Math.floor(s.x);
				int sty = (int) Math.floor(s.y);
				if (terrain.isWall(stx, sty) || blocksShot(s.level, stx, sty) || s.traveled > Spit.RANGE) {
					gone = true;
					break;
				}
				for (Human h : humans.values()) {
					if (h.isTargetable() && Math.hypot(h.x - s.x, h.y - s.y) <= Spit.HIT_RADIUS
							&& canHitAt(s.level, h.x, h.y)) {
						if (time >= h.hurtUntil && time >= Rules.SPAWN_PROTECTION_SECONDS) {
							damage(h, 1, s.zombieId, time);
						}
						gone = true;
						break;
					}
				}
			}
			if (gone) {
				it.remove();
			}
		}
	}

	// ---------------------------------------------------------------- 피해·소생

	/**
	 * 좀비 공격: 인간(최대 8명)마다 주변 3×3 칸의 좀비만 본다. 원 두 개가 겹치면 그 좀비의 피해만큼 체력 감소
	 * (일반 1, 탱커 2, 돌진 중인 돌격 좀비 2). 맞은 뒤 1초는 다시 맞지 않는다(겹친 채로 순식간에 여러 번 맞지 않게).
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
				int amount = attacker.mode == Zombie.MODE_CHARGE ? CHARGE_DAMAGE : attacker.type.damage();
				damage(h, amount, attacker.id, time);
			}
		}
	}

	/** 부머 폭발: 반경 안의 살아 있는 인간에게 1 피해(맞은 뒤 무적 시간 중이면 무시). 층이 다른 사람(난간 위·아래)은 맞지 않는다. */
	private void explode(Zombie boomer, double time) {
		emit(GameEvent.exploded(boomer.id, round2(boomer.x), round2(boomer.y)));
		for (Human h : humans.values()) {
			if (h.isTargetable() && time >= h.hurtUntil && time >= Rules.SPAWN_PROTECTION_SECONDS
					&& Math.hypot(h.x - boomer.x, h.y - boomer.y) <= ZombieType.BOOMER_RADIUS
					&& map.levelsMeet(h.x, h.y, boomer.x, boomer.y)) {
				damage(h, 1, boomer.id, time);
			}
		}
	}

	/** 체력이 0이 되면 쓰러진다. 주운 총·바리케이드를 잃고, 동료가 곁에 와서 살려 줄 때까지 그 자리에 남는다. */
	private void damage(Human h, int amount, int zombieId, double time) {
		h.hp = Math.max(0, h.hp - amount);
		h.hurtUntil = time + Rules.HURT_INVULNERABLE_SECONDS;
		emit(GameEvent.hurt(h.playerId, h.hp));
		if (h.hp <= 0) {
			h.dead = true;
			h.mx = 0;
			h.my = 0;
			h.fire = false;
			h.reviveProgress = 0;
			h.loseItems();
			emit(GameEvent.died(h.playerId, zombieId));
		}
	}

	/**
	 * 소생: 쓰러진 사람 곁(REVIVE_RADIUS)에 살아 있는 동료가 있으면 진행이 쌓이고, 아무도 없으면 0으로 돌아간다.
	 * REVIVE_SECONDS가 되면 체력 REVIVE_HP로 일어난다(권총만, 잠깐 무적). 여러 명이 곁에 있어도 빨라지지 않는다.
	 */
	private void updateRevives(double time) {
		for (Human h : humans.values()) {
			if (!h.dead || h.escaped) {
				continue;
			}
			Human helper = null;
			for (Human o : humans.values()) {
				if (o != h && o.isTargetable() && Math.hypot(o.x - h.x, o.y - h.y) <= Rules.REVIVE_RADIUS
						&& map.levelsMeet(o.x, o.y, h.x, h.y)) {
					helper = o;
					break;
				}
			}
			if (helper == null) {
				h.reviveProgress = 0;
				continue;
			}
			h.reviveProgress += Rules.DT;
			if (h.reviveProgress >= Rules.REVIVE_SECONDS - 1e-9) {
				h.dead = false;
				h.hp = Rules.REVIVE_HP;
				h.hurtUntil = time + Rules.REVIVE_INVULNERABLE_SECONDS;
				h.reviveProgress = 0;
				h.mx = 0;
				h.my = 0;
				h.fire = false;
				emit(GameEvent.revived(h.playerId, helper.playerId));
			}
		}
	}

	private Zombie touchingZombie(Human h, double contact) {
		int cx = (int) Math.floor(h.x);
		int cy = (int) Math.floor(h.y);
		for (int gy = cy - 1; gy <= cy + 1; gy++) {
			for (int gx = cx - 1; gx <= cx + 1; gx++) {
				for (int j = grid.first(gx, gy); j != SpatialGrid.NONE; j = grid.next(j)) {
					Zombie z = zombies.get(j);
					if (!z.dead && Math.hypot(h.x - z.x, h.y - z.y) < contact && map.levelsMeet(h.x, h.y, z.x, z.y)) {
						return z; // 층이 다르면(난간 위·아래) 닿아도 공격하지 못한다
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
