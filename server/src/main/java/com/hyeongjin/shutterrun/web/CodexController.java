package com.hyeongjin.shutterrun.web;

import java.util.Arrays;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.hyeongjin.shutterrun.game.GameMap;
import com.hyeongjin.shutterrun.game.Gun;
import com.hyeongjin.shutterrun.game.ZombieType;
import com.hyeongjin.shutterrun.room.RoomManager;

/**
 * 도감(맵·특수좀비·총). 메인 화면에서 방에 들어가기 전에 보여 주므로 REST로 제공한다.
 * 값은 서버의 실제 규칙(enum, 맵 파일)에서 바로 만든다. 도감 내용과 실제 게임 수치가 어긋나지 않게 하기 위해서다.
 */
@RestController
public class CodexController {

	private final RoomManager roomManager;

	public CodexController(RoomManager roomManager) {
		this.roomManager = roomManager;
	}

	public record Codex(List<ZombieEntry> zombies, List<MapEntry> maps, List<GunEntry> guns) {
	}

	public record ZombieEntry(String id, int code, String label, String description, int hp, double speed,
			int damage, double knockbackTaken, int credits, int firstWave) {
	}

	public record MapEntry(String id, String name, String description, int w, int h, List<String> rows,
			int zombieSpawns, int exits) {
	}

	public record GunEntry(String id, String label, int price, int damage, double interval, double range,
			int magazine, int reserve, double reload, double move) {
	}

	@GetMapping("/api/codex")
	public Codex codex() {
		List<ZombieEntry> zombies = Arrays.stream(ZombieType.values())
				.map(t -> new ZombieEntry(t.name(), t.ordinal(), t.label(), t.description(), t.hp(), t.speedFactor(),
						t.damage(), t.knockbackTaken(), t.credits(), t.firstWave()))
				.toList();
		GameMap m = roomManager.map();
		List<MapEntry> maps = List.of(new MapEntry(m.id(), m.name(), m.description(), m.width(), m.height(), m.rows(),
				m.zombieSpawns().size(), m.exits().size()));
		List<GunEntry> guns = Arrays.stream(Gun.values())
				.map(g -> new GunEntry(g.name(), g.label(), g.price(), g.damage(), g.interval(), g.range(),
						g.magazine(), g.reserve(), g.reloadSeconds(), g.moveMultiplier()))
				.toList();
		return new Codex(zombies, maps, guns);
	}
}
