package com.hyeongjin.shutterrun.game;

/**
 * 좀비가 "어느 방향으로 가고 싶은가"를 정하는 방식(설계 문서 6.5).
 * 흐름장과 A*를 같은 인터페이스로 만들어 두면 게임 코드는 그대로 두고 AI만 바꿔서 측정할 수 있다.
 * A* 구현은 2주 차 측정 때 추가한다.
 */
public interface ZombieSteering {

	/** 틱마다 좀비 이동 전에 한 번 불린다(흐름장: BFS 갱신). */
	void prepare(World world);

	/** 좀비 z가 가고 싶은 방향을 out[0], out[1]에 쓴다(길이 1 이하). 갈 곳이 없으면 (0, 0). */
	void desiredDirection(Zombie z, World world, double[] out);
}
