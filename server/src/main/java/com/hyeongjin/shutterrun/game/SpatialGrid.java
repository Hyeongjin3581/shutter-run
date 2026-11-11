package com.hyeongjin.shutterrun.game;

import java.util.Arrays;
import java.util.List;

/**
 * 좀비 위치를 1타일 크기 칸에 나눠 담는 격자(설계 문서 7.2의 "공간 해시").
 * "근처 좀비"를 찾을 때 모든 좀비를 보지 않고 주변 3×3 칸만 본다. 모든 쌍 비교 O(Z²) → 거의 O(Z).
 * 맵 크기가 정해져 있으므로 해시 대신 cellIndex = cy * width + cx 배열을 쓴다(충돌 없음, 빠름).
 *
 * 칸마다 리스트를 만들지 않고 연결 리스트를 배열 두 개로 표현한다(head[칸] = 첫 좀비, next[좀비] = 같은 칸의 다음 좀비).
 * 매 틱 새로 채워도 객체를 만들지 않아 GC 부담이 없다.
 */
public final class SpatialGrid {

	public static final int NONE = -1;

	private final int width;
	private final int height;
	private final int[] head;
	private int[] next = new int[256];

	public SpatialGrid(int width, int height) {
		this.width = width;
		this.height = height;
		this.head = new int[width * height];
	}

	public void rebuild(List<Zombie> zombies) {
		Arrays.fill(head, NONE);
		if (next.length < zombies.size()) {
			next = new int[Math.max(zombies.size(), next.length * 2)];
		}
		for (int i = 0; i < zombies.size(); i++) {
			Zombie z = zombies.get(i);
			int c = cell(z.x, z.y);
			next[i] = head[c];
			head[c] = i;
		}
	}

	/** 칸 (cx, cy)의 첫 좀비 인덱스. 맵 밖이면 NONE */
	public int first(int cx, int cy) {
		if (cx < 0 || cy < 0 || cx >= width || cy >= height) {
			return NONE;
		}
		return head[cy * width + cx];
	}

	/** 같은 칸의 다음 좀비 인덱스 */
	public int next(int index) {
		return next[index];
	}

	private int cell(double x, double y) {
		int cx = Math.clamp((int) Math.floor(x), 0, width - 1);
		int cy = Math.clamp((int) Math.floor(y), 0, height - 1);
		return cy * width + cx;
	}
}
