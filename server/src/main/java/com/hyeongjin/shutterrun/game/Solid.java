package com.hyeongjin.shutterrun.game;

/**
 * "이 타일은 지나갈 수 없는가". 맵의 고정 벽(GameMap)과, 판마다 바뀌는 바리케이드까지 포함한 지형(Terrain)이 구현한다.
 * 충돌(TileCollider)과 흐름장(FlowField)은 이 인터페이스만 보므로 어느 쪽을 넘겨도 된다.
 */
public interface Solid {

	/** 맵 밖은 벽으로 본다. */
	boolean isWall(int tx, int ty);
}
