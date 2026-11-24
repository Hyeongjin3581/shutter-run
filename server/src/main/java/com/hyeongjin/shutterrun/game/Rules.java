package com.hyeongjin.shutterrun.game;

/** 게임 수치(설계 문서 2.6). 플레이테스트 후 조정한다. 시간 단위는 초, 거리 단위는 타일. */
public final class Rules {

	public static final int TICK_RATE = 20;
	public static final double DT = 1.0 / TICK_RATE;

	public static final double PLAYER_SPEED = 4.0;
	public static final double PLAYER_RADIUS = 0.35;

	// 높이·점프(규칙서 docs/heights-spec.md 3장). 화면의 내 캐릭터 예측(predictor.ts)과 같은 값이어야 한다.
	/** 그냥 걸어 오르는 턱 높이 */
	public static final double STEP_UP = 0.35;
	/** 이보다 낮은 곳으로는 걸어서 못 내려간다(난간). 뛰어오른 상태면 넘어간다. */
	public static final double LEDGE_DROP = 1.2; // 예전 난간 규칙의 값. 지금은 화면 그림(가장자리 표시)에서만 뜻이 남아 있다
	/** 이 안쪽 내리막은 바닥에 붙어서 내려간다(계단). 더 낮아지면 떨어지기 시작한다. */
	public static final double STICK_DOWN = 0.4;
	public static final double GRAVITY = 22;
	/** 점프 처음 속도. 정점 높이 약 0.96: 낮은 상자(0.8)에 오르고, 상자에서 2층(1.6)으로 오른다. 땅에서 2층으로 바로는 못 간다. */
	public static final double JUMP_V = 6.5;
	/** 사다리를 오르는 속도(타일/초) */
	public static final double CLIMB_V = 3.0;
	/** 사다리에서 오를 칸을 찾을 때 가려는 방향으로 내다보는 거리 */
	public static final double CLIMB_REACH = 0.55;
	/** 총구·눈 높이, 가슴 높이(발에서부터). 사격·시야가 바닥에 가리는지 볼 때 쓴다. */
	public static final double MUZZLE_HEIGHT = 1.3;
	public static final double CHEST_HEIGHT = 0.9;
	/** 접촉 피해·줍기·소생이 되는 높이 차 */
	public static final double REACH_HEIGHT = 1.2;
	/** 사람 체력(규칙서 docs/stage-spec.md) */
	public static final int PLAYER_HP = 100;
	/** 좀비에게 한 번 맞으면 깎이는 체력(모든 종류 같음). 네 번 맞으면 쓰러진다 */
	public static final int ZOMBIE_DAMAGE = 33;
	/** 좀비에게 맞은 뒤 이 시간 동안은 좀비에게 다시 맞지 않는다. 없으면 좀비와 겹친 채로 순식간에 쓰러진다. */
	public static final double HURT_INVULNERABLE_SECONDS = 1.0;
	/** 좀비 폭탄(스피터): 피해, 맞은 방향으로 밀리는 거리(타일), 연달아 맞지 않는 시간 */
	public static final int BOMB_DAMAGE = 20;
	public static final double BOMB_PUSH = 0.8;
	public static final double BOMB_HIT_COOLDOWN = 0.3;
	/** 산성액(부머가 쓰러진 자리): 반지름, 남는 시간, 피해(들어선 순간 + 이 간격마다) */
	public static final double ACID_RADIUS = 1.1;
	public static final double ACID_SECONDS = 5.0;
	public static final int ACID_DAMAGE = 5;
	public static final double ACID_INTERVAL = 1.0;
	/** 구급상자로 회복하는 체력 */
	public static final int MEDKIT_HEAL = 50;

	public static final int COUNTDOWN_SECONDS = 3;
	/** 규칙서 docs/stage-spec.md 1장: 웨이브 → EXIT_OPEN_AT에 탈출 셔터가 열림 → 탈출 러시. 라운드는 ROUND_SECONDS */
	public static final int ROUND_SECONDS = 240;
	/** 이 시각부터 탈출구(셔터)가 열린다. 열린 뒤에는 웨이브 대신 좀비가 끊임없이, 점점 많이 나온다 */
	public static final double EXIT_OPEN_AT = 150.0;
	/** 탈출 러시: 초당 출현 수 = (RUSH_BASE + RUSH_GROWTH × 열린 뒤 지난 초) × 인원 수 × (난이도 웨이브 증가량 / 3) */
	public static final double RUSH_BASE = 0.4;
	public static final double RUSH_GROWTH = 0.05;
	public static final double FIRST_WAVE_AT = 5.0;
	public static final double WAVE_INTERVAL = 20.0;
	/** 한 웨이브를 이 시간에 걸쳐 나눠서 내보낸다(한꺼번에 튀어나오지 않게) */
	public static final double WAVE_SPAWN_SECONDS = 2.0;
	public static final double ZOMBIE_SPEED_PER_WAVE = 0.05;
	public static final double ZOMBIE_MAX_SPEED = 1.9;
	/** 탈출한 사람이 받는 크레딧(여기에 들고 나간 총의 가격을 더한다) */
	public static final int CREDITS_ESCAPE_BONUS = 50;
	public static final int RESULT_SECONDS = 4;
	/** 시작 직후 이 시간 동안은 피해를 입지 않는다. */
	public static final double SPAWN_PROTECTION_SECONDS = 3.0;

	/** 소생: 쓰러진 동료 곁(이 거리 안)에 이 시간 동안 머물면 살아난다. 떠나면 처음부터 다시. */
	public static final double REVIVE_RADIUS = 1.2;
	public static final double REVIVE_SECONDS = 5.0;
	/** 소생하면 이 체력으로 일어나고, 잠깐 무적이다. */
	public static final int REVIVE_HP = 40;
	public static final double REVIVE_INVULNERABLE_SECONDS = 2.0;

	/** 아이템: 이 거리 안에 들어오면 줍는다. 바닥에 이 시간 동안 남는다. */
	public static final double PICKUP_RADIUS = 0.7;
	public static final double ITEM_LIFETIME = 40.0;
	public static final int MAX_ITEMS = 60;

	/** 바리케이드: 체력(좀비 1마리가 이 초 동안 때리면 부서짐), 들 수 있는 최대 개수, 설치 거리 */
	public static final double BARRICADE_HP = 6.0;
	public static final int MAX_BARRICADES_HELD = 20;
	public static final double BARRICADE_PLACE_DISTANCE = 1.1;
	/** 마우스로 고른 칸에 세울 때: 내 위치에서 그 칸 중심까지 이 거리 안이어야 한다 */
	public static final double BARRICADE_BUILD_RANGE = 3.0;
	/** 고를 수 있는 캐릭터 그림(스킨) 수 */
	public static final int SKIN_COUNT = 9;
	/** 무료 스킨 수: 0 조끼 · 1 초록 재킷 · 2 군복 · 3 후드티 */
	public static final int FREE_SKINS = 4;
	/**
	 * 스킨 가격(크레딧, 번호 순 = 그림 파일 s1~s9). 0~3번은 무료.
	 * 유료(화면 순서): 7 근육맨 400 · 8 사무라이 600 · 4 정장맨 800 · 6 천사 소녀 1000 · 5 여우귀 소녀 1000.
	 * 한 번 사면 프로필에 남아 다음 접속에도 쓸 수 있다. 번호는 바꾸지 않는다(이미 산 사람의 기록이 번호로 남아 있다).
	 */
	private static final int[] SKIN_PRICES = { 0, 0, 0, 0, 800, 1000, 1000, 400, 600 };
	/** 게임 속 그림이 준비된 스킨. 그림이 없는 새 스킨은 false로 두면 고르거나 살 수 없다(SKIN_NOT_READY) */
	private static final boolean[] SKIN_RELEASED = { true, true, true, true, true, true, true, true, true };

	/** 고르거나 살 수 있는 스킨인가 */
	public static boolean skinReleased(int skin) {
		return skin >= 0 && skin < SKIN_RELEASED.length && SKIN_RELEASED[skin];
	}

	/** 스킨 가격(범위 밖이면 -1) */
	public static int skinPrice(int skin) {
		return skin >= 0 && skin < SKIN_PRICES.length ? SKIN_PRICES[skin] : -1;
	}

	/**
	 * 사격 판정 지연 보정: 화면은 좀비를 실제보다 조금 늦게(보간 지연 + 왕복 지연) 그린다. 서버는 쏜 사람이 "보던 시각"으로
	 * 좀비 위치를 되돌려 명중을 판정한다. 너무 먼 과거로 되돌리면 이미 피한 좀비가 맞으므로 이 시간까지만 되돌린다.
	 */
	public static final double LAG_COMP_MAX_SECONDS = 0.4;

	/** 동시에 맵에 있을 수 있는 좀비 수 = 플레이어 수 × 이 값(전체 MAX_ZOMBIES까지). 넘는 만큼은 자리가 날 때까지 기다린다 */
	public static final int ZOMBIES_PER_PLAYER = 40;

	/** 출현 위치: 사람 화면에 보이는 범위(카메라 가로 20타일 기준, 여유 포함) 안에는 좀비를 만들지 않는다. */
	public static final double VIEW_HALF_WIDTH = 11;
	public static final double VIEW_HALF_HEIGHT = 8;

	public static final double ZOMBIE_RADIUS = 0.35;
	/** 좀비 속도(타일/초). 사람(4.0)보다 한참 느리다. 웨이브가 오를수록 ZOMBIE_SPEED_PER_WAVE씩 빨라져 ZOMBIE_MAX_SPEED까지 */
	public static final double ZOMBIE_BASE_SPEED = 1.5;
	/** 동시에 살아 있는 좀비 상한. 서버 부하(틱 처리 시간)를 일정 이하로 묶기 위해 둔다. */
	public static final int MAX_ZOMBIES = 150;
	/** 넉백 속도가 틱마다 줄어드는 비율. 밀린 거리 = 초기 속도 × DT / (1 - 비율) */
	public static final double KNOCKBACK_DECAY = 0.7;
	/** 맞은 좀비가 추적을 멈추는 시간 */
	public static final double ZOMBIE_STUN_SECONDS = 0.25;

	/** 예비 출현 지점(Z)에서 이 거리 안에 인간이 있으면 그 지점은 건너뛴다(눈앞에서 갑자기 생기지 않게). */
	public static final double SPAWN_SAFE_DISTANCE = 6.0;

	/** 크레딧: 좀비 한 마리를 쓰러뜨리면 그 판에 참가한 팀원 모두가 받는다(종류와 상관없이 같음). 총을 사는 데 쓴다. */
	public static final int CREDITS_PER_KILL = 10;

	// 좀비탈출 모드(규칙서 docs/escape-spec.md)
	/** 사람이 먼저 달아나는 시간. 이 뒤에 좀비가 풀려난다 */
	public static final double ESCAPE_HEAD_START = 8.0;
	// 좀비 속도는 사람 기본 속도 × Difficulty.escapeSpeedFactor()(사람과 같음 / +5% / +10%). 달리기(러너 능력)는 이 모드에서 쓰지 않는다
	/** 처음 풀려나는 좀비 수 = BASE + PER_HUMAN × 인원. 그 뒤 REINFORCE_EVERY초마다 인원 수만큼 늘어난다(전체 ESCAPE_MAX_ZOMBIES까지) */
	public static final int ESCAPE_BASE_ZOMBIES = 3;
	public static final int ESCAPE_ZOMBIES_PER_HUMAN = 2;
	public static final double ESCAPE_REINFORCE_EVERY = 45.0;
	public static final int ESCAPE_MAX_ZOMBIES = 60;
	/** 좀비에게 한 번 맞으면 닳는 체력(세 번이면 쓰러진다) */
	public static final int ESCAPE_ZOMBIE_DAMAGE = 34;
	/** 가장 뒤의 사람보다 이 걸음 수 넘게 뒤처진 좀비는 사람 뒤쪽 출현 지점으로 옮겨 온다 */
	public static final int ESCAPE_LAG_STEPS = 60;
	/** 출현 지점은 가장 뒤의 사람보다 이 걸음 수 이상 뒤여야 한다 */
	public static final int ESCAPE_SPAWN_BEHIND = 28;
	/** 사람을 때린 좀비는 이 시간 동안 멈칫한다(한번 잡혀도 빠져나갈 틈이 생긴다) */
	public static final double ESCAPE_HIT_RECOVER = 2.0;

	private Rules() {
	}

	/** 웨이브 k의 좀비 수 = 난이도별 증가량 × k × 인원 수 */
	public static int waveSize(int wave, int perWave, int humans) {
		return perWave * wave * Math.max(1, humans);
	}

	/** 웨이브 k에 새로 나오는 좀비의 기본 속도(난이도 보너스·종류별 배수를 곱하기 전) */
	public static double zombieSpeed(int wave) {
		return Math.min(ZOMBIE_BASE_SPEED + ZOMBIE_SPEED_PER_WAVE * (wave - 1), ZOMBIE_MAX_SPEED);
	}

	/** 넉백 거리(타일)를 내려면 처음에 줘야 하는 속도(타일/초) */
	public static double knockbackSpeed(double distance) {
		return distance * (1 - KNOCKBACK_DECAY) / DT;
	}
}
