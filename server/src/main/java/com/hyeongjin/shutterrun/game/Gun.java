package com.hyeongjin.shutterrun.game;

/**
 * 총 종류. 좀비 체력은 6이고, 권총 3발 · 기관단총 2발 · 소총 1발에 죽도록 피해량을 정했다.
 * (정수로 다루려고 체력을 6으로 두었다. 6 = 2×3 = 3×2 = 6×1)
 *
 * 판정은 모두 서버가 한다. 클라이언트는 "방아쇠를 당기고 있다 + 조준 각도"만 보낸다.
 * 연사 간격·탄 퍼짐의 난수·명중·넉백을 서버가 계산하므로 연사 속도나 명중률을 조작할 수 없다.
 *
 * @param price     크레딧 가격(권총은 기본 지급)
 * @param damage    한 발 피해
 * @param interval  발사 간격(초)
 * @param range     사거리(타일)
 * @param spread    탄 퍼짐(라디안, ±)
 * @param knockback 맞은 좀비가 밀려나는 거리(타일)
 */
public enum Gun {

	PISTOL("권총", 0, 2, 0.35, 10, 0, 0.8),
	SMG("기관단총", 80, 3, 0.12, 9, Math.toRadians(5), 0.4),
	RIFLE("소총", 200, 6, 0.8, 14, 0, 1.2);

	private final String label;
	private final int price;
	private final int damage;
	private final double interval;
	private final double range;
	private final double spread;
	private final double knockback;

	Gun(String label, int price, int damage, double interval, double range, double spread, double knockback) {
		this.label = label;
		this.price = price;
		this.damage = damage;
		this.interval = interval;
		this.range = range;
		this.spread = spread;
		this.knockback = knockback;
	}

	public String label() {
		return label;
	}

	public int price() {
		return price;
	}

	public int damage() {
		return damage;
	}

	public double interval() {
		return interval;
	}

	public double range() {
		return range;
	}

	public double spread() {
		return spread;
	}

	public double knockback() {
		return knockback;
	}

	/** 모르는 이름이면 null */
	public static Gun parse(String name) {
		if (name == null) {
			return null;
		}
		for (Gun g : values()) {
			if (g.name().equalsIgnoreCase(name)) {
				return g;
			}
		}
		return null;
	}
}
