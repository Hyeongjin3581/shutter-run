#!/usr/bin/env bash
# Oracle Cloud 서버(Ubuntu 22.04/24.04)를 처음 한 번 준비한다. 서버에 SSH로 접속해 ubuntu 계정으로 실행한다.
#   bash setup.sh
# 하는 일:
#   1) Docker와 docker compose 설치(우분투 공식 저장소 패키지)
#   2) 서버 안쪽 방화벽(iptables)에서 80·443 열기
#      - Oracle의 우분투 이미지는 기본으로 SSH(22)만 허용하고 나머지는 REJECT한다.
#      - 콘솔의 보안 목록(Security List)에서도 80·443을 따로 열어야 한다(문서 참고). 둘 다 열어야 접속된다.
#   3) ~/shutter-run 폴더와 .env 만들기
# 여러 번 실행해도 같은 결과가 되도록 만들었다.
set -euo pipefail

APP_DIR="$HOME/shutter-run"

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

echo "== 2) 방화벽(iptables) 80/443 열기"
open_port() {
  local proto="$1" port="$2"
  if sudo iptables -C INPUT -p "$proto" --dport "$port" -j ACCEPT 2>/dev/null; then
    return
  fi
  # 맨 끝의 REJECT 규칙보다 앞에 넣어야 효과가 있다.
  local reject_line
  reject_line=$(sudo iptables -L INPUT --line-numbers | awk '/REJECT/ {print $1; exit}')
  if [ -n "$reject_line" ]; then
    sudo iptables -I INPUT "$reject_line" -p "$proto" --dport "$port" -j ACCEPT
  else
    sudo iptables -A INPUT -p "$proto" --dport "$port" -j ACCEPT
  fi
}
open_port tcp 80
open_port tcp 443
open_port udp 443
if ! command -v netfilter-persistent >/dev/null 2>&1; then
  sudo DEBIAN_FRONTEND=noninteractive apt-get install -y iptables-persistent
fi
sudo netfilter-persistent save

echo "== 3) $APP_DIR 준비"
mkdir -p "$APP_DIR"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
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
echo "   다음 단계: GitHub 저장소에 배포용 Secrets·Variables를 넣고 Deploy (Oracle) 워크플로를 실행하세요(docs/deploy-oracle.md)."
