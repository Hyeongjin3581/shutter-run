"""점프를 없앤 규칙(2026-11-20)에 맞게 맵을 고친다: 뛰어서 오르던 것(상자 b·c·B, 울타리 f, 문 d)을 맵에서 없앤다.
- 2층·3층 바닥(1, 2)과 맞닿아 "올라가는 발판"이던 칸은 사다리(l)로 바꾼다(층 이동은 계단과 사다리만 남는다).
- 그 밖의 칸은 1층 바닥(0)으로 바꾼다. 벽으로 바꾸지 않는 이유: 뛰어넘으라고 길을 가로질러 놓은 줄이 길을 막아 버리기 때문이다.

쓰기: python no_jump.py <맵 json>...   (그 파일을 고쳐 쓴다)
다른 생성 스크립트는 strip_jump(rows, levels)를 불러 쓴다."""
import json
import sys

JUMP_TILES = 'bcBfd'


def strip_jump(rows, levels):
    """rows·levels: 문자열(또는 글자 목록)의 목록. 고친 levels(문자열 목록)와 (사다리로 바꾼 수, 바닥으로 바꾼 수)를 돌려준다"""
    h = len(rows)
    w = len(rows[0])
    src = [list(r) for r in levels]
    out = [list(r) for r in levels]
    ladders = cleared = 0
    for y in range(h):
        for x in range(w):
            if rows[y][x] == '#' or src[y][x] not in JUMP_TILES:
                continue
            up = any(0 <= x + dx < w and 0 <= y + dy < h and rows[y + dy][x + dx] != '#' and src[y + dy][x + dx] in '12'
                     for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)))
            out[y][x] = 'l' if up else '0'
            ladders += up
            cleared += not up
    return [''.join(r) for r in out], (ladders, cleared)


if __name__ == '__main__':
    for path in sys.argv[1:]:
        m = json.load(open(path, encoding='utf-8'))
        if not m.get('levels'):
            continue
        m['levels'], counts = strip_jump(m['rows'], m['levels'])
        legend = m.get('levelLegend')
        if legend:
            for c in JUMP_TILES:
                legend.pop(c, None)
            legend.setdefault('l', '사다리')
        json.dump(m, open(path, 'w', encoding='utf-8'), ensure_ascii=False, indent=2)
        print(path.replace('\\', '/').split('/')[-1], '사다리로', counts[0], '바닥으로', counts[1])
