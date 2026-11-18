import { describe, expect, it } from 'vitest';
import { shouldStoreProfileToken } from './connection';

describe('프로필 토큰을 브라우저에 남길지', () => {
  it('남긴 토큰이 없으면 서버가 준 토큰을 남긴다', () => {
    expect(shouldStoreProfileToken(null)).toBe(true);
    expect(shouldStoreProfileToken('')).toBe(true);
  });

  it('남긴 토큰이 멀쩡하면 건드리지 않는다(임시 프로필로 덮어쓰지 않는다)', () => {
    expect(shouldStoreProfileToken('3f2b8c1e-9a4d-4e6f-8b7a-0c1d2e3f4a5b')).toBe(false);
  });

  it('남긴 토큰이 깨져 있으면 서버가 준 토큰으로 바꾼다', () => {
    expect(shouldStoreProfileToken('undefined')).toBe(true);
    expect(shouldStoreProfileToken('3F2B8C1E-9A4D-4E6F-8B7A-0C1D2E3F4A5B')).toBe(true); // 서버는 소문자만 받는다
    expect(shouldStoreProfileToken('3f2b8c1e-9a4d-4e6f-8b7a-0c1d2e3f4a5b ')).toBe(true);
  });
});
