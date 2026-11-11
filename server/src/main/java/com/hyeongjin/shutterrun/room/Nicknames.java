package com.hyeongjin.shutterrun.room;

import java.util.Collection;
import java.util.Optional;

/** 닉네임 정리 규칙(설계 문서 4.4). 로그인이 없으므로 닉네임은 방 안에서만 의미가 있다. */
public final class Nicknames {

	public static final int MAX_CODE_POINTS = 12;

	private Nicknames() {
	}

	/**
	 * 제어·서식 문자를 지우고 공백을 하나로 줄인 뒤, 12글자(코드 포인트 기준)로 자른다.
	 * 글자 수를 코드 포인트로 세는 이유: 이모지처럼 UTF-16 두 칸을 쓰는 글자를 반으로 자르지 않기 위해서다.
	 * 남는 게 없으면 빈 값.
	 */
	public static Optional<String> sanitize(String raw) {
		if (raw == null) {
			return Optional.empty();
		}
		String cleaned = raw.replaceAll("[\\p{Cc}\\p{Cf}]", "")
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

	/** 방 안에 같은 이름이 있으면 뒤에 2, 3, ... 을 붙인다. */
	public static String uniquify(String name, Collection<String> taken) {
		if (!taken.contains(name)) {
			return name;
		}
		for (int n = 2; ; n++) {
			String candidate = name + n;
			if (!taken.contains(candidate)) {
				return candidate;
			}
		}
	}
}
