package com.hyeongjin.shutterrun.game;

/**
 * 맵 위에서 움직이는 것(사람·좀비)의 위치와 높이. 규칙서(docs/heights-spec.md) 3장의 상태 그대로다.
 * x, y는 타일 좌표, z는 발 높이(1층 바닥이 0), vz는 위쪽 속도, grounded는 바닥에 서 있는가.
 */
abstract class Body {

	double x;
	double y;
	double z;
	double vz;
	boolean grounded = true;

	/** 발 높이(스냅숏용) */
	public double z() {
		return z;
	}

	public double vz() {
		return vz;
	}

	public boolean isGrounded() {
		return grounded;
	}
}
