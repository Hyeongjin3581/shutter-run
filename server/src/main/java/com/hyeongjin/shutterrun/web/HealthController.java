package com.hyeongjin.shutterrun.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Render 헬스 체크용. 200이 돌아오면 배포가 정상으로 처리된다.
 * Actuator를 넣지 않은 이유: 지금 필요한 건 이 한 줄이고, 의존성과 노출 범위를 늘리지 않기 위해서다.
 */
@RestController
public class HealthController {

	@GetMapping("/healthz")
	public String health() {
		return "ok";
	}
}
