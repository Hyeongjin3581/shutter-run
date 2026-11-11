package com.hyeongjin.shutterrun.room;

/** 설계 문서 4.2: LOBBY → COUNTDOWN → PLAYING → RESULT → LOBBY. 2일 차에는 LOBBY만 쓴다. */
public enum RoomPhase {
	LOBBY,
	COUNTDOWN,
	PLAYING,
	RESULT
}
