"""생존맵(물류창고·지하철역)에 2층·3층 구조물을 놓는다.
쓰기: python add_structures.py <평평한 원본 폴더(server/src/test/resources/maps)> <맵 폴더(server/src/main/resources/maps)>

평평한 원본(flat-warehouse.json, flat-subway.json)의 빈 바닥에서 "구조물 + 둘레 1칸"이 모두 빈 자리를 찾아 구조물을 찍는다.
둘레 1칸을 비워 두므로 원래 이어져 있던 길은 그대로 이어진다(구조물을 돌아갈 수 있다).
구조물 글자: '#' 벽, '.' 1층 바닥, 그 밖에는 층 글자(docs/heights-spec.md): 1 2층, 2 3층, s 계단, b·c·B 상자 1·2·3단,
f 울타리, d 문, l 사다리, u 2층 건물의 1층 안(지붕 1.6), w 3층 높이 건물의 1층 안(지붕 3.2)."""
import json
import os
import random
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from no_jump import strip_jump  # noqa: E402

STAMPS = {
    # 2층 집: 문 두 곳으로 1층 안에 들어가고, 바깥 계단으로 지붕(2층)에 올라 반대쪽 벽 구멍으로 뛰어내린다
    'house': ["##########",
              "ss1uuuuuu1",
              "###uuuuuu#",
              "..#uuuuuu#",
              "..uuuuuuu#",
              "..#uuuuuu#",
              "..#uuuuuuu",
              "..########"],
    # 복합 건물: 계단 → 집 지붕 → 다리(아래로 지나간다) → 2층 단(3층 탑이 얹혀 있다) → 계단. 1층으로는 집 안과 다리 밑을 지난다
    'compound': ["########....##",
                 "ss1uuuu1uu11ss",
                 "###uuuu#..1B##",
                 "..#uuuu#..12..",
                 "..uuuuu#......",
                 "..#uuuuu......",
                 "..######......"],
    # 긴 육교: 길게 뻗은 2층 다리. 아래로는 어디서나 지나간다
    'skywalk': ["##............##",
                "ss1uuuuuuuuuu1ss",
                "##............##"],
    # 3층 높이 창고: 문 두 곳으로 들어가는 천장 높은 건물
    'hall': ["########",
             "#wwwwww#",
             "wwwwwww#",
             "#wwwwww#",
             "#wwwwwww",
             "########"],
    # 육교: 양쪽 계단으로 오르는 2층 다리. 아래로도 지나간다
    'overpass': ["##......##",
                 "ss1uuuu1ss",
                 "##......##"],
    # 2층 단: 계단과 상자로 오른다
    'deck': ["##1111",
             "ss1111",
             "##1111",
             "..1111",
             "..b111"],
    # 3층 탑: 상자 1·2·3단을 차례로 밟거나 사다리로 오른다
    'tower': ["......",
              ".bcB2.",
              ".bcB2.",
              "....l."],
    # 울타리 줄(가운데는 2층 높이 문)
    'fence': ["fffdfff"],
    # 상자 더미
    'pile': ["bcB",
             ".c."],
}
PLAN = {
    'warehouse': ['compound', 'house', 'hall', 'skywalk', 'overpass', 'overpass', 'deck', 'tower', 'tower'],
    'subway': ['compound', 'compound', 'compound', 'house', 'house', 'hall', 'hall', 'skywalk', 'skywalk', 'skywalk',
               'overpass', 'overpass', 'overpass', 'deck', 'deck', 'tower', 'tower', 'tower'],
}
NOTE = ' 2층 집(문으로 들어가고 계단으로 지붕에 오른다), 천장 높은 창고, 육교, 2층 단, 사다리로 오르는 3층 탑이 곳곳에 있다.'


def connected(rows, w, h):
    """첫 시작 칸에서 벽이 아닌 칸으로만 걸어 모든 시작·출현·탈출 칸에 닿는가(높이는 보지 않는다 — 구조물 둘레가 비어 있어 돌아갈 수 있다)"""
    marks = [(x, y) for y in range(h) for x in range(w) if rows[y][x] in 'SZE']
    start = next((x, y) for y in range(h) for x in range(w) if rows[y][x] == 'S')
    seen = {start}
    stack = [start]
    while stack:
        x, y = stack.pop()
        for nx, ny in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)):
            if 0 <= nx < w and 0 <= ny < h and rows[ny][nx] != '#' and (nx, ny) not in seen:
                seen.add((nx, ny))
                stack.append((nx, ny))
    return all(p in seen for p in marks)


def variants(t, rng):
    """돌리고 뒤집은 모양 가운데 하나"""
    if rng.random() < 0.5:
        t = [''.join(row[x] for row in t) for x in range(len(t[0]))]
    if rng.random() < 0.5:
        t = [row[::-1] for row in t]
    if rng.random() < 0.5:
        t = t[::-1]
    return t


def attempt(mid, src, seed):
    m = json.load(open(src + '/flat-' + mid + '.json', encoding='utf-8'))
    w, h = m['w'], m['h']
    rows = [list(r) for r in m['rows']]
    lv = [['0'] * w for _ in range(h)]
    used = [[False] * w for _ in range(h)]
    rng = random.Random(seed)
    placed = []
    for name in PLAN[mid]:
        t = variants(STAMPS[name], rng)
        tw, th = len(t[0]), len(t)
        # 구조물 + 둘레 1칸 자리에 시작·출현·탈출 칸이 없으면 놓을 수 있다. 그 자리의 옛 벽은 헐고 둘레는 바닥으로 만든다.
        # 놓은 뒤에 시작 지점에서 모든 출현·탈출 칸에 갈 수 있는지 확인하고, 길이 끊기면 되돌린다
        spots = []
        for y in range(3, h - th - 3):
            for x in range(3, w - tw - 3):
                if all(m['rows'][yy][xx] in '.#' and not used[yy][xx]
                       for yy in range(y - 1, y + th + 1) for xx in range(x - 1, x + tw + 1)):
                    spots.append((x, y))
        rng.shuffle(spots)
        done = False
        for x, y in spots[:25]:
            keep_rows = [r[:] for r in rows]
            keep_lv = [r[:] for r in lv]
            for yy in range(y - 1, y + th + 1):
                for xx in range(x - 1, x + tw + 1):
                    rows[yy][xx] = '.'
                    lv[yy][xx] = '0'
            for dy, line in enumerate(t):
                for dx, c in enumerate(line):
                    if c == '#':
                        rows[y + dy][x + dx] = '#'
                    elif c != '.':
                        lv[y + dy][x + dx] = c
            if connected(rows, w, h):
                done = True
                break
            rows[:] = keep_rows
            lv[:] = keep_lv
        if not done:
            continue
        for yy in range(y - 2, y + th + 2):
            for xx in range(x - 2, x + tw + 2):
                if 0 <= yy < h and 0 <= xx < w:
                    used[yy][xx] = True
        placed.append(name)
    # 조경: 남은 넓은 바닥에 한 칸짜리 장애물(화면은 드럼통·나무·상자로 그린다). 둘레 2칸이 모두 빈 바닥인 자리에만
    props = []
    spots = [(x, y) for y in range(3, h - 3) for x in range(3, w - 3)]
    rng.shuffle(spots)
    for x, y in spots:
        if any(abs(x - px) < 5 and abs(y - py) < 5 for px, py in props):
            continue
        if all(rows[yy][xx] == '.' and lv[yy][xx] == '0' and not used[yy][xx]
               for yy in range(y - 2, y + 3) for xx in range(x - 2, x + 3)) and rng.random() < 0.5:
            rows[y][x] = '#'
            props.append((x, y))
    m['rows'] = [''.join(r) for r in rows]
    m['levels'] = [''.join(l if r != '#' else '0' for r, l in zip(rr, ll)) for rr, ll in zip(rows, lv)]
    m['levels'], _ = strip_jump(m['rows'], m['levels'])  # 점프 없음: 상자 발판은 사다리로, 나머지 상자·울타리는 없앤다
    m['levelLegend'] = {'0': '1층(땅)', '1': '2층(1.6)', '2': '3층(3.2)', 's': '계단', 'b': '상자 1단(0.8)', 'c': '상자 2단(1.6)',
                        'B': '상자 3단(2.4)', 'f': '울타리(0.8)', 'd': '문(1.6)', 'l': '사다리', 'u': '건물 안(지붕 1.6)',
                        'w': '건물 안(지붕 3.2)'}
    if NOTE not in m.get('description', ''):
        m['description'] = m.get('description', '') + NOTE
    return m, placed, len(props)



WEIGHT = {'compound': 6, 'house': 4, 'hall': 3, 'skywalk': 3, 'overpass': 2, 'deck': 2, 'tower': 2, 'fence': 1, 'pile': 1}


def build(mid, src, dst, seeds=14):
    best = None
    for seed in range(1, seeds + 1):
        m, placed, props = attempt(mid, src, seed)
        score = sum(WEIGHT[n] for n in placed) + props * 0.2
        if best is None or score > best[0]:
            best = (score, m, placed, props)
    _, m, placed, props = best
    json.dump(m, open(dst + '/' + mid + '.json', 'w', encoding='utf-8'), ensure_ascii=False, indent=2)
    print(mid, placed, '조경', props)
    for r, l in zip(m['rows'], m['levels']):
        print(''.join(c if c != '.' else (' ' if k == '0' else k) for c, k in zip(r, l)))


if __name__ == '__main__':
    build('warehouse', sys.argv[1], sys.argv[2])
    build('subway', sys.argv[1], sys.argv[2])
