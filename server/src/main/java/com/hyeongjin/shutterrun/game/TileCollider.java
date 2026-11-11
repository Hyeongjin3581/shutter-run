package com.hyeongjin.shutterrun.game;

/**
 * 원(캐릭터)과 벽 타일의 충돌(설계 문서 7.1).
 * x로 먼저 움직여 벽에 걸리면 벽 경계까지 되돌리고, 그다음 y도 같은 방식으로 처리한다(축 분리).
 * 이렇게 하면 벽에 비스듬히 부딪쳤을 때 벽을 따라 미끄러진다.
 *
 * 단순화: 벽과의 충돌은 원을 같은 크기의 정사각형(반지름 r의 AABB)으로 보고 계산한다.
 * 벽 모서리에서 원보다 조금 일찍 걸리지만 반지름이 0.35타일로 작아 거의 느껴지지 않고, 계산이 단순해 설명하기 쉽다.
 * 한 틱 이동량은 1타일보다 훨씬 작아야 한다(인간 0.2타일). 그래야 바로 옆 타일만 검사해도 벽을 뚫지 않는다.
 */
public final class TileCollider {

	private static final double EPS = 1e-6;

	private TileCollider() {
	}

	/** (x, y)에서 (dx, dy)만큼 움직인 결과. 반환값은 [x, y] */
	public static double[] move(GameMap map, double x, double y, double r, double dx, double dy) {
		double nx = x + dx;
		if (dx != 0 && overlapsWall(map, nx, y, r)) {
			nx = dx > 0
					? Math.floor(nx + r) - r - EPS // 오른쪽 벽의 왼쪽 면에 붙인다
					: Math.floor(nx - r) + 1 + r + EPS; // 왼쪽 벽의 오른쪽 면에 붙인다
		}
		double ny = y + dy;
		if (dy != 0 && overlapsWall(map, nx, ny, r)) {
			ny = dy > 0
					? Math.floor(ny + r) - r - EPS
					: Math.floor(ny - r) + 1 + r + EPS;
		}
		return new double[] { nx, ny };
	}

	/** 중심 (x, y), 반지름 r인 정사각형이 벽 타일과 겹치는가 */
	public static boolean overlapsWall(GameMap map, double x, double y, double r) {
		int x0 = (int) Math.floor(x - r);
		int x1 = (int) Math.floor(x + r);
		int y0 = (int) Math.floor(y - r);
		int y1 = (int) Math.floor(y + r);
		for (int ty = y0; ty <= y1; ty++) {
			for (int tx = x0; tx <= x1; tx++) {
				if (map.isWall(tx, ty)) {
					return true;
				}
			}
		}
		return false;
	}
}
