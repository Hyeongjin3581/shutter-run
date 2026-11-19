package com.hyeongjin.shutterrun.room;

import com.hyeongjin.shutterrun.game.Difficulty;
import com.hyeongjin.shutterrun.game.Gun;
import com.hyeongjin.shutterrun.profile.ProfileData;

/**
 * 네트워크 스레드가 방에 넘기는 명령. 네트워크 스레드는 이것을 방의 입력 큐에 넣기만 하고,
 * 실제 처리는 방의 틱 스레드가 한다(단일 작성자, 설계 문서 4.3).
 */
public sealed interface Command {

	ClientConnection conn();

	/** profile은 핸들러 스레드에서 미리 읽어 둔 값이다(틱 스레드에서 저장소 I/O를 하지 않기 위해). */
	record Join(ClientConnection conn, String name, String token, ProfileData profile, Integer skin) implements Command {

		public Join(ClientConnection conn, String name, String token, ProfileData profile) {
			this(conn, name, token, profile, null);
		}
	}

	/** WebSocket 연결이 끊김. 플레이어를 바로 지우지 않고 재접속 유예 시간을 준다. */
	record Disconnected(ClientConnection conn) implements Command {
	}

	/** 방장의 게임 시작 요청 */
	record Start(ClientConnection conn) implements Command {
	}

	/** 입력. 값 검증은 World.setInput에서 한다. */
	record Input(ClientConnection conn, long seq, double mx, double my, double aim, boolean fire, double viewTime,
			double aimDist, boolean jump) implements Command {

		/** 보던 시각·조준 거리·점프 없이 판정하는 입력. 테스트용 */
		public Input(ClientConnection conn, long seq, double mx, double my, double aim, boolean fire) {
			this(conn, seq, mx, my, aim, fire, Double.NaN, Double.NaN, false);
		}
	}

	/** 총 고르기(없으면 크레딧으로 구매). gun이 null이면 모르는 총 이름 */
	record Weapon(ClientConnection conn, Gun gun) implements Command {
	}

	/** 재장전 요청 */
	record Reload(ClientConnection conn) implements Command {
	}

	/** 난이도 바꾸기(방장, 대기실). level이 null이면 모르는 이름 */
	record SetDifficulty(ClientConnection conn, Difficulty level) implements Command {
	}

	/** 맵 바꾸기(방장, 대기실). mapId가 없는 맵이면 무시 */
	record SelectMap(ClientConnection conn, String mapId) implements Command {
	}

	/** 바리케이드 세우기. tx·ty가 null이면 바라보는 방향 바로 앞 칸 */
	record Build(ClientConnection conn, Integer tx, Integer ty) implements Command {

		public Build(ClientConnection conn) {
			this(conn, null, null);
		}
	}

	/** 일시정지·재개(방장) */
	record Pause(ClientConnection conn, boolean on) implements Command {
	}

	/** 이번 판 그만두기(방장) */
	record Abort(ClientConnection conn) implements Command {
	}

	/** 채팅 한 줄(정리 전 원문) */
	record Chat(ClientConnection conn, String text) implements Command {
	}

	/** 캐릭터 그림(스킨) 바꾸기 */
	record Skin(ClientConnection conn, int skin) implements Command {
	}
}
