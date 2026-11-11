# Oracle Cloud(서울/춘천) 배포 가이드

목적: 싱가포르(Render)에서 한국 리전으로 옮겨 왕복 지연을 약 90ms → 10~30ms로 줄인다.
같은 Docker 이미지를 쓰고, 앞에 Caddy를 두어 HTTPS(wss)를 자동으로 붙인다. Redis도 같은 서버에서 디스크에 저장한다.

```
브라우저 ──https/wss──▶ Caddy(80/443, 인증서 자동) ──▶ app(게임 서버, 8080) ──▶ redis(프로필 저장)
                         └ 모두 한 서버의 docker compose 안에서 동작
GitHub push ─▶ CI 통과 ─▶ Deploy (Oracle) 워크플로: 이미지 빌드(GHCR) → SSH로 서버에서 새 이미지 실행
```

저장소에 준비된 파일

| 파일 | 내용 |
|---|---|
| `deploy/oracle/docker-compose.yml` | caddy + app + redis |
| `deploy/oracle/Caddyfile` | 도메인 → app 연결, HTTPS 자동 |
| `deploy/oracle/.env.example` | 서버에서 채울 값(도메인, 이미지 이름) |
| `deploy/oracle/setup.sh` | 서버 최초 준비(Docker 설치, 방화벽 80/443, 폴더) |
| `.github/workflows/deploy-oracle.yml` | 자동 배포. 저장소 변수 `DEPLOY_ORACLE=true`일 때만 동작 |

직접 하셔야 하는 일은 1~7단계이고, 이후 배포는 push만 하면 자동으로 됩니다.

---

## 0. 시작 전에 알아 둘 것

- 가입할 때 카드 등록이 필요하다(본인 확인용. Always Free 범위 안에서는 청구되지 않는다).
- 홈 리전은 가입 후 바꿀 수 없다. **South Korea Central (Seoul)** 또는 **South Korea North (Chuncheon)** 를 고른다.
- Always Free 서버도 7일 동안 CPU·네트워크(ARM은 메모리 포함) 사용률이 20% 미만이면 "놀고 있는 서버"로 보고 회수될 수 있다.
  게임 서버는 대부분 한가하므로 해당될 수 있다. 막으려면 계정을 **Pay As You Go(종량제)** 로 올린다.
  종량제로 올려도 Always Free 한도 안에서는 무료이고, 대신 한도를 넘으면 청구되므로 **예산 알림(Budgets)** 을 꼭 걸어 둔다.
- 무료 한도·회수 기준은 바뀔 수 있으므로 진행 전 [공식 문서](https://docs.oracle.com/en-us/iaas/Content/FreeTier/resourceref.htm)에서 현재 값을 확인한다.

## 1. 서버(인스턴스) 만들기

콘솔 → Compute → Instances → **Create instance**

| 항목 | 값 |
|---|---|
| Image | Canonical **Ubuntu 24.04** (또는 22.04) |
| Shape | Ampere **VM.Standard.A1.Flex**, OCPU 1, Memory 6GB ("Always Free-eligible" 표시 확인) |
| 네트워크 | 새 VCN + **public subnet**, "Assign a public IPv4 address" 켜기 |
| SSH keys | "Generate a key pair" → **개인 키 다운로드**(다시 받을 수 없으니 잘 보관) |

- "Out of capacity"가 나오면: 다른 Availability Domain을 고르거나 시간을 두고 다시 시도한다.
  계속 안 되면 AMD **VM.Standard.E2.1.Micro**(1GB, Always Free)로 만들고 6단계에서 메모리 옵션을 줄인다.
- (권장) 공인 IP를 **Reserved Public IP**로 바꿔 두면 서버를 다시 만들어도 IP가 유지된다.

## 2. 클라우드 방화벽(보안 목록)에서 80·443 열기

콘솔 → Networking → Virtual cloud networks → 만든 VCN → Subnets → public subnet → Security Lists → Default Security List
→ **Add Ingress Rules** 3개:

| Source CIDR | Protocol | Destination Port |
|---|---|---|
| 0.0.0.0/0 | TCP | 80 |
| 0.0.0.0/0 | TCP | 443 |
| 0.0.0.0/0 | UDP | 443 |

80은 HTTPS 인증서 발급(Let's Encrypt 확인)과 http→https 이동에 필요하다.

## 3. 서버 접속

```bash
ssh -i 내려받은_개인키 ubuntu@서버공인IP
```

Windows에서 "Permissions ... too open" 오류가 나면 PowerShell에서 키 파일 권한을 본인만 읽게 바꾼다:

```powershell
icacls .\키파일 /inheritance:r /grant:r "$($env:USERNAME):(R)"
```

## 4. 서버 최초 준비 (한 번만)

내 PC(저장소 폴더)에서 준비 파일을 서버로 복사하고 실행한다.

```bash
scp -i 키파일 -r deploy/oracle ubuntu@서버공인IP:~/shutter-run-setup
```

```bash
ssh -i 키파일 ubuntu@서버공인IP "bash ~/shutter-run-setup/setup.sh"
```

Docker 설치, 서버 안쪽 방화벽(iptables) 80/443 열기, `~/shutter-run` 폴더와 `.env`를 만든다.
Oracle 우분투 이미지는 2단계의 보안 목록과 별개로 iptables가 22번만 허용하므로 이 스크립트가 필요하다.
실행 뒤 한 번 로그아웃했다가 다시 접속해야 `docker` 명령을 sudo 없이 쓸 수 있다.

## 5. 도메인 만들기 (무료 DuckDNS)

HTTPS 인증서는 IP가 아니라 도메인 이름으로 발급되므로 도메인이 필요하다.

1. https://www.duckdns.org 에 로그인(GitHub·Google 계정 등)
2. 원하는 이름으로 subdomain 추가(예: `shutter-run-kr` → `shutter-run-kr.duckdns.org`)
3. current ip 칸에 **서버 공인 IP**를 넣고 update ip

## 6. 서버의 .env 채우기

```bash
ssh -i 키파일 ubuntu@서버공인IP
nano ~/shutter-run/.env
```

| 키 | 값 |
|---|---|
| `DOMAIN` | 5단계의 도메인 (예: `shutter-run-kr.duckdns.org`) |
| `IMAGE` | `ghcr.io/<GitHub 아이디 소문자>/shutter-run:latest` (첫 배포 뒤 워크플로가 자동으로 갱신) |
| `APP_STORE` | `redis` (그대로) |
| `JAVA_TOOL_OPTIONS` | A1(6GB)은 그대로. 1GB Micro면 `-Xmx384m -XX:+UseSerialGC` |

## 7. GitHub에 배포용 값 넣기

저장소 → Settings → Secrets and variables → Actions

Secrets (New repository secret)

| 이름 | 값 |
|---|---|
| `ORACLE_HOST` | 서버 공인 IP |
| `ORACLE_USER` | `ubuntu` |
| `ORACLE_SSH_KEY` | 1단계에서 받은 개인 키 파일 내용 전체(`-----BEGIN` 줄부터 `END-----` 줄까지) |

Variables (Variables 탭 → New repository variable)

| 이름 | 값 |
|---|---|
| `DEPLOY_ORACLE` | `true` |
| `ORACLE_DOMAIN` | 5단계의 도메인 |

## 8. 첫 배포

GitHub 저장소 → Actions → **Deploy (Oracle)** → Run workflow.
(이후에는 main에 push하고 CI가 통과하면 자동으로 실행된다)

워크플로가 하는 일: arm64·amd64 이미지 빌드 → GHCR 업로드 → 서버에 compose 설정 복사 → 새 이미지로 재시작 → `https://도메인/healthz` 확인.
첫 실행은 이미지 빌드·인증서 발급 때문에 10분 안팎 걸릴 수 있다.

## 9. 확인

- `https://도메인/healthz` → `ok`
- `https://도메인` 에서 방을 만들고 대기실 오른쪽 위 "왕복 ○ms"가 수십 ms인지 확인(Render는 약 90ms였다)

## 문제 해결

| 증상 | 확인할 것 |
|---|---|
| 브라우저가 접속 시간 초과 | 2단계 보안 목록 80/443, 4단계 setup.sh(iptables) 둘 다 열렸는지 |
| 인증서 오류 / Caddy 로그에 ACME 실패 | DuckDNS의 IP가 서버 IP와 같은지, 80번이 열려 있는지. `docker compose logs caddy` |
| 대기실이 "연결 끊김"이고 서버 로그에 403 | `.env`에 `APP_WS_ALLOWED_ORIGINS=https://도메인` 추가 후 `docker compose up -d` |
| 서버가 자꾸 꺼짐(Micro) | 메모리 부족. `JAVA_TOOL_OPTIONS=-Xmx384m -XX:+UseSerialGC` |
| 워크플로 SSH 실패 | `ORACLE_SSH_KEY`에 개인 키 전체가 들어갔는지, `ORACLE_USER`가 ubuntu인지 |

서버에서 자주 쓰는 명령:

```bash
cd ~/shutter-run && docker compose ps
```

```bash
cd ~/shutter-run && docker compose logs -f app
```

## Render는?

옮긴 뒤에도 예비로 둘 수 있다. 쓰지 않으려면 Render 서비스의 Auto-Deploy를 끄거나 서비스를 Suspend한다.
