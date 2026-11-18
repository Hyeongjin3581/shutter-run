package com.hyeongjin.shutterrun.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.hyeongjin.shutterrun.profile.ProfileService;

/**
 * Render 헬스 체크용. 200이 돌아오면 배포가 정상으로 처리된다.
 * Actuator를 넣지 않은 이유: 지금 필요한 건 이 한 줄이고, 의존성과 노출 범위를 늘리지 않기 위해서다.
 */
@RestController
public class HealthController {

	private final ProfileService profiles;

	public HealthController(ProfileService profiles) {
		this.profiles = profiles;
	}

	@GetMapping("/healthz")
	public String health() {
		return "ok";
	}

	/** store: 프로필 저장소 종류("redis" 또는 "memory"), storeOk: 지금 그 저장소를 쓸 수 있는가 */
	public record Status(String store, boolean storeOk) {
	}

	/**
	 * 운영 상태 확인용. 크레딧이 서버 재시작 뒤에도 남으려면 store가 "redis"이고 storeOk가 true여야 한다
	 * ("memory"면 재시작할 때마다 크레딧이 사라진다). 비밀 값은 내보내지 않는다.
	 */
	@GetMapping("/api/status")
	public Status status() {
		return new Status(profiles.storeKind(), profiles.storeHealthy());
	}
}
