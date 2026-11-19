package com.hyeongjin.shutterrun.game;

/**
 * 좀비가 쓰러질 때 떨어뜨리는 아이템. 한 마리가 최대 한 개를 떨어뜨린다.
 * 확률은 일반 좀비 기준이고 특수좀비는 ZombieType.dropFactor()배(보통 2배)로 잘 떨어뜨린다.
 * 스냅숏에서는 ordinal을 아이템 코드로 보낸다.
 *
 * @param gun    총 아이템이면 그 총, 아니면 null
 * @param chance 일반 좀비 한 마리가 이 아이템을 떨어뜨릴 확률
 */
public enum ItemType {

	SMG("기관단총", "주우면 기관단총을 얻고 바로 든다. 이미 있으면 탄을 가득 채운다.", Gun.SMG, 0.005),
	RIFLE("소총", "주우면 소총을 얻고 바로 든다. 탄이 줄지어 선 좀비를 최대 2번 관통한다(한 발에 3마리까지). 이미 있으면 탄을 가득 채운다.", Gun.RIFLE, 0.002),
	MINIGUN("MG3", "아주 드물게 떨어진다. 주우면 MG3를 얻고 바로 든다.", Gun.MINIGUN, 0.0003),
	BAZOOKA("바주카포", "가장 드물다. 맞은 곳 6×6 타일 안의 좀비를 한꺼번에 날린다(탄창 3발, 전부 16발).", Gun.BAZOOKA, 0.0002),
	MEDKIT("구급상자", "체력 50 회복(최대 100). 체력이 가득하면 줍지 않는다.", null, 0.004),
	AMMO("탄창", "가진 총(권총 제외)마다 탄창 2개 분량의 예비 탄을 채운다. 권총만 든 사람이 처치하면 떨어지지 않는다.", null, 0.001),
	BARRICADE("바리케이드", "설치할 수 있는 벽 5개. 6 키로 바라보는 칸에 세운다. 좀비가 때리거나 사람이 겨누고 쏘면 부서진다.", null, 0.002);

	/** 바리케이드 아이템 하나로 얻는 개수 */
	public static final int BARRICADES_PER_PICKUP = 5;

	private final String label;
	private final String description;
	private final Gun gun;
	private final double chance;

	ItemType(String label, String description, Gun gun, double chance) {
		this.label = label;
		this.description = description;
		this.gun = gun;
		this.chance = chance;
	}

	public String label() {
		return label;
	}

	public String description() {
		return description;
	}

	public Gun gun() {
		return gun;
	}

	public double chance() {
		return chance;
	}

	/** 떨어뜨릴 아이템을 고른다. 떨어뜨리지 않으면 null. r은 [0,1) 난수, factor는 좀비 종류별 배율 */
	static ItemType roll(double r, double factor) {
		double acc = 0;
		for (ItemType t : values()) {
			acc += t.chance * factor;
			if (r < acc) {
				return t;
			}
		}
		return null;
	}

	/** 총에 해당하는 아이템. 권총이면 null */
	public static ItemType of(Gun gun) {
		for (ItemType t : values()) {
			if (t.gun == gun) {
				return t;
			}
		}
		return null;
	}
}
