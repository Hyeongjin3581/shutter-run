package com.hyeongjin.shutterrun.game;

/**
 * 난이도. 방장이 대기실에서 고른다(규칙서 docs/survival-spec.md 3장).
 * 좀비 수는 난이도와 상관없이 사람 수 × 7이고, 난이도는 좀비의 체력·속도·출현 거리를 바꾼다.
 *
 * @param speedBonus    좀비 속도 추가(타일/초)
 * @param spawnMinSteps 좀비가 나오는 칸은 가장 가까운 인간에게서 길로 이 걸음 수 이상 떨어져야 한다.
 *                      어려울수록 가까이서 나온다(그래도 사람 화면 밖이다).
 * @param hpFactor      좀비 체력 배수(종류별 체력에 곱해 반올림)
 */
public enum Difficulty {

	NORMAL("보통", 0.0, 16, 1.0),
	HARD("어려움", 0.1, 13, 1.3),
	VERY_HARD("매우 어려움", 0.2, 10, 1.6);

	private final String label;
	private final double speedBonus;
	private final int spawnMinSteps;
	private final double hpFactor;

	Difficulty(String label, double speedBonus, int spawnMinSteps, double hpFactor) {
		this.label = label;
		this.speedBonus = speedBonus;
		this.spawnMinSteps = spawnMinSteps;
		this.hpFactor = hpFactor;
	}

	public String label() {
		return label;
	}

	public double speedBonus() {
		return speedBonus;
	}

	public int spawnMinSteps() {
		return spawnMinSteps;
	}

	public double hpFactor() {
		return hpFactor;
	}

	/** 이 난이도에서 종류 type 좀비의 체력 */
	public int zombieHp(ZombieType type) {
		return (int) Math.round(type.hp() * hpFactor);
	}

	/** 모르는 이름이면 null */
	public static Difficulty parse(String name) {
		if (name == null) {
			return null;
		}
		for (Difficulty d : values()) {
			if (d.name().equalsIgnoreCase(name)) {
				return d;
			}
		}
		return null;
	}
}
