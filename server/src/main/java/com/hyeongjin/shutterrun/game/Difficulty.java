package com.hyeongjin.shutterrun.game;

/**
 * 난이도. 방장이 대기실에서 고른다. 좀비가 "언제, 얼마나, 어디서, 어떤 종류로" 나오는지가 달라진다.
 *
 * @param firstWaveAt   첫 웨이브 시각(초)
 * @param waveInterval  웨이브 간격(초)
 * @param perWave       웨이브당 좀비 증가량(혼자 기준). 웨이브 k = perWave × k × 인원 수(Rules.waveSize)
 * @param speedBonus    좀비 속도 추가(타일/초)
 * @param spawnMinSteps 좀비가 나오는 칸은 가장 가까운 인간에게서 길로 이 걸음 수 이상 떨어져야 한다.
 *                      어려울수록 가까이서 나온다(그래도 사람 화면 밖이다).
 * @param maxZombies    동시에 살아 있는 좀비 상한
 * @param specialEvery  일반 좀비 몇 마리마다 특수좀비 한 마리(보통 6, 어려움 5, 매우 어려움 4). 2웨이브부터
 */
public enum Difficulty {

	NORMAL("보통", Rules.FIRST_WAVE_AT, Rules.WAVE_INTERVAL, 3, 0.0, 16, Rules.MAX_ZOMBIES, 6),
	HARD("어려움", 4.0, 15.0, 4, 0.1, 13, 200, 5),
	VERY_HARD("매우 어려움", 3.0, 12.0, 5, 0.2, 10, 250, 4);

	private final String label;
	private final double firstWaveAt;
	private final double waveInterval;
	private final int perWave;
	private final double speedBonus;
	private final int spawnMinSteps;
	private final int maxZombies;
	private final int specialEvery;

	Difficulty(String label, double firstWaveAt, double waveInterval, int perWave, double speedBonus,
			int spawnMinSteps, int maxZombies, int specialEvery) {
		this.label = label;
		this.firstWaveAt = firstWaveAt;
		this.waveInterval = waveInterval;
		this.perWave = perWave;
		this.speedBonus = speedBonus;
		this.spawnMinSteps = spawnMinSteps;
		this.maxZombies = maxZombies;
		this.specialEvery = specialEvery;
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

	public int perWave() {
		return perWave;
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

	public int specialEvery() {
		return specialEvery;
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
