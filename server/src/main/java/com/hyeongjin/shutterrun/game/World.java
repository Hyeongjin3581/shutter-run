package com.hyeongjin.shutterrun.game;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 한 판의 게임 상태와 규칙. Spring·네트워크에 의존하지 않는 순수 자바 클래스라서
 * 테스트와 2주 차 측정 실행기에서 그대로 돌릴 수 있다(설계 문서 4.6).
 * 방의 틱 스레드에서만 호출된다.
 */
public final class World {

	private final GameMap map;
	private final Map<Integer, Human> humans = new LinkedHashMap<>();

	public World(GameMap map) {
		this.map = map;
	}

	public GameMap map() {
		return map;
	}

	/**
	 * 시작 지점(S 타일)을 하나씩 배정한다. 바로 옆 칸부터 채우면 캐릭터와 이름표가 겹쳐 보이므로
	 * 3칸씩 건너뛰며 고른다(S가 8칸이면 0, 3, 6, 1, 4, 7, 2, 5 순서 — 3과 8이 서로소라 모든 칸을 한 번씩 쓴다).
	 */
	public Human spawn(int playerId) {
		List<GameMap.Tile> spawns = map.humanSpawns();
		int n = spawns.size();
		int index = (humans.size() * 3) % n;
		if (n % 3 == 0) {
			index = humans.size() % n; // 3의 배수 개수면 건너뛰기로 모든 칸을 돌 수 없으므로 순서대로
		}
		GameMap.Tile tile = spawns.get(index);
		Human h = new Human(playerId, tile.cx(), tile.cy());
		humans.put(playerId, h);
		return h;
	}

	public void remove(int playerId) {
		humans.remove(playerId);
	}

	public Human human(int playerId) {
		return humans.get(playerId);
	}

	public Collection<Human> humans() {
		return humans.values();
	}

	public void clear() {
		humans.clear();
	}

	/**
	 * 이동 입력 반영. 클라이언트 값은 믿지 않는다:
	 * 숫자가 아니면 0, 방향 벡터 길이가 1보다 크면 1로 줄인다. 그래서 속도는 항상 서버의 PLAYER_SPEED 이하다.
	 * 시퀀스 번호가 이전 것보다 작거나 같으면 무시한다(늦게 도착한 오래된 입력).
	 */
	public void setInput(int playerId, long seq, double mx, double my, double aim) {
		Human h = humans.get(playerId);
		if (h == null || seq <= h.lastSeq) {
			return;
		}
		h.lastSeq = seq;
		if (!Double.isFinite(mx) || !Double.isFinite(my)) {
			mx = 0;
			my = 0;
		}
		double len = Math.hypot(mx, my);
		if (len > 1) {
			mx /= len;
			my /= len;
		}
		h.mx = mx;
		h.my = my;
		if (Double.isFinite(aim)) {
			h.aim = Math.IEEEremainder(aim, 2 * Math.PI);
		}
	}

	/** 연결이 끊긴 플레이어는 그 자리에 멈춰 있게 한다(설계 문서 4.4). */
	public void stop(int playerId) {
		Human h = humans.get(playerId);
		if (h != null) {
			h.mx = 0;
			h.my = 0;
		}
	}

	/**
	 * 재접속 시 입력 번호를 처음부터 다시 받는다.
	 * 새로고침한 페이지는 seq를 0부터 다시 세므로, 이전 번호를 기억하고 있으면 새 입력이 모두 "오래된 입력"으로 무시된다.
	 */
	public void resetInput(int playerId) {
		Human h = humans.get(playerId);
		if (h != null) {
			h.lastSeq = -1;
			h.mx = 0;
			h.my = 0;
		}
	}

	/** 한 틱(DT초) 진행. 3일 차에는 인간 이동만 있다. 좀비·감염·탈출은 4~5일 차에 추가된다. */
	public void step() {
		double step = Rules.PLAYER_SPEED * Rules.DT;
		for (Human h : humans.values()) {
			if (h.mx == 0 && h.my == 0) {
				continue;
			}
			double[] p = TileCollider.move(map, h.x, h.y, Rules.PLAYER_RADIUS, h.mx * step, h.my * step);
			h.x = p[0];
			h.y = p[1];
		}
	}
}
