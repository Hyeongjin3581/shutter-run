package com.hyeongjin.shutterrun.room;

/**
 * MVP에서는 HUMAN만 쓴다. 감염자가 좀비 플레이어로 바뀌는 모드(설계 문서 9-(b))를
 * 나중에 붙이기 쉽게 처음부터 역할 필드를 둔다.
 */
public enum Role {
	HUMAN,
	ZOMBIE
}
