"""좀비탈출 모드 맵 2개(새로 짠 배치): 폐광 탈출로(mine), 항만 봉쇄선(harbor).
쓰기: python make_escape_maps.py <maps 폴더>

짜임새(규칙서 docs/escape-spec.md 5장): 네모 구역을 이어 붙이지 않는다.
1) "거북이"가 구불구불한 한 줄기 길을 걸으며 둥근 붓(반지름이 계속 바뀐다)으로 바닥을 판다 → 폭이 들쭉날쭉한 굴·골목.
2) 길 중간중간에 기믹(station)을 끼운다. 기믹은 길의 방향(동서남북)에 맞춰 돌려서 놓는다.
   기믹 안 좌표: u = 나아가는 방향(0부터), v = 가로(-8~7, 길은 v -2~1의 4칸).
폐광은 세 번 접힌 S자, 항만은 안으로 말려 들어가는 소용돌이 모양이다.

기믹 종류:
- catwalk  엇갈린 벽을 돌아가는 1층 길 + 벽 구멍을 지나 곧장 가는 2층 통로(아래로도 지나간다)
- shutter  문을 지나 발판을 밟으면 셔터가 내려와 한동안 좀비를 막는다
- cycle    몇 초마다 열렸다 닫혔다 하는 문 둘(엇박자)
- hold     철문 앞 버팀터: 좁은 입구 + 울타리 + 한 줄 계단으로만 오르는 2층 단
- crate    상자 계단으로 2층 단에 오른다. 발판을 밟으면 상자가 부서지고 한참 뒤에 사다리가 내려온다
- tower    1층이 벽으로 막혀 있다. 상자 계단이나 사다리로 3층에 올라 벽을 넘어 뛰어내린다
- bridge   협곡의 다리. 건너서 발판을 밟으면 무너진다(좀비는 옆으로 멀리 돌아와야 한다)
"""
import json
import random
import sys

E, W, S, N = (1, 0), (-1, 0), (0, 1), (0, -1)


class Builder:
    def __init__(self, w, h):
        self.w, self.h = w, h
        self.rows = [['#'] * w for _ in range(h)]
        self.lv = [['0'] * w for _ in range(h)]
        self.gates = []
        self.keep = set()      # 기믹이 차지한 칸(좀비 출현 지점을 두지 않는다)

    def carve(self, x0, y0, x1, y1):
        for y in range(y0, y1 + 1):
            for x in range(x0, x1 + 1):
                assert 1 < x < self.w - 2 and 1 < y < self.h - 2, (x, y)
                self.rows[y][x] = '.'

    def disc(self, cx, cy, r):
        """모서리 좌표 (cx, cy)를 중심으로 반지름 r인 원을 판다"""
        for y in range(int(cy - r) - 1, int(cy + r) + 2):
            for x in range(int(cx - r) - 1, int(cx + r) + 2):
                if (x + 0.5 - cx) ** 2 + (y + 0.5 - cy) ** 2 <= r * r:
                    assert 1 < x < self.w - 2 and 1 < y < self.h - 2, (x, y)
                    self.rows[y][x] = '.'

    def wall(self, x0, y0, x1, y1):
        for y in range(y0, y1 + 1):
            for x in range(x0, x1 + 1):
                self.rows[y][x] = '#'
                self.lv[y][x] = '0'

    def level(self, x0, y0, x1, y1, c):
        for y in range(y0, y1 + 1):
            for x in range(x0, x1 + 1):
                assert self.rows[y][x] == '.', (x, y, self.rows[y][x])
                self.lv[y][x] = c

    def mark(self, x0, y0, x1, y1, c):
        for y in range(y0, y1 + 1):
            for x in range(x0, x1 + 1):
                assert self.rows[y][x] == '.' and self.lv[y][x] == '0', (x, y, self.rows[y][x], self.lv[y][x])
                self.rows[y][x] = c

    def gate(self, x, y, w, h, tx, ty, tw, th, hold, kind):
        for yy in range(y, y + h):
            for xx in range(x, x + w):
                assert self.rows[yy][xx] == '.' and self.lv[yy][xx] == ('l' if kind == 'ladder' else '0'), (xx, yy)
        self.gates.append({'x': x, 'y': y, 'w': w, 'h': h, 'tx': tx, 'ty': ty, 'tw': tw, 'th': th, 'hold': hold, 'kind': kind})

    def crop(self, margin=5):
        """쓰지 않은 바깥 벽을 잘라 낸다(가장자리에 벽 margin칸만 남긴다)"""
        xs = [x for row in self.rows for x, c in enumerate(row) if c != '#']
        ys = [y for y, row in enumerate(self.rows) if any(c != '#' for c in row)]
        x0, x1, y0, y1 = min(xs) - margin, max(xs) + margin, min(ys) - margin, max(ys) + margin
        assert x0 >= 0 and y0 >= 0 and x1 < self.w and y1 < self.h
        self.rows = [row[x0:x1 + 1] for row in self.rows[y0:y1 + 1]]
        self.lv = [row[x0:x1 + 1] for row in self.lv[y0:y1 + 1]]
        self.w, self.h = x1 - x0 + 1, y1 - y0 + 1
        for g in self.gates:
            g['x'] -= x0
            g['tx'] -= x0
            g['y'] -= y0
            g['ty'] -= y0

    def dump(self, path, mid, name, desc, round_seconds):
        self.crop()
        m = {
            'id': mid, 'name': name, 'description': desc, 'mode': 'escape', 'roundSeconds': round_seconds,
            'w': self.w, 'h': self.h,
            'legend': {'#': 'wall', '.': 'floor', 'S': 'humanSpawn', 'Z': 'zombieSpawn', 'E': 'exit'},
            'levelLegend': {'0': '1층(땅)', '1': '2층(1.6)', '2': '3층(3.2)', 's': '계단', 'b': '상자 1단(0.8)', 'c': '상자 2단(1.6)',
                            'B': '상자 3단(2.4)', 'f': '울타리(0.8)', 'l': '사다리', 'u': '건물 안(지붕 1.6)'},
            'gates': self.gates,
            'rows': [''.join(r) for r in self.rows],
            'levels': [''.join(l if r != '#' else '0' for r, l in zip(rr, ll)) for rr, ll in zip(self.rows, self.lv)],
        }
        json.dump(m, open(path, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)


class Frame:
    """기믹 하나의 자리. 기믹은 여기에 (u, v)로 그린다: u = 나아가는 방향, v = 가로(-8~7). flip이면 v를 뒤집는다."""

    def __init__(self, b, x, y, heading, flip):
        self.b, self.x, self.y, self.heading, self.flip = b, x, y, heading, flip

    def P(self, u, v):
        if self.flip:
            v = -1 - v
        x, y = self.x, self.y
        if self.heading == E:
            return x + u, y + v
        if self.heading == W:
            return x - 1 - u, y - 1 - v
        if self.heading == S:
            return x - 1 - v, y + u
        return x + v, y - 1 - u

    def R(self, u0, v0, u1, v1):
        a = self.P(u0, v0)
        c = self.P(u1, v1)
        return min(a[0], c[0]), min(a[1], c[1]), max(a[0], c[0]), max(a[1], c[1])

    def carve(self, *r):
        self.b.carve(*self.R(*r))

    def wall(self, *r):
        self.b.wall(*self.R(*r))

    def level(self, u0, v0, u1, v1, c):
        self.b.level(*self.R(u0, v0, u1, v1), c)

    def gate(self, g, t, hold, kind):
        gx0, gy0, gx1, gy1 = self.R(*g)
        tx0, ty0, tx1, ty1 = self.R(*t)
        self.b.gate(gx0, gy0, gx1 - gx0 + 1, gy1 - gy0 + 1, tx0, ty0, tx1 - tx0 + 1, ty1 - ty0 + 1, hold, kind)


# ------------------------------------------------------------ 기믹(길이, v 범위, 그리는 함수)

def catwalk(f):
    f.carve(0, -8, 25, 7)
    # 엇갈린 벽 셋: 1층 길은 아래 → 위 → 아래로 돌아간다
    f.wall(6, -8, 7, 3)
    f.wall(13, -4, 14, 7)
    f.wall(20, -8, 21, 3)
    # 2층 통로(v -1~0): 계단으로 올라 벽 구멍을 지나 곧장 간다. 벽 사이 구간은 아래로도 지나간다(지붕)
    f.wall(2, -2, 3, -2)
    f.wall(2, 1, 3, 1)
    f.level(2, -1, 3, 0, 's')
    f.level(4, -1, 5, 0, '1')
    for u in (6, 13, 20):
        f.carve(u, -1, u + 1, 0)
        f.level(u, -1, u + 1, 0, '1')
    f.level(8, -1, 12, 0, 'u')
    f.level(15, -1, 19, 0, 'u')
    f.level(10, 5, 10, 7, 'f')
    f.level(17, -8, 17, -6, 'b')
    f.level(23, 5, 24, 6, 'c')
    f.level(22, 6, 22, 6, 'b')


def shutter(f):
    f.carve(0, -6, 4, 5)
    f.carve(7, -6, 11, 5)
    # 문을 지나 발판을 밟으면 셔터가 12초 동안 내려온다
    f.carve(5, -2, 6, 1)
    f.gate((5, -2, 6, 1), (8, -3, 10, 2), 12, 'shut')
    f.level(2, 3, 2, 5, 'f')
    f.level(9, -6, 10, -5, 'c')
    f.level(8, -5, 8, -5, 'b')


def cycle(f):
    f.carve(0, -5, 13, 4)
    # 3초마다 열렸다 닫혔다 하는 문 둘(엇박자)
    for u in (3, 8):
        f.wall(u, -5, u + 1, 4)
        f.carve(u, -2, u + 1, 1)
        f.gate((u, -2, u + 1, 1), (u, -2, u + 1, 1), 3, 'cycle')
    f.level(6, 3, 6, 4, 'b')
    f.level(11, -5, 11, -4, 'b')


def hold_of(seconds):
    def hold(f):
        # 유리한 지형 1: 좁은 입구(2칸)와 바로 뒤의 울타리
        f.carve(0, -1, 1, 0)
        f.carve(2, -8, 21, 7)
        f.level(4, -8, 4, 7, 'f')
        # 유리한 지형 2: 한 줄 계단으로만 오르는 2층 단
        f.level(9, 4, 16, 6, '1')
        f.wall(7, 4, 8, 4)
        f.wall(7, 6, 8, 6)
        f.level(7, 5, 8, 5, 's')
        f.wall(11, -5, 12, -4)
        f.level(18, -8, 19, -7, 'c')
        f.level(17, -7, 17, -7, 'b')
        f.carve(22, -2, 23, 1)
        f.gate((22, -2, 22, 1), (15, -6, 21, 3), seconds, 'hold')
    return hold


def crate(f):
    f.carve(0, -6, 8, 5)
    f.carve(13, -6, 19, 5)
    f.level(13, -6, 19, 5, '1')
    # 상자 계단(0.8 → 1.6 → 2층 단). 양옆은 벽이라 앞에서만 오른다
    f.carve(9, -2, 12, 1)
    f.level(9, -2, 10, 1, 'b')
    f.level(11, -2, 12, 1, 'c')
    # 올라가 발판을 밟으면 3초 뒤 상자 앞이 부서지고, 11초 뒤에 옆의 사다리가 내려온다
    f.gate((8, -2, 8, 1), (13, -2, 15, 1), 3, 'break')
    f.carve(9, 3, 12, 4)
    f.level(12, 3, 12, 4, 'l')
    f.gate((12, 3, 12, 4), (13, -2, 15, 1), 11, 'ladder')
    f.carve(20, -2, 21, 1)
    f.level(3, -6, 3, -3, 'f')
    f.level(5, 4, 6, 5, 'b')


def tower(f):
    f.carve(0, -6, 8, 5)
    f.carve(13, -6, 19, 5)
    # 가운데 벽(u 9~12)을 넘는 길은 3층 통로뿐이다
    f.carve(9, -2, 12, 1)
    f.level(8, -2, 12, 1, '2')
    f.level(2, -2, 3, 1, 'b')
    f.level(4, -2, 5, 1, 'c')
    f.level(6, -2, 7, 1, 'B')
    f.level(8, -3, 8, -3, 'l')
    f.level(8, 2, 8, 2, 'l')
    f.level(16, -6, 16, -3, 'f')
    f.level(16, 2, 16, 5, 'f')


def bridge(f):
    f.carve(0, -5, 4, 4)
    f.carve(11, -5, 15, 4)
    # 협곡(u 5~10)의 다리. 건너서 발판을 밟으면 5초 뒤 무너진다
    f.carve(5, -2, 10, 1)
    f.gate((5, -2, 10, 1), (12, -3, 14, 2), 5, 'collapse')
    # 옆으로 멀리 도는 길(다리가 무너진 뒤의 길)
    f.carve(1, -13, 14, -10)
    f.carve(1, -9, 3, -6)
    f.carve(12, -9, 14, -6)
    f.level(7, -13, 7, -10, 'f')
    f.level(2, 3, 3, 4, 'b')


SPEC = {  # 길이, v 범위(벽으로 덮을 자리)
    catwalk: (26, -9, 8), shutter: (12, -7, 6), cycle: (14, -6, 5), crate: (22, -7, 6), tower: (20, -7, 6),
    bridge: (16, -14, 5),
}
NAMES = {catwalk: '2층 통로', shutter: '셔터', cycle: '여닫이 문', crate: '상자와 사다리', tower: '3층 망루', bridge: '무너지는 다리'}


class Turtle:
    def __init__(self, b, x, y, heading, seed):
        self.b, self.x, self.y, self.h = b, x, y, heading
        self.rng = random.Random(seed)
        self.r = 3.4
        self.trail = []       # (x, y): 좀비 출현 지점 후보
        self.stations = []    # (기믹, 자리)
        self.names = []
        b.disc(x, y, 6.2)

    def run(self, n, drift=0):
        """n칸 나아가며 판다. drift만큼 옆으로 비스듬히 흐른다(+는 진행 방향의 오른쪽)"""
        side = (-self.h[1], self.h[0])
        left = abs(drift)
        sign = 1 if drift > 0 else -1
        for i in range(n):
            self.x += self.h[0]
            self.y += self.h[1]
            if left > 0 and i >= 1:
                self.x += side[0] * sign
                self.y += side[1] * sign
                left -= 1
            self.r = min(4.8, max(2.7, self.r + self.rng.uniform(-0.7, 0.7)))
            self.b.disc(self.x, self.y, self.r)
            self.trail.append((self.x, self.y))
        assert left == 0, 'drift too large'

    def neck(self, n=2):
        for _ in range(n):
            self.x += self.h[0]
            self.y += self.h[1]
            self.b.disc(self.x, self.y, 2.3)

    def turn(self, heading):
        self.b.disc(self.x, self.y, 4.4)
        self.h = heading
        self.r = 3.6

    def station(self, fn, flip=False):
        self.neck()
        key = fn if fn in SPEC else None
        length, v0, v1 = SPEC[key] if key else (24, -9, 8)
        self.stations.append((fn, Frame(self.b, self.x, self.y, self.h, flip), length, v0, v1))
        self.names.append(NAMES.get(fn, '철문'))
        self.x += self.h[0] * length
        self.y += self.h[1] * length
        self.neck()

    def finish(self):
        b = self.b
        b.disc(self.x, self.y, 6.2)
        # 기믹 자리: 붓이 넘어온 곳을 벽으로 되돌리고(출입구만 남긴다) 기믹을 그린다
        for fn, f, length, v0, v1 in self.stations:
            x0, y0, x1, y1 = f.R(0, v0, length - 1, v1)
            b.wall(x0, y0, x1, y1)
            for yy in range(y0, y1 + 1):
                for xx in range(x0, x1 + 1):
                    b.keep.add((xx, yy))
            fn(f)
            f.carve(0, -1, 0, 0)            # 들어오는 곳과 나가는 곳은 반드시 뚫려 있다
            f.carve(length - 1, -1, length - 1, 0)
        ex, ey = self.x, self.y
        b.mark(ex - 1, ey - 1, ex + 1, ey + 1, 'E')
        return b


def place_spawns(b, t, sx, sy):
    b.mark(sx - 2, sy - 1, sx + 1, sy, 'S')
    b.mark(sx - 5, sy - 2, sx - 5, sy + 1, 'Z')
    pads = set()
    for g in b.gates:
        for yy in range(g['ty'] - 1, g['ty'] + g['th'] + 1):
            for xx in range(g['tx'] - 1, g['tx'] + g['tw'] + 1):
                pads.add((xx, yy))
    for i in range(14, len(t.trail) - 10, 16):
        x, y = t.trail[i]
        for dx, dy in ((0, 0), (-1, -1)):
            p = (x + dx, y + dy)
            if p not in b.keep and p not in pads and b.rows[p[1]][p[0]] == '.' and b.lv[p[1]][p[0]] == '0':
                b.rows[p[1]][p[0]] = 'Z'


def report(mid, b, t):
    b.crop()
    kinds = {}
    for g in b.gates:
        kinds[g['kind']] = kinds.get(g['kind'], 0) + 1
    print(mid, b.w, 'x', b.h, '| 기믹', len(t.names), '|', ' → '.join(t.names))
    print('   장치', kinds, '| 길(붓 걸음)', len(t.trail) + sum(s[2] + 4 for s in t.stations))


def mine(path):
    """S자로 세 번 접힌 굴: 위 줄(동쪽으로) → 가운데 줄(서쪽으로) → 아래 줄(동쪽으로)"""
    b = Builder(190, 172)
    sx, sy = 14, 28
    t = Turtle(b, sx, sy, E, 5)
    t.run(8)
    t.station(catwalk)
    t.run(9, 5)
    t.station(shutter)
    t.run(9, -6)
    t.station(cycle)
    t.run(9, 4)
    t.station(hold_of(8))
    t.run(8, -3)
    t.turn(S)
    t.run(8)
    t.station(crate)
    t.run(10, 4)
    t.turn(W)
    t.run(7)
    t.station(tower)
    t.run(9, 5)
    t.station(bridge)            # 서쪽으로 갈 때 돌아가는 길은 남쪽으로 난다
    t.run(9, -5)
    t.station(hold_of(6))
    t.run(9, 4)
    t.station(cycle)
    t.run(8)
    t.turn(S)
    t.run(8)
    t.station(shutter)
    t.run(12, -3)
    t.turn(E)
    t.run(7)
    t.station(catwalk)
    t.run(9, -5)
    t.station(crate)
    t.run(9, 5)
    t.station(bridge, flip=True)  # 동쪽으로 갈 때는 뒤집어서 돌아가는 길을 남쪽(바깥)으로
    t.run(9, -4)
    t.station(tower)
    t.run(10, 3)
    t.finish()
    place_spawns(b, t, sx, sy)
    report('mine', b, t)
    b.dump(path, 'mine', '폐광 탈출로',
           '좀비탈출 모드. 구불구불한 폐광 굴을 따라 지상까지 달린다. 2층 통로, 셔터, 여닫이 문, 부서지는 상자와 뒤늦게 내려오는 사다리, '
           '3층 망루 넘기, 무너지는 다리가 열네 번 이어지고 두 곳에는 버텨야 열리는 철문이 있다. 좀비는 러너뿐이고 죽지 않는다.', 420)


def harbor(path):
    """안으로 말려 들어가는 소용돌이: 위(동쪽으로) → 오른쪽(남쪽으로) → 아래(서쪽으로) → 왼쪽(북쪽으로) → 안쪽(동쪽으로)"""
    b = Builder(196, 190)
    sx, sy = 16, 26
    t = Turtle(b, sx, sy, E, 9)
    t.run(8)
    t.station(shutter)
    t.run(9, 4)
    t.station(catwalk)
    t.run(9, -5)
    t.station(bridge)            # 돌아가는 길은 북쪽(바깥)
    t.run(9, 5)
    t.station(hold_of(8))
    t.run(8, -3)
    t.turn(S)
    t.run(8)
    t.station(cycle)
    t.run(9, -4)
    t.station(crate)
    t.run(9, 4)
    t.station(tower)
    t.run(9, -3)
    t.station(shutter)
    t.run(8)
    t.turn(W)
    t.run(8)
    t.station(bridge)            # 돌아가는 길은 남쪽(바깥)
    t.run(9, 4)
    t.station(hold_of(6))
    t.run(9, -4)
    t.station(catwalk)
    t.run(9, 3)
    t.station(cycle)
    t.run(8)
    t.turn(N)
    t.run(8)
    t.station(crate)
    t.run(10, 3)
    t.turn(E)
    t.run(8)
    t.station(tower)
    t.run(9, 4)
    t.station(shutter)
    t.run(9, -3)
    t.station(bridge, flip=True)  # 안쪽 줄: 돌아가는 길은 남쪽
    t.run(10)
    t.finish()
    place_spawns(b, t, sx, sy)
    report('harbor', b, t)
    b.dump(path, 'harbor', '항만 봉쇄선',
           '좀비탈출 모드. 항만 골목을 소용돌이처럼 돌아 한가운데 등대까지 달린다. 셔터, 2층 통로, 무너지는 다리, 여닫이 문, '
           '부서지는 상자와 뒤늦게 내려오는 사다리, 3층 망루 넘기가 열다섯 번 이어지고 두 곳에는 버텨야 열리는 철문이 있다. '
           '좀비는 러너뿐이고 죽지 않는다.', 420)


def ascii_art(path):
    m = json.load(open(path, encoding='utf-8'))
    gate_tiles = {(xx, yy) for g in m['gates'] for yy in range(g['y'], g['y'] + g['h']) for xx in range(g['x'], g['x'] + g['w'])}
    for y in range(0, m['h'], 2):
        print(''.join('G' if (x, y) in gate_tiles else '#' if m['rows'][y][x] == '#' else
                      (m['levels'][y][x] if m['levels'][y][x] != '0' else m['rows'][y][x] if m['rows'][y][x] != '.' else ' ')
                      for x in range(0, m['w'], 2)))


if __name__ == '__main__':
    out = sys.argv[1]
    mine(out + '/mine.json')
    harbor(out + '/harbor.json')
    if len(sys.argv) > 2:
        ascii_art(out + '/' + sys.argv[2] + '.json')
