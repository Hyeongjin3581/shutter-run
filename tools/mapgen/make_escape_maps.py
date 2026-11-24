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
import os
import random
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from no_jump import strip_jump  # noqa: E402

E, W, S, N = (1, 0), (-1, 0), (0, 1), (0, -1)


class Builder:
    def __init__(self, w, h):
        self.w, self.h = w, h
        self.rows = [['#'] * w for _ in range(h)]
        self.lv = [['0'] * w for _ in range(h)]
        self.gates = []
        self.zones = []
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
        if getattr(self, 'cropped', False):
            return
        self.cropped = True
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
        for z in self.zones:
            z['x'] -= x0
            z['y'] -= y0
            if z['kind'] == 'tele':
                z['a'] -= x0
                z['b'] -= y0

    def transpose(self):
        """가로와 세로를 맞바꾼다(같은 매듭을 다른 맵에서는 눕혀서 쓴다)"""
        self.rows = [list(col) for col in zip(*self.rows)]
        self.lv = [list(col) for col in zip(*self.lv)]
        self.w, self.h = self.h, self.w
        for g in self.gates:
            g['x'], g['y'], g['w'], g['h'] = g['y'], g['x'], g['h'], g['w']
            g['tx'], g['ty'], g['tw'], g['th'] = g['ty'], g['tx'], g['th'], g['tw']
        for z in self.zones:
            z['x'], z['y'], z['w'], z['h'] = z['y'], z['x'], z['h'], z['w']
            if z['kind'] == 'tele':
                z['a'], z['b'] = z['b'], z['a']

    def dump(self, path, mid, name, desc, round_seconds):
        self.crop()
        m = {
            'id': mid, 'name': name, 'description': desc, 'mode': 'escape', 'roundSeconds': round_seconds,
            'w': self.w, 'h': self.h,
            'legend': {'#': 'wall', '.': 'floor', 'S': 'humanSpawn', 'Z': 'zombieSpawn', 'E': 'exit'},
            'levelLegend': {'0': '1층(땅)', '1': '2층(1.6)', '2': '3층(3.2)', 's': '계단', 'b': '상자 1단(0.8)', 'c': '상자 2단(1.6)',
                            'B': '상자 3단(2.4)', 'f': '울타리(0.8)', 'l': '사다리', 'u': '건물 안(지붕 1.6)'},
            'gates': self.gates,
            'zones': self.zones,
            'rows': [''.join(r) for r in self.rows],
            'levels': [''.join(l if r != '#' else '0' for r, l in zip(rr, ll)) for rr, ll in zip(self.rows, self.lv)],
        }
        # 점프가 없으므로 뛰어서 오르던 상자·울타리는 맵에 남기지 않는다(올라가는 발판이던 칸은 사다리가 된다)
        m['levels'], _ = strip_jump(m['rows'], m['levels'])
        for c in 'bcBf':
            m['levelLegend'].pop(c, None)
        json.dump(m, open(path, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)


class Frame:
    """기믹 하나의 자리. 기믹은 여기에 (u, v)로 그린다: u = 나아가는 방향, v = 가로(-8~7). flip이면 v를 뒤집는다."""

    def __init__(self, b, x, y, heading, flip):
        self.b, self.x, self.y, self.heading, self.flip = b, x, y, heading, flip
        self.off = 0   # 기믹을 u 방향으로 이만큼 밀어 그린다(앞에 좁은 길목을 붙일 때)
        self.pre = 0   # 기믹 앞에 붙는 2칸 폭 길목의 길이

    def P(self, u, v):
        u += self.off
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

    def level_if(self, u0, v0, u1, v1, c):
        """바닥(1층)인 칸에만 층을 놓는다(넓은 굴 안에 줄을 그을 때)"""
        x0, y0, x1, y1 = self.R(u0, v0, u1, v1)
        for y in range(y0, y1 + 1):
            for x in range(x0, x1 + 1):
                if self.b.rows[y][x] == '.' and self.b.lv[y][x] == '0':
                    self.b.lv[y][x] = c

    def zone(self, r, kind, a=0, b=0, target=None):
        x0, y0, x1, y1 = self.R(*r)
        if target is not None:
            a, b = self.P(*target)
        self.b.zones.append({'x': x0, 'y': y0, 'w': x1 - x0 + 1, 'h': y1 - y0 + 1, 'kind': kind, 'a': a, 'b': b})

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
    f.carve(0, -1, 4, 0)   # 셔터까지는 2칸 폭 길
    f.carve(7, -6, 11, 5)
    # 문을 지나 발판을 밟으면 셔터가 12초 동안 내려온다
    f.carve(5, -1, 6, 0)
    f.gate((5, -1, 6, 0), (8, -6, 10, 5), 12, 'shut')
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
        # 유리한 지형 1: 2칸 폭의 긴 길목(6칸). 좀비가 한 줄로 몰려 들어온다
        f.carve(0, -1, 5, 0)
        f.carve(6, -8, 21, 7)
        # 유리한 지형 2: 한 줄 계단으로만 오르는 2층 단
        f.level(9, 4, 16, 6, '1')
        f.wall(7, 4, 8, 4)
        f.wall(7, 6, 8, 6)
        f.level(7, 5, 8, 5, 's')
        f.wall(11, -5, 12, -4)
        # 유리한 지형 3: 사다리 한 줄로 오르는 3층 망대(마당 전체가 내려다보인다)
        f.level(18, -8, 19, -7, '2')
        f.level(17, -8, 17, -8, 'l')
        f.carve(22, -1, 23, 0)  # 문은 두 줄 폭: 좀비가 한꺼번에 못 나온다
        f.gate((22, -1, 22, 0), (15, -6, 21, 3), seconds, 'hold')
    return hold


def crate(f):
    f.carve(0, -1, 8, 0)   # 상자 길목까지는 2칸 폭 길
    f.carve(13, -6, 19, 5)
    f.level(13, -6, 19, 5, '1')
    # 상자 계단(0.8 → 1.6 → 2층 단). 양옆은 벽이라 앞에서만 오른다
    f.carve(9, -1, 12, 0)
    f.level(9, -1, 10, 0, 'b')
    f.level(11, -1, 12, 0, 'c')
    # 올라가 발판을 밟으면 3초 뒤 상자 앞이 부서지고, 11초 뒤에 옆의 사다리가 내려온다
    f.gate((8, -1, 8, 0), (13, -2, 15, 1), 3, 'break')
    f.carve(9, 3, 12, 4)
    f.level(12, 3, 12, 4, 'l')
    f.gate((12, 3, 12, 4), (13, -2, 15, 1), 11, 'ladder')
    f.carve(20, -2, 21, 1)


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
    f.carve(5, -1, 10, 0)
    f.gate((5, -1, 10, 0), (12, -5, 14, 4), 5, 'collapse')
    # 옆으로 멀리 도는 길(다리가 무너진 뒤의 길)
    f.carve(1, -13, 14, -10)
    f.carve(1, -9, 3, -6)
    f.carve(12, -9, 14, -6)
    f.level(7, -13, 7, -10, 'f')
    f.level(2, 3, 3, 4, 'b')


# ------------------------------------------------------------ 새 기믹(문·다리 계열)

def airlock(f):
    """에어록: 가운데 방에 들어서면 뒷문이 닫히고(7초) 앞문은 5초 뒤에 열린다"""
    f.carve(0, -1, 5, 0)   # 에어록까지는 2칸 폭 길
    f.carve(8, -4, 13, 3)
    f.carve(16, -5, 19, 4)
    f.carve(6, -1, 7, 0)
    f.carve(14, -1, 15, 0)
    f.gate((6, -1, 7, 0), (9, -4, 12, 3), 7, 'shut')
    f.gate((14, -1, 15, 0), (9, -4, 12, 3), 5, 'hold')


def domino(f):
    """도미노 다리: 다리 세 토막이 2·4·6초 뒤 차례로 무너진다"""
    f.carve(0, -5, 3, 4)
    f.carve(16, -5, 20, 4)
    for k, u in enumerate((4, 8, 12)):
        f.carve(u, -1, u + 3, 0)
        f.gate((u, -1, u + 3, 0), (17, -5, 19, 4), 2 + 2 * k, 'collapse')
    f.carve(1, -13, 19, -10)
    f.carve(1, -9, 3, -6)
    f.carve(17, -9, 19, -6)
    f.level(10, -13, 10, -10, 'b')


def press(f):
    """프레스기: 1.5초마다 여닫는 좁은 문 셋"""
    f.carve(0, -4, 15, 3)
    for u in (3, 7, 11):
        f.wall(u, -4, u + 1, 3)
        f.carve(u, -1, u + 1, 0)
        f.gate((u, -1, u + 1, 0), (u, -1, u + 1, 0), 1.5, 'cycle')


def drawbridge(f):
    """도개교: 발판을 밟고 6초 버티면 다리가 놓인다. 버티는 쪽에 상자 더미(올라설 자리)가 있다"""
    f.carve(0, -6, 5, 5)
    f.carve(10, -6, 15, 5)
    f.carve(6, -1, 9, 0)
    f.gate((6, -1, 9, 0), (2, -4, 5, 3), 6, 'hold')
    f.level(1, -6, 1, -3, 'f')
    f.level(3, 3, 4, 4, 'c')
    f.level(2, 4, 2, 4, 'b')


def rockfall(f):
    """낙석: 좁은 목을 지나 발판을 밟으면 2초 뒤 뒤쪽 목이 돌더미로 막힌다"""
    f.carve(0, -5, 3, 4)
    f.carve(4, -1, 7, 0)
    f.carve(8, -5, 15, 4)
    f.gate((4, -1, 7, 0), (10, -5, 12, 4), 2, 'break')
    f.carve(1, -13, 14, -10)
    f.carve(1, -9, 3, -6)
    f.carve(12, -9, 14, -6)


def lever(f):
    """높은 레버: 문을 여는 발판이 사다리로 오르는 2층 단 위에 있다(한 명이 올라가 밟아야 4초 뒤 열린다)"""
    f.carve(0, -6, 11, 5)
    f.carve(14, -6, 17, 5)
    f.carve(12, -1, 13, 0)
    f.level(5, 3, 6, 4, '1')
    f.level(4, 3, 4, 4, 'l')
    f.gate((12, -1, 13, 0), (5, 3, 6, 4), 4, 'hold')
    f.level(8, -6, 8, -3, 'f')


def closing(f):
    """닫히는 지름길: 들어서는 순간부터 5초 뒤 곧은 문이 막힌다. 늦으면 옆으로 돌아가야 한다"""
    f.carve(0, -5, 8, 4)
    f.carve(11, -5, 17, 4)
    f.carve(9, -1, 10, 0)
    f.gate((9, -1, 10, 0), (1, -5, 2, 4), 5, 'break')
    f.carve(4, -13, 15, -10)
    f.carve(4, -9, 6, -6)
    f.carve(13, -9, 15, -6)
    f.level(9, -13, 9, -10, 'f')


def maze(f):
    """회전문 미로: 위쪽 문과 아래쪽 문이 번갈아 열린다(2.5초)"""
    f.carve(0, -6, 13, 5)
    f.wall(6, -6, 7, 5)
    f.wall(3, -1, 10, 0)
    for v in (-5, 3):
        f.carve(6, v, 7, v + 1)
        f.gate((6, v, 7, v + 1), (6, v, 7, v + 1), 2.5, 'cycle')


def collapsing(f):
    """무너지는 방: 들어서면 7초 뒤 방바닥 전체가 꺼진다"""
    f.carve(0, -5, 2, 4)
    f.carve(13, -5, 16, 4)
    f.carve(3, -4, 12, 3)
    f.gate((3, -4, 12, 3), (0, -5, 1, 4), 7, 'collapse')
    f.carve(1, -13, 15, -10)
    f.carve(1, -9, 2, -6)
    f.carve(14, -9, 15, -6)


# ------------------------------------------------------------ 새 기믹(구역 효과 계열)

def steam(f):
    """증기 복도: 분출구 셋이 저마다 다른 박자로 뿜는다(맞으면 피해 8)"""
    f.carve(0, -3, 15, 2)
    for k, u in enumerate((2, 6, 10)):
        f.zone((u, -3, u + 2, 2), 'steam', 1.5 + 0.5 * k, 8)
    # 2층 배관 길(한 줄): 올라가면 증기를 맞지 않는다
    f.wall(1, 1, 2, 1)
    f.level(1, 2, 2, 2, 's')
    f.level(3, 2, 13, 2, '1')


def zipline(f):
    """집라인: 협곡에 다리가 없다. 발판을 밟으면 건너편으로 넘어가고, 좀비는 옆으로 멀리 돌아와야 한다"""
    f.carve(0, -5, 5, 4)
    f.carve(13, -5, 18, 4)
    f.zone((3, -1, 4, 0), 'tele', target=(14, 0))
    f.carve(1, -13, 17, -10)
    f.carve(1, -9, 3, -6)
    f.carve(15, -9, 17, -6)
    f.level(6, -13, 6, -10, 'b')
    f.level(12, -13, 12, -10, 'f')


def spring(f):
    """도약대: 밟으면 2층 단 위로 튕겨 오른다. 계단은 구석에 하나뿐이다"""
    f.carve(0, -6, 7, 5)
    f.carve(10, -6, 15, 5)
    f.level(10, -6, 15, 5, '1')
    f.carve(16, -2, 17, 1)
    f.carve(8, 3, 9, 4)
    f.level(8, 3, 9, 4, 's')
    f.zone((3, -4, 4, -3), 'tele', target=(11, -3))


def gastunnel(f):
    """가스 터널: 곧은 길은 독가스(1초마다 피해 6), 안전한 길은 옆으로 돌아간다"""
    f.carve(0, -5, 3, 4)
    f.carve(4, -2, 13, 1)
    f.carve(14, -5, 17, 4)
    f.zone((4, -2, 13, 1), 'gas', 0, 6)
    # 띄엄띄엄 놓인 상자(뛰어서 건너면 가스 위로 지나간다)
    for u in (4, 5, 7, 8, 10, 11, 13):
        f.level(u, -2, u, -2, 'b')
    f.carve(1, -13, 16, -10)
    f.carve(1, -9, 3, -6)
    f.carve(14, -9, 16, -6)


# ------------------------------------------------------------ 새 기믹(지형 계열)

def squeeze(f):
    """개구멍: 한 줄짜리 틈. 좀비도 한 마리씩만 나온다"""
    f.carve(0, -5, 5, 4)
    f.carve(12, -5, 17, 4)
    f.carve(6, 0, 11, 0)
    f.level(8, 0, 8, 0, 'f')


def beam(f):
    """외나무 통로: 한 줄 계단으로 오르는 한 줄짜리 2층 길. 아래는 허들 밭이다"""
    f.carve(0, -6, 19, 5)
    f.wall(2, -1, 3, -1)
    f.wall(2, 1, 3, 1)
    f.level(2, 0, 3, 0, 's')
    f.level(4, 0, 17, 0, '1')
    for u in (6, 10, 14):
        f.level(u, -6, u, -1, 'f')
        f.level(u, 1, u, 5, 'b')


def shaft(f):
    """사다리 탑: 벽을 넘는 길은 사다리로 오르는 3층 통로뿐이다"""
    f.carve(0, -5, 5, 4)
    f.carve(10, -5, 13, 4)
    f.carve(6, -2, 9, 1)
    f.level(6, -2, 9, 1, '2')
    f.level(5, -2, 5, 1, 'l')


def rooftop(f):
    """지붕 길: 건물 안(1층)은 칸막이 사이를 누비고, 계단으로 지붕(2층)에 오르면 그 위를 달려 건넌다"""
    f.carve(0, -7, 3, 6)
    f.carve(18, -7, 21, 6)
    f.carve(5, -6, 16, 5)
    f.level(5, -6, 16, 5, 'u')
    for u in (4, 17):
        f.carve(u, -2, u, 1)
        f.level(u, -2, u, 1, 'u')
    f.wall(7, -3, 8, 5)
    f.wall(10, -5, 11, 2)
    f.wall(13, -3, 14, 5)
    # 앞마당 구석의 계단 → 지붕. 지붕 동쪽 끝의 벽 구멍으로 나가 뛰어내린다
    f.wall(2, -7, 3, -7)
    f.wall(2, -5, 3, -5)
    f.level(2, -6, 3, -6, 's')
    f.carve(4, -6, 4, -6)
    f.level(4, -6, 4, -6, '1')
    f.carve(17, -6, 17, -5)
    f.level(17, -6, 17, -5, '1')


def loopover(f):
    """꼬인 건물: 1층 안을 지나 뒷마당으로 나갔다가, 계단으로 지붕(2층)에 올라 같은 건물 위를 거꾸로 되돌아와
    북쪽 벽 구멍으로 뛰어내린 뒤 북쪽 골목으로 빠져나간다. 길이 제 위를 한 번 지난다"""
    f.carve(0, -2, 2, 5)
    f.carve(4, -2, 19, 5)
    f.level(4, -2, 19, 5, 'u')
    for u in (3, 20):
        f.carve(u, 1, u, 2)
        f.level(u, 1, u, 2, 'u')
    f.wall(8, 1, 8, 1)
    f.wall(14, 3, 14, 3)
    # 뒷마당과 지붕으로 오르는 계단(동쪽에서 서쪽으로 오른다)
    f.carve(21, 0, 23, 5)
    f.carve(23, -2, 23, -1)
    f.carve(20, -2, 22, -2)
    f.level(21, -2, 22, -2, 's')
    f.level(20, -2, 20, -2, '1')
    # 지붕 서쪽 끝의 북쪽 벽 구멍 → 북쪽 골목 → 동쪽 끝으로
    f.carve(5, -3, 6, -3)
    f.level(5, -3, 6, -3, '1')
    f.carve(4, -7, 26, -4)
    f.carve(25, -3, 26, 1)


def _pretzel(f, high):
    top = '2' if high else '1'
    f.carve(0, -2, 15, 1)             # 아래 길(곧 제 위로 다리가 지나간다)
    f.carve(13, -5, 15, -3)           # 북쪽으로 꺾어
    f.carve(8, -8, 15, -6)            # 북쪽 길을 따라 서쪽으로 되돌아가서
    f.carve(10, -5, 11, -3)           # 계단(또는 사다리)으로 올라
    if high:
        f.level(10, -5, 11, -5, 'l')
        f.level(10, -4, 11, -3, top)
    else:
        f.level(10, -5, 11, -4, 's')
        f.level(10, -3, 11, -3, top)
    f.level(10, -2, 11, 1, 'w' if high else 'u')   # 방금 지나온 아래 길 위를 다리로 건너고
    f.zone((10, -2, 11, 1), 'rail')                # 난간: 다리 옆으로 떨어져 아래 길로 돌아가지 않게
    f.carve(10, 2, 11, 2)
    f.level(10, 2, 11, 2, top)
    f.carve(8, 3, 17, 6)              # 남쪽 길로 뛰어내려
    f.carve(18, -2, 21, 6)            # 동쪽으로 나간다


def pretzel(f):
    """프레첼: 다리 밑을 지나 한 바퀴 돌아 올라가서 방금 지나온 길 위를 2층 다리로 건넌다"""
    _pretzel(f, False)


def pretzel3(f):
    """3층 프레첼: 같은 모양인데 사다리로 올라 3층 다리로 건넌다"""
    _pretzel(f, True)


def terraces(f):
    """층층 단: 1층 → 2층 단(계단 또는 상자) → 3층 단(큰 상자 또는 사다리)을 차례로 올라 건너편으로 뛰어내린다"""
    f.carve(0, -6, 5, 5)
    f.carve(6, -6, 11, 5)
    f.level(6, -6, 11, 5, '1')
    f.carve(12, -6, 15, 5)
    f.level(12, -6, 15, 5, '2')
    f.carve(16, -6, 21, 5)
    f.wall(4, -4, 5, -4)
    f.level(4, -6, 5, -5, 's')
    f.level(4, 2, 5, 3, 'b')
    f.level(11, -2, 11, 1, 'B')
    f.level(11, 4, 11, 4, 'l')
    f.level(19, -6, 19, -2, 'f')


# ------------------------------------------------------------ 넓은 굴 안에 놓는 기믹(벽으로 가두지 않는다)

def mud(f):
    """진흙 밭: 빠지면 느려진다. 상자 줄을 밟고 건너면 안 빠진다"""
    f.zone((2, -9, 9, 8), 'mud')
    f.level_if(2, 4, 9, 5, 'b')


def wire(f):
    """철조망: 좀비가 크게 느려진다"""
    f.zone((2, -9, 7, 8), 'wire')
    # 2층 판자 길(한 줄): 사람은 위로 건너고, 뒤따르는 좀비는 계단 한 줄에 몰린다
    f.wall(0, -1, 1, -1)
    f.wall(0, 1, 1, 1)
    f.level(0, 0, 1, 0, 's')
    f.level(2, 0, 7, 0, '1')


def boost(f):
    """가속 레일: 타고 달리면 빨라진다"""
    f.zone((1, -1, 12, 0), 'boost')


def trap(f):
    """전기 덫: 밟으면 주변 좀비가 4초 멈춘다(15초에 한 번)"""
    f.zone((4, -1, 5, 0), 'trap', 6, 4)


def ammo(f):
    f.zone((3, 3, 4, 4), 'ammo')


def medkit(f):
    f.zone((3, -5, 4, -4), 'heal')


def hurdles(f):
    """허들 밭: 울타리와 상자 줄을 번갈아 넘는다"""
    for k, u in enumerate((2, 5, 8, 11)):
        f.level_if(u, -9, u, 8, 'f' if k % 2 else 'b')


APPROACH = 6  # 기다리는 문·무너지는 길 앞에 붙는 2칸 폭 길목의 길이(좀비가 한 줄로 몰려 견제가 통한다)


def approach_of(fn):
    return APPROACH if fn in NARROW else 0   # 버티는 철문(hold_of)은 제 안에 6칸 길목이 있다


SPEC = {  # 길이, v 범위(벽으로 덮을 자리)
    catwalk: (26, -9, 8), shutter: (12, -7, 6), cycle: (14, -6, 5), crate: (22, -7, 6), tower: (20, -7, 6),
    bridge: (16, -14, 5), airlock: (20, -6, 5), domino: (21, -14, 5), press: (16, -5, 4), drawbridge: (16, -7, 6),
    rockfall: (16, -14, 5), lever: (18, -7, 6), closing: (18, -14, 5), maze: (14, -7, 6), collapsing: (17, -14, 5),
    steam: (16, -4, 3), zipline: (19, -14, 5), spring: (18, -7, 6), gastunnel: (18, -14, 5), squeeze: (18, -6, 5),
    beam: (20, -7, 6), shaft: (14, -6, 5), rooftop: (22, -8, 7), terraces: (22, -7, 6), loopover: (27, -8, 6), pretzel: (22, -9, 7), pretzel3: (22, -9, 7),
}
NARROW = {bridge, domino, drawbridge, rockfall, lever}   # 셔터·에어록·상자는 제 안의 앞쪽 방이 이미 2칸 폭 길이다
NAMES = {catwalk: '2층 통로', shutter: '셔터', cycle: '여닫이 문', crate: '상자와 사다리', tower: '3층 망루', bridge: '무너지는 다리',
         airlock: '에어록', domino: '도미노 다리', press: '프레스기', drawbridge: '도개교', rockfall: '낙석', lever: '높은 레버',
         closing: '닫히는 지름길', maze: '회전문 미로', collapsing: '무너지는 방', steam: '증기 복도', zipline: '집라인',
         spring: '도약대', gastunnel: '가스 터널', squeeze: '개구멍', beam: '외나무 통로', shaft: '사다리 탑', mud: '진흙 밭',
         pretzel: '프레첼', pretzel3: '3층 프레첼', loopover: '꼬인 건물', rooftop: '지붕 길', terraces: '층층 단', wire: '철조망', boost: '가속 레일', trap: '전기 덫', ammo: '탄약 상자', medkit: '구급 상자', hurdles: '허들 밭'}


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
        frame = Frame(self.b, self.x, self.y, self.h, flip)
        frame.pre = approach_of(fn)
        length += frame.pre
        self.stations.append((fn, frame, length, v0, v1, False))
        self.names.append(NAMES.get(fn, '철문'))
        self.x += self.h[0] * length
        self.y += self.h[1] * length
        self.neck()

    def remaining(self, x=None, y=None):
        """지금 방향으로 좌표(x 또는 y)까지 남은 칸 수"""
        if self.h in (E, W):
            assert x is not None
            d = (x - self.x) * self.h[0]
        else:
            assert y is not None
            d = (y - self.y) * self.h[1]
        assert d >= 0, ('behind', self.x, self.y, x, y)
        return d

    def pack(self, items, x=None, y=None):
        """좌표까지 가는 길에 기믹들을 같은 간격으로 놓는다. items: 기믹 함수, 또는 (넓은 굴 기믹, 길이), 또는 (기믹, 'flip')"""
        free = self.remaining(x, y)
        need = 0
        for it in items:
            if isinstance(it, tuple) and it[1] != 'flip':
                need += it[1]
            else:
                fn = it[0] if isinstance(it, tuple) else it
                need += (SPEC[fn][0] if fn in SPEC else 24) + approach_of(fn) + 4
        assert free >= need, ('no room', free, need, self.names[-3:])
        gaps = len(items) + 1
        base, extra = divmod(free - need, gaps)
        for k, it in enumerate(items):
            self.run(base + (1 if k < extra else 0))
            if isinstance(it, tuple) and it[1] != 'flip':
                self.field(it[0], it[1])
            elif isinstance(it, tuple):
                self.station(it[0], flip=True)
            else:
                self.station(it)
        self.run(self.remaining(x, y))

    def slot(self, n):
        """곧고 좁은 목(4칸 폭). 나중에 다른 길이 이 위를 다리로 건넌다"""
        self.neck(n)

    def neck_to(self, x=None, y=None):
        self.neck(self.remaining(x, y))

    def cross(self, high=False):
        """고가 교차로: 올라가서(계단, high면 사다리로 3층) 아까 지나온 길 위를 다리로 건너고 뛰어내린다.
        지금 위치에서 3~6칸 앞에 4칸 폭의 옛 길이 가로놓여 있어야 한다"""
        self.stations.append((('cross', high), Frame(self.b, self.x, self.y, self.h, False), 9, 0, 0, None))
        self.names.append('3층 구름다리' if high else '고가 교차로')
        self.x += self.h[0] * 9
        self.y += self.h[1] * 9
        self.neck(3)

    def field(self, fn, length):
        """넓은 굴(큰 붓)을 length칸 파고 그 안에 기믹을 놓는다. 벽으로 가두지 않는다"""
        frame = Frame(self.b, self.x, self.y, self.h, False)
        for _ in range(length):
            self.x += self.h[0]
            self.y += self.h[1]
            self.b.disc(self.x, self.y, 6.4 + self.rng.uniform(-0.9, 0.9))
        self.r = 4.2
        self.stations.append((fn, frame, length, -9, 8, True))
        self.names.append(NAMES[fn])

    def finish(self):
        b = self.b
        b.disc(self.x, self.y, 6.2)
        # 기믹 자리: 붓이 넘어온 곳을 벽으로 되돌리고(출입구만 남긴다) 기믹을 그린다
        boxes = []
        for fn, f, length, v0, v1, open_field in self.stations:
            if isinstance(fn, tuple):
                continue
            box = f.R(0, v0, length - 1, v1)
            for name, other in boxes:
                assert box[2] < other[0] or other[2] < box[0] or box[3] < other[1] or other[3] < box[1], ('겹침', NAMES.get(fn, '철문'), name, box, other)
            if not open_field:
                boxes.append((NAMES.get(fn, '철문'), box))
        for fn, f, length, v0, v1, open_field in self.stations:
            if isinstance(fn, tuple):
                continue
            x0, y0, x1, y1 = f.R(0, v0, length - 1, v1)
            if open_field:
                fn(f)
                for yy in range(y0, y1 + 1):
                    for xx in range(x0, x1 + 1):
                        b.keep.add((xx, yy))
                continue
            b.wall(x0, y0, x1, y1)
            for yy in range(y0, y1 + 1):
                for xx in range(x0, x1 + 1):
                    b.keep.add((xx, yy))
            if f.pre:
                f.carve(0, -1, f.pre - 1, 0)   # 길목: 2칸 폭
            f.off = f.pre
            fn(f)
            f.off = 0
            f.carve(0, -1, 0, 0)            # 들어오는 곳과 나가는 곳은 반드시 뚫려 있다
            f.carve(length - 1, -1, length - 1, 0)
        # 교차로는 맨 나중에 놓는다(옛 길 위에 지붕을 덮어야 하므로)
        for fn, f, length, v0, v1, open_field in self.stations:
            if not isinstance(fn, tuple):
                continue
            high = fn[1]
            top = '2' if high else '1'
            f.wall(0, -3, 2, 2)
            f.wall(7, -3, 8, 2)
            f.carve(0, -1, 2, 0)
            if high:
                f.level(0, -1, 0, 0, 'l')
                f.level(1, -1, 2, 0, top)
            else:
                f.level(0, -1, 1, 0, 's')
                f.level(2, -1, 2, 0, top)
            f.level(3, -1, 6, 0, 'w' if high else 'u')   # 옛 길의 바닥이어야 한다(아니면 여기서 멈춘다)
            f.zone((3, -1, 6, 0), 'rail')                # 난간: 다리 옆으로 떨어져 아까 지나온 길로 돌아가지 않게
            f.carve(7, -1, 7, 0)
            f.level(7, -1, 7, 0, top)
            f.carve(8, -2, 8, 1)
            x0, y0, x1, y1 = f.R(0, -3, 8, 2)
            for yy in range(y0, y1 + 1):
                for xx in range(x0, x1 + 1):
                    b.keep.add((xx, yy))
        ex, ey = self.x, self.y
        b.mark(ex - 1, ey - 1, ex + 1, ey + 1, 'E')
        return b


def scatter(b, seed, every=34):
    """조경: 넓은 바닥 한가운데에 한 칸짜리 장애물을 흩뿌린다(화면은 드럼통·나무·상자로 그린다).
    둘레 2칸이 모두 빈 1층 바닥인 자리에만 놓으므로 길이 막히지 않는다(좁은 목에는 놓이지 않는다)."""
    rng = random.Random(seed)
    blocked = set(b.keep)
    for g in b.gates:
        for yy in range(g['ty'] - 2, g['ty'] + g['th'] + 2):
            for xx in range(g['tx'] - 2, g['tx'] + g['tw'] + 2):
                blocked.add((xx, yy))
    for z in b.zones:
        for yy in range(z['y'] - 2, z['y'] + z['h'] + 2):
            for xx in range(z['x'] - 2, z['x'] + z['w'] + 2):
                blocked.add((xx, yy))
    placed = []
    spots = [(x, y) for y in range(4, b.h - 4) for x in range(4, b.w - 4)]
    rng.shuffle(spots)
    for x, y in spots:
        if (x, y) in blocked or any(abs(x - px) < 5 and abs(y - py) < 5 for px, py in placed):
            continue
        if all(b.rows[yy][xx] == '.' and b.lv[yy][xx] == '0' and (xx, yy) not in blocked
               for yy in range(y - 2, y + 3) for xx in range(x - 2, x + 3)):
            if rng.random() < 0.6:
                b.rows[y][x] = '#'
                placed.append((x, y))
    return len(placed)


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
    print(mid, b.w, 'x', b.h, '| 기믹', len(t.names), '| 조경', getattr(b, 'props', 0), '|', ' → '.join(t.names))
    zk = {}
    for z in b.zones:
        zk[z['kind']] = zk.get(z['kind'], 0) + 1
    print('   장치', kinds, '| 구역', zk, '| 길(걸음)', len(t.trail) + sum(s[2] + 4 for s in t.stations))


OX, OY = 12, 20   # 매듭 좌표를 맵 안쪽으로 미는 값(바깥으로 도는 길이 들어갈 자리)


def knot(b, seed, P):
    """길이 제 자신을 세 번 가로지르는 매듭. 좌표는 길 가운데(모서리 좌표)이고 P는 구간별 기믹 목록이다.

        시작 ─A(동)────────────┐
                               B(남)   ← G가 이 위를 다리로 건넌다(교차 1)
                ┌──G(서)───✕───┼────────┐
                H(남)          │        F(북)
         ┌──C(서)✕─────────────┘        │   ← H가 C 위를 3층 구름다리로 건넌다(교차 2)
         D(남)  │                       │
     끝 ─✕──I(서)┘                       │   ← I가 D 위를 다리로 건넌다(교차 3)
         └──────────E(동)───────────────┘
    """
    X = lambda v: v + OX
    Y = lambda v: v + OY
    t = Turtle(b, X(10), Y(18), E, seed)
    # 시작 철창: 시작 칸(4×2) 둘레를 빙 둘러싼 우리(8×6). 6초 뒤에 네 면이 한꺼번에 열린다
    sx, sy = t.x, t.y
    for gx, gy, gw, gh in ((sx - 4, sy - 3, 8, 1), (sx - 4, sy + 2, 8, 1), (sx - 4, sy - 2, 1, 4), (sx + 3, sy - 2, 1, 4)):
        b.gate(gx, gy, gw, gh, gx, gy, gw, gh, 6, 'start')
    for yy in range(sy - 5, sy + 5):
        for xx in range(sx - 6, sx + 6):
            b.keep.add((xx, yy))
    t.neck(4)
    t.pack(P['A'], x=X(120))
    t.turn(S)
    t.run(t.remaining(y=Y(33)))
    t.slot(8)                                   # 교차 1이 지나갈 자리(y 33~41)
    t.pack(P['B'], y=Y(64))
    t.run(t.remaining(y=Y(70)))
    t.turn(W)
    t.run(t.remaining(x=X(114)))
    t.pack(P['C1'], x=X(86))
    t.slot(10)                                  # 교차 2가 지나갈 자리(x 86~76)
    t.pack(P['C2'], x=X(44))
    t.turn(S)
    t.run(t.remaining(y=Y(85)))
    t.slot(10)                                  # 교차 3이 지나갈 자리(y 85~95)
    t.pack(P['D'], y=Y(112))
    t.turn(E)
    t.pack(P['E'], x=X(140))
    t.run(t.remaining(x=X(152)))
    t.turn(N)
    t.run(t.remaining(y=Y(104)))
    t.pack(P['F'], y=Y(48))
    t.run(t.remaining(y=Y(38)))
    t.turn(W)
    t.run(t.remaining(x=X(146)))
    t.pack(P['G1'], x=X(131))
    t.neck_to(x=X(125))
    t.cross()                                   # 교차 1: B 위를 건넌다
    t.pack(P['G2'], x=X(87))
    t.run(t.remaining(x=X(81)))
    t.turn(S)
    t.pack(P['H'], y=Y(59))
    t.neck_to(y=Y(65))
    t.cross(high=True)                          # 교차 2: C 위를 3층 구름다리로 건넌다
    t.run(t.remaining(y=Y(90)))
    t.turn(W)
    t.pack(P['I1'], x=X(55))
    t.neck_to(x=X(49))
    t.cross()                                   # 교차 3: D 위를 건넌다
    t.pack(P['I2'], x=X(22))
    t.finish()
    b.props = scatter(b, seed)
    return t, X(10), Y(18)


def mine(path):
    """매듭 모양 굴. 기믹 19곳 + 교차로 3곳"""
    b = Builder(190, 170)
    t, sx, sy = knot(b, 5, {
        'A': [catwalk, (mud, 12), shutter, steam, pretzel],
        'B': [squeeze],
        'C1': [hold_of(6)],
        'C2': [crate],
        'D': [(trap, 10)],
        'E': [loopover, (domino, 'flip'), (zipline, 'flip'), (wire, 10)],   # 돌아가는 길은 남쪽(바깥)
        'F': [hold_of(5), airlock],
        'G1': [(boost, 14)],
        'G2': [pretzel3],
        'H': [press],
        'I1': [tower],
        'I2': [(ammo, 8)],
    })
    place_spawns(b, t, sx, sy)
    report('mine', b, t)
    b.dump(path, 'mine', '폐광 탈출로',
           '좀비탈출 모드. 길이 제 자신을 세 번 가로지르는 매듭 모양 폐광이다. 아까 지나온 갱도 위를 2층 다리와 3층 구름다리로 다시 건너고, '
           '건물 1층 안을 지났다가 그 지붕 위로 되돌아온다. 제자리에서 한 바퀴 돌아 제 길 위를 건너는 프레첼도 두 곳 있다. 기믹 23곳과 버텨야 열리는 철문 두 곳이 있다. '
           '좀비는 죽지 않고 사람보다 빠르다 — 2층·3층과 장치를 써서 떼어 내야 한다.', 360)


def harbor(path):
    """같은 매듭을 눕힌 항만(가로세로를 맞바꾼다). 폐광에 없는 기믹 14종"""
    b = Builder(190, 170)
    t, sx, sy = knot(b, 9, {
        'A': [(wire, 8), rockfall, lever, cycle, pretzel],                        # 돌아가는 길은 북쪽(눕히면 서쪽 바깥)
        'B': [shaft],
        'C1': [hold_of(6)],
        'C2': [terraces],
        'D': [(medkit, 8)],
        'E': [loopover, (collapsing, 'flip'), (gastunnel, 'flip'), (closing, 'flip')],
        'F': [hold_of(5), drawbridge],
        'G1': [],
        'G2': [beam],
        'H': [maze],
        'I1': [pretzel3],
        'I2': [(ammo, 8)],
    })
    place_spawns(b, t, sx, sy)
    b.transpose()
    report('harbor', b, t)
    b.dump(path, 'harbor', '항만 봉쇄선',
           '좀비탈출 모드. 길이 제 자신을 세 번 가로지르는 매듭 모양 항만이다. 아까 지나온 골목 위를 2층 다리와 3층 구름다리로 다시 건너고, '
           '건물 1층 안을 지났다가 그 지붕 위로 되돌아온다. 제자리에서 한 바퀴 돌아 제 길 위를 건너는 프레첼도 두 곳 있다. 기믹 22곳과 버텨야 열리는 철문 두 곳이 있다. '
           '좀비는 죽지 않고 사람보다 빠르다 — 2층·3층과 장치를 써서 떼어 내야 한다.', 360)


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
