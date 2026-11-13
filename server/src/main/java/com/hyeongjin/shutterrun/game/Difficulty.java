package com.hyeongjin.shutterrun.game;

/**
 * 난이도. 방장이 대기실에서 고른다. 좀비가 "언제, 얼마나, 어디서" 나오는지가 달라진다.
 *
 * @param firstWaveAt  첫 웨이브 시각(초)
 * @param waveInterval 웨이브 간격(초)
 * @param sizeFactor   웨이브 크기 배율(보통 웨이브 수 × 이 값)
 * @param speedBonus   좀비 속도 추가(타일/초)
 * @param spawnMinSteps 좀비가 나오는 칸은 가장 가까운 인간에게서 길로 이 걸음 수 이상 떨어져야 한다.
 *                      어려울수록 가까이서 나온다(그래도 사람 화면 밖이다).
 * @param maxZombies   동시에 살아 있는 좀비 상한
 * @param specialFactor 특수좀비가 섞일 확률 배율
 */
public enum Difficulty {

	NORMAL("보통", Rules.FIRST_WAVE_AT, Rules.WAVE_INTERVAL, 1.0, 0.0, 16, Rules.MAX_ZOMBIES, 1.0),
	HARD("어려움", 4.0, 15.0, 1.5, 0.2, 13, 200, 1.5),
	VERY_HARD("매우 어려움", 3.0, 12.0, 2.0, 0.4, 10, 250, 2.0);

	private final String label;
	private final double firstWaveAt;
	private final double waveInterval;
	private final double sizeFactor;
	private final double speedBonus;
	private final int spawnMinSteps;
	private final int maxZombies;
	private final double specialFactor;

	Difficulty(String label, double firstWaveAt, double waveInterval, double sizeFactor, double speedBonus,
			int spawnMinSteps, int maxZombies, double specialFactor) {
		this.label = label;
		this.firstWaveAt = firstWaveAt;
		this.waveInterval = waveInterval;
		this.sizeFactor = sizeFactor;
		this.speedBonus = speedBonus;
		this.spawnMinSteps = spawnMinSteps;
		this.maxZombies = maxZombies;
		this.specialFactor = specialFactor;
	}

	public double specialFactor() {
		return specialFactor;
	}

	public String label() {
		return label;
	}

	public double firstWaveAt() {
		return firstWaveAt;
	}

	public double waveInterval() {
		return waveInterval;
	}

	public double sizeFactor() {
		return sizeFactor;
	}

	public double speedBonus() {
		return speedBonus;
	}

	public int spawnMinSteps() {
		return spawnMinSteps;
	}

	public int maxZombies() {
		return maxZombies;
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
