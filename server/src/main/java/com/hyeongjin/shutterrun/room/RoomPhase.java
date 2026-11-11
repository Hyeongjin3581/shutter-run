package com.hyeongjin.shutterrun.room;

/** 설계 문서 4.2: LOBBY → COUNTDOWN → PLAYING → RESULT → LOBBY. RESULT는 5일 차(점수)에 쓴다. */
public enum RoomPhase {
	LOBBY,
	COUNTDOWN,
	PLAYING,
	RESULT
}
