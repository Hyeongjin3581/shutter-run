# 셔터 런 (Shutter Run)

친구들이 링크 하나로 같은 방에 들어와, 몰려오는 AI 좀비를 밀어내며 버티다가 열린 탈출 지점까지 함께 도망치는 2D 협동 웹게임입니다.
서버가 위치·충돌·감염·탈출을 모두 판정하는(server-authoritative) 실시간 게임 서버를 Java로 설계하고 측정하는 것이 목표입니다.

- 설계 문서: [docs/design.md](docs/design.md)
- 현재 단계: 5일 차 — 체력, 총 3종(서버 레이캐스트), 넉백, 크레딧·구매, 탈출 셔터, 결과 화면, 프로필 저장(메모리/Redis)

## 진행 상황

| 날 | 내용 |
|---|---|
| 1일 차 | 서버·화면 뼈대, WebSocket 에코, Docker로 Render 배포 |
| 2일 차 | `POST /api/rooms`로 방 만들기 → `/?room=코드` 링크 공유 → 닉네임 입장 → 대기실. 방마다 20틱 루프가 입력 큐를 처리(단일 작성자). 연결이 끊겨도 15초 동안 자리를 유지하고 새로고침하면 같은 플레이어로 재접속 |
| 3일 차 | 오리지널 맵 "폐쇄된 물류창고"(48×32, 서버 시작 시 검증). 방장이 시작하면 3초 카운트다운 후 4분 라운드. 클라이언트는 방향·조준만 보내고 서버가 이동·벽 충돌 계산. 화면은 스냅숏을 100ms 늦게 보간해서 Canvas로 그림 |
| 4일 차 | 20초마다 좀비 웨이브. 좀비는 흐름장(인간 위치에서 BFS 한 번)으로 벽을 돌아 추적하고, 공간 격자로 서로 겹치지 않음. 닿으면 감염(관전), 전원 감염 시 종료. Kenney CC0 스프라이트 적용 |
| 5일 차 | 플레이어 체력 3(맞은 뒤 1초 무적), 좀비 체력 6. 권총 3발·기관단총 2발·소총 1발에 처치(서버 레이캐스트, 반동 없음, 맞은 좀비만 넉백). 처치 시 10크레딧, 탈출 시 50크레딧. 총은 크레딧으로 사고 탈락할 때만 잃음. 2:30 셔터 열림 + 마지막 웨이브 2배, 결과 화면. 프로필(크레딧·보유 총)은 localStorage 토큰 + 서버 저장소(메모리 또는 Redis) |

## 플레이어 데이터 저장 (선택: Redis)

로그인이 없으므로 브라우저 localStorage에 무작위 프로필 토큰만 두고, 크레딧·보유 총은 서버 저장소에 둡니다.
값이 서버에만 있어서 브라우저에서 숫자를 고쳐도 크레딧이 늘지 않습니다.

| 설정 | 동작 |
|---|---|
| `APP_STORE=memory` (기본) | 서버 메모리에 저장. 재시작·재배포·잠듦 뒤에는 사라짐 |
| `APP_STORE=redis` + `REDIS_URL` | Redis에 저장(키 `shutter-run:profile:{토큰}`, 30일 TTL) |

Render에서 Redis를 쓰려면:

1. 대시보드 New → Key Value → Instance Type: Free, Region: 웹 서비스와 같은 Singapore
2. 만들어진 Key Value의 Internal Key Value URL(`redis://red-...:6379`)을 복사
3. 웹 서비스 Environment에 `APP_STORE=redis`, `REDIS_URL=<복사한 주소>` 추가

주의: Render 무료 Key Value는 메모리에만 저장해서 Key Value 인스턴스가 재시작되면 데이터가 사라집니다.
웹 서비스가 잠들었다 깨는 것과는 무관하게 남지만, 영구 저장소는 아닙니다.
Redis 저장 코드는 CI에서 Redis 컨테이너로 테스트합니다.

## 구조

| 폴더 | 내용 |
|---|---|
| `server/` | Spring Boot 4, Java 21, 순수 WebSocket(`/ws`), 헬스 체크(`/healthz`) |
| `client/` | Vite + TypeScript, Canvas 직접 그리기 |
| `Dockerfile` | 화면 빌드 → 서버 jar에 포함 → JRE 이미지 하나로 실행 |

## 로컬 실행

서버 (8080):

```bash
cd server && ./gradlew bootRun
```

화면 (5173, `/ws`·`/api`는 8080으로 프록시):

```bash
cd client && npm install && npm run dev
```

브라우저에서 http://localhost:5173 을 열어 방을 만들고, 대기실의 링크를 다른 탭에 붙여 넣으면 2인 입장을 확인할 수 있습니다.
(재접속 토큰을 탭마다 따로 저장하므로 같은 브라우저의 탭 두 개가 서로 다른 플레이어가 됩니다.)

테스트:

```bash
cd server && ./gradlew test
```

## Render 배포 (무료 플랜)

1. 이 저장소를 GitHub에 올립니다.
2. Render 대시보드 → New → Web Service → GitHub 저장소 선택.
3. 설정
   - Language(Runtime): Docker (저장소 루트의 `Dockerfile` 사용)
   - Instance Type: Free
   - Region: Singapore (한국과 가장 가까움)
   - Health Check Path: `/healthz`
   - Auto-Deploy: After CI Checks Pass (GitHub Actions가 통과한 커밋만 배포)
   - Build Filters → Ignored Paths: `docs/**`, `README.md` (칸 하나에 하나씩. 문서만 바뀐 커밋은 재배포하지 않음)
4. 배포가 끝나면 `https://<서비스 이름>.onrender.com`을 열어 방을 만들고 "연결됨"이 뜨는지 확인합니다.

알아 둘 점

- 15분 동안 들어오는 트래픽(HTTP 요청, WebSocket 메시지)이 없으면 서버가 잠들고, 다음 접속 때 깨어나는 데 1분 가까이 걸릴 수 있습니다.
- 재배포하면 서버가 재시작되므로 진행 중인 게임은 사라집니다. 친구들과 게임 중일 때는 push하지 않습니다.
- `PORT`는 Render가 넣어 주므로 따로 설정하지 않습니다.
- WebSocket 연결이 403으로 막히면 환경 변수 `APP_WS_ALLOWED_ORIGINS=https://<서비스 이름>.onrender.com`을 추가합니다.
  (기본적으로는 `server.forward-headers-strategy`로 프록시의 https 정보를 반영해서 같은 출처로 통과됩니다.)

## 사용한 에셋

- 캐릭터·좀비·바닥·상자 그림: [Kenney](https://kenney.nl) "Top-down Shooter" 팩, CC0(퍼블릭 도메인).
  사용한 파일만 `client/public/assets/kenney/`에 있고 라이선스 원문(`LICENSE.txt`)을 함께 두었습니다.
- 벽, 탈출 셔터, 출현 지점 표시는 코드로 직접 그립니다.

## 설계 메모

- STOMP가 아닌 순수 WebSocket을 쓰는 이유, 방 상태를 락 없이 다루는 방법, 좀비 AI(흐름장 vs A*) 측정 계획은 [설계 문서](docs/design.md)에 있습니다.
- 1일 차에 확인한 것: Render 같은 프록시 뒤에서는 서버가 요청을 http로 받기 때문에, `X-Forwarded-Proto`를 반영하지 않으면 https 페이지에서 온 WebSocket 요청을 다른 출처로 보고 403을 돌려줍니다. 로컬에서 프록시 헤더를 흉내 내 확인했습니다(헤더 있음 101, 없음 403, 다른 출처 403).
