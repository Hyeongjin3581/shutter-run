package com.hyeongjin.shutterrun.room;

import java.util.Optional;

/**
 * 채팅 글 정리 규칙. 닉네임처럼 제어·서식 문자를 지우고, 공백을 하나로 줄이고, 100글자(코드 포인트 기준)로 자른다.
 * 화면은 글을 항상 textContent로 넣으므로(HTML로 해석하지 않음) 여기서 태그를 따로 지우지 않는다.
 */
public final class ChatText {

	public static final int MAX_CODE_POINTS = 100;

	private ChatText() {
	}

	/** 남는 게 없으면 빈 값 */
	public static Optional<String> sanitize(String raw) {
		if (raw == null) {
			return Optional.empty();
		}
		String cleaned = raw.replaceAll("[\\p{Cc}\\p{Cf}]", " ")
				.replaceAll("\\s+", " ")
				.strip();
		if (cleaned.isEmpty()) {
			return Optional.empty();
		}
		if (cleaned.codePointCount(0, cleaned.length()) > MAX_CODE_POINTS) {
			cleaned = cleaned.substring(0, cleaned.offsetByCodePoints(0, MAX_CODE_POINTS)).strip();
		}
		return Optional.of(cleaned);
	}
}
