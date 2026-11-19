package com.hyeongjin.shutterrun.game;

/**
 * 좀비 종류(규칙서 docs/survival-spec.md 3장). 스냅숏에서는 ordinal을 종류 코드로 보낸다
 * (순서를 바꾸면 화면의 그림 순서도 바꿔야 한다. 그림 번호 = ordinal + 1).
 * 체력 순서: 러너 < 스피터 < 비명 < 일반·원피스 < 부머 < 돌격 < 탱커. 접촉 피해는 모든 종류 Rules.ZOMBIE_DAMAGE(33).
 *
 * @param hp             보통 난이도 체력(난이도 배수 Difficulty.hpFactor를 곱한다). 권총 2, 기관단총·MG3 3, 소총 6, 바주카 12
 * @param speedFactor    기본 속도(Rules.zombieSpeed)에 곱하는 값
 * @param knockbackTaken 받는 넉백 비율(1 = 그대로)
 * @param weight         새 좀비를 뽑을 때의 비중(합 100)
 * @param dropFactor     아이템을 떨어뜨릴 확률 배율(ItemType.chance에 곱한다)
 * @param wallDamage     바리케이드를 때리는 세기(초당 깎는 체력)
 * @param size           몸집(일반 좀비 = 1). 화면의 ZOMBIE_STYLES.scale과 같은 값. 가슴 높이 = 0.9 × 몸집
 */
public enum ZombieType {

	NORMAL("일반 좀비", "가장 흔한 좀비. 특별한 능력은 없고 길을 찾아 가장 가까운 사람에게 몰려온다.",
			14, 1.0, 1.0, 30, 1, 1, 1.0),
	RUNNER("러너", "가장 약하지만 6초마다 2.5초 동안 1.8배 빠르게 달려온다.",
			8, 1.25, 1.0, 14, 2, 1, 0.9),
	TANK("탱커", "느리지만 가장 단단하다(소총 15발). 10초마다 4초 동안 몸을 웅크려 받는 피해가 0.4배로 줄어든다. 바리케이드를 세 배로 빨리 부순다.",
			90, 0.75, 0.25, 4, 3, 3, 1.45),
	BOOMER("부머", "쓰러진 자리에 산성액을 남긴다(8초). 산성액을 밟으면 1초마다 체력 10이 닳는다.",
			24, 0.85, 1.0, 8, 2, 1, 1.25),
	SPITTER("스피터", "6타일 안에 사람이 보이면 멈춰 서서 좀비 폭탄을 쏜다(2.5초마다). 맞으면 체력 5가 닳고 뒤로 밀린다.",
			10, 1.0, 1.0, 10, 2, 1, 1.0),
	SCREAMER("비명 좀비", "8타일 안에 사람이 보이면 비명을 지른다(12초마다). 9타일 안의 사람은 5~7초 동안 소리를 제대로 듣지 못한다.",
			12, 1.0, 1.0, 8, 2, 1, 0.95),
	CHARGER("돌격 좀비", "10타일 안에 사람이 보이면 3초 동안 움츠렸다가 바라보는 방향으로 빠르게 돌진한다. 돌진에 맞으면 바로 쓰러진다. 옆으로 피할 것.",
			40, 1.0, 0.5, 6, 2, 2, 1.15),
	ONEPIECE("원피스 좀비", "찢어진 흰 원피스를 입은 좀비. 특별한 능력은 없다.",
			14, 1.0, 1.0, 20, 1, 1, 1.0);

	private final String label;
	private final String description;
	private final int hp;
	private final double speedFactor;
	private final double knockbackTaken;
	private final int weight;
	private final double dropFactor;
	private final double wallDamage;
	private final double size;

	ZombieType(String label, String description, int hp, double speedFactor, double knockbackTaken, int weight,
			double dropFactor, double wallDamage, double size) {
		this.label = label;
		this.description = description;
		this.hp = hp;
		this.speedFactor = speedFactor;
		this.knockbackTaken = knockbackTaken;
		this.weight = weight;
		this.dropFactor = dropFactor;
		this.wallDamage = wallDamage;
		this.size = size;
	}

	public String label() {
		return label;
	}

	public String description() {
		return description;
	}

	public int hp() {
		return hp;
	}

	public double speedFactor() {
		return speedFactor;
	}

	/** 접촉 피해(모든 종류 같다) */
	public int damage() {
		return Rules.ZOMBIE_DAMAGE;
	}

	public double knockbackTaken() {
		return knockbackTaken;
	}

	public int weight() {
		return weight;
	}

	public double dropFactor() {
		return dropFactor;
	}

	public double wallDamage() {
		return wallDamage;
	}

	public double size() {
		return size;
	}

	/** 이 종류가 맵에 동시에 있을 수 있는 최대 수(사람 수 기준). 탱커·돌격은 사람 수만큼, 나머지는 제한 없음 */
	int maxAlive(int humans) {
		return this == TANK || this == CHARGER ? Math.max(1, humans) : Integer.MAX_VALUE;
	}

	/** 비중(weight)대로 한 종류를 고른다. r은 [0,1) 난수 */
	static ZombieType pick(double r) {
		int total = 0;
		for (ZombieType t : values()) {
			total += t.weight;
		}
		double acc = 0;
		for (ZombieType t : values()) {
			acc += t.weight / (double) total;
			if (r < acc) {
				return t;
			}
		}
		return NORMAL;
	}

	public static ZombieType parse(String name) {
		if (name == null) {
			return null;
		}
		for (ZombieType t : values()) {
			if (t.name().equalsIgnoreCase(name)) {
				return t;
			}
		}
		return null;
	}
}
