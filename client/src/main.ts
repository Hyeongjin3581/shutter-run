import { wsUrl } from './net/socket';

// 1일 차: 배포 환경에서 wss 연결과 에코가 되는지 확인하는 화면.
// 2일 차에 대기실(닉네임 입력, 방 만들기) 화면으로 바뀐다.

const statusEl = document.querySelector<HTMLSpanElement>('#status')!;
const rttEl = document.querySelector<HTMLSpanElement>('#rtt')!;
const form = document.querySelector<HTMLFormElement>('#form')!;
const input = document.querySelector<HTMLInputElement>('#text')!;
const logEl = document.querySelector<HTMLUListElement>('#log')!;

function log(line: string): void {
  const li = document.createElement('li');
  // 서버나 다른 사람이 보낸 문자열은 항상 textContent로 넣는다(스크립트 삽입 방지).
  li.textContent = `${new Date().toLocaleTimeString()}  ${line}`;
  logEl.prepend(li);
}

function setStatus(text: string, cls: 'open' | 'closed' | ''): void {
  statusEl.textContent = text;
  statusEl.className = `status ${cls}`;
}

const ws = new WebSocket(wsUrl());
setStatus('연결 중…', '');

ws.addEventListener('open', () => {
  setStatus('연결됨', 'open');
  log(`연결: ${wsUrl()}`);
  // 왕복 시간(RTT)을 한 번 재 본다. 서버는 받은 그대로 돌려준다.
  ws.send(JSON.stringify({ t: 'ping', c: performance.now() }));
});

ws.addEventListener('message', (e: MessageEvent<string>) => {
  try {
    const msg = JSON.parse(e.data) as { t?: string; c?: number };
    if (msg.t === 'ping' && typeof msg.c === 'number') {
      rttEl.textContent = `(왕복 ${(performance.now() - msg.c).toFixed(1)}ms)`;
      return;
    }
  } catch {
    // JSON이 아니면 일반 텍스트로 보여 준다.
  }
  log(`받음: ${e.data}`);
});

ws.addEventListener('close', (e) => {
  setStatus(`끊김 (code ${e.code})`, 'closed');
  log('연결이 끊겼습니다. 새로고침하면 다시 연결합니다.');
});

form.addEventListener('submit', (e) => {
  e.preventDefault();
  const text = input.value.trim();
  if (!text || ws.readyState !== WebSocket.OPEN) return;
  ws.send(text);
  log(`보냄: ${text}`);
  input.value = '';
});
