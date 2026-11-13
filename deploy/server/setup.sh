#!/usr/bin/env bash
# 게임 서버용 우분투(22.04/24.04) 서버를 처음 한 번 준비한다. AWS EC2, Oracle Cloud 등 어디서나 같다.
# 서버에 SSH로 접속해 ubuntu 계정으로 실행한다:
#   bash setup.sh
# 하는 일:
#   1) Docker와 docker compose 설치(우분투 공식 저장소 패키지)
#   2) 메모리가 2GB 미만이면 스왑 2GB 만들기
#      - 1GB 서버(t3.micro, t4g.micro 등)에서 JVM + Redis + Caddy가 함께 돌 때 순간적인 메모리 부족으로 꺼지는 것을 막는다.
#   3) 서버 안쪽 방화벽(iptables)이 80·443을 막고 있으면 열기
#      - Oracle 우분투 이미지는 기본으로 22번만 허용한다. AWS 우분투 이미지는 막혀 있지 않아 이 단계를 건너뛴다.
#      - 어느 쪽이든 클라우드 콘솔의 방화벽(AWS 보안 그룹, Oracle 보안 목록)에서도 80·443을 열어야 한다.
#   4) ~/shutter-run 폴더와 .env 만들기
# 여러 번 실행해도 같은 결과가 되도록 만들었다.
set -euo pipefail

APP_DIR="$HOME/shutter-run"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

echo "== 1) Docker 설치"
if ! command -v docker >/dev/null 2>&1; then
  sudo apt-get update
  sudo apt-get install -y docker.io docker-compose-v2
  sudo systemctl enable --now docker
fi
if ! id -nG "$USER" | grep -qw docker; then
  sudo usermod -aG docker "$USER"
  echo "   docker 그룹에 추가했습니다. 이 스크립트가 끝나면 한 번 로그아웃했다가 다시 접속하세요."
fi

echo "== 2) 스왑"
mem_kb=$(awk '/MemTotal/ {print $2}' /proc/meminfo)
if [ "$mem_kb" -lt 2000000 ] && ! swapon --show | grep -q .; then
  sudo fallocate -l 2G /swapfile
  sudo chmod 600 /swapfile
  sudo mkswap /swapfile
  sudo swapon /swapfile
  grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab >/dev/null
  echo "   스왑 2GB를 만들었습니다."
else
  echo "   필요 없음(메모리 충분하거나 이미 스왑 있음)"
fi

echo "== 3) 서버 안쪽 방화벽(iptables)"
if sudo iptables -L INPUT 2>/dev/null | grep -q REJECT; then
  open_port() {
    local proto="$1" port="$2"
    if sudo iptables -C INPUT -p "$proto" --dport "$port" -j ACCEPT 2>/dev/null; then
      return
    fi
    # 맨 끝의 REJECT 규칙보다 앞에 넣어야 효과가 있다.
    local reject_line
    reject_line=$(sudo iptables -L INPUT --line-numbers | awk '/REJECT/ {print $1; exit}')
    sudo iptables -I INPUT "$reject_line" -p "$proto" --dport "$port" -j ACCEPT
  }
  open_port tcp 80
  open_port tcp 443
  open_port udp 443
  if ! command -v netfilter-persistent >/dev/null 2>&1; then
    sudo DEBIAN_FRONTEND=noninteractive apt-get install -y iptables-persistent
  fi
  sudo netfilter-persistent save
  echo "   80/443을 열었습니다."
else
  echo "   막는 규칙 없음(건너뜀)"
fi

echo "== 4) $APP_DIR 준비"
mkdir -p "$APP_DIR"
for f in docker-compose.yml Caddyfile; do
  if [ -f "$SCRIPT_DIR/$f" ] && [ "$SCRIPT_DIR" != "$APP_DIR" ]; then
    cp "$SCRIPT_DIR/$f" "$APP_DIR/$f"
  fi
done
if [ ! -f "$APP_DIR/.env" ]; then
  cp "$SCRIPT_DIR/.env.example" "$APP_DIR/.env"
  echo "   $APP_DIR/.env 를 만들었습니다. DOMAIN과 IMAGE를 채워 주세요: nano $APP_DIR/.env"
fi

echo "== 완료"
echo "   다음 단계: GitHub 저장소에 배포용 Secrets·Variables를 넣고 Deploy 워크플로를 실행하세요(docs/deploy.md)."
