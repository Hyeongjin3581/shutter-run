/**
 * 화면과 서버가 같은 주소에서 제공되므로 WebSocket 주소를 현재 페이지 주소로 만든다.
 * 배포(https)에서는 wss, 로컬(http)에서는 ws. Vite 개발 서버에서도 같은 규칙이고 프록시가 8080으로 넘긴다.
 */
export function wsUrl(path = '/ws'): string {
  const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
  return `${scheme}://${location.host}${path}`;
}
