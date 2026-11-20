package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 아직 게임 목록에 넣지 않은 초안 맵도 맵 규칙(크기·글자·시작 지점에서 탈출구까지의 길)을 지키는지 확인한다 */
class DraftMapTest {

	@Test
	void 광장_마을_초안은_맵_규칙을_지킨다() {
		GameMap m = MapLoader.loadResource("maps/piazza.json");
		assertThat(m.id()).isEqualTo("piazza");
		assertThat(m.exitZones()).hasSize(2);
		assertThat(m.hasRoofs()).isTrue();
		assertThat(m.floorAt(45.5, 9.5)).isEqualTo(Heights.THIRD_H); // 아파트의 3층 탑
		assertThat(m.roofAt(40, 10)).isEqualTo(GameMap.UPPER_HEIGHT); // 아파트 지붕
	}
}
