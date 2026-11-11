package com.hyeongjin.shutterrun.room;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 방 코드: 헷갈리는 글자(0/O, 1/I)를 뺀 32글자에서 6자 → 32^6 ≈ 10억 가지.
 * 링크를 아는 사람만 들어오는 구조라서 추측하기 어려워야 하므로 SecureRandom을 쓴다.
 */
public final class RoomCodes {

	static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
	static final int LENGTH = 6;
	private static final Pattern VALID = Pattern.compile("[" + ALPHABET + "]{" + LENGTH + "}");
	private static final SecureRandom RANDOM = new SecureRandom();

	private RoomCodes() {
	}

	public static String generate() {
		StringBuilder sb = new StringBuilder(LENGTH);
		for (int i = 0; i < LENGTH; i++) {
			sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		return sb.toString();
	}

	/** 소문자·앞뒤 공백을 허용하고, 형식이 틀리면 빈 값 */
	public static Optional<String> normalize(String raw) {
		if (raw == null) {
			return Optional.empty();
		}
		String code = raw.strip().toUpperCase(Locale.ROOT);
		return VALID.matcher(code).matches() ? Optional.of(code) : Optional.empty();
	}
}
