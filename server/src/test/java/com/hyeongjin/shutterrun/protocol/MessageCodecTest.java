package com.hyeongjin.shutterrun.protocol;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/** 입력·스냅숏의 JSON 모양(규칙서 docs/heights-spec.md 4장: 점프 j, 높이 z·vz·gr, 좀비 한 마리 6개) */
class MessageCodecTest {

	private final MessageCodec codec = new MessageCodec();

	@Test
	void 입력의_점프_필드를_읽는다() {
		ClientMessage.Input jump = (ClientMessage.Input) codec
				.decode("{\"t\":\"in\",\"seq\":3,\"mx\":1,\"my\":0,\"aim\":0.5,\"fire\":false,\"j\":true}");
		assertThat(jump.j()).isTrue();
		assertThat(jump.seq()).isEqualTo(3);

		// 예전 화면(또는 탑뷰에서 스페이스를 안 누른 입력)은 j가 없다 → 점프 아님
		ClientMessage.Input plain = (ClientMessage.Input) codec
				.decode("{\"t\":\"in\",\"seq\":4,\"mx\":0,\"my\":0,\"aim\":0,\"fire\":true,\"vt\":1.5}");
		assertThat(plain.j()).isNull();
		assertThat(plain.vt()).isEqualTo(1.5);
	}

	@Test
	void 스냅숏_플레이어에_높이가_실린다() {
		ServerMessage.SnapPlayer p = new ServerMessage.SnapPlayer(1, 5.5, 2.5, 0, "A", 3, "PISTOL", 12, -1, 0, 7, 1, 0, 0,
				0.8, -1.1, 0);
		String json = codec.encode(new ServerMessage.Snapshot(10, "PLAYING", 1.5, 1, false, -1, false, List.of(p),
				List.of(4, 20.5, 16.5, 0, 0, 1.6), List.of(), List.of(), List.of()));

		assertThat(json).contains("\"z\":0.8").contains("\"vz\":-1.1").contains("\"gr\":0");
		assertThat(json).contains("\"z\":[4,20.5,16.5,0,0,1.6]"); // 좀비: [id, x, y, 종류, 상태, 높이]
	}
}
