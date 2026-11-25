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
 * 한 판의 흐름과 좀비 능력은 규칙서 docs/stage-spec.md를 따른다(웨이브 → 150초에 탈출 셔터 → 탈출 러시, 좀비 8종).
 *
 * 한 틱(step)의 순서:
 * 인간 이동 → 아이템 줍기 → 발사(명중·넉백·처치·드롭·산성액) → 탈출 판정·좀비 출현(웨이브·러시) → 흐름장 갱신 → 좀비 이동·능력
 * → 좀비 폭탄 이동 → 좀비 공격(피해·돌진) → 산성액 피해 → 소생
 * - 발사를 좀비 이동보다 먼저 두는 이유: 플레이어가 화면에서 본 위치(직전 스냅숏)에 더 가까운 상태로 판정하기 위해서.
 * - 피해 판정을 좀비 이동 뒤에 두는 이유: 이번 틱에 실제로 닿은 결과를 바로 반영하기 위해서.
 *
 * 높이가 있는 맵의 규칙(규칙서 docs/heights-spec.md, GameMap.floorAt):
 * - 이동: 사람·좀비는 발 높이 z와 위쪽 속도 vz를 가진다. 0.35까지의 턱은 걸어 오르고, 그보다 높은 바닥은 벽처럼 막히며,
 *   1.0보다 낮은 곳으로는 걸어서 못 나간다(난간). 뛰면(JUMP_V) 낮은 상자에 오르고, 상자에서 2층으로 오르고, 난간을 넘어 떨어진다.
 *   좀비는 흐름장이 가리키는 쪽에 그런 턱·난간이 있으면 스스로 뛴다.
 * - 사격·시야·침: "보이면 맞는다". 총구(눈)에서 대상 가슴까지의 선분이 바닥에 가리지 않으면 닿는다. 위아래 조준은 서버가 맞춘다.
 * - 접촉 피해·돌진·산성액·아이템 줍기·소생은 높이 차가 1.2 이하일 때만 일어난다.
 * 높이가 없는 맵에서는 모든 바닥이 0이라 예전과 똑같이 움직이고, 점프만 더해진다.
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
	/** 좀비 자동 점프: 흐름장 방향으로 이만큼 앞의 바닥을 보고, 이 높이까지의 턱이면 뛰어오른다. */
	private static final double JUMP_LOOKAHEAD = 0.6;
	private static final double JUMP_REACH = 0.95;
	/** 좀비의 한 틱 걸음을 이 길이 이하로 나눠 옮긴다(가파른 계단에서 막히지 않게) */
	private static final double SUBSTEP = 0.1;
	/** 받치고 있는 칸을 찾을 때 발 높이와 바닥 높이를 같다고 보는 오차 */
	private static final double SUPPORT_EPS = 0.05;
	/** 좀비끼리 서로 미는 것은 발 높이 차가 이보다 작을 때만 */
	private static final double SEPARATION_HEIGHT = 1.0;
	/** 이 틱 수보다 오래 막혀 있으면(0.3초) 번호가 큰 좀비에게 밀리지 않는다 */
	private static final int STUCK_TICKS = 6;
	/** 이 틱 수보다 오래 막혀 있으면(2초) 지금 칸의 가운데로 물러나 다시 길을 잡는다 */
	private static final int RECENTER_TICKS = 40;
	/** 건물 안에서 뛰었을 때 지붕 아래에 남기는 틈 */
	private static final double CEILING_GAP = 0.01;

	// 특수좀비 능력 수치(규칙서 docs/stage-spec.md 3장, 설명은 ZombieType의 description과 같다)
	/** 러너: 이 주기마다 SPRINT_SECONDS 동안 SPRINT_FACTOR배 빠르게. 첫 달리기는 나온 뒤 SPRINT_FIRST초 */
	static final double SPRINT_EVERY = 7.0;
	static final double SPRINT_SECONDS = 2.0;
	static final double SPRINT_FACTOR = 1.5;
	static final double SPRINT_FIRST = 1.5;
	/** 탱커: 이 주기마다 GUARD_SECONDS 동안 받는 피해가 TANK_GUARD_FACTOR배. 첫 방어는 나온 뒤 GUARD_EVERY초 */
	static final double GUARD_EVERY = 12.0;
	static final double GUARD_SECONDS = 3.0;
	static final double TANK_GUARD_FACTOR = 0.6;
	/** 스피터: 이 거리 안에 보이는 사람에게 이 간격으로 좀비 폭탄 */
	static final double SPIT_SIGHT = 6.0;
	static final double SPIT_COOLDOWN = 3.5;
	/** 비명: 이 거리 안에 사람이 보이면 SHOUT_SECONDS 동안 소리친다. DEAF_RADIUS 안의 사람은 DEAF_MIN~DEAF_MAX초 동안 소리가 막힌다 */
	static final double SCREAM_SIGHT = 8.0;
	static final double SCREAM_COOLDOWN = 15.0;
	static final double SHOUT_SECONDS = 0.8;
	static final double DEAF_RADIUS = 9.0;
	static final double DEAF_MIN = 3.0;
	static final double DEAF_MAX = 4.0;
	/** 원피스: CLOAK_EVERY마다 CLOAK_MIN~CLOAK_MAX초 동안 반투명해진다(보이는 것만 달라지고 판정은 그대로). 첫 번째는 나온 뒤 CLOAK_FIRST초 */
	static final double CLOAK_EVERY = 10.0;
	static final double CLOAK_MIN = 2.0;
	static final double CLOAK_MAX = 3.0;
	static final double CLOAK_FIRST = 2.0;
	/** 돌격: 이 거리 안에 사람이 보이면 CHARGE_WINDUP 동안 움츠렸다가 CHARGE_SPEED로 최대 CHARGE_SECONDS 돌진. 맞은 사람은 CHARGE_DAMAGE만큼 닳는다 */
	static final double CHARGE_SIGHT = 10.0;
	static final double CHARGE_WINDUP = 3.0;
	static final double CHARGE_SECONDS = 1.0;
	static final double CHARGE_SPEED = 8.0;
	static final double CHARGE_COOLDOWN = 8.0;
	static final int CHARGE_DAMAGE = 66;
	static final double CHARGE_WALL_STUN = 1.5;

	private final GameMap map;
	private final Terrain terrain;
	private final Random random;
	private final Map<Integer, Human> humans = new LinkedHashMap<>();
	private final List<Zombie> zombies = new ArrayList<>();
	private final List<Item> items = new ArrayList<>();
	private final List<Spit> spits = new ArrayList<>();
	private final List<Acid> acids = new ArrayList<>();
	private final List<GameEvent> events = new ArrayList<>();
	private final SpatialGrid grid;
	private final FlowFieldSteering steering;
	/** 이번 틱에 좀비가 걸으려던 방향(사다리 오르기 판정용). moveZombies가 좀비마다 채운다 */
	private final double[] want = new double[2];
	private Difficulty difficulty = Difficulty.NORMAL;
	private WaveDirector waves;
	private boolean exitOpen;
	/** 이번 판에 열릴 탈출구 후보(맵의 exitZones 번호). 판마다 무작위로 정한다 */
	private int exitIndex;
	private int nextZombieId = 1;
	private int nextItemId = 1;
	private final double[] dir = new double[2];
	/** 한 발에 맞은 좀비(관통이면 여러 마리)와 맞은 거리. 매 발 비워서 다시 쓴다. */
	private final List<Zombie> hits = new ArrayList<>();
	private final List<Double> hitDist = new ArrayList<>();
	private final double[] pos = new double[2];
	private final MoverSolid mover = new MoverSolid();

	/** 좀비 위치를 기억하는 프레임 수(틱). 0.05초 × 10 = 0.5초로 LAG_COMP_MAX_SECONDS보다 길게 둔다. */
	static final int HISTORY = 10;
	/** 프레임(틱 끝)마다의 라운드 시각. 원형 버퍼 */
	private final double[] frameTimes = new double[HISTORY];
	/** 지금까지 기록한 프레임 수 */
	private long frameCount;

	/** 좀비탈출 모드 맵인가(러너만 나오고 죽지 않는다, 철문, 처음부터 열린 탈출구) */
	private final boolean escape;
	/** 좀비탈출: 칸마다 시작 지점에서의 걸음 수(다른 모드에서는 null) */
	private final int[] progress;
	private final int[] gateState;
	private final double[] gateOpenAt;
	/** 셔터: 닫아야 하는데 사람이 문 칸에 있어 기다리는 중 */
	private final boolean[] gateClosing;
	/** 꾹 누르는 장치의 진행(초) */
	private final double[] gateCrank;
	private final List<GameMap.Tile> spawnPicks = new ArrayList<>();
	private boolean jumpEnabled = true;
	private boolean released;
	/** 좀비탈출: 시작 철창이 열리는 시각(없으면 0) */
	private final double startCageSeconds;
	/** 구역 효과 수치: 이 높이 미만으로 발을 딛고 있을 때만 걸린다 / 진흙 / 철조망(사람, 좀비) / 가속 / 덫 재사용 / 구급 회복량 */
	static final double RAIL_DROP = 0.5;
	static final double ZONE_HEIGHT = 0.5;
	static final double ZONE_MUD = 0.55;
	static final double ZONE_WIRE_HUMAN = 0.85;
	static final double ZONE_WIRE_ZOMBIE = 0.35;
	static final double ZONE_BOOST = 1.6;
	static final double ZONE_TRAP_COOLDOWN = 15.0;
	static final int ZONE_HEAL = 34;
	private final List<GameMap.Zone> zoneList;
	private final double[] zoneReadyAt;
	private final List<java.util.Set<Integer>> zoneUsed = new ArrayList<>();
	/** 좀비탈출: 이번 판에 내보낸 좀비 수 */
	private int escapeSpawned;
	private boolean escapeZombies = true;
	private double nextLagCheckAt;

	/** 테스트·측정용: 길찾기(흐름장) */
	FlowFieldSteering steering() {
		return steering;
	}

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
		this.escape = map.isEscape();
		this.startCageSeconds = map.gates().stream().filter(g -> GameMap.Gate.START.equals(g.kind()))
				.mapToDouble(GameMap.Gate::hold).max().orElse(0);
		this.zoneList = map.zones();
		this.zoneReadyAt = new double[zoneList.size()];
		for (int i = 0; i < zoneList.size(); i++) {
			zoneUsed.add(new java.util.HashSet<>());
		}
		this.progress = escape ? buildProgress() : null;
		this.gateState = new int[map.gates().size()];
		this.gateOpenAt = new double[map.gates().size()];
		this.gateClosing = new boolean[map.gates().size()];
		this.gateCrank = new double[map.gates().size()];
		this.exitOpen = escape; // 좀비탈출: 탈출구는 처음부터 열려 있다(끝까지 달리면 된다)
	}

	/** 난이도를 정하고 좀비 출현을 처음부터 다시 센다. 판을 시작할 때(clear 뒤) 부른다. */
	public void setDifficulty(Difficulty difficulty) {
		this.difficulty = difficulty;
		this.waves = new WaveDirector(difficulty, random);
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

	/** 지금 맵에 있는 그 종류 좀비 수 */
	int aliveOfType(ZombieType type) {
		int n = 0;
		for (Zombie z : zombies) {
			if (z.type == type && !z.dead) {
				n++;
			}
		}
		return n;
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
		if (escape) {
			h.setKit(Gun.E_SMG); // 고르지 않으면 기관단총
		}
		h.z = map.floorAt(h.x, h.y);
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
	 * 높이 z에 있는 것이 그대로 다가가 닿을 수 있는(높이 차 REACH_HEIGHT 이하) 사람 중 가장 가까운 사람.
	 * 높이가 없는 맵에서는 nearestTargetableHuman과 같다.
	 */
	public Human nearestReachableHuman(double x, double y, double z) {
		if (!map.hasLevels()) {
			return nearestTargetableHuman(x, y);
		}
		Human best = null;
		double bestD = Double.MAX_VALUE;
		for (Human h : humans.values()) {
			if (!h.isTargetable() || Math.abs(h.z - z) > Rules.REACH_HEIGHT) {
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

	/** 아직 맵에 있는 사람 수(쓰러진 사람은 살아날 수 있으므로 세고, 탈출한 사람은 뺀다). 좀비 상한 = 이 수 × 40 */
	int activeHumans() {
		int n = 0;
		for (Human h : humans.values()) {
			if (!h.escaped) {
				n++;
			}
		}
		return n;
	}

	/** (x, y)가 누군가의 화면 안에 들어오는가(카메라 범위 + 여유). 좀비 출현 위치를 고를 때 쓴다. */
	boolean visibleToAnyHuman(double x, double y) {
		for (Human h : humans.values()) {
			if (!h.escaped && Math.abs(h.x - x) <= Rules.VIEW_HALF_WIDTH && Math.abs(h.y - y) <= Rules.VIEW_HALF_HEIGHT) {
				return true;
			}
		}
		return false;
	}

	/** 한 판을 새로 시작할 때 */
	public void clear() {
		humans.clear();
		zombies.clear();
		items.clear();
		spits.clear();
		acids.clear();
		events.clear();
		terrain.clear();
		waves = new WaveDirector(difficulty, random);
		exitOpen = escape;
		exitIndex = random.nextInt(map.exitZones().size());
		java.util.Arrays.fill(gateState, GATE_CLOSED);
		java.util.Arrays.fill(gateClosing, false);
		released = false;
		java.util.Arrays.fill(zoneReadyAt, 0);
		for (java.util.Set<Integer> used : zoneUsed) {
			used.clear();
		}
		escapeSpawned = 0;
		nextLagCheckAt = 0;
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
		h.jump = false;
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

	/** jump: 스페이스를 누르고 있는가. 누르고 있으면 땅에 닿을 때마다 뛴다(moveHumans). */
	public void setInput(int playerId, long seq, double mx, double my, double aim, boolean fire, double viewTime,
			double aimDist, boolean jump) {
		Human h = humans.get(playerId);
		if (h == null || seq <= h.lastSeq) {
			return;
		}
		setInput(playerId, seq, mx, my, aim, fire, viewTime, aimDist);
		h.jump = jump;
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
			h.z = map.floorAt(x, y);
			h.vz = 0;
			h.grounded = true;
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
			h.jump = false;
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
			h.jump = false;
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

	/** 산성액 웅덩이들 */
	public List<Acid> acids() {
		return acids;
	}

	public int wave() {
		return escape ? 0 : waves.wave();
	}

	/**
	 * 출현 위치(타일 중심)에서 조금 흩어서 만든다. 완전히 같은 위치면 서로 밀어낼 방향을 정할 수 없기 때문이다.
	 * 체력은 난이도 배수를 곱한 값이다.
	 */
	Zombie spawnZombie(double x, double y, double speed, ZombieType type) {
		double jx = (random.nextDouble() - 0.5) * 0.3;
		double jy = (random.nextDouble() - 0.5) * 0.3;
		Zombie z = new Zombie(nextZombieId++, type, x + jx, y + jy, speed, difficulty.zombieHp(type));
		z.z = map.floorAt(z.x, z.y);
		zombies.add(z);
		return z;
	}

	/** 테스트·측정용: 원하는 위치에 좀비를 직접 놓는다(체력은 난이도 배수를 곱한 값). */
	public Zombie placeZombie(double x, double y, double speed) {
		return placeZombie(x, y, speed, ZombieType.NORMAL);
	}

	/** 테스트용: 체력을 정해서 좀비를 둔다(한 발에 쓰러지는 좀비가 필요할 때) */
	public Zombie placeZombie(double x, double y, double speed, ZombieType type, int hp) {
		Zombie z = placeZombie(x, y, speed, type);
		z.hp = hp;
		return z;
	}

	public Zombie placeZombie(double x, double y, double speed, ZombieType type) {
		Zombie z = new Zombie(nextZombieId++, type, x, y, speed, difficulty.zombieHp(type));
		z.z = map.floorAt(x, y);
		zombies.add(z);
		return z;
	}

	/** 테스트용: 산성액을 놓는다 */
	public void placeAcid(double x, double y, double expiresAt) {
		acids.add(new Acid(x, y, map.floorAt(x, y), expiresAt));
	}

	/** 테스트용: 아이템을 바닥에 놓는다. */
	public Item placeItem(ItemType type, double x, double y) {
		Item it = new Item(nextItemId++, type, x, y, Double.MAX_VALUE);
		items.add(it);
		return it;
	}

	// ---------------------------------------------------------------- 좀비탈출 모드(규칙서 docs/escape-spec.md)

	/** 철문 상태 */
	public static final int GATE_CLOSED = 0;
	public static final int GATE_COUNTING = 1;
	public static final int GATE_OPEN = 2;
	/** 무너진 다리(끝까지 막힘) */
	public static final int GATE_FALLEN = 3;

	/**
	 * 점프를 쓰는가. 실제 게임(Room)은 끈다 — 2026-11-20부터 점프와 뛰어서 오르는 상자·울타리를 없앴다(층 이동은 계단과 사다리).
	 * 엔진의 점프 계산은 남겨 두어서 켜면 예전처럼 동작한다(기본값 켬: 높이 규칙 테스트가 이 값을 쓴다).
	 */
	public void setJumpEnabled(boolean on) {
		jumpEnabled = on;
	}

	public boolean isEscape() {
		return escape;
	}

	/** 철문 i의 상태(GATE_*) */
	public int gateState(int i) {
		return gateState[i];
	}

	/** 버티는 중인 철문이 열릴 때까지 남은 초(그 밖에는 0) */
	public double gateRemaining(int i, double time) {
		if (map.gates().get(i).cranks()) {
			return gateState[i] == GATE_OPEN ? 0 : Math.max(0, map.gates().get(i).hold() - gateCrank[i]);
		}
		return gateState[i] == GATE_COUNTING ? Math.max(0, gateOpenAt[i] - time) : 0;
	}

	/** 꾹 누르는 장치의 진행(0~1). 그런 장치가 아니면 0 */
	public double gateProgress(int i) {
		GameMap.Gate g = map.gates().get(i);
		return g.cranks() ? Math.min(1, gateCrank[i] / Math.max(1e-9, g.hold())) : 0;
	}

	/** 좀비탈출 모드: 고른 총 하나만 들려 준다(탄 가득). 그 모드의 총이 아니면 무시한다 */
	public void setKit(int playerId, Gun gun) {
		Human h = humans.get(playerId);
		if (h != null && gun != null && gun.escape()) {
			h.setKit(gun);
		}
	}

	/** 시작 지점에서 걸어서 몇 걸음인가(철문은 열린 것으로 본다). 좀비탈출 모드에서 "누가 더 앞에 있는가"를 잰다. 못 가는 칸은 -1 */
	int progressAt(double x, double y) {
		int tx = (int) Math.floor(x);
		int ty = (int) Math.floor(y);
		if (progress == null || tx < 0 || ty < 0 || tx >= map.width() || ty >= map.height()) {
			return -1;
		}
		return progress[ty * map.width() + tx];
	}

	private int[] buildProgress() {
		// 두 겹(아래 = 바닥·건물 안, 위 = 지붕 위)으로 걸음 수를 재고, 칸마다 두 겹 가운데 작은 값을 쓴다
		int w = map.width();
		int tiles = w * map.height();
		int[] dist = new int[tiles * 2];
		java.util.Arrays.fill(dist, -1);
		java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
		for (GameMap.Tile s : map.humanSpawns()) {
			dist[s.y() * w + s.x()] = 0;
			queue.add(s.y() * w + s.x());
		}
		// 고르는 길의 문(opt: 동료가 열어 주는 지름길, 뒤늦게 열리는 측면 문)은 닫힌 것으로 본다 — 걸음 수는 늘 갈 수 있는 본선 기준이다
		boolean[] optional = new boolean[tiles];
		for (GameMap.Gate g : map.gates()) {
			if (Boolean.TRUE.equals(g.opt()) && g.opens()) {
				for (int gy = g.y(); gy < g.y() + g.h(); gy++) {
					for (int gx = g.x(); gx < g.x() + g.w(); gx++) {
						optional[gy * w + gx] = true;
					}
				}
			}
		}
		int[][] dirs = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
		while (!queue.isEmpty()) {
			int node = queue.poll();
			boolean up = node >= tiles;
			int tile = up ? node - tiles : node;
			int x = tile % w;
			int y = tile / w;
			for (int[] d : dirs) {
				int nx = x + d[0];
				int ny = y + d[1];
				if (map.isWall(nx, ny) || optional[ny * w + nx]) {
					continue;
				}
				for (int layer = 0; layer < 2; layer++) {
					int next = ny * w + nx + layer * tiles;
					if (dist[next] < 0 && map.canMove(x, y, up, nx, ny, layer == 1)) {
						dist[next] = dist[node] + 1;
						queue.add(next);
					}
				}
			}
		}
		int[] out = new int[tiles];
		for (int i = 0; i < tiles; i++) {
			int lo = dist[i];
			int hi = dist[i + tiles];
			out[i] = lo < 0 ? hi : hi < 0 ? lo : Math.min(lo, hi);
		}
		return out;
	}

	/** 가장 뒤에 있는(시작 지점에 가까운) 사람의 걸음 수. 쫓을 사람이 없으면 -1 */
	private int rearProgress() {
		int rear = -1;
		for (Human h : humans.values()) {
			if (!h.isTargetable()) {
				continue;
			}
			int p = progressAt(h.x, h.y);
			if (p >= 0 && (rear < 0 || p < rear)) {
				rear = p;
			}
		}
		return rear;
	}

	/**
	 * 좀비가 나올 곳: 가장 뒤의 사람보다 ESCAPE_SPAWN_BEHIND걸음 이상 뒤에 있고 화면에 안 보이는 출현 지점(Z) 중 사람에게 가장 가까운 것들.
	 * 그런 곳이 없거나 fromStart(처음 풀려나는 무리)이면 시작 지점에 가장 가까운 출현 지점들. 좀비는 늘 뒤에서 쫓아온다.
	 * 처음 무리를 시작 지점에서 내보내야 빨리 달린 사람이 벌어 둔 거리가 그대로 남는다.
	 */
	private GameMap.Tile escapeSpawnTile(boolean fromStart) {
		int rear = fromStart ? -1 : rearProgress();
		List<GameMap.Tile> spawns = map.zombieSpawns();
		int best = -1;
		int lowest = Integer.MAX_VALUE;
		for (GameMap.Tile t : spawns) {
			int p = progressAt(t.cx(), t.cy());
			if (p < 0) {
				continue;
			}
			lowest = Math.min(lowest, p);
			if (rear >= 0 && p <= rear - Rules.ESCAPE_SPAWN_BEHIND && !visibleToAnyHuman(t.cx(), t.cy())) {
				best = Math.max(best, p);
			}
		}
		spawnPicks.clear();
		for (GameMap.Tile t : spawns) {
			int p = progressAt(t.cx(), t.cy());
			if (p < 0) {
				continue;
			}
			if (best >= 0 ? (p <= best && p >= best - 6 && !visibleToAnyHuman(t.cx(), t.cy())) : p <= lowest + 6) {
				spawnPicks.add(t);
			}
		}
		return spawnPicks.isEmpty() ? null : spawnPicks.get(random.nextInt(spawnPicks.size()));
	}

	/** 테스트용: 좀비 출현을 끈다(사람만 달려 보는 길 확인) */
	void setEscapeZombies(boolean on) {
		escapeZombies = on;
	}

	/** 테스트용: 철문 하나를 연다 */
	void openGate(int i) {
		gateState[i] = GATE_OPEN;
		terrain.openGate(map.gates().get(i));
	}

	/** 테스트용: 발판을 누가 밟은 것처럼 장치를 세기 시작한다(길에서 벗어난 발판을 시험 주자가 밟았다고 칠 때) */
	void tripGate(int i, double time) {
		if (gateState[i] == GATE_CLOSED) {
			GameMap.Gate g = map.gates().get(i);
			gateState[i] = GATE_COUNTING;
			gateOpenAt[i] = time + g.hold();
			gateClosing[i] = GameMap.Gate.SHUT.equals(g.kind());
		}
	}

	/** 테스트용: 철문을 모두 연다 */
	void openAllGates() {
		for (int i = 0; i < gateState.length; i++) {
			if (map.gates().get(i).opens()) {
				gateState[i] = GATE_OPEN;
				terrain.openGate(map.gates().get(i));
			}
		}
	}

	/** 지금 있어야 할 좀비 수: 처음 BASE + PER_HUMAN × 인원, 그 뒤 REINFORCE_EVERY초마다 인원 수만큼 더 */
	int escapeZombieTarget(double time) {
		time -= startCageSeconds; // 시작 철창이 있으면 그만큼 늦게 풀려난다(철창이 열린 뒤의 여유는 그대로)
		if (time < Rules.ESCAPE_HEAD_START) {
			return 0;
		}
		int n = Math.max(1, humans.size());
		int waves = (int) ((time - Rules.ESCAPE_HEAD_START) / Rules.ESCAPE_REINFORCE_EVERY);
		return Math.min(Rules.ESCAPE_MAX_ZOMBIES,
				Rules.ESCAPE_BASE_ZOMBIES + Rules.ESCAPE_ZOMBIES_PER_HUMAN * n + waves * n);
	}

	/**
	 * 좀비탈출 모드의 좀비 출현: 러너만 나오고 죽지 않는다. 한 틱에 두 마리까지 내보낸다.
	 * 1초마다 한 번, 너무 뒤처진(가장 뒤의 사람보다 ESCAPE_LAG_STEPS걸음 넘게 뒤) 좀비를 화면 밖의 사람 뒤쪽 출현 지점으로 옮긴다
	 * — 큰 맵에서 좀비를 한번 따돌리면 끝까지 한가해지는 것을 막는다.
	 */
	private void escapeSpawns(double time) {
		int target = escapeZombies ? escapeZombieTarget(time) : 0;
		if (target == 0) {
			return;
		}
		if (!released) {
			released = true;
			emit(GameEvent.released(target));
		}
		double speed = Rules.PLAYER_SPEED * difficulty.escapeSpeedFactor(); // 보통은 사람과 같고, 어려움 +5%, 매우 어려움 +10%
		for (int i = 0; i < 2 && zombies.size() < target; i++) {
			GameMap.Tile t = escapeSpawnTile(escapeSpawned < escapeZombieTarget(Rules.ESCAPE_HEAD_START));
			if (t == null) {
				break;
			}
			spawnZombie(t.cx(), t.cy(), speed, ZombieType.RUNNER);
			escapeSpawned++;
		}
		if (time < nextLagCheckAt) {
			return;
		}
		nextLagCheckAt = time + 1.0;
		int rear = rearProgress();
		if (rear < 0) {
			return;
		}
		for (Zombie z : zombies) {
			int p = progressAt(z.x, z.y);
			if (p < 0 || p >= rear - Rules.ESCAPE_LAG_STEPS || visibleToAnyHuman(z.x, z.y)) {
				continue;
			}
			GameMap.Tile t = escapeSpawnTile(false);
			if (t == null || progressAt(t.cx(), t.cy()) <= p + 10) {
				continue;
			}
			if (progressAt(t.cx(), t.cy()) < rear - Rules.ESCAPE_LAG_STEPS) {
				// 옮겨 갈 자리도 여전히 너무 뒤라면 옮기지 않는다. (시작 뒤쪽의 막다른 우리에서는 출구로 걸을수록 걸음 수가 줄어,
				// 옮기면 우리 안쪽으로 되돌아가기를 끝없이 되풀이한다 — 그냥 걸어 나오게 둔다)
				continue;
			}
			relocate(z, t);
		}
	}

	/**
	 * 철문·셔터·다리(규칙서 4장). 살아 있는 사람이 발판을 밟으면 시작하고, 한번 시작하면 발판을 떠나도 계속 센다.
	 * - hold: 닫혀 있다가 hold초 뒤에 열린다.
	 * - shut: 밟는 순간 닫혀 hold초 뒤에 다시 열린다(한 번만).
	 * - collapse: hold초 뒤에 무너져 끝까지 막힌다.
	 * 닫히거나 무너질 칸에 사람이 서 있으면 비킬 때까지 기다린다(벽 속에 갇히지 않게). 그 칸의 좀비는 뒤쪽 출현 지점으로 보낸다.
	 */
	private void updateGates(double time) {
		List<GameMap.Gate> gates = map.gates();
		for (int i = 0; i < gates.size(); i++) {
			GameMap.Gate g = gates.get(i);
			boolean shut = GameMap.Gate.SHUT.equals(g.kind());
			if (g.cycles()) {
				// 여닫이 문: hold초마다 열렸다 닫혔다 한다. 사람이나 좀비가 걸쳐 있으면 닫히지 않고 기다린다
				boolean want = ((int) Math.floor((time + TIME_EPS) / g.hold()) + i) % 2 == 1;
				boolean closed = terrain.isGate(g.x(), g.y());
				if (want && !closed && !humanOnGate(g) && !zombieOnGate(g)) {
					terrain.closeGate(g); // 문에 걸친 좀비도 비킬 때까지 기다린다(뒤로 돌려보내면 빠른 문을 영영 못 지난다)
				} else if (!want && closed) {
					terrain.openGate(g);
				}
				gateState[i] = GATE_OPEN; // 밟을 발판이 없다(다음 장치 안내에서 빠진다)
				continue;
			}
			if (g.cranks()) {
				updateCrank(i, g);
				continue;
			}
			if (gateState[i] == GATE_CLOSED && GameMap.Gate.START.equals(g.kind())) {
				// 시작 철창: 밟을 발판 없이 판이 시작되자마자 세기 시작해 hold초에 열린다
				gateState[i] = GATE_COUNTING;
				gateOpenAt[i] = g.hold();
				emit(GameEvent.gate(i, Math.max(0, g.hold() - time), g.kind()));
			}
			if (gateState[i] == GATE_CLOSED) {
				for (Human h : humans.values()) {
					if (h.isTargetable() && g.triggers((int) Math.floor(h.x), (int) Math.floor(h.y))) {
						gateState[i] = GATE_COUNTING;
						gateOpenAt[i] = time + g.hold();
						gateClosing[i] = shut;
						emit(GameEvent.gate(i, g.hold(), g.kind()));
						break;
					}
				}
			}
			if (gateClosing[i] && !humanOnGate(g)) {
				gateClosing[i] = false;
				terrain.closeGate(g);
				evictZombies(g);
			}
			if (gateState[i] != GATE_COUNTING || time + TIME_EPS < gateOpenAt[i]) {
				continue;
			}
			if (g.falls()) {
				if (humanOnGate(g)) {
					continue;
				}
				gateState[i] = GATE_FALLEN;
				terrain.closeGate(g);
				evictZombies(g);
			} else {
				gateState[i] = GATE_OPEN;
				gateClosing[i] = false;
				terrain.openGate(g);
			}
			emit(GameEvent.gateOpen(i, g.kind()));
		}
	}

	/**
	 * 꾹 누르는 장치: 발판 위에서 상호작용 키(점프 키 자리)를 누르고 있는 사람이 있으면 진행이 쌓인다(여럿이 눌러도 한 사람 몫).
	 * 아무도 누르지 않으면 종류에 따라 유지(crank)·되감김(winch, 절반 속도)·초기화(latch). 다 차면 열리고 그 뒤로는 열려 있다.
	 */
	private void updateCrank(int i, GameMap.Gate g) {
		if (gateState[i] == GATE_OPEN) {
			return;
		}
		boolean held = false;
		for (Human h : humans.values()) {
			if (h.isTargetable() && h.hp > 0 && h.jump && g.triggers((int) Math.floor(h.x), (int) Math.floor(h.y))) {
				held = true;
				break;
			}
		}
		if (held) {
			if (gateState[i] != GATE_COUNTING) {
				gateState[i] = GATE_COUNTING;
				emit(GameEvent.gate(i, g.hold() - gateCrank[i], g.kind()));
			}
			gateCrank[i] += Rules.DT;
		} else {
			gateState[i] = GATE_CLOSED;
			if (GameMap.Gate.LATCH.equals(g.kind())) {
				gateCrank[i] = 0;
			} else if (GameMap.Gate.WINCH.equals(g.kind())) {
				gateCrank[i] = Math.max(0, gateCrank[i] - Rules.DT * 0.5);
			}
		}
		if (gateCrank[i] + TIME_EPS >= g.hold()) {
			gateState[i] = GATE_OPEN;
			terrain.openGate(g);
			emit(GameEvent.gateOpen(i, g.kind()));
		}
	}

	/** 문 칸에 걸쳐 서 있는 사람이 있는가(쓰러진 사람 포함) */
	private boolean humanOnGate(GameMap.Gate g) {
		for (Human h : humans.values()) {
			if (!h.escaped && h.x + Rules.PLAYER_RADIUS > g.x() && h.x - Rules.PLAYER_RADIUS < g.x() + g.w()
					&& h.y + Rules.PLAYER_RADIUS > g.y() && h.y - Rules.PLAYER_RADIUS < g.y() + g.h()) {
				return true;
			}
		}
		return false;
	}

	private boolean zombieOnGate(GameMap.Gate g) {
		for (Zombie z : zombies) {
			if (z.x + Rules.ZOMBIE_RADIUS > g.x() && z.x - Rules.ZOMBIE_RADIUS < g.x() + g.w()
					&& z.y + Rules.ZOMBIE_RADIUS > g.y() && z.y - Rules.ZOMBIE_RADIUS < g.y() + g.h()) {
				return true;
			}
		}
		return false;
	}

	/** 닫히는 칸에 걸친 좀비는 뒤쪽 출현 지점으로 보낸다(벽 속에 끼지 않게) */
	private void evictZombies(GameMap.Gate g) {
		for (Zombie z : zombies) {
			if (z.x + Rules.ZOMBIE_RADIUS > g.x() && z.x - Rules.ZOMBIE_RADIUS < g.x() + g.w()
					&& z.y + Rules.ZOMBIE_RADIUS > g.y() && z.y - Rules.ZOMBIE_RADIUS < g.y() + g.h()) {
				GameMap.Tile t = escapeSpawnTile(false);
				if (t != null) {
					relocate(z, t);
				}
			}
		}
	}

	private void relocate(Zombie z, GameMap.Tile t) {
		z.x = t.cx() + (random.nextDouble() - 0.5) * 0.3;
		z.y = t.cy() + (random.nextDouble() - 0.5) * 0.3;
		z.z = map.floorAt(z.x, z.y);
		z.vz = 0;
		z.grounded = true;
		z.kvx = 0;
		z.kvy = 0;
		z.stuckTicks = 0;
		java.util.Arrays.fill(z.histFrame, -1); // 옮기기 전 위치로 되돌려 맞히지 않게
	}

	/**
	 * 스냅숏의 바리케이드 목록에 싣는 철문 칸의 값. 0 = 싣지 않는다(지나갈 수 있고 아무 일도 없다),
	 * 200 = 막혀 있다, 200 + n = 막혀 있고 n초 뒤에 열린다, 300 + n = 지나갈 수 있지만 n초 뒤에 무너진다.
	 */
	public int gateCode(int i, double time) {
		GameMap.Gate g = map.gates().get(i);
		int left = (int) Math.ceil(gateRemaining(i, time));
		if (g.cranks()) {
			// 꾹 누르는 장치: 아직 손대지 않았으면 200(닫힘), 진행 중이거나 진행이 남아 있으면 200 + 남은 초
			return gateState[i] == GATE_OPEN ? 0 : gateCrank[i] <= 0 && gateState[i] != GATE_COUNTING ? 200 : 200 + Math.max(1, left);
		}
		if (g.opens()) {
			return gateState[i] == GATE_OPEN ? 0 : 200 + left;
		}
		if (g.cycles()) {
			return terrain.isGate(g.x(), g.y()) ? 200 : 0;
		}
		if (g.falls()) {
			return gateState[i] == GATE_FALLEN ? 200 : gateState[i] == GATE_COUNTING ? 300 + Math.max(1, left) : 0;
		}
		return terrain.isGate(g.x(), g.y()) ? 200 + left : 0;
	}

	// ---------------------------------------------------------------- 구역 효과(규칙서 docs/escape-spec.md 4장)

	/** 발을 딛고 있는 구역(높이 0.5 미만일 때만 — 상자·2층 위에서는 걸리지 않는다). 없으면 null */
	private GameMap.Zone zoneAt(Body b) {
		if (zoneList.isEmpty() || b.z >= ZONE_HEIGHT) {
			return null;
		}
		for (GameMap.Zone z : zoneList) {
			if (z.contains(b.x, b.y)) {
				return z;
			}
		}
		return null;
	}

	/** 구역에 따른 이동 속도 배수(화면의 예측 main.ts zoneSpeed와 같은 값) */
	double zoneSpeed(Body b, boolean human) {
		GameMap.Zone z = zoneAt(b);
		if (z == null) {
			return 1;
		}
		return switch (z.kind()) {
			case "mud" -> ZONE_MUD;
			case "wire" -> human ? ZONE_WIRE_HUMAN : ZONE_WIRE_ZOMBIE;
			case "boost" -> human ? ZONE_BOOST : 1;
			default -> 1;
		};
	}

	/** 증기가 지금 뿜어져 나오는가(a초 켜짐, a초 꺼짐) */
	public static boolean steamOn(GameMap.Zone z, double time) {
		return ((int) Math.floor(time / Math.max(0.5, z.a()))) % 2 == 0;
	}

	private void updateZones(double time) {
		for (int i = 0; i < zoneList.size(); i++) {
			GameMap.Zone z = zoneList.get(i);
			String kind = z.kind();
			if (kind.equals("mud") || kind.equals("wire") || kind.equals("boost")) {
				continue;
			}
			for (Human h : humans.values()) {
				if (!h.isTargetable() || h.z >= ZONE_HEIGHT || !z.contains(h.x, h.y)) {
					continue;
				}
				switch (kind) {
					case "steam", "gas" -> {
						if ((kind.equals("gas") || steamOn(z, time)) && time >= Rules.SPAWN_PROTECTION_SECONDS
								&& time >= h.acidNextAt - 1e-9) {
							h.acidNextAt = time + 1.0;
							damage(h, (int) z.b(), null, time, false);
						}
					}
					case "trap" -> {
						if (time >= zoneReadyAt[i]) {
							zoneReadyAt[i] = time + ZONE_TRAP_COOLDOWN;
							for (Zombie zb : zombies) {
								if (Math.hypot(zb.x - z.cx(), zb.y - z.cy()) <= z.a()) {
									zb.stunUntil = Math.max(zb.stunUntil, time + z.b());
									zb.kvx = 0;
									zb.kvy = 0;
								}
							}
							emit(GameEvent.zone(kind, h.playerId, z.cx(), z.cy()));
						}
					}
					case "ammo" -> {
						if (zoneUsed.get(i).add(h.playerId)) {
							h.refill(h.gun);
							h.reloadUntil = 0;
							emit(GameEvent.zone(kind, h.playerId, z.cx(), z.cy()));
						}
					}
					case "heal" -> {
						if (h.hp < Rules.PLAYER_HP && zoneUsed.get(i).add(h.playerId)) {
							h.hp = Math.min(Rules.PLAYER_HP, h.hp + ZONE_HEAL);
							emit(GameEvent.zone(kind, h.playerId, z.cx(), z.cy()));
						}
					}
					case "tele" -> {
						emit(GameEvent.zone(kind, h.playerId, z.cx(), z.cy()));
						h.x = Math.floor(z.a()) + 0.5;
						h.y = Math.floor(z.b()) + 0.5;
						h.z = map.floorAt(h.x, h.y);
						h.vz = 0;
						h.grounded = true;
						h.kvx = 0;
						h.kvy = 0;
					}
					default -> {
					}
				}
			}
		}
	}

	/** 구역의 쓸 수 있는 상태(스냅숏용): trap이 다시 쓸 수 있을 때까지 남은 초(올림), 그 밖에는 0 */
	public int zoneCooldown(int i, double time) {
		return (int) Math.ceil(Math.max(0, zoneReadyAt[i] - time));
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
		if (!zoneList.isEmpty()) {
			updateZones(time);
		}
		if (escape) {
			updateGates(time);
			escapeSpawns(time);
		} else {
			if (!exitOpen && time >= Rules.EXIT_OPEN_AT) {
				exitOpen = true;
				emit(GameEvent.exitOpened(exitIndex));
				waves.startRush(time);
			}
			waves.update(time, this);
		}
		grid.rebuild(zombies);
		steering.prepare(this);
		moveZombies(time);
		grid.rebuild(zombies);
		moveSpits(time);
		if (time >= Rules.SPAWN_PROTECTION_SECONDS) {
			attackHumans(time);
			burnInAcid(time);
		}
		updateRevives(time);
		zombies.removeIf(z -> z.dead);
		items.removeIf(it -> time >= it.expiresAt);
		acids.removeIf(a -> time >= a.expiresAt);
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

	/**
	 * 총과 상관없이 같은 속도로 움직인다. 바리케이드에도 막힌다. 한 틱의 순서는 규칙서 3장 그대로다(화면의 예측과 같아야 한다):
	 * 점프 → 수평 이동(이동 전 상태로 막힌 칸을 정한다) → 수직(바닥에 붙거나 떨어진다).
	 * 좀비 폭탄에 맞아 밀리는 중이면(kvx, kvy) 걷기 다음에 밀림을 더한다. 밀림은 서버만 계산하므로 화면은 서버 보정으로 따라간다.
	 * 쓰러진 사람은 움직이지 않지만 공중에서 쓰러졌으면 바닥까지는 떨어진다.
	 */
	private void moveHumans() {
		for (Human h : humans.values()) {
			if (h.escaped) {
				continue;
			}
			if (h.grounded) {
				// 뛰기 전에 몸을 받치던 칸을 적어 둔다(제자리 점프 중에도 좀비가 이 칸으로 온다 — FlowFieldSteering.prepare)
				h.supportNode = supportNode(h, Rules.PLAYER_RADIUS);
				h.supportX = h.x;
				h.supportY = h.y;
			}
			double step = Rules.PLAYER_SPEED * h.gun.moveFactor() * zoneSpeed(h, true) * Rules.DT; // 좀비탈출의 총은 이동 속도가 다르다(화면 예측도 같은 값)
			if (h.isTargetable()) {
				if (h.jump && jumpEnabled) {
					startJump(h);
				}
				if (h.mx != 0 || h.my != 0) {
					double[] p = TileCollider.move(mover.of(h), h.x, h.y, Rules.PLAYER_RADIUS, h.mx * step, h.my * step);
					h.x = p[0];
					h.y = p[1];
				}
				if (h.kvx != 0 || h.kvy != 0) {
					double[] p = TileCollider.move(mover.of(h), h.x, h.y, Rules.PLAYER_RADIUS, h.kvx * Rules.DT,
							h.kvy * Rules.DT);
					h.x = p[0];
					h.y = p[1];
					h.kvx *= Rules.KNOCKBACK_DECAY;
					h.kvy *= Rules.KNOCKBACK_DECAY;
					if (Math.hypot(h.kvx, h.kvy) < 0.05) {
						h.kvx = 0;
						h.kvy = 0;
					}
				}
			} else {
				h.kvx = 0;
				h.kvy = 0;
			}
			boolean walking = h.isTargetable();
			settle(h, Rules.PLAYER_RADIUS, walking ? h.mx : 0, walking ? h.my : 0);
		}
	}

	// ---------------------------------------------------------------- 높이·점프(규칙서 3장)

	/**
	 * 움직이는 것 하나에게 "막힌 칸"이 무엇인지(규칙서 3장 2번). 벽·바리케이드에 더해,
	 * 그 칸에서 나와 가장 가까운 점의 바닥이 너무 높거나(z + STEP_UP 초과), 땅에 서 있는데 너무 낮으면(z - LEDGE_DROP 미만 = 난간) 막힌다.
	 * 판정에 쓰는 (x, y, z, grounded)는 이동 전 값으로 고정한다(x축·y축 모두 같은 값). 틱 스레드에서만 쓰므로 하나를 돌려 쓴다.
	 */
	private final class MoverSolid implements Solid {

		private double x;
		private double y;
		private double z;
		/** 지붕 아래(건물 안)에 있는가, 뛰어오르는 중인가 */
		private boolean under;
		private boolean rising;
		/** 난간이 있는 다리 위에 있는가(뛰어도 마찬가지) */
		private boolean onRail;
		/** 그 다리의 높이(뛰어오른 몸 높이가 아니라 이 높이와 견준다) */
		private double railTop;

		MoverSolid of(Body b) {
			x = b.x;
			y = b.y;
			z = b.z;
			under = map.isUnder(x, y, z);
			rising = !b.grounded && b.vz > 0;
			int bx = (int) Math.floor(x);
			int by = (int) Math.floor(y);
			railTop = map.roofAt(bx, by);
			onRail = map.isRailed(bx, by) && !under && z >= railTop - Rules.STEP_UP;
			return this;
		}

		@Override
		public boolean isWall(int tx, int ty) {
			if (terrain.isWall(tx, ty)) {
				return true;
			}
			if (!map.hasLevels()) {
				return false;
			}
			double fh = tileFloorFor(tx, ty, x, y, z, under, rising);
			if (onRail && fh < railTop - RAIL_DROP) {
				return true; // 난간: 다리 옆으로는 못 나간다(다리 끝의 같은 높이 칸으로만)
			}
			return fh > z + Rules.STEP_UP; // 낮은 쪽은 막지 않는다(난간 없음: 가장자리에서 걸어 나가면 떨어진다)
		}
	}

	/**
	 * 높이 z에 있는 것에게 칸 (tx, ty)의 바닥이 어디인가(규칙서 3장 5번). 지붕이 없는 칸은 그 칸의 바닥 그대로다.
	 * 지붕이 있는 칸: 지붕 아래에 있으면 건물 안 바닥, 지붕에 닿을 만큼 높으면(z + STEP_UP 이상) 지붕 위,
	 * 그 사이에서 뛰어오르는 중이면 막힌 것(무한대 — 건물 벽면에 부딪힌다), 그 밖에는 건물 안 바닥(걸어 들어간다).
	 */
	private double tileFloorFor(int tx, int ty, double x, double y, double z, boolean under, boolean rising) {
		double base = map.floorInTile(tx, ty, x, y);
		double roof = map.roofAt(tx, ty);
		if (roof <= 0 || under) {
			return base;
		}
		if (z + Rules.STEP_UP >= roof) {
			return roof;
		}
		if (rising && z > base + Rules.STEP_UP) {
			return Double.POSITIVE_INFINITY;
		}
		return base;
	}

	/**
	 * 몸을 실제로 받치고 있는 칸(길찾기용). 보통은 중심이 놓인 칸이지만, 가장자리에 걸터 서서 중심은 낮은 칸 위에 있고
	 * 모서리만 높은 칸에 걸쳐 있으면 그 높은 칸을 돌려준다 — 그래야 좀비가 "아래 칸"이 아니라 그 사람이 서 있는 층으로 찾아온다.
	 * 지붕이 있는 맵에서는 지붕 위이면 위 겹(타일 수 + 칸)으로 돌려준다. 공중에 있으면 중심 칸이다.
	 */
	int supportNode(Body b, double r) {
		int w = map.width();
		int cx = (int) Math.floor(b.x);
		int cy = (int) Math.floor(b.y);
		int tiles = w * map.height();
		int center = cy * w + cx;
		if (!map.hasLevels()) {
			return center;
		}
		double roofC = map.roofAt(cx, cy);
		if (roofC > 0 && !map.isUnder(b.x, b.y, b.z)) {
			return tiles + center;
		}
		if (!b.grounded || Math.abs(map.floorAt(b.x, b.y) - b.z) <= Rules.STEP_UP) {
			return center;
		}
		for (int k = 1; k < 5; k++) {
			double sx = (k == 1 || k == 4) ? b.x - r : b.x + r;
			double sy = (k == 1 || k == 2) ? b.y - r : b.y + r;
			int tx = (int) Math.floor(sx);
			int ty = (int) Math.floor(sy);
			if (map.isWall(tx, ty)) {
				continue;
			}
			double roof = map.roofAt(tx, ty);
			if (roof > 0 && Math.abs(roof - b.z) <= SUPPORT_EPS) {
				return tiles + ty * w + tx;
			}
			if (Math.abs(map.floorAt(sx, sy) - b.z) <= SUPPORT_EPS) {
				return ty * w + tx;
			}
		}
		return center;
	}

	/** 땅에 서 있으면 뛰어오른다(공중에서는 다시 뛰지 못한다). */
	private static void startJump(Body b) {
		if (b.grounded) {
			b.vz = Rules.JUMP_V;
			b.grounded = false;
		}
	}

	/**
	 * 수직 이동(규칙서 3장 3번). 땅에 서 있으면 발밑 바닥에 붙고(STICK_DOWN보다 많이 낮아지면 떨어지기 시작),
	 * 공중이면 중력으로 움직이다 바닥에 닿으면 선다.
	 */
	private void settle(Body b, double r, double wx, double wy) {
		if (climb(b, wx, wy)) {
			return;
		}
		boolean under = map.isUnder(b.x, b.y, b.z);
		if (b.grounded) {
			double g = groundUnder(b.x, b.y, b.z, r, under, b.z);
			if (g < b.z - Rules.STICK_DOWN) {
				b.grounded = false;
				b.vz = 0;
			} else {
				b.z = g;
			}
		}
		if (!b.grounded) {
			double before = b.z;
			b.vz -= Rules.GRAVITY * Rules.DT;
			b.z += b.vz * Rules.DT;
			if (under && b.vz > 0) {
				// 건물 안에서 뛰면 머리 위 지붕에 막힌다(지붕을 뚫고 올라서지 못한다)
				double cap = map.roofAt((int) Math.floor(b.x), (int) Math.floor(b.y)) - Rules.STEP_UP - CEILING_GAP;
				if (b.z > cap) {
					b.z = cap;
					b.vz = 0;
				}
			}
			double g = groundUnder(b.x, b.y, b.z, r, under, before);
			if (b.z <= g) {
				b.z = g;
				b.vz = 0;
				b.grounded = true;
			}
		}
	}

	/**
	 * 사다리(규칙서 3장 3번의 첫 단계): 사다리 칸에 있고 가려는 방향 (wx, wy) 쪽 CLIMB_REACH 앞의 칸이
	 * 벽·바리케이드가 아닌데 너무 높아 막혀 있으면, 그 높이까지 CLIMB_V로 올라간다. 오르는 동안은 떨어지지 않는다.
	 * @return 이번 틱에 올랐으면 true(수직 이동은 이것으로 끝)
	 */
	private boolean climb(Body b, double wx, double wy) {
		if ((wx == 0 && wy == 0) || !map.hasLevels()) {
			return false;
		}
		int cx = (int) Math.floor(b.x);
		int cy = (int) Math.floor(b.y);
		if (!map.isLadder(cx, cy)) {
			return false;
		}
		double len = Math.hypot(wx, wy);
		int tx = (int) Math.floor(b.x + wx / len * Rules.CLIMB_REACH);
		int ty = (int) Math.floor(b.y + wy / len * Rules.CLIMB_REACH);
		if ((tx == cx && ty == cy) || terrain.isWall(tx, ty)) {
			return false;
		}
		if (map.roofAt(tx, ty) > 0) {
			return false; // 지붕이 있는 칸으로는 오르지 않는다(바닥 높이면 걸어 들어가고, 지붕 높이면 걸어 올라선다)
		}
		double fh = map.floorInTile(tx, ty, b.x, b.y);
		if (fh <= b.z + Rules.STEP_UP) {
			return false;
		}
		b.z = Math.min(b.z + Rules.CLIMB_V * Rules.DT, fh);
		b.vz = 0;
		b.grounded = true;
		return true;
	}

	/**
	 * 발밑 바닥(규칙서 3장 4번): 중심과 네 모서리 가운데 벽 칸이 아닌 점의 바닥 높이 중 z + STEP_UP 이하인 것의 최댓값.
	 * 그래서 턱에 반쯤 걸쳐 있으면 높은 쪽에 서 있고, 몸이 다 벗어나야 떨어진다. 하나도 없으면 중심의 바닥 높이.
	 */
	private double groundUnder(double x, double y, double z, double r, boolean under, double before) {
		if (!map.hasLevels()) {
			return 0;
		}
		double limit = z + Rules.STEP_UP;
		double best = Double.NEGATIVE_INFINITY;
		for (int k = 0; k < 5; k++) {
			double sx = k == 0 ? x : (k == 1 || k == 4) ? x - r : x + r;
			double sy = k == 0 ? y : (k == 1 || k == 2) ? y - r : y + r;
			if (map.isWall((int) Math.floor(sx), (int) Math.floor(sy))) {
				continue;
			}
			double fh = map.floorAt(sx, sy);
			if (!under) {
				// 지붕 위: 지붕에 닿을 높이이거나, 방금까지 지붕보다 위에 있었으면(빠르게 떨어져도 뚫고 지나가지 않게) 지붕이 바닥이다
				double roof = map.roofAt((int) Math.floor(sx), (int) Math.floor(sy));
				if (roof > 0 && (roof <= limit || before >= roof)) {
					if (roof > best) {
						best = roof;
					}
					continue;
				}
			}
			if (fh <= limit && fh > best) {
				best = fh;
			}
		}
		return best == Double.NEGATIVE_INFINITY ? map.floorAt(x, y) : best;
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
						&& Math.abs(map.floorAt(item.x, item.y) - h.z) <= Rules.REACH_HEIGHT && apply(h, item.type)) {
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
				h.hp = Math.min(Rules.PLAYER_HP, h.hp + Rules.MEDKIT_HEAL);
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
	 * 높이가 있는 맵: "보이면 맞는다". 광선에 걸린 좀비마다 총구(z + 1.3)에서 그 좀비 가슴까지의 선분이 바닥에 가리지 않으면 맞는다
	 * (위아래 조준은 서버가 맞춘다). 그래서 2층에서는 아래의 좀비를, 1층에서는 2층 가장자리에 보이는 좀비를 맞히고, 턱에 가린 좀비는 못 맞힌다.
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
			//    reach: 벽까지의 거리(이 안의 좀비가 후보). flat: 예전에는 총구보다 높은 턱에서 끊겼지만 지금은 reach와 같다(탄은 높이를 보지 않는다)
			//    (못 맞힌 탄의 궤적 끝). 높이가 없는 맵에서는 둘이 같다.
			double muzzle = h.z + Rules.MUZZLE_HEIGHT;
			double reach = 0;
			double flat = 0;
			boolean flatOpen = true;
			int bx = Integer.MIN_VALUE;
			int by = Integer.MIN_VALUE;
			for (double d = RAY_STEP; d <= gun.range(); d += RAY_STEP) {
				double px = h.x + dx * d;
				double py = h.y + dy * d;
				int tx = (int) Math.floor(px);
				int ty = (int) Math.floor(py);
				if (map.isWall(tx, ty)) {
					break;
				}
				// (2026-11-25) 탄은 높이를 보지 않는다: 위에서 내려다보는 화면이라 층의 턱이 탄을 막지 않는다. 벽만 막는다
				if (flatOpen && terrain.isBarricade(tx, ty) && aimsAtTile(h, tx, ty)) {
					bx = tx;
					by = ty;
					break;
				}
				reach = d;
				if (flatOpen) {
					flat = d;
				}
			}
			// 2) 그 안에서 광선이 닿고 총구에서 보이는 좀비(보던 시각의 위치), 가까운 순
			double rewind = rewindTime(h, time);
			collectHits(h.x, h.y, muzzle, dx, dy, reach, rewind);
			// 한 발이 맞힐 수 있는 좀비 수: 보통 1마리, 관통 총은 1 + PIERCE_LIMIT마리. 그만큼 맞히면 탄은 마지막 좀비에서 멈춘다.
			int maxHits = gun.maxHits();
			if (hits.size() > maxHits) {
				hits.subList(maxHits, hits.size()).clear();
				hitDist.subList(maxHits, hitDist.size()).clear();
			}
			boolean stopped = hits.size() == maxHits;
			// 궤적 끝: 탄이 멈춘 좀비, 아니면 벽·턱·사거리 끝(맞은 좀비가 그보다 멀면 거기까지)
			double end = stopped ? hitDist.get(maxHits - 1)
					: Math.max(flat, hits.isEmpty() ? 0 : hitDist.get(hits.size() - 1));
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
				collectBlast(ex, ey, gun.blastHalf(), rewind);
			}
			for (int k = 0; k < hits.size(); k++) {
				Zombie hit = hits.get(k);
				if (k > 0 || gun.blastHalf() > 0) {
					emit(GameEvent.hit(hit.id));
				}
				if (!escape) { // 좀비탈출의 좀비는 죽지 않는다(밀리고 멈칫할 뿐)
					hit.takeDamage(gun.damage(), time); // 방어 중인 탱커는 덜 깎인다
				}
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
						leaveAcid(hit, time); // 쓰러진 자리에 산성액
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

	/**
	 * (x1, y1, h1)에서 (x2, y2, h2)까지의 선분이 바닥에 가리지 않는가: 0.1 간격의 모든 점에서 선분 높이 ≥ 바닥 높이.
	 * 높이가 없는 맵에서는 항상 true. 벽은 보지 않는다(부르는 쪽이 따로 확인한다).
	 */
	private boolean floorClear(double x1, double y1, double h1, double x2, double y2, double h2) {
		if (!map.hasLevels()) {
			return true;
		}
		double d = Math.hypot(x2 - x1, y2 - y1);
		int n = (int) Math.ceil(d / RAY_STEP);
		for (int i = 1; i < n; i++) {
			double t = i / (double) n;
			if (map.blocksAt(x1 + (x2 - x1) * t, y1 + (y2 - y1) * t, h1 + (h2 - h1) * t)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * 지붕이 사이를 가로막는가: 한쪽은 건물 안(지붕 아래)에 있고 다른 쪽은 그 지붕 높이 이상에 있을 때만 true.
	 * 탄은 그 밖의 높이 차(1층 ↔ 2층 ↔ 3층, 턱)는 보지 않는다.
	 */
	private boolean roofBetween(double x1, double y1, double z1, double x2, double y2, double z2) {
		if (!map.hasRoofs()) {
			return false;
		}
		boolean under1 = map.isUnder(x1, y1, z1);
		boolean under2 = map.isUnder(x2, y2, z2);
		if (under1 == under2) {
			return false;
		}
		if (under1) {
			return z2 >= map.roofAt((int) Math.floor(x1), (int) Math.floor(y1)) - Rules.STEP_UP;
		}
		return z1 >= map.roofAt((int) Math.floor(x2), (int) Math.floor(y2)) - Rules.STEP_UP;
	}

	/**
	 * 범위 공격: (cx, cy) 중심 가로·세로 ±half 안의 좀비(보던 시각의 위치)를 hits에 담는다. 넉백은 폭발 중심에서 바깥쪽으로.
	 */
	private void collectBlast(double cx, double cy, double half, double t) {
		hits.clear();
		hitDist.clear();
		for (Zombie z : zombies) {
			if (z.dead) {
				continue;
			}
			positionAt(z, t, pos);
			if (Math.abs(pos[0] - cx) <= half && Math.abs(pos[1] - cy) <= half) {
				hits.add(z);
				hitDist.add(0.0);
			}
		}
	}

	/**
	 * (ox, oy)에서 (dx, dy) 방향으로 maxDist까지 가는 광선이 닿는 좀비를 가까운 순으로 hits·hitDist에 담는다.
	 * 좀비 위치는 라운드 시각 t의 위치(positionAt). 원(반지름 ZOMBIE_RADIUS)과 광선의 교차를 직접 계산한다.
	 * oz: 총구 높이. 총구에서 좀비 가슴까지가 바닥에 가린 좀비는 뺀다(floorClear).
	 */
	private void collectHits(double ox, double oy, double oz, double dx, double dy, double maxDist, double t) {
		hits.clear();
		hitDist.clear();
		double r2 = Rules.ZOMBIE_RADIUS * Rules.ZOMBIE_RADIUS;
		for (Zombie z : zombies) {
			if (z.dead) {
				continue;
			}
			positionAt(z, t, pos);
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
			if (roofBetween(ox, oy, oz - Rules.MUZZLE_HEIGHT, pos[0], pos[1], z.z)) {
				continue; // 건물 안과 그 지붕 위 사이만 막는다(화면에서도 서로 안 보인다). 층의 높이 차는 막지 않는다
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
		for (int i = 0; i < zombies.size(); i++) {
			Zombie z = zombies.get(i);
			if (z.dead) {
				continue;
			}
			want[0] = 0;
			want[1] = 0;
			moveZombie(i, z, time);
			settle(z, Rules.ZOMBIE_RADIUS, want[0], want[1]); // 걷든 밀리든 멈춰 있든 수직 이동은 틱마다 한 번
		}
	}

	/** 좀비 한 마리의 수평 이동(넉백 → 능력 → 흐름장 + 분리). 턱·난간 앞에서는 스스로 뛴다. */
	private void moveZombie(int i, Zombie z, double time) {
		double minDist = Rules.ZOMBIE_RADIUS * 2;
		if (z.kvx != 0 || z.kvy != 0) {
			double[] p = TileCollider.move(mover.of(z), z.x, z.y, Rules.ZOMBIE_RADIUS, z.kvx * Rules.DT, z.kvy * Rules.DT);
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
			return;
		}
		if (useAbility(z, time)) {
			return; // 이번 틱은 능력을 쓰느라(침, 움츠림, 돌진) 걷지 않는다.
		}

		if (!z.grounded && map.hasRoofs()) {
			// 지붕이 있는 맵: 공중에서는 방향을 다시 잡지 않는다(뛰어내리는 중에 발밑 칸이 바뀌어 되돌아가지 않게)
			dir[0] = z.airDx;
			dir[1] = z.airDy;
		} else {
			steering.desiredDirection(z, this, dir);
			z.airDx = dir[0];
			z.airDy = dir[1];
		}
		boolean recenter = z.stuckTicks > RECENTER_TICKS && z.grounded;
		if (recenter) {
			// 오래 막혀 있으면(모서리에 걸친 채 헛돌기 등) 지금 칸의 가운데로 한 걸음 물러나 다시 길을 잡는다
			double rx = Math.floor(z.x) + 0.5 - z.x;
			double ry = Math.floor(z.y) + 0.5 - z.y;
			double rl = Math.hypot(rx, ry);
			if (rl > 0.05) {
				dir[0] = rx / rl;
				dir[1] = ry / rl;
			} else {
				recenter = false;
			}
			z.stuckTicks = STUCK_TICKS + 1; // 양보 규칙은 켜 둔 채 다시 센다
		}
		if (!recenter) {
			autoJump(z);
		}

		double sx = 0;
		double sy = 0;
		int cx = (int) Math.floor(z.x);
		int cy = (int) Math.floor(z.y);
		boolean yielding = z.stuckTicks > STUCK_TICKS;
		// 사다리 칸에서는 다른 좀비에게 밀리지 않는다(여럿이 몰리면 서로 밀어 떨어뜨려 아무도 못 오른다)
		boolean onLadder = map.isLadder(cx, cy);
		for (int gy = cy - 1; gy <= cy + 1 && !onLadder; gy++) {
			for (int gx = cx - 1; gx <= cx + 1; gx++) {
				for (int j = grid.first(gx, gy); j != SpatialGrid.NONE; j = grid.next(j)) {
					if (j == i) {
						continue;
					}
					Zombie o = zombies.get(j);
					if (Math.abs(o.z - z.z) >= SEPARATION_HEIGHT) {
						continue; // 높이가 다른 좀비(위층·지붕 위와 아래)는 서로 밀지 않는다
					}
					if (yielding && o.id > z.id) {
						continue; // 막혀 있을 때는 번호가 큰 좀비에게 밀리지 않는다(좁은 길에서 한 마리씩 지나가게)
					}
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
			return;
		}
		if (len > 1) {
			mx /= len;
			my /= len;
		}
		double speed = z.speed * (time < z.sprintUntil ? SPRINT_FACTOR : 1) * zoneSpeed(z, false);
		double step = speed * Rules.DT;
		want[0] = mx;
		want[1] = my;
		// 빠른 좀비가 가파른 계단(한 칸에 1.6)을 오를 때: 한 틱의 걸음이 크면 그 사이에 오르는 높이가 STEP_UP을 넘어
		// 계단 한가운데에서 벽처럼 막힌다. 걸음을 잘게 나누고(한 번에 0.1칸 이하) 그때마다 발밑 경사를 따라 올려 준다.
		double fromX = z.x;
		double fromY = z.y;
		int parts = Math.max(1, (int) Math.ceil(step * Math.hypot(mx, my) / SUBSTEP));
		double[] p = null;
		for (int k = 0; k < parts; k++) {
			p = TileCollider.move(mover.of(z), z.x, z.y, Rules.ZOMBIE_RADIUS, mx * step / parts, my * step / parts);
			if (k < parts - 1) {
				z.x = p[0];
				z.y = p[1];
				if (z.grounded && map.hasLevels()) {
					double g = groundUnder(z.x, z.y, z.z, Rules.ZOMBIE_RADIUS, map.isUnder(z.x, z.y, z.z), z.z);
					if (g > z.z) {
						z.z = g; // 오르막만 따라간다(내리막·낙하는 settle이 한다)
					}
				}
			}
		}
		// 가려던 거리의 30%도 못 갔으면 막힌 것으로 센다(사다리를 오르는 중은 빼고). 오래 막히면 위의 양보 규칙이 켜진다
		double advanced = Math.hypot(p[0] - fromX, p[1] - fromY);
		if (advanced < 0.3 * step * Math.hypot(mx, my) && !map.isLadder(cx, cy)) {
			z.stuckTicks++;
		} else {
			z.stuckTicks = 0;
		}
		z.x = p[0];
		z.y = p[1];
		bashBarricade(z, time);
	}

	/**
	 * 좀비 자동 점프(규칙서 5장): 흐름장이 가리키는 방향(분리 힘을 섞기 전의 dir)으로 JUMP_LOOKAHEAD 앞의 바닥이
	 * 걸어 오르기엔 높지만 뛰면 닿는 턱(z + STEP_UP 초과, z + JUMP_REACH 이하)이거나 난간 너머(z - LEDGE_DROP 미만)이면 뛴다.
	 * 흐름장은 0.9까지만 오르는 길을 고르므로(GameMap.canMove) 못 오를 턱 앞에서 헛뛰지 않는다.
	 */
	private void autoJump(Zombie z) {
		if (!jumpEnabled) {
			return;
		}
		if (!z.grounded || !map.hasLevels() || (dir[0] == 0 && dir[1] == 0)
				|| map.isLadder((int) Math.floor(z.x), (int) Math.floor(z.y))) {
			return; // 사다리에서는 뛰지 않고 오른다
		}
		double ax = z.x + dir[0] * JUMP_LOOKAHEAD;
		double ay = z.y + dir[1] * JUMP_LOOKAHEAD;
		if (terrain.isWall((int) Math.floor(ax), (int) Math.floor(ay))) {
			return;
		}
		double fh = map.floorAt(ax, ay);
		double roof = map.roofAt((int) Math.floor(ax), (int) Math.floor(ay));
		if (roof > 0 && z.pathUpper && !map.isUnder(z.x, z.y, z.z)) {
			fh = roof; // 길찾기가 지붕 위로 가라고 했으면 지붕을 본다
		}
		if (fh > z.z + Rules.STEP_UP && fh <= z.z + JUMP_REACH) {
			startJump(z);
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
	 * 특수좀비 능력(규칙서 docs/stage-spec.md 3장). 이번 틱에 걷지 않아야 하면 true.
	 * - 러너: 6초마다 2.5초 동안 1.8배 빠르게 달린다(걷기는 계속, moveZombie가 속도를 곱한다).
	 * - 원피스: 10초마다 2~3초 동안 반투명해진다(걷기는 계속).
	 * - 탱커: 10초마다 4초 동안 받는 피해가 0.4배(Zombie.takeDamage).
	 * - 스피터: 6타일 안에 사람이 보이면 멈춰 서서 2.5초마다 좀비 폭탄을 쏜다.
	 * - 비명 좀비: 8타일 안에 사람이 보이면 0.8초 동안 멈춰 소리친다(12초마다). 9타일 안의 사람은 5~7초 동안 소리가 막힌다(deaf).
	 * - 돌격 좀비: 10타일 안에 사람이 보이면 3초 동안 움츠렸다가 바라보던 방향으로 돌진한다(charge).
	 * "보인다" = 두 점 사이에 고정 벽이 없고(바리케이드 너머는 보인다), 좀비 눈에서 사람 가슴까지가 바닥(2층 턱)에 가리지 않는다.
	 * actionAt이 0이면 이 좀비의 첫 틱이다(러너·탱커는 이때 첫 능력 시각을 정한다).
	 */
	private boolean useAbility(Zombie z, double time) {
		switch (z.type) {
			case RUNNER -> {
				if (escape) {
					return false; // 좀비탈출: 속도가 이미 사람보다 빠르므로 달리기 능력은 쓰지 않는다
				}
				if (z.actionAt == 0) {
					z.actionAt = time + SPRINT_FIRST;
				}
				if (time >= z.actionAt) {
					z.sprintUntil = time + SPRINT_SECONDS;
					z.actionAt = time + SPRINT_EVERY;
				}
				return false;
			}
			case ONEPIECE -> {
				if (z.actionAt == 0) {
					z.actionAt = time + CLOAK_FIRST;
				}
				if (time >= z.actionAt) {
					z.cloakUntil = time + CLOAK_MIN + random.nextDouble() * (CLOAK_MAX - CLOAK_MIN);
					z.actionAt = time + CLOAK_EVERY;
				}
				return false;
			}
			case TANK -> {
				if (z.actionAt == 0) {
					z.actionAt = time + GUARD_EVERY;
				}
				if (time >= z.actionAt) {
					z.guardUntil = time + GUARD_SECONDS;
					z.actionAt = time + GUARD_EVERY;
				}
				return false;
			}
			case SPITTER -> {
				Human t = nearestTargetableHuman(z.x, z.y);
				if (t == null || Math.hypot(t.x - z.x, t.y - z.y) > SPIT_SIGHT || !sees(z, t)) {
					return false;
				}
				if (time >= z.actionAt) {
					double d = Math.hypot(t.x - z.x, t.y - z.y);
					// 가슴 높이에서 목표의 가슴 높이로 직선으로 날아간다(높이가 같으면 수평)
					spits.add(new Spit(z.id, z.x, z.y, (t.x - z.x) / d, (t.y - z.y) / d, z.z + Rules.CHEST_HEIGHT,
							t.z + Rules.CHEST_HEIGHT, d));
					z.actionAt = time + SPIT_COOLDOWN;
				}
				return true;
			}
			case SCREAMER -> {
				if (time < z.shoutUntil) {
					return true; // 소리치는 동안은 멈춰 선다
				}
				if (time < z.actionAt) {
					return false;
				}
				Human t = nearestTargetableHuman(z.x, z.y);
				if (t == null || Math.hypot(t.x - z.x, t.y - z.y) > SCREAM_SIGHT || !sees(z, t)) {
					return false;
				}
				z.shoutUntil = time + SHOUT_SECONDS;
				z.actionAt = time + SCREAM_COOLDOWN;
				emit(GameEvent.scream(z.id, round2(z.x), round2(z.y)));
				for (Human h : humans.values()) {
					if (h.isTargetable() && Math.hypot(h.x - z.x, h.y - z.y) <= DEAF_RADIUS) {
						double sec = DEAF_MIN + random.nextDouble() * (DEAF_MAX - DEAF_MIN);
						emit(GameEvent.deaf(h.playerId, Math.round(sec * 10) / 10.0));
					}
				}
				return true;
			}
			case CHARGER -> {
				return charge(z, time);
			}
			default -> {
				return false;
			}
		}
	}

	/**
	 * 돌격 좀비: 보이는 사람이 있으면 움츠리기 시작한다(CHARGE_WINDUP). 움츠리는 동안은 그 사람 쪽을 계속 바라보고,
	 * 움츠림이 끝나는 순간 바라보던 방향으로 고정해 CHARGE_SPEED로 최대 CHARGE_SECONDS 동안 돌진한다.
	 * 돌진 중에 사람에게 닿으면 그 사람은 바로 쓰러진다(attackHumans). 벽에 부딪히면 잠깐 기절한다.
	 */
	private boolean charge(Zombie z, double time) {
		if (z.mode == Zombie.MODE_WINDUP) {
			Human t = nearestTargetableHuman(z.x, z.y);
			if (t != null && sees(z, t)) {
				double d = Math.hypot(t.x - z.x, t.y - z.y);
				if (d > 1e-6) {
					z.cdx = (t.x - z.x) / d;
					z.cdy = (t.y - z.y) / d;
				}
			}
			if (time >= z.modeUntil - 1e-9) {
				z.mode = Zombie.MODE_CHARGE;
				z.modeUntil = time + CHARGE_SECONDS;
			}
			return true;
		}
		if (z.mode == Zombie.MODE_CHARGE) {
			double step = CHARGE_SPEED * Rules.DT;
			double[] p = TileCollider.move(mover.of(z), z.x, z.y, Rules.ZOMBIE_RADIUS, z.cdx * step, z.cdy * step);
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
			} else if (time >= z.modeUntil - 1e-9) {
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
		if (d > CHARGE_SIGHT || d < 1e-6 || !sees(z, t)) {
			return false;
		}
		z.mode = Zombie.MODE_WINDUP;
		z.modeUntil = time + CHARGE_WINDUP;
		z.cdx = (t.x - z.x) / d;
		z.cdy = (t.y - z.y) / d;
		return true;
	}

	/** 좀비 z의 눈에서 사람 t의 가슴이 보이는가 */
	private boolean sees(Zombie z, Human t) {
		return lineOfSight(z.x, z.y, z.z + Rules.MUZZLE_HEIGHT, t.x, t.y, t.z + Rules.CHEST_HEIGHT);
	}

	/** 바닥에 서 있는 것끼리의 시야(눈 높이 → 가슴 높이). 테스트용 */
	boolean lineOfSight(double x1, double y1, double x2, double y2) {
		return lineOfSight(x1, y1, map.floorAt(x1, y1) + Rules.MUZZLE_HEIGHT, x2, y2,
				map.floorAt(x2, y2) + Rules.CHEST_HEIGHT);
	}

	/**
	 * (x1, y1, h1)에서 (x2, y2, h2)가 보이는가: 두 점 사이에 고정 벽이 없고(0.25타일 간격으로 확인),
	 * 선분이 바닥에 가리지 않는다(floorClear). 그래서 1층에서는 2층 안쪽이 안 보이고, 2층 가장자리에서는 아래가 보인다.
	 */
	boolean lineOfSight(double x1, double y1, double h1, double x2, double y2, double h2) {
		double d = Math.hypot(x2 - x1, y2 - y1);
		int n = (int) Math.ceil(d / 0.25);
		for (int i = 1; i < n; i++) {
			double t = i / (double) n;
			int tx = (int) Math.floor(x1 + (x2 - x1) * t);
			int ty = (int) Math.floor(y1 + (y2 - y1) * t);
			if (map.isWall(tx, ty)) {
				return false;
			}
		}
		return floorClear(x1, y1, h1, x2, y2, h2);
	}

	/**
	 * 좀비 폭탄 이동: 한 틱을 두 번에 나눠 움직여 사람을 건너뛰지 않게 한다.
	 * 폭탄은 쏜 높이에서 목표의 가슴 높이로 직선으로 날아가고(Spit.height), 바닥보다 낮아지면 사라진다. 사람의 몸 높이를 지날 때만 맞는다.
	 * 맞으면 체력 BOMB_DAMAGE가 닳고 날아온 방향으로 BOMB_PUSH타일 밀린다. 좀비에게 맞은 뒤의 무적과는 따로, 0.3초 안에 연달아 맞지 않는다.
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
				double sh = s.height();
				if (terrain.isWall(stx, sty) || s.traveled > Spit.RANGE || map.blocksAt(s.x, s.y, sh)) {
					gone = true;
					break;
				}
				for (Human h : humans.values()) {
					if (h.isTargetable() && Math.hypot(h.x - s.x, h.y - s.y) <= Spit.HIT_RADIUS
							&& sh >= h.z - 0.2 && sh <= h.z + 1.9) {
						if (time >= h.bombUntil && time >= Rules.SPAWN_PROTECTION_SECONDS) {
							h.bombUntil = time + Rules.BOMB_HIT_COOLDOWN;
							emit(GameEvent.bomb(h.playerId, s.zombieId, round2(s.x), round2(s.y)));
							double kv = Rules.knockbackSpeed(Rules.BOMB_PUSH);
							double vl = Math.hypot(s.vx, s.vy);
							if (vl > 1e-9) {
								h.kvx += s.vx / vl * kv;
								h.kvy += s.vy / vl * kv;
							}
							damage(h, Rules.BOMB_DAMAGE, s.zombieId, time, false);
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
				h.jump = false;
				emit(GameEvent.escaped(h.playerId));
			}
		}
	}

	// ---------------------------------------------------------------- 피해·소생

	/**
	 * 좀비 공격: 인간(최대 8명)마다 주변 3×3 칸의 좀비만 본다. 원 두 개가 겹치면 체력 Rules.ZOMBIE_DAMAGE(33) 감소.
	 * 맞은 뒤 1초는 다시 맞지 않는다(겹친 채로 순식간에 여러 번 맞지 않게).
	 * 돌진 중인 돌격 좀비에 닿으면 무적 시간과 상관없이 CHARGE_DAMAGE(66, 체력 두 칸)가 닳는다(소생 직후 2초만 버틴다. 1초 안에 돌진에 다시 맞지는 않는다).
	 */
	private void attackHumans(double time) {
		double contact = Rules.PLAYER_RADIUS + Rules.ZOMBIE_RADIUS;
		for (Human h : humans.values()) {
			if (!h.isTargetable()) {
				continue;
			}
			Zombie charger = touchingZombie(h, contact, true);
			if (charger != null && time >= h.safeUntil && time >= h.chargeHitUntil) {
				h.chargeHitUntil = time + Rules.HURT_INVULNERABLE_SECONDS;
				damage(h, CHARGE_DAMAGE, charger.id, time, true);
				continue;
			}
			if (time < h.hurtUntil) {
				continue;
			}
			Zombie attacker = touchingZombie(h, contact, false);
			if (attacker != null) {
				damage(h, escape ? Rules.ESCAPE_ZOMBIE_DAMAGE : Rules.ZOMBIE_DAMAGE, attacker.id, time, true);
				if (escape) {
					attacker.stunUntil = Math.max(attacker.stunUntil, time + Rules.ESCAPE_HIT_RECOVER);
				}
			}
		}
	}

	/** 부머가 쓰러진 자리에 산성액을 남긴다 */
	private void leaveAcid(Zombie boomer, double time) {
		acids.add(new Acid(boomer.x, boomer.y, boomer.z, time + Rules.ACID_SECONDS));
		emit(GameEvent.acid(round2(boomer.x), round2(boomer.y)));
	}

	/**
	 * 산성액 피해: 웅덩이 안에 서 있으면 들어선 순간 ACID_DAMAGE, 그 뒤 ACID_INTERVAL마다 다시.
	 * 나갔다 바로 들어와도 간격은 그대로 지킨다(acidNextAt을 되돌리지 않는다). 좀비에게 맞은 뒤의 무적과는 따로다.
	 */
	private void burnInAcid(double time) {
		if (acids.isEmpty()) {
			return;
		}
		for (Human h : humans.values()) {
			if (!h.isTargetable() || time < h.acidNextAt - 1e-9) {
				continue;
			}
			for (Acid a : acids) {
				if (time < a.expiresAt && a.covers(h)) {
					h.acidNextAt = time + Rules.ACID_INTERVAL;
					damage(h, Rules.ACID_DAMAGE, null, time, false);
					break;
				}
			}
		}
	}

	/**
	 * 체력이 0이 되면 쓰러진다. 주운 총·바리케이드를 잃고, 동료가 곁에 와서 살려 줄 때까지 그 자리에 남는다.
	 * byZombie: 좀비에게 직접 맞았으면 true(그 뒤 1초 동안 좀비에게 다시 맞지 않는다). 폭탄·산성액은 false.
	 */
	private void damage(Human h, int amount, Integer zombieId, double time, boolean byZombie) {
		h.hp = Math.max(0, h.hp - amount);
		if (byZombie) {
			h.hurtUntil = time + Rules.HURT_INVULNERABLE_SECONDS;
		}
		emit(GameEvent.hurt(h.playerId, h.hp));
		if (h.hp <= 0) {
			h.dead = true;
			h.mx = 0;
			h.my = 0;
			h.fire = false;
			h.jump = false;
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
						&& Math.abs(o.z - h.z) <= Rules.REACH_HEIGHT) {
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
				h.safeUntil = h.hurtUntil;
				h.reviveProgress = 0;
				h.mx = 0;
				h.my = 0;
				h.fire = false;
				emit(GameEvent.revived(h.playerId, helper.playerId));
			}
		}
	}

	/** 사람 h에게 닿은 좀비. chargingOnly면 돌진 중인 돌격 좀비만 본다 */
	private Zombie touchingZombie(Human h, double contact, boolean chargingOnly) {
		int cx = (int) Math.floor(h.x);
		int cy = (int) Math.floor(h.y);
		for (int gy = cy - 1; gy <= cy + 1; gy++) {
			for (int gx = cx - 1; gx <= cx + 1; gx++) {
				for (int j = grid.first(gx, gy); j != SpatialGrid.NONE; j = grid.next(j)) {
					Zombie z = zombies.get(j);
					if (chargingOnly && z.mode != Zombie.MODE_CHARGE) {
						continue;
					}
					if (!z.dead && Math.hypot(h.x - z.x, h.y - z.y) < contact
							&& Math.abs(h.z - z.z) <= Rules.REACH_HEIGHT) {
						return z; // 높이가 다르면(난간 위·아래) 겹쳐 보여도 공격하지 못한다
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
