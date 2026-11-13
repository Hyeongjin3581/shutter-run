package com.hyeongjin.shutterrun.game;

/**
 * 총 종류. 좀비 체력은 6이고 피해량으로 처치 발수를 맞춘다.
 * 권총 3발(피해 2) · 기관단총 2발(3) · 소총 1발(6) · 미니건 2발(3). 정수로 다루려고 체력을 6으로 두었다.
 *
 * 권총은 처음부터 들고, 나머지 총은 좀비가 떨어뜨린 것을 줍거나(ItemType) 크레딧으로 산다(price).
 * 줍거나 산 총은 그 판에서 쓰러지기 전까지 쓴다(판이 끝나면 다시 권총부터).
 * 판정은 모두 서버가 한다. 클라이언트는 "방아쇠를 당기고 있다 + 조준 각도"만 보낸다.
 * 연사 간격·탄 퍼짐의 난수·명중·넉백·탄약 차감·재장전 시간을 서버가 계산하므로 조작할 수 없다.
 *
 * @param damage        한 발 피해
 * @param interval      발사 간격(초)
 * @param range         사거리(타일)
 * @param spread        탄 퍼짐(라디안, ±)
 * @param knockback     맞은 좀비가 밀려나는 거리(타일)
 * @param magazine      탄창 크기
 * @param reserve       예비 탄(탄창 밖)의 최대치. 주웠을 때 이만큼 채워진다. 권총은 무한(INFINITE), 나머지는 탄창 × 8
 * @param reloadSeconds 재장전 시간(초)
 * @param pierce        관통: 맞은 좀비에서 멈추지 않고 사거리·벽까지 줄지어 선 좀비를 모두 맞힌다
 * @param price         크레딧 가격(권총 0 = 기본 지급)
 */
public enum Gun {

	PISTOL("권총", 2, 0.35, 10, 0, 0.8, 12, Gun.INFINITE, 1.0, false, 0),
	SMG("기관단총", 3, 0.12, 9, Math.toRadians(5), 0.4, 30, 30 * Gun.RESERVE_MAGAZINES, 1.5, false, 500),
	RIFLE("소총", 6, 0.25, 14, 0, 1.2, 8, 8 * Gun.RESERVE_MAGAZINES, 2.0, true, 1000),
	MINIGUN("미니건", 3, 0.07, 10, Math.toRadians(8), 0.3, 100, 100 * Gun.RESERVE_MAGAZINES, 3.0, false, 1500);

	/** 예비 탄이 무한함을 뜻하는 값 */
	public static final int INFINITE = -1;
	/** 권총 말고는 예비 탄을 탄창 몇 개 분량 들고 있는가 */
	public static final int RESERVE_MAGAZINES = 8;

	private final String label;
	private final int damage;
	private final double interval;
	private final double range;
	private final double spread;
	private final double knockback;
	private final int magazine;
	private final int reserve;
	private final double reloadSeconds;
	private final boolean pierce;
	private final int price;

	Gun(String label, int damage, double interval, double range, double spread, double knockback, int magazine,
			int reserve, double reloadSeconds, boolean pierce, int price) {
		this.label = label;
		this.damage = damage;
		this.interval = interval;
		this.range = range;
		this.spread = spread;
		this.knockback = knockback;
		this.magazine = magazine;
		this.reserve = reserve;
		this.reloadSeconds = reloadSeconds;
		this.pierce = pierce;
		this.price = price;
	}

	public int price() {
		return price;
	}

	public boolean pierce() {
		return pierce;
	}

	public String label() {
		return label;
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

	public int magazine() {
		return magazine;
	}

	public int reserve() {
		return reserve;
	}

	public double reloadSeconds() {
		return reloadSeconds;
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
