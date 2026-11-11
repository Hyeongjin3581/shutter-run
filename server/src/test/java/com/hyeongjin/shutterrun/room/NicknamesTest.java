package com.hyeongjin.shutterrun.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class NicknamesTest {

	@Test
	void 제어문자를_지우고_공백을_정리한다() {
		assertThat(Nicknames.sanitize("  형\u0000진 \n\t 님  ")).hasValue("형진 님");
	}

	@Test
	void 비었거나_null이면_빈_값() {
		assertThat(Nicknames.sanitize(null)).isEmpty();
		assertThat(Nicknames.sanitize(" ​ ")).isEmpty(); // 폭 없는 공백만 있는 경우
	}

	@Test
	void 열두_글자를_넘으면_코드_포인트_기준으로_자른다() {
		String emojis = "😀".repeat(15); // 이모지는 UTF-16 두 칸
		String result = Nicknames.sanitize(emojis).orElseThrow();

		assertThat(result.codePointCount(0, result.length())).isEqualTo(12);
		assertThat(result).isEqualTo("😀".repeat(12));
	}

	@Test
	void 중복이면_숫자를_붙인다() {
		assertThat(Nicknames.uniquify("형진", List.of("민수"))).isEqualTo("형진");
		assertThat(Nicknames.uniquify("형진", List.of("형진", "형진2"))).isEqualTo("형진3");
	}

	@Test
	void 방_코드는_대소문자와_공백을_허용하고_형식이_틀리면_거절한다() {
		assertThat(RoomCodes.normalize(" k7qx2m ")).hasValue("K7QX2M");
		assertThat(RoomCodes.normalize("K7QX2")).isEmpty();
		assertThat(RoomCodes.normalize("K7QX20")).isEmpty(); // 0은 쓰지 않는 글자
		assertThat(RoomCodes.generate()).matches("[A-HJ-NP-Z2-9]{6}");
	}
}
