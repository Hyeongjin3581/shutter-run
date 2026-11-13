package com.hyeongjin.shutterrun.game;

/** 바닥에 떨어진 아이템. 방의 틱 스레드에서만 다룬다. */
public final class Item {

	final int id;
	final ItemType type;
	final double x;
	final double y;
	/** 이 시각(라운드 초)이 지나면 사라진다. */
	final double expiresAt;

	Item(int id, ItemType type, double x, double y, double expiresAt) {
		this.id = id;
		this.type = type;
		this.x = x;
		this.y = y;
		this.expiresAt = expiresAt;
	}

	public int id() {
		return id;
	}

	public ItemType type() {
		return type;
	}

	public double x() {
		return x;
	}

	public double y() {
		return y;
	}
}
