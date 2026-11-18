# 서버 배포 가이드 (AWS EC2 서울 리전)

목적: 싱가포르(Render, 왕복 약 90ms)에서 서울 리전으로 옮겨 지연을 줄인다.
같은 Docker 이미지를 쓰고, 앞에 Caddy를 두어 HTTPS(wss)를 자동으로 붙인다. Redis도 같은 서버 디스크에 저장한다.

```
브라우저 ──https/wss──▶ Caddy(80/443, 인증서 자동) ──▶ app(게임 서버, 8080) ──▶ redis(프로필 저장)
                         └ 모두 EC2 한 대의 docker compose 안에서 동작
GitHub push ─▶ CI 통과 ─▶ Deploy 워크플로: 이미지 빌드(GHCR) → SSH로 서버에서 새 이미지 실행
```

저장소에 준비된 파일

| 파일 | 내용 |
|---|---|
| `deploy/server/docker-compose.yml` | caddy + app + redis |
| `deploy/server/Caddyfile` | 도메인 → app 연결, HTTPS 자동 |
| `deploy/server/.env.example` | 서버에서 채울 값(도메인, 이미지 이름, JVM 메모리) |
| `deploy/server/setup.sh` | 서버 최초 준비(Docker 설치, 1GB 서버용 스왑, 필요 시 방화벽) |
| `.github/workflows/deploy.yml` | 자동 배포. 저장소 변수 `DEPLOY_ENABLED=true`일 때만 동작 |

직접 하셔야 하는 일: 1단계(가입·서버 생성), 5단계(DuckDNS), 7단계의 개인 키 넣기.
나머지(접속 확인, setup.sh, .env, 변수, 첫 배포, 핑 측정)는 서버 IP와 키 파일 위치만 알려 주면 Claude가 진행할 수 있다.

---

## 0. 비용

- 새 계정은 Free Plan: 가입 시 크레딧 $100(서비스를 써 보면 최대 $200), **6개월 또는 크레딧 소진 시 종료**.
- 이번 구성(1GB 서버 1대 + 공인 IP + 디스크 16GB)은 대략 월 10달러 안팎이 크레딧에서 빠진다.
- Free Plan 계정은 크레딧을 넘어 청구되지 않는다. 6개월 뒤 계속 쓰려면 유료 플랜으로 올려야 하고(90일 안에), 그때부터는 실제 요금이 나온다.
- 가입 직후 Billing → **Budgets**에서 월 예산 알림(예: $5)을 걸어 두면 사용량을 메일로 받을 수 있다.
- 금액·조건은 바뀔 수 있으니 가입 화면과 [AWS Free Tier](https://aws.amazon.com/free/) 안내를 확인한다.

## 1. 가입과 서버(EC2) 만들기

1. https://aws.amazon.com 에서 계정 만들기 → 플랜 선택에서 **Free plan**
2. 콘솔 오른쪽 위 리전을 **아시아 태평양(서울) ap-northeast-2** 로 바꾼다(서버를 만들기 전에!)
3. EC2 → 인스턴스 시작(Launch instance)

| 항목 | 값 |
|---|---|
| 이름 | `shutter-run` |
| AMI | **Ubuntu Server 24.04 LTS** (아키텍처는 아래 인스턴스 유형에 맞춰 64비트 x86 또는 Arm) |
| 인스턴스 유형 | "프리 티어 사용 가능" 표시가 있는 1GB 유형: **t4g.micro**(Arm) 또는 **t3.micro**(x86). 이미지는 둘 다 지원 |
| 키 페어 | 새 키 페어 생성 → 유형 RSA 또는 ED25519, 형식 `.pem` → 내려받기(다시 받을 수 없음) |
| 네트워크 설정 | "SSH 트래픽 허용: 내 IP", **"인터넷에서 HTTPS 트래픽 허용"**, **"인터넷에서 HTTP 트래픽 허용"** 체크 |
| 스토리지 | 16GB gp3 |

4. (권장) EC2 → 탄력적 IP(Elastic IP) 할당 → 만든 인스턴스에 연결.
   서버를 껐다 켜도 IP가 바뀌지 않아 도메인 설정이 깨지지 않는다.

> HTTP(80)는 HTTPS 인증서 발급(Let's Encrypt 확인)과 http→https 이동에 필요하므로 꼭 연다.

## 2. 서버 접속

```bash
ssh -i 내려받은키.pem ubuntu@서버공인IP
```

Windows에서 "Permissions ... too open" 오류가 나면 PowerShell에서 키 파일 권한을 본인만 읽게 바꾼다:

```powershell
icacls .\내려받은키.pem /inheritance:r /grant:r "$($env:USERNAME):(R)"
```

## 3. 서버 최초 준비 (한 번만)

내 PC(저장소 폴더)에서 준비 파일을 서버로 복사하고 실행한다.

```bash
scp -i 내려받은키.pem -r deploy/server ubuntu@서버공인IP:~/shutter-run-setup
```

```bash
ssh -i 내려받은키.pem ubuntu@서버공인IP "bash ~/shutter-run-setup/setup.sh"
```

Docker 설치, 1GB 서버용 스왑 2GB, `~/shutter-run` 폴더와 `.env` 생성.
실행 뒤 한 번 로그아웃했다가 다시 접속해야 `docker` 명령을 sudo 없이 쓸 수 있다.

## 4. (Oracle 등 다른 곳이면) 방화벽

AWS는 1단계의 보안 그룹 체크로 끝난다. Oracle Cloud라면 보안 목록에 80/443 인그레스 규칙을 추가하고,
setup.sh가 서버 안쪽 iptables를 자동으로 연다.

## 5. 도메인 만들기 (무료 DuckDNS)

HTTPS 인증서는 IP가 아니라 도메인 이름으로 발급되므로 도메인이 필요하다.

1. https://www.duckdns.org 에 로그인(GitHub·Google 계정 등)
2. 원하는 이름으로 subdomain 추가(예: `shutter-run-kr` → `shutter-run-kr.duckdns.org`)
3. current ip 칸에 **서버 공인 IP(탄력적 IP)** 를 넣고 update ip

## 6. 서버의 .env 채우기

```bash
nano ~/shutter-run/.env
```

| 키 | 값 |
|---|---|
| `DOMAIN` | 5단계의 도메인 |
| `IMAGE` | `ghcr.io/<GitHub 아이디 소문자>/shutter-run:latest` (첫 배포 뒤 워크플로가 자동 갱신) |
| `JAVA_TOOL_OPTIONS` | 1GB 서버는 그대로(`-Xmx384m -XX:+UseSerialGC`) |

프로필 저장소는 compose에서 `redis`로 고정되어 있어 `.env`로 바꾸지 않는다(재배포해도 크레딧이 남는다). 배포 뒤 `https://도메인/api/status` 가 `{"store":"redis","storeOk":true}` 인지 확인한다.

## 7. GitHub에 배포용 값 넣기

저장소 → Settings → Secrets and variables → Actions

Secrets (New repository secret)

| 이름 | 값 |
|---|---|
| `DEPLOY_HOST` | 서버 공인 IP |
| `DEPLOY_USER` | `ubuntu` |
| `DEPLOY_SSH_KEY` | `.pem` 키 파일 내용 전체(`-----BEGIN` 줄부터 `END-----` 줄까지) |

Variables (Variables 탭 → New repository variable)

| 이름 | 값 |
|---|---|
| `DEPLOY_ENABLED` | `true` |
| `DEPLOY_DOMAIN` | 5단계의 도메인 |

## 8. 첫 배포

GitHub 저장소 → Actions → **Deploy** → Run workflow.
(이후에는 main에 push하고 CI가 통과하면 자동으로 실행된다)

워크플로: arm64·amd64 이미지 빌드 → GHCR 업로드 → 서버에 compose 설정 복사 → 새 이미지로 재시작 → `https://도메인/healthz` 확인.
첫 실행은 이미지 빌드·인증서 발급 때문에 10분 안팎 걸릴 수 있다.

## 9. 확인

- `https://도메인/healthz` → `ok`
- `https://도메인` 에서 방을 만들고 대기실 오른쪽 위 "왕복 ○ms"가 수십 ms 이하인지 확인(Render는 약 90ms였다)

## 문제 해결

| 증상 | 확인할 것 |
|---|---|
| 브라우저가 접속 시간 초과 | 보안 그룹 인바운드에 80/443(0.0.0.0/0)이 있는지 |
| 인증서 오류 / Caddy 로그에 ACME 실패 | DuckDNS의 IP가 서버 IP와 같은지, 80번이 열려 있는지. `docker compose logs caddy` |
| 대기실이 "연결 끊김"이고 서버 로그에 403 | `.env`에 `APP_WS_ALLOWED_ORIGINS=https://도메인` 추가 후 `docker compose up -d` |
| 서버가 자꾸 꺼짐 | 메모리 부족. `free -h`로 스왑 확인, `JAVA_TOOL_OPTIONS`의 `-Xmx`를 낮춤 |
| 워크플로 SSH 실패 | `DEPLOY_SSH_KEY`에 키 전체가 들어갔는지, 보안 그룹 SSH가 "내 IP"로만 열려 있으면 GitHub Actions에서 접속할 수 없다 → 아래 참고 |

**SSH를 "내 IP"로만 열었을 때**: GitHub Actions는 매번 다른 IP에서 접속하므로 SSH(22) 인바운드를 `0.0.0.0/0`으로 열어야 자동 배포가 된다.
키 인증만 허용되는 우분투 기본 설정이라 비밀번호 무차별 대입은 통하지 않지만, 더 조이고 싶으면 나중에 AWS Systems Manager 등으로 바꿀 수 있다.

서버에서 자주 쓰는 명령:

```bash
cd ~/shutter-run && docker compose ps
```

```bash
cd ~/shutter-run && docker compose logs -f app
```

## Render는?

옮긴 뒤에도 예비로 둘 수 있다. 쓰지 않으려면 Render 서비스의 Auto-Deploy를 끄거나 서비스를 Suspend한다.
