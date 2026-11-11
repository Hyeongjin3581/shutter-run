package com.hyeongjin.shutterrun.game;

/** 게임 수치(설계 문서 2.6). 플레이테스트 후 조정한다. 시간 단위는 초, 거리 단위는 타일. */
public final class Rules {

	public static final int TICK_RATE = 20;
	public static final double DT = 1.0 / TICK_RATE;

	public static final double PLAYER_SPEED = 4.0;
	public static final double PLAYER_RADIUS = 0.35;

	public static final int COUNTDOWN_SECONDS = 3;
	public static final int ROUND_SECONDS = 240;

	private Rules() {
	}
}
