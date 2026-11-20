package com.hyeongjin.shutterrun.game;

/**
 * 총 종류. 좀비 체력은 6이고 피해량으로 처치 발수를 맞춘다.
 * 권총 3발(피해 2) · 기관단총 2발(3) · 소총 1발(6) · MG3 2발(3) · 바주카포 범위 안 모두 1발(12). 정수로 다루려고 체력을 6으로 두었다.
 *
 * 권총은 처음부터 들고, 나머지 총은 좀비가 떨어뜨린 것을 줍거나(ItemType) 크레딧으로 산다(price).
 * 줍거나 산 총은 그 판에서 쓰러지기 전까지 쓴다(판이 끝나면 다시 권총부터).
 * 판정은 모두 서버가 한다. 클라이언트는 "방아쇠를 당기고 있다 + 조준 각도"만 보낸다.
 * 연사 간격·탄 퍼짐의 난수·명중·넉백·탄약 차감·재장전 시간을 서버가 계산하므로 조작할 수 없다.
 *
 * @param damage        한 발 피해
 * @param interval      발사 간격(초)
 * @param range         사거리(타일)
 * @param spread        탄 퍼짐(라디안, ±). 지금은 모두 0(조준한 곳으로 정확히 나간다)
 * @param knockback     맞은 좀비가 밀려나는 거리(타일)
 * @param magazine      탄창 크기
 * @param reserve       예비 탄(탄창 밖)의 최대치. 주웠을 때 이만큼 채워진다. 권총은 무한(INFINITE), 나머지는 탄창 × 8
 * @param reloadSeconds 재장전 시간(초)
 * @param pierce        관통: 맞은 좀비에서 멈추지 않고 줄지어 선 좀비를 뚫는다. 최대 PIERCE_LIMIT번 뚫으므로 한 발에 최대 3마리(maxHits)
 * @param price         크레딧 가격(권총 0 = 기본 지급)
 * @param blastHalf     범위 공격: 맞은 곳을 중심으로 가로·세로 ±blastHalf 타일 안의 좀비를 모두 맞힌다(0이면 범위 공격 없음)
 * @param barricadeShots 바리케이드를 조준해서 쏠 때 몇 발에 부서지는가
 */
public enum Gun {

	PISTOL("권총", 2, 0.35, 10, 0, 0.8, 12, Gun.INFINITE, 1.0, false, 0, 0, 20),
	SMG("기관단총", 3, 0.12, 11, 0, 0.4, 30, 30 * Gun.RESERVE_MAGAZINES, 1.5, false, 500, 0, 15),
	RIFLE("소총", 6, 0.25, 16, 0, 1.2, 8, 8 * Gun.RESERVE_MAGAZINES, 2.0, true, 1000, 0, 4),
	/** MG3(기관총). 프로토콜 id와 enum 이름은 예전 그대로 MINIGUN이다(화면·저장 형식과 맞추려고). */
	MINIGUN("MG3", 3, 0.07, 13, 0, 0.3, 100, 100 * Gun.RESERVE_MAGAZINES, 3.0, false, 1500, 0, 20),
	/** 탄창 3발, 전부 16발(탄창 3 + 예비 13). 맞은 곳 6×6 타일 안의 좀비 모두에게 피해. 소총보다 느리게 쏜다 */
	BAZOOKA("바주카포", 12, 1.0, 14, 0, 1.5, 3, 13, 2.5, false, 2000, 3.0, 2),

	// 좀비탈출 모드 전용 총(규칙서 docs/escape-spec.md 3장). 좀비가 죽지 않으므로 피해는 뜻이 없고 넉백·연사·이동 속도가 성능이다.
	// 가격 -1 = 살 수 없음(시작할 때 하나를 고른다). 탄은 줍지 못하므로 예비 탄이 전부다.
	/** 마샬(저격총): 가장 빨리 달리고 멀리 쏘지만 느리게 쏜다(넉백 1.0). 한 발에 한 마리 */
	E_MARSHAL("마샬", 1, 1.1, 22, 0, 1.0, 5, 20, 2.2, false, -1, 0, 1, 1.3, 1),
	/** 기관단총: 이동·연사 모두 보통 */
	E_SMG("기관단총", 1, 0.12, 12, 0, 0.45, 30, 150, 1.5, false, -1, 0, 1, 1.0, 1),
	/** 권총: 빨리 달리고 잘 쏘지만 탄이 적다 */
	E_PISTOL("권총", 1, 0.2, 10, 0, 0.6, 12, 60, 1.0, false, -1, 0, 1, 1.15, 1),
	/** 미니건: 탄이 아주 많고 아주 빨리 쏘지만 느리게 걷는다(뒤를 막아 주는 희생 역할) */
	E_MINIGUN("미니건", 1, 0.05, 13, 0, 0.35, 100, 400, 4.0, false, -1, 0, 1, 0.7, 1),
	/** 화염방사기: 짧은 거리에서 한 번에 세 마리까지 멈춰 세우지만 거의 밀어내지 못한다 */
	E_FLAMER("화염방사기", 1, 0.08, 5.5, 0, 0.05, 50, 100, 2.5, true, -1, 0, 1, 1.0, 3);

	/** 예비 탄이 무한함을 뜻하는 값 */
	public static final int INFINITE = -1;
	/** 권총 말고는 예비 탄을 탄창 몇 개 분량 들고 있는가 */
	public static final int RESERVE_MAGAZINES = 8;
	/** 관통 총의 탄이 좀비를 뚫는 최대 횟수. 2번 뚫으면 세 번째 좀비에서 멈춘다. */
	public static final int PIERCE_LIMIT = 2;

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
	private final double blastHalf;
	private final int barricadeShots;
	/** 이 총을 들었을 때의 이동 속도 배수(보통 1.0) */
	private final double moveFactor;
	/** 한 발이 맞힐 수 있는 좀비 수 */
	private final int maxHits;

	Gun(String label, int damage, double interval, double range, double spread, double knockback, int magazine,
			int reserve, double reloadSeconds, boolean pierce, int price, double blastHalf, int barricadeShots) {
		this(label, damage, interval, range, spread, knockback, magazine, reserve, reloadSeconds, pierce, price,
				blastHalf, barricadeShots, 1.0, pierce ? 1 + 2 : 1);
	}

	Gun(String label, int damage, double interval, double range, double spread, double knockback, int magazine,
			int reserve, double reloadSeconds, boolean pierce, int price, double blastHalf, int barricadeShots,
			double moveFactor, int maxHits) {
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
		this.blastHalf = blastHalf;
		this.barricadeShots = barricadeShots;
		this.moveFactor = moveFactor;
		this.maxHits = maxHits;
	}

	/** 좀비탈출 모드 전용 총인가(살 수 없고, 그 모드에서 시작할 때 고른다) */
	public boolean escape() {
		return price < 0;
	}

	public double moveFactor() {
		return moveFactor;
	}

	public double blastHalf() {
		return blastHalf;
	}

	public int barricadeShots() {
		return barricadeShots;
	}

	public int price() {
		return price;
	}

	public boolean pierce() {
		return pierce;
	}

	/** 한 발이 맞힐 수 있는 좀비 수: 관통 총은 1 + PIERCE_LIMIT(3마리), 나머지는 1마리 */
	public int maxHits() {
		return maxHits;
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
