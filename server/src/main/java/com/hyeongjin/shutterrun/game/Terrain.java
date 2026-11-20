package com.hyeongjin.shutterrun.game;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 한 판의 지형 = 맵의 고정 벽 + 플레이어가 세운 바리케이드.
 * 바리케이드는 사람·좀비의 이동과 스피터의 침을 막지만 총알은 통과한다(뒤에서 쏠 수 있게).
 * 좀비가 때리면 체력이 줄고 0이 되면 사라진다.
 *
 * version은 바리케이드가 생기거나 없어질 때마다 1 오른다. 흐름장이 이 값으로 다시 계산할지 정한다.
 */
public final class Terrain implements Solid {

	private final GameMap map;
	private final double[] barricadeHp;
	/** 바리케이드가 있는 타일 인덱스(세운 순서). 스냅숏을 만들 때 맵 전체를 훑지 않으려고 따로 둔다. */
	private final Set<Integer> barricades = new LinkedHashSet<>();
	private int version;
	/** 닫힌 철문 칸(좀비탈출 모드). 부서지지 않는 바리케이드처럼 막는다 */
	private final boolean[] gate;

	public Terrain(GameMap map) {
		this.map = map;
		this.barricadeHp = new double[map.width() * map.height()];
		this.gate = new boolean[map.width() * map.height()];
		closeGates();
	}

	public GameMap map() {
		return map;
	}

	@Override
	public boolean isWall(int tx, int ty) {
		return map.isWall(tx, ty) || isBarricade(tx, ty);
	}

	public boolean isBarricade(int tx, int ty) {
		if (tx < 0 || ty < 0 || tx >= map.width() || ty >= map.height()) {
			return false;
		}
		return barricadeHp[ty * map.width() + tx] > 0 || gate[ty * map.width() + tx];
	}

	/** 닫힌 철문 칸인가 */
	public boolean isGate(int tx, int ty) {
		return tx >= 0 && ty >= 0 && tx < map.width() && ty < map.height() && gate[ty * map.width() + tx];
	}

	private void closeGates() {
		for (GameMap.Gate g : map.gates()) {
			setGate(g, g.opens()); // 셔터·다리·여닫이 문은 열린 채로 시작한다
		}
	}

	private void setGate(GameMap.Gate g, boolean closed) {
		for (int y = g.y(); y < g.y() + g.h(); y++) {
			for (int x = g.x(); x < g.x() + g.w(); x++) {
				gate[y * map.width() + x] = closed;
			}
		}
	}

	/** 셔터를 닫거나 다리를 무너뜨린다(길찾기가 다시 계산된다) */
	void closeGate(GameMap.Gate g) {
		setGate(g, true);
		version++;
	}

	/** 철문을 연다(길찾기가 다시 계산된다) */
	void openGate(GameMap.Gate g) {
		setGate(g, false);
		version++;
	}

	/** 빈 바닥이면 바리케이드를 세운다. 사람·좀비와 겹치는지는 World가 먼저 확인한다. */
	boolean place(int tx, int ty) {
		if (isWall(tx, ty) || map.isExitTile(tx, ty)) {
			return false;
		}
		int i = ty * map.width() + tx;
		barricadeHp[i] = Rules.BARRICADE_HP;
		barricades.add(i);
		version++;
		return true;
	}

	/** 바리케이드를 amount만큼 깎는다. 이번에 부서졌으면 true */
	boolean damage(int tx, int ty, double amount) {
		if (!isBarricade(tx, ty) || isGate(tx, ty)) {
			return false; // 철문은 부서지지 않는다
		}
		int i = ty * map.width() + tx;
		barricadeHp[i] -= amount;
		if (barricadeHp[i] > 0) {
			return false;
		}
		barricadeHp[i] = 0;
		barricades.remove(i);
		version++;
		return true;
	}

	void clear() {
		Arrays.fill(barricadeHp, 0);
		barricades.clear();
		closeGates();
		version++;
	}

	public int version() {
		return version;
	}

	/** 바리케이드 타일 인덱스(ty * width + tx) */
	public Set<Integer> barricades() {
		return barricades;
	}

	/** 남은 체력 비율(0~1) */
	public double barricadeHealth(int index) {
		return barricadeHp[index] / Rules.BARRICADE_HP;
	}
}
