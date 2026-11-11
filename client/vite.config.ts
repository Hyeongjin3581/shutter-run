import { defineConfig } from 'vite';

// 개발할 때는 Vite(5173)가 화면을 즉시 갱신하고, 게임 요청은 Spring Boot(8080)로 넘긴다.
// changeOrigin을 켜지 않아 Host 헤더가 localhost:5173으로 유지되므로,
// 서버는 브라우저의 Origin(localhost:5173)과 같은 출처로 보고 WebSocket을 허용한다.
const backend = 'http://localhost:8080';

export default defineConfig({
  server: {
    port: 5173,
    proxy: {
      '/ws': { target: backend, ws: true },
      '/api': backend,
      '/healthz': backend,
    },
  },
  build: {
    outDir: 'dist',
    emptyOutDir: true,
  },
});
