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

	@Test
	void 물류창고와_지하철역에_2층_3층_구조물이_있고_좀비가_사람을_찾아온다() {
		for (String id : java.util.List.of("warehouse", "subway")) {
			GameMap m = MapLoader.loadResource("maps/" + id + ".json");
			assertThat(m.hasLevels()).as(id).isTrue();
			assertThat(m.hasRoofs()).as(id).isTrue();
			String all = String.join("", m.levels());
			assertThat(all).as(id).contains("1", "2", "s", "l", "w", "u");
			assertThat(all).as(id + ": 뛰어서 오르는 칸은 없다").doesNotContain("b", "c", "B", "f", "d");
			World w = new World(m, new java.util.Random(3));
			w.setJumpEnabled(false);
			w.spawn(1);
			for (int i = 0; i < 6; i++) {
				GameMap.Tile z = m.zombieSpawns().get(i % m.zombieSpawns().size());
				w.placeZombie(z.cx(), z.cy(), 3.0);
			}
			double hitAt = -1;
			for (double t = 0; t < 120 && hitAt < 0; t += Rules.DT) {
				w.step(t);
				if (w.human(1).hp() < Rules.PLAYER_HP) {
					hitAt = t;
				}
			}
			assertThat(hitAt).as(id + " 좀비가 닿은 시각").isGreaterThan(0);
		}
	}
}
