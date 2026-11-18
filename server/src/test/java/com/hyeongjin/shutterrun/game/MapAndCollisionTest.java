package com.hyeongjin.shutterrun.game;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.List;

import org.junit.jupiter.api.Test;

class MapAndCollisionTest {

	/** 5x5 작은 맵: 가운데 (2,2)가 벽 */
	private static final List<String> SMALL = List.of(
			"#####",
			"#S.E#",
			"#.#.#",
			"#..Z#",
			"#####");

	private static GameMap small() {
		return MapLoader.parse(new MapLoader.MapFile("t", "test", 5, 5, SMALL));
	}

	@Test
	void 배포용_맵은_검증을_통과한다() {
		GameMap map = MapLoader.loadResource("maps/warehouse.json");

		assertThat(map.width()).isEqualTo(48);
		assertThat(map.height()).isEqualTo(32);
		assertThat(map.humanSpawns()).hasSize(8);
		assertThat(map.exits()).isNotEmpty();
	}

	@Test
	void 언덕_위_마을_맵도_검증을_통과한다() {
		GameMap map = MapLoader.loadResource("maps/villa.json");

		assertThat(map.width()).isEqualTo(64);
		assertThat(map.height()).isEqualTo(44);
		assertThat(map.humanSpawns()).hasSize(16);
		assertThat(map.exitZones()).hasSize(4);
		// A(발코니 아파트)는 계단(2칸 폭) 하나로만 들어간다: 계단 바로 양옆은 벽
		assertThat(map.isWall(39, 20)).isTrue();
		assertThat(map.isWall(42, 20)).isTrue();
		assertThat(map.isWall(40, 20)).isFalse();
	}

	@Test
	void 줄_길이가_다르면_거절() {
		var rows = List.of("#####", "#S.E#", "#.#.", "#..Z#", "#####");
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("t", "t", 5, 5, rows)))
				.isInstanceOf(MapLoader.InvalidMapException.class)
				.hasMessageContaining("row 2");
	}

	@Test
	void 테두리가_벽이_아니면_거절() {
		var rows = List.of("#####", "#S.E.", "#.#.#", "#..Z#", "#####");
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("t", "t", 5, 5, rows)))
				.hasMessageContaining("border");
	}

	@Test
	void 시작_지점에서_탈출_지점에_갈_수_없으면_거절() {
		var rows = List.of("#####", "#S#E#", "###.#", "#..Z#", "#####");
		assertThatThrownBy(() -> MapLoader.parse(new MapLoader.MapFile("t", "t", 5, 5, rows)))
				.hasMessageContaining("unreachable");
	}

	@Test
	void 벽을_향해_움직이면_벽_면에서_멈춘다() {
		GameMap map = small();
		// (1.5, 1.5)에서 위로: y=1 타일 위(y=0)가 벽이므로 y는 1 + r에서 멈춘다.
		double[] p = TileCollider.move(map, 1.5, 1.5, 0.35, 0, -0.5);

		assertThat(p[0]).isEqualTo(1.5);
		assertThat(p[1]).isCloseTo(1.35, within(1e-4));
	}

	@Test
	void 벽에_비스듬히_부딪치면_벽을_따라_미끄러진다() {
		GameMap map = small();
		// 왼쪽 위로 비스듬히: x는 왼쪽 벽에 막히고, y는 계속 움직인다.
		double[] p = TileCollider.move(map, 1.4, 3.5, 0.35, -0.2, -0.2);

		assertThat(p[0]).isCloseTo(1.35, within(1e-4));
		assertThat(p[1]).isCloseTo(3.3, within(1e-9));
	}

	@Test
	void 여러_틱_벽으로_밀어도_벽을_뚫지_않는다() {
		GameMap map = small();
		World world = new World(map);
		Human h = world.spawn(1);
		world.setInput(1, 1, 1, 0, 0); // 오른쪽으로 계속

		for (int i = 0; i < 100; i++) {
			world.step(0); // 0초: 웨이브·감염 판정 전
		}

		// (3,1)은 E(바닥), (4,1)은 벽 → x는 4 - r 근처에서 멈춘다.
		assertThat(h.x()).isCloseTo(4 - 0.35, within(1e-4));
		assertThat(TileCollider.overlapsWall(map, h.x(), h.y(), 0.35)).isFalse();
	}

	@Test
	void 숫자가_아닌_입력은_멈춤으로_처리한다() {
		World world = new World(small());
		Human h = world.spawn(1);
		double x0 = h.x();
		world.setInput(1, 1, Double.NaN, Double.POSITIVE_INFINITY, Double.NaN);

		world.step(0); // 0초: 웨이브·감염 판정 전

		assertThat(h.x()).isEqualTo(x0);
	}

	@Test
	void 이전_번호의_입력은_무시한다() {
		World world = new World(small());
		Human h = world.spawn(1);
		world.setInput(1, 5, 1, 0, 0);
		world.setInput(1, 4, 0, 1, 0); // 늦게 온 오래된 입력

		world.step(0); // 0초: 웨이브·감염 판정 전

		assertThat(h.x()).isGreaterThan(1.5);
		assertThat(h.y()).isEqualTo(1.5);
	}
}
