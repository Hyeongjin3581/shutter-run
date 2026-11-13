package com.hyeongjin.shutterrun.profile;

/**
 * 판이 끝나도 남는 플레이어 정보. 로그인이 없으므로 브라우저 localStorage의 무작위 토큰으로 구분한다.
 * 지금은 크레딧(좀비 처치·탈출로 쌓이고 총을 사는 데 씀)만 둔다. 총은 판마다 사거나 주워서 쓰므로 저장하지 않는다.
 * 값은 서버에만 있고 클라이언트는 토큰만 가진다. 그래서 브라우저에서 숫자를 고쳐도 크레딧이 늘지 않는다.
 * 불변 객체라서 다른 스레드(저장 스레드)로 넘겨도 안전하다.
 */
public record ProfileData(String token, int credits) {

	public ProfileData {
		credits = Math.max(0, credits);
	}

	public static ProfileData fresh(String token) {
		return new ProfileData(token, 0);
	}
}
