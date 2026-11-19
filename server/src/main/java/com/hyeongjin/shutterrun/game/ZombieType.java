package com.hyeongjin.shutterrun.game;

/**
 * 좀비 종류. 일반 좀비 외에 특수좀비 6종이 웨이브에 섞여 나온다(등장 웨이브·확률은 난이도에 따라 다름).
 * 스냅숏에서는 ordinal을 종류 코드로 보낸다(순서를 바꾸면 화면의 그림 순서도 바꿔야 한다).
 *
 * @param hp             체력(일반 6. 권총 피해 2, 기관단총·MG3 3, 소총 6)
 * @param speedFactor    웨이브 기본 속도에 곱하는 값
 * @param damage         인간에게 닿았을 때 체력 감소량
 * @param knockbackTaken 받는 넉백 비율(1 = 그대로)
 * @param firstWave      이 웨이브부터 섞여 나온다(일반은 0)
 * @param chance         특수좀비 중에서 이 종류가 뽑히는 비중(얼마나 자주 특수좀비가 나오는지는 Difficulty.specialEvery)
 * @param dropFactor     아이템을 떨어뜨릴 확률 배율(ItemType.chance에 곱한다)
 * @param wallDamage     바리케이드를 때리는 세기(초당 깎는 체력)
 */
public enum ZombieType {

	NORMAL("일반 좀비", "가장 흔한 좀비. 길을 찾아 가장 가까운 사람에게 몰려온다.",
			6, 1.0, 1, 1.0, 0, 0, 1, 1),
	RUNNER("러너", "일반 좀비보다 1.5배 빠르게 달려오지만 약하다. 권총 2발이면 쓰러진다.",
			3, 1.5, 1, 1.0, 2, 0.12, 2, 1),
	TANK("탱커", "느리지만 매우 단단하다(체력 24). 넉백을 1/4만 받고, 맞으면 체력 2칸을 잃는다. 바리케이드를 세 배로 빨리 부순다.",
			24, 0.6, 2, 0.25, 4, 0.04, 3, 3),
	BOOMER("부머", "사람에게 닿거나 쓰러지면 터진다. 폭발 반경(2타일) 안의 사람은 체력 1칸을 잃는다. 멀리서 처치할 것.",
			6, 0.9, 1, 1.0, 3, 0.06, 2, 1),
	SPITTER("스피터", "6타일 안에 사람이 보이면 멈춰 서서 산성 침을 뱉는다(2.5초마다, 맞으면 1칸). 침은 느려서 피할 수 있고 바리케이드에 막힌다.",
			4, 0.85, 1, 1.0, 2, 0.06, 2, 1),
	SCREAMER("비명 좀비", "사람을 보면 비명을 질러 주변 7타일 안의 좀비를 3초 동안 1.5배 빠르게 만든다(8초마다). 약하니 먼저 처치할 것.",
			4, 0.8, 1, 1.0, 3, 0.03, 2, 1),
	CHARGER("돌격 좀비", "가까이(6타일) 오면 0.7초 동안 몸을 움츠렸다가 직선으로 빠르게 돌진한다. 돌진에 맞으면 2칸. 벽에 부딪히면 잠깐 기절한다.",
			12, 0.9, 1, 0.5, 4, 0.04, 2, 2);

	/** 몸집(일반 좀비 = 1). 화면의 ZOMBIE_STYLES.scale과 같은 값. 가슴 높이 = 0.9 × 몸집 */
	public double size() {
		return switch (this) {
			case RUNNER -> 0.9;
			case TANK -> 1.45;
			case BOOMER -> 1.25;
			case SCREAMER -> 0.95;
			case CHARGER -> 1.15;
			default -> 1.0;
		};
	}

	/** 부머 폭발 반경(타일) */
	public static final double BOOMER_RADIUS = 2.0;

	private final String label;
	private final String description;
	private final int hp;
	private final double speedFactor;
	private final int damage;
	private final double knockbackTaken;
	private final int firstWave;
	private final double chance;
	private final double dropFactor;
	private final double wallDamage;

	ZombieType(String label, String description, int hp, double speedFactor, int damage, double knockbackTaken,
			int firstWave, double chance, double dropFactor, double wallDamage) {
		this.label = label;
		this.description = description;
		this.hp = hp;
		this.speedFactor = speedFactor;
		this.damage = damage;
		this.knockbackTaken = knockbackTaken;
		this.firstWave = firstWave;
		this.chance = chance;
		this.dropFactor = dropFactor;
		this.wallDamage = wallDamage;
	}

	public double dropFactor() {
		return dropFactor;
	}

	public double wallDamage() {
		return wallDamage;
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

	public int damage() {
		return damage;
	}

	public double knockbackTaken() {
		return knockbackTaken;
	}

	public int firstWave() {
		return firstWave;
	}

	public double chance() {
		return chance;
	}

	/**
	 * 특수좀비 한 마리의 종류를 고른다. 이 웨이브에 등장할 수 있는 특수좀비 중에서 chance 비중으로 뽑는다.
	 * 아직 등장할 수 있는 특수좀비가 없으면 NORMAL. r은 [0,1) 난수
	 */
	static ZombieType pickSpecial(int wave, double r) {
		double total = 0;
		for (ZombieType t : values()) {
			if (t != NORMAL && wave >= t.firstWave) {
				total += t.chance;
			}
		}
		if (total <= 0) {
			return NORMAL;
		}
		double acc = 0;
		ZombieType last = NORMAL;
		for (ZombieType t : values()) {
			if (t == NORMAL || wave < t.firstWave) {
				continue;
			}
			acc += t.chance / total;
			last = t;
			if (r < acc) {
				return t;
			}
		}
		return last;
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
