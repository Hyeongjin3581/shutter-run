package com.hyeongjin.shutterrun.web;

import java.util.Arrays;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.hyeongjin.shutterrun.game.Gun;
import com.hyeongjin.shutterrun.game.ItemType;
import com.hyeongjin.shutterrun.game.Rules;
import com.hyeongjin.shutterrun.game.ZombieType;
import com.hyeongjin.shutterrun.room.RoomManager;

/**
 * 도감(맵·특수좀비·총·아이템). 메인 화면에서 방에 들어가기 전에 보여 주므로 REST로 제공한다.
 * 값은 서버의 실제 규칙(enum, 맵 파일)에서 바로 만든다. 도감 내용과 실제 게임 수치가 어긋나지 않게 하기 위해서다.
 */
@RestController
public class CodexController {

	private final RoomManager roomManager;

	public CodexController(RoomManager roomManager) {
		this.roomManager = roomManager;
	}

	public record Codex(List<ZombieEntry> zombies, List<MapEntry> maps, List<GunEntry> guns, List<ItemEntry> items) {
	}

	/**
	 * credits: 처치하면 팀원 모두가 받는 크레딧(모든 좀비 같음), hp: 보통 난이도 체력, damage: 접촉 피해(모든 종류 33),
	 * speed: 기본 속도에 곱하는 배수(일반 1.0),
	 * firstWave: 이 웨이브부터 나온다.
	 */
	public record ZombieEntry(String id, int code, String label, String description, int hp, double speed,
			int damage, double knockbackTaken, int credits, int firstWave, double dropFactor) {
	}

	/**
	 * exits: 맵의 E 칸 묶음 [x, y, w, h]. 예전 탈출구 후보로, 지금은 열리지 않는다.
	 * levels: 칸마다의 층('0' 1층, '1' 2층, 's' 계단). 층이 없는 맵은 null이고 JSON에서 빠진다.
	 */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	public record MapEntry(String id, String name, String description, int w, int h, List<String> rows,
			int zombieSpawns, List<int[]> exits, List<String> levels, String mode) {
	}

	/** price: 크레딧 가격, drop: 일반 좀비 한 마리가 이 총을 떨어뜨릴 확률(권총은 둘 다 0 = 기본 지급) */
	public record GunEntry(String id, String label, int price, int damage, double interval, double range,
			int magazine, int reserve, double reload, boolean pierce, double drop) {
	}

	public record ItemEntry(String id, int code, String label, String description, double chance) {
	}

	@GetMapping("/api/codex")
	public Codex codex() {
		List<ZombieEntry> zombies = Arrays.stream(ZombieType.values())
				.map(t -> new ZombieEntry(t.name(), t.ordinal(), t.label(), t.description(), t.hp(), t.speedFactor(),
						t.damage(), t.knockbackTaken(), Rules.CREDITS_PER_KILL, t.firstWave(), t.dropFactor()))
				.toList();
		List<MapEntry> maps = roomManager.maps().stream()
				.map(m -> new MapEntry(m.id(), m.name(), m.description(), m.width(), m.height(), m.rows(),
						m.zombieSpawns().size(),
						m.exitZones().stream().map(z -> new int[] { z.x(), z.y(), z.w(), z.h() }).toList(),
						m.levels(), m.isEscape() ? m.mode() : null))
				.toList();
		List<GunEntry> guns = Arrays.stream(Gun.values()).filter(g -> !g.escape())
				.map(g -> {
					ItemType item = ItemType.of(g);
					return new GunEntry(g.name(), g.label(), g.price(), g.damage(), g.interval(), g.range(),
							g.magazine(), g.reserve(), g.reloadSeconds(), g.pierce(), item == null ? 0 : item.chance());
				})
				.toList();
		List<ItemEntry> items = Arrays.stream(ItemType.values())
				.map(t -> new ItemEntry(t.name(), t.ordinal(), t.label(), t.description(), t.chance()))
				.toList();
		return new Codex(zombies, maps, guns, items);
	}
}
