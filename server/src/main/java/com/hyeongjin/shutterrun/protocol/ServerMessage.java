package com.hyeongjin.shutterrun.protocol;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/** 서버 → 클라이언트 메시지(설계 문서 5.2). 직렬화하면 "t" 필드가 자동으로 붙는다. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "t")
@JsonSubTypes({
		@JsonSubTypes.Type(value = ServerMessage.Welcome.class, name = "welcome"),
		@JsonSubTypes.Type(value = ServerMessage.Lobby.class, name = "lobby"),
		@JsonSubTypes.Type(value = ServerMessage.Me.class, name = "me"),
		@JsonSubTypes.Type(value = ServerMessage.Snapshot.class, name = "snap"),
		@JsonSubTypes.Type(value = ServerMessage.Event.class, name = "event"),
		@JsonSubTypes.Type(value = ServerMessage.Result.class, name = "result"),
		@JsonSubTypes.Type(value = ServerMessage.ErrorMessage.class, name = "error"),
		@JsonSubTypes.Type(value = ServerMessage.Pong.class, name = "pong"),
		@JsonSubTypes.Type(value = ServerMessage.Chat.class, name = "chat"),
})
public sealed interface ServerMessage {

	/**
	 * 입장 성공. token은 재접속용, profile은 크레딧 기록을 찾는 프로필 토큰.
	 * 고를 수 있는 맵 전부와 규칙 상수도 같이 보낸다. 클라이언트가 맵 파일을 따로 갖지 않으므로 서버와 어긋날 일이 없다.
	 * 이번 판의 맵은 lobby 메시지의 map(id)으로 알려 준다.
	 */
	record Welcome(int you, String token, String profile, String room, boolean solo, int host, List<MapView> maps,
			RulesView rules) implements ServerMessage {
	}

	/**
	 * exits: 맵의 E 칸 묶음 [x, y, w, h] 목록. 예전 탈출구 후보로, 지금은 열리지 않는다(바리케이드를 못 세우는 칸일 뿐이다).
	 * levels: 칸마다의 층(rows와 같은 크기의 문자열들. '0' = 1층, '1' = 2층, 's' = 계단). 층이 없는 맵은 null이고 JSON에서 빠진다.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MapView(String id, String name, int w, int h, List<String> rows, List<int[]> exits, List<String> levels,
			String mode, Integer round, List<com.hyeongjin.shutterrun.game.GameMap.Gate> gates,
			List<com.hyeongjin.shutterrun.game.GameMap.Zone> zones) {
	}

	/**
	 * 규칙 상수(규칙서 docs/stage-spec.md 1장). roundSeconds: 한 판 길이(240), exitOpenAt: 탈출 셔터가 열리는 시각(150),
	 * playerHp: 사람 체력(100), zombieHp: 일반 좀비의 보통 난이도 체력.
	 */
	record RulesView(int tickRate, double playerRadius, double playerSpeed, int roundSeconds, int playerHp,
			int zombieHp, double exitOpenAt, double reviveRadius, double reviveSeconds, int maxBarricades,
			List<GunView> guns, List<ItemView> items, List<DifficultyView> difficulties) {
	}

	/** price: 크레딧 가격(권총 0), reserve가 -1이면 예비 탄 무한(최대치), pierce: 관통 */
	record GunView(String id, String label, int price, int damage, double interval, double range, int magazine,
			int reserve, double reload, boolean pierce, double speed, int hits, double knockback) {
	}

	/** chance: 일반 좀비 한 마리가 떨어뜨릴 확률(특수좀비는 더 높다) */
	record ItemView(String id, String label, String description, double chance) {
	}

	record DifficultyView(String id, String label) {
	}

	/** 대기실 인원·방장·단계·난이도·맵·스킨이 바뀔 때마다 전원에게 보낸다. color: 플레이어 색 번호(0~7), skin: 캐릭터 그림 번호(0~7) */
	record Lobby(String phase, int host, String difficulty, String map, List<LobbyPlayer> players)
			implements ServerMessage {
	}

	record LobbyPlayer(int id, String name, boolean conn, int color, int skin, String kit) {
	}

	/** 나에게만 보내는 내 정보. credits: 크레딧, loadout: 다음 판 시작 때 들고 갈 산 총. 바뀔 때마다 보낸다. */
	/** skins: 쓸 수 있는 스킨 번호(무료 0~3 + 산 것) */
	record Me(int credits, List<String> loadout, List<Integer> skins) implements ServerMessage {
	}

	/**
	 * 게임 중 매 틱(초당 20번) 보내는 상태.
	 * time: 라운드 시작 후 초(카운트다운 중에는 음수), wave: 지금 웨이브, exit·ex: 탈출 셔터가 열렸는가와 열린 후보 번호(안 열렸으면 -1), p: 맵 위의 인간들.
	 * wave·exit·ex: 예전 웨이브·탈출 셔터 칸. 지금은 늘 0·false·-1이다. pa: 방장이 일시정지했으면 true(시간·좀비·입력이 모두 멈춤).
	 * z: 좀비를 [id, x, y, 종류, 상태, 높이, ...] 한 마리에 6개씩 평평한 배열로 보낸다(종류: ZombieType 순서, 상태: Zombie.flags,
	 * 높이: 발 높이). 수백 마리일 수 있어서
	 * {"id":..,"x":..,"y":..} 객체로 쓰면 키 이름만으로 마리당 15바이트쯤 더 든다(설계 문서 5.2).
	 * it: 바닥의 아이템 [id, x, y, 종류(ItemType 순서), ...], b: 바리케이드 [tx, ty, 체력%, ...], sp: 좀비 폭탄 [x, y, ...]
	 * ac: 산성액 [x, y, 남은 초(소수 첫째 자리), ...] 한 개에 3개
	 */
	record Snapshot(long tick, String phase, double time, int wave, boolean exit, int ex, boolean pa, List<SnapPlayer> p,
			List<Number> z, List<Number> it, List<Integer> b, List<Double> sp, List<Double> ac, List<Integer> gs)
			implements ServerMessage {

		/** gs(좀비탈출의 장치 상태, 맵의 gates 순서: 0 아직 안 밟음 · 1 세는 중 · 2 끝남 · 3 무너짐) 없이 만드는 테스트용 */
		public Snapshot(long tick, String phase, double time, int wave, boolean exit, int ex, boolean pa, List<SnapPlayer> p,
				List<Number> z, List<Number> it, List<Integer> b, List<Double> sp, List<Double> ac) {
			this(tick, phase, time, wave, exit, ex, pa, p, z, it, b, sp, ac, List.of());
		}
	}

	/**
	 * s: A(살아 있음), D(연결 끊김), I(쓰러짐). hp: 남은 체력(0~100), g: 들고 있는 총.
	 * m: 탄창 안의 탄, r: 예비 탄(-1이면 무한), rl: 재장전 중이면 1.
	 * q: 이 위치까지 반영한 그 플레이어의 마지막 입력 번호(-1이면 아직 없음). 클라이언트는 자기 q보다 뒤의 입력만 다시 계산한다(예측 보정).
	 * o: 가진 총 비트(bit i = Gun 순서 i), w: 들고 있는 바리케이드 수, rv: 쓰러진 사람의 소생 진행(0~100%)
	 * z: 발 높이(1층 바닥이 0), vz: 위쪽 속도, gr: 바닥에 서 있으면 1(뛰거나 떨어지는 중이면 0) — 화면의 예측 보정에 쓴다.
	 * 좌표는 소수 둘째 자리까지(0.01타일 ≈ 0.3px).
	 */
	record SnapPlayer(int id, double x, double y, double a, String s, int hp, String g, int m, int r, int rl, long q,
			int o, int w, int rv, double z, double vz, int gr) {
	}

	/**
	 * 스냅숏으로 알 수 없는 "순간"(발사, 처치, 피격, 쓰러짐, 소생, 비명, 소리 막힘, 산성액, 폭탄 등. 종류는 GameEvent).
	 * 같은 틱의 스냅숏보다 먼저 보낸다. kind에 따라 쓰는 필드가 달라서 비어 있는 필드는 JSON에서 뺀다.
	 * sec: deaf(소리 막힘)의 시간(초)
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Event(long tick, String kind, Integer player, Integer zombie, Integer hp, Integer wave, Integer count,
			Double x1, Double y1, Double x2, Double y2, String type, Integer by, Double sec) implements ServerMessage {
	}

	/** 라운드 결과. winner: HUMANS(한 명이라도 탈출) 또는 ZOMBIES(아무도 탈출하지 못함) */
	record Result(String winner, List<ResultPlayer> players) implements ServerMessage {
	}

	/** outcome: ESCAPED(탈출), DEAD(쓰러져 있음), TRAPPED(살아 있었지만 탈출하지 못함) */
	record ResultPlayer(int id, String name, String outcome, int kills, int earned) {
	}

	record ErrorMessage(String code, String msg) implements ServerMessage {
	}

	/**
	 * 방 채팅 한 줄. from: 보낸 사람 id(0이면 방 알림 — 들어옴·나감), name·color: 보낸 때의 이름과 색 번호.
	 * 들어오는 사람에게는 최근 글 몇 개를 이어서 보낸다.
	 */
	record Chat(int from, String name, int color, String text) implements ServerMessage {
	}

	/** c: 클라이언트가 보낸 시각 그대로, s: 방의 서버 시각(초) */
	record Pong(double c, double s) implements ServerMessage {
	}
}
