"""층을 오가는 탈출맵 3개(새로 짠 배치): 시장 골목(bazaar), 성벽 정원(rampart), 공사장 옥상(highrise).
쓰기: python make_layer_maps.py <maps 폴더> [층별 평면도를 쓸 md 파일]

짜임새(docs/layer-maps.md): 갈림길마다 층이 다른 길을 두고, 길마다 고를 이유(빠르기·안전·시야·동료 돕기)를 다르게 준다.
장치는 다른 층의 길을 바꾼다(2층 발판 → 1층 셔터 등). 좌표는 맵 왼쪽 위가 (0, 0), x는 오른쪽, y는 아래.
층 글자(docs/heights-spec.md): 1 = 2층 바닥, 2 = 3층 바닥, s = 계단(1층 ↔ 2층, 양옆은 벽), l = 사다리,
u = 건물 1층 안(지붕이 2층 바닥), w = 건물 1층 안(지붕이 3층 바닥).
"""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from make_escape_maps import Builder  # noqa: E402
from layer_maps_doc import INTRO, DOC, ZOOMS, OUTRO  # noqa: E402


class B(Builder):
    def room(self, x0, y0, x1, y1, lv='0'):
        self.carve(x0, y0, x1, y1)
        if lv != '0':
            self.level(x0, y0, x1, y1, lv)

    def stairs(self, x0, y0, x1, y1):
        """계단 칸(낮은 끝은 1층, 높은 끝은 2층 바닥과 맞닿아야 하고 양옆은 벽이어야 한다 — check()가 확인한다)"""
        self.room(x0, y0, x1, y1, 's')

    def ladder(self, x0, y0, x1, y1):
        self.room(x0, y0, x1, y1, 'l')

    def props(self, *pts):
        """한 칸짜리 장애물(화면에서는 드럼통·나무·상자)"""
        for x, y in pts:
            assert self.rows[y][x] == '.' and self.lv[y][x] == '0', (x, y)
            self.rows[y][x] = '#'

    def zone(self, x0, y0, x1, y1, kind, a=0, b=0):
        self.zones.append({'x': x0, 'y': y0, 'w': x1 - x0 + 1, 'h': y1 - y0 + 1, 'kind': kind, 'a': a, 'b': b})

    def g(self, gate, pad, hold, kind, opt=False):
        """opt: 고르는 길의 장치(지름길·우회로) — 유도 화살표가 가리키지 않는다"""
        gx0, gy0, gx1, gy1 = gate
        px0, py0, px1, py1 = pad
        self.gate(gx0, gy0, gx1 - gx0 + 1, gy1 - gy0 + 1, px0, py0, px1 - px0 + 1, py1 - py0 + 1, hold, kind)
        if opt:
            self.gates[-1]['opt'] = True

    def label(self, ch, x, y):
        """평면도에 찍는 표시(계단·사다리 번호, 장치 = 대문자, 그 발판 = 같은 소문자)"""
        self.__dict__.setdefault('labels', []).append([ch, x, y])

    def crop(self, margin=5):
        if not getattr(self, 'cropped', False):
            xs = [x for row in self.rows for x, c in enumerate(row) if c != '#']
            ys = [y for y, row in enumerate(self.rows) if any(c != '#' for c in row)]
            self.off = (min(xs) - margin, min(ys) - margin)
            for l in self.__dict__.setdefault('labels', []):
                l[1] -= self.off[0]
                l[2] -= self.off[1]
        super().crop(margin)

    def start(self, sx, sy):
        """시작 칸(4×2)과 그 둘레의 철창(8×6). 6초 뒤에 네 면이 한꺼번에 열린다"""
        for gx, gy, gw, gh in ((sx - 4, sy - 3, 8, 1), (sx - 4, sy + 2, 8, 1), (sx - 4, sy - 2, 1, 4), (sx + 3, sy - 2, 1, 4)):
            self.gate(gx, gy, gw, gh, gx, gy, gw, gh, 6, 'start')
        self.mark(sx - 2, sy - 1, sx + 1, sy, 'S')

    def check(self):
        """계단 규칙: 계단 칸마다 오르는 방향이 하나로 정해지고(2층 바닥에서 계단 칸으로 이어진 줄), 그 줄의 양옆은 벽이어야 한다"""
        for y in range(self.h):
            for x in range(self.w):
                if self.rows[y][x] == '#' or self.lv[y][x] != 's':
                    continue
                ok = False
                for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                    # (dx, dy) 방향으로 계단을 따라가면 2층 바닥이 나오는가
                    cx, cy = x, y
                    while self.rows[cy][cx] != '#' and self.lv[cy][cx] == 's':
                        cx += dx
                        cy += dy
                    if self.rows[cy][cx] == '#' or self.lv[cy][cx] != '1':
                        continue
                    # 옆 칸: 벽이거나 같은 방향의 계단
                    for sx, sy in ((x + dy, y + dx), (x - dy, y - dx)):
                        assert self.rows[sy][sx] == '#' or self.lv[sy][sx] == 's', ('계단 옆이 뚫려 있다', x, y, sx, sy)
                    ok = True
                assert ok, ('계단이 2층에 닿지 않는다', x, y)


LEGEND = {'0': '1층(땅)', '1': '2층(1.6)', '2': '3층(3.2)', 's': '계단', 'l': '사다리', 'u': '건물 안(지붕 1.6)', 'w': '건물 안(지붕 3.2)'}


def dump(b, path, mid, name, desc, seconds):
    b.check()
    b.crop(3)
    m = {
        'id': mid, 'name': name, 'description': desc, 'mode': 'escape', 'roundSeconds': seconds, 'w': b.w, 'h': b.h,
        'legend': {'#': 'wall', '.': 'floor', 'S': 'humanSpawn', 'Z': 'zombieSpawn', 'E': 'exit'},
        'levelLegend': LEGEND, 'gates': b.gates, 'zones': b.zones,
        'rows': [''.join(r) for r in b.rows],
        'levels': [''.join(l if r != '#' else '0' for r, l in zip(rr, ll)) for rr, ll in zip(b.rows, b.lv)],
    }
    json.dump(m, open(path, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    m['_labels'] = b.labels
    m['_off'] = b.off
    print(mid, m['w'], 'x', m['h'], '| 장치', [g['kind'] for g in m['gates'] if g['kind'] != 'start'], '| 구역', [z['kind'] for z in m['zones']])
    return m


# ------------------------------------------------------------------ 층별 평면도(문서용)

def plans(m):
    """1층·2층·3층 평면도(같은 좌표·축척). 글자: # 벽, . 그 층의 바닥, ▒ 다른 층의 바닥(참고), S 시작, E 탈출구, Z 좀비 출현,
    = 계단, H 사다리, G 장치(문·다리), p 발판, ~ 구역 효과. 2층 평면도의 '.'에는 2층 바닥과 2층 높이의 지붕이, 3층도 같다."""
    w, h = m['w'], m['h']
    gate = {}
    pad = {}
    for i, g in enumerate(m['gates']):
        if g['kind'] == 'start':
            continue
        for y in range(g['y'], g['y'] + g['h']):
            for x in range(g['x'], g['x'] + g['w']):
                gate[(x, y)] = 'G'
        if (g['tx'], g['ty'], g['tw'], g['th']) != (g['x'], g['y'], g['w'], g['h']):
            for y in range(g['ty'], g['ty'] + g['th']):
                for x in range(g['tx'], g['tx'] + g['tw']):
                    pad[(x, y)] = 'p'
    zone = {(x, y) for z in m['zones'] if z['kind'] != 'rail' for y in range(z['y'], z['y'] + z['h']) for x in range(z['x'], z['x'] + z['w'])}
    out = {}
    for floor in (1, 2, 3):
        lines = ['     ' + ''.join(str(x // 10 % 10) if x % 10 == 0 else ' ' for x in range(w))]
        for y in range(h):
            s = ''
            for x in range(w):
                r, l = m['rows'][y][x], m['levels'][y][x]
                if r == '#':
                    s += '#'
                    continue
                here = {1: l in '0uw', 2: l in '1u', 3: l in '2w'}[floor]
                if l == 's':
                    s += '=' if floor in (1, 2) else ' '
                elif l == 'l':
                    s += 'H'
                elif not here:
                    s += ' '
                elif floor == 1 and r in 'SEZ':
                    s += r
                elif floor == 1 and (x, y) in gate:
                    s += 'G'
                elif (x, y) in pad and ((floor == 1 and l == '0') or (floor == 2 and l == '1') or (floor == 3 and l == '2')):
                    s += 'p'
                elif floor == 1 and (x, y) in zone and l == '0':
                    s += '~'
                else:
                    s += '.' if (floor == 1 and l == '0') or (floor == 2 and l == '1') or (floor == 3 and l == '2') else 'o'
            for ch, lx, ly in m.get('_labels', []):
                if ly == y and s[lx] not in ' #':
                    s = s[:lx] + ch + s[lx + 1:]
            lines.append('%4d %s' % (y, s))
        out[floor] = '\n'.join(lines)
    return out


def zoom(m, x0, y0, x1, y1, floor=1):
    """평면도의 한 부분을 크게(가로 2배) 그린다. 좌표는 스크립트의 원래 좌표(자르기 전)"""
    ox, oy = m['_off']
    lines = plans(m)[floor].split(chr(10))[1:]
    out = []
    for y in range(y0 - oy, y1 - oy + 1):
        row = lines[y][5:]
        out.append('%4d ' % y + ''.join(c + ' ' for c in row[x0 - ox:x1 - ox + 1]))
    return chr(10).join(out)


def line(b, ch, x0, y0, x1, y1, step=2):
    """평면도에 찍는 줄 표시(! = 후퇴선, ? = 좀비가 처음 보이는 자리)"""
    for y in range(y0, y1 + 1, step if y1 > y0 else 1):
        for x in range(x0, x1 + 1, step if x1 > x0 else 1):
            if b.rows[y][x] != '#':
                b.label(ch, x, y)


# ------------------------------------------------------------------ 1. 시장 골목

def bazaar(path):
    b = B(112, 100)
    # 광장(시작)과 북쪽 골목(아파트 계단으로 가는 길)
    b.room(6, 30, 19, 45)
    b.room(14, 21, 19, 29)
    b.start(12, 38)
    # 아파트 2층 복도: 시장 북쪽 가장자리를 따라 달린다(난간이 없어 시장으로 뛰어내릴 수 있다)
    b.room(22, 21, 59, 25, '1')
    b.stairs(20, 23, 21, 24)                    # ① 광장 북쪽 골목 → 2층 복도
    # 시장(1층): 가운데 칸막이에 셔터(2층 조작실에서 올린다)와 남쪽의 진흙 우회로
    b.room(20, 36, 25, 39)                      # 광장 → 시장
    b.room(26, 26, 59, 49)
    b.wall(42, 26, 43, 49)
    b.carve(42, 37, 43, 38)                     # 셔터 자리
    b.carve(42, 46, 43, 48)                     # 진흙 우회로
    b.g((42, 37, 43, 38), (40, 21, 44, 22), 3, 'hold', opt=True)       # G1: 2층 조작실 발판 → 시장 셔터
    b.zone(36, 44, 49, 49, 'mud')
    b.props((30, 29), (34, 33), (31, 42), (37, 40), (48, 30), (52, 34), (54, 43), (49, 39), (56, 29))
    # 뒷골목(1층, 2칸 폭): 가장 멀지만 셔터를 내려 추격을 끊을 수 있다
    b.room(10, 46, 11, 58)
    b.room(10, 57, 69, 58)
    b.room(68, 47, 69, 58)
    b.g((32, 57, 32, 58), (35, 57, 37, 58), 10, 'shut', opt=True)      # G2: 지나가며 밟으면 10초 동안 닫힌다
    # 안뜰(버티는 철문 앞). 북쪽은 3층 옥상과 맞닿아 있어 위에서 내려다보고 뛰어내릴 수 있다
    b.room(60, 36, 65, 39)
    b.room(66, 24, 82, 46)
    b.props((70, 28), (78, 42), (74, 34))
    # 3층 옥상길: 2층 복도 끝의 사다리로 오른다. 안뜰을 내려다보며 철문 담을 넘어간다
    b.ladder(60, 22, 60, 23)                    # ② 2층 복도 → 3층 옥상
    b.room(61, 18, 86, 23, '2')
    # 담과 철문, 마지막 거리
    b.room(84, 24, 99, 46)
    b.carve(83, 37, 83, 38)
    b.g((83, 37, 83, 38), (75, 33, 82, 42), 3, 'hold')       # G3: 안뜰 발판에서 3초 버티면 열린다
    b.props((88, 30), (92, 41))
    # 남쪽으로 꺾어 운하로: 널다리(곧고 빠르다. 건너서 발판을 밟으면 무너진다)와 2층 육교(진흙을 피하고 무너지지 않는다)
    b.room(92, 47, 95, 63)
    b.room(60, 62, 95, 92)
    b.zone(70, 62, 79, 75, 'mud')
    b.zone(70, 78, 79, 92, 'mud')
    b.room(68, 66, 81, 67, '1')                 # 육교(2층)
    b.wall(82, 65, 83, 65)
    b.wall(82, 68, 83, 68)
    b.stairs(82, 66, 83, 67)                    # ③ 운하 동쪽 → 육교
    b.wall(66, 65, 67, 65)
    b.wall(66, 68, 67, 68)
    b.stairs(66, 66, 67, 67)                    # ④ 육교 → 운하 서쪽
    b.g((70, 76, 79, 77), (65, 72, 67, 81), 4, 'collapse')   # G4: 널다리(건넌 사람이 발판을 밟으면 4초 뒤 무너진다)
    b.props((86, 72), (88, 84), (63, 86))
    # 마지막 마당: 곧은 문은 처음 들어선 뒤 6초가 지나면 무너져 막힌다(늦으면 북쪽 문으로 돈다)
    b.room(36, 62, 57, 90)
    b.carve(58, 76, 59, 77)
    b.carve(58, 63, 59, 64)
    b.g((58, 76, 59, 77), (52, 73, 55, 80), 3, 'break')      # G5
    # 매대(엄폐물): 조작자 뒤로 세 줄. 동쪽 문 → 가운데 줄 → 셔터 앞 줄로 물러난다
    b.props((53, 68), (53, 72), (53, 81), (53, 85), (47, 66), (47, 70), (47, 74), (47, 79), (47, 83), (47, 87), (42, 70), (42, 83))
    # 측면 문: 누가 셔터 손잡이 자리에 들어선 뒤 12초가 지나면 운하 쪽 남쪽 문이 열린다(좀비의 세 번째 진입로 — 한 곳만 지키며 버틸 수 없다)
    b.carve(58, 87, 59, 88)
    b.g((58, 87, 59, 88), (36, 73, 39, 80), 12, 'hold', opt=True)
    # 최종 셔터(손잡이를 붙들고 있는 동안만 올라간다. 놓으면 내려온다)와 차고(탈출 차량)
    b.room(14, 66, 33, 86)
    b.carve(34, 75, 35, 78)
    b.g((34, 75, 35, 78), (36, 73, 39, 80), 10, 'winch')
    b.mark(16, 74, 19, 79, 'E')
    b.label('1', 20, 23)
    b.label('2', 60, 22)
    b.label('3', 82, 66)
    b.label('4', 66, 66)
    b.label('A', 42, 37)
    b.label('a', 40, 21)
    b.label('B', 32, 57)
    b.label('b', 35, 57)
    b.label('C', 83, 37)
    b.label('c', 75, 33)
    b.label('D', 70, 76)
    b.label('d', 65, 72)
    b.label('F', 58, 76)
    b.label('f', 52, 73)
    b.label('V', 58, 87)
    line(b, '!', 72, 26, 72, 44)
    line(b, '?', 66, 36, 66, 39, 1)
    line(b, '!', 50, 64, 50, 88)
    line(b, '!', 44, 64, 44, 88)
    line(b, '?', 57, 76, 57, 77, 1)
    line(b, '?', 57, 63, 57, 64, 1)
    b.label('W', 34, 75)
    b.label('w', 36, 73)
    for x, y in ((7, 31), (7, 44), (18, 31), (27, 27), (27, 48), (58, 48), (40, 58), (67, 45), (16, 22), (98, 25), (94, 90), (61, 91)):
        b.mark(x, y, x, y, 'Z')
    return dump(b, path, 'bazaar', '시장 골목',
                '좀비탈출 모드. 시장 바닥을 가로지를지, 아파트 2층 복도로 돌아갈지, 뒷골목으로 빠질지 고른다. 2층 조작실에서 시장 셔터를 올리면 '
                '1층 동료에게 지름길이 열리고(좀비도 그 길을 쓴다), 3층 옥상길은 철문 담을 넘어간다. 운하는 무너지는 널다리나 2층 육교로 건넌다.', 300)


# ------------------------------------------------------------------ 2. 성벽 정원

def rampart(path):
    b = B(92, 112)
    # 남쪽 정원 입구(시작)와 서쪽 성벽 계단으로 가는 길
    b.room(34, 92, 55, 103)
    b.start(45, 98)
    b.room(16, 93, 33, 99)
    b.carve(44, 91, 45, 91)
    # 서쪽 성벽 위 길(2층): 정원 서쪽 가장자리를 따라 북쪽 탑까지. 난간이 없어 정원 어디로든 뛰어내릴 수 있다
    b.room(16, 53, 21, 90, '1')
    b.stairs(18, 91, 19, 92)                    # ① 정원 입구 서쪽 → 성벽 위
    # 정원 미로(1층): 생울타리 네 줄을 지그재그로 돈다. 가운데 쪽문은 몇 초마다 여닫힌다
    b.room(22, 62, 67, 90)
    for k, y in enumerate((84, 78, 72, 66)):
        if k % 2 == 0:
            b.wall(22, y, 58, y)
        else:
            b.wall(31, y, 67, y)
        b.carve(44, y, 45, y)
        b.g((44, y, 45, y), (44, y, 45, y), 2.5, 'cycle')        # 쪽문(여닫이)
    for y in (84, 72):
        b.carve(23, y, 24, y)
        b.g((23, y, 24, y), (17, 74, 20, 77), 2, 'hold', opt=True)         # G1: 성벽 위 발판 → 서쪽 곧은 길의 수문 둘
    b.props((35, 87), (52, 81), (38, 75), (55, 69), (30, 64), (62, 88), (27, 81), (63, 75))
    b.carve(44, 61, 45, 61)
    # 서쪽 탑(3층): 성벽 위 길 끝의 사다리로 오른다. 바깥마당으로 뛰어내리고, 탑 위 발판이 해자 다리를 내린다
    b.ladder(18, 52, 19, 52)                    # ② 성벽 위 → 탑
    b.room(14, 44, 23, 51, '2')
    # 바깥마당(1층)과 안쪽 성벽. 성문 굴 위로 성벽 위 길(2층)이 지나간다
    b.room(24, 44, 67, 60)
    b.props((33, 55), (58, 54), (50, 57), (40, 49))
    b.room(24, 41, 43, 43, '1')
    b.room(44, 41, 47, 43, 'u')                 # 성문 굴(위는 성벽 길)
    b.room(48, 41, 67, 43, '1')
    b.wall(25, 44, 25, 45)
    b.wall(28, 44, 28, 45)
    b.stairs(26, 44, 27, 45)                    # ③ 바깥마당 서쪽 → 안쪽 성벽 위
    b.carve(44, 39, 47, 40)
    b.g((44, 40, 47, 40), (38, 44, 53, 52), 6, 'hold')            # G2: 내리닫이 창살문(바깥마당에서 6초 버틴다)
    b.g((44, 39, 47, 39), (42, 35, 49, 37), 8, 'shut')            # 안마당에 들어서며 밟으면 창살문이 8초 다시 내려온다
    # 안마당과 동쪽 계단(성벽 위에서 내려오는 길)
    b.room(24, 24, 67, 38)
    b.stairs(65, 39, 66, 40)                    # ④ 안쪽 성벽 위 동쪽 끝 → 안마당
    b.props((30, 30), (56, 28), (38, 34), (60, 35))
    # 해자(건널 수 없다)와 도개교. 안마당 북쪽의 권양기를 꾹 돌려 내리고(진행은 유지된다),
    # 건너편 발판을 밟으면 3초 뒤 다시 올라가 끝까지 막힌다 — "마지막 동료가 건넜나?"
    b.carve(44, 14, 47, 23)
    b.room(34, 5, 57, 13)
    b.g((44, 14, 47, 23), (36, 8, 38, 11), 3, 'collapse', opt=True)           # 다리 올리기(같은 칸: 이쪽이 먼저 있어야 한다)
    b.g((44, 14, 47, 23), (42, 24, 49, 27), 10, 'crank')                       # 도개교 권양기
    b.mark(44, 6, 47, 8, 'E')
    b.label('1', 18, 91)
    b.label('2', 18, 52)
    b.label('3', 26, 44)
    b.label('4', 65, 39)
    b.label('K', 44, 84)
    b.label('K', 44, 78)
    b.label('K', 44, 72)
    b.label('K', 44, 66)
    b.label('A', 23, 84)
    b.label('A', 23, 72)
    b.label('a', 17, 74)
    b.label('B', 44, 40)
    b.label('b', 38, 44)
    b.label('R', 44, 39)
    b.label('r', 42, 35)
    b.label('C', 44, 14)
    b.label('c', 42, 24)
    b.label('d', 36, 8)
    line(b, '!', 30, 54, 62, 54)
    line(b, '?', 44, 60, 45, 60, 1)
    line(b, '!', 28, 31, 64, 31)
    line(b, '?', 44, 38, 47, 38, 1)
    line(b, '?', 64, 38, 64, 38, 1)
    for x, y in ((35, 93), (54, 93), (35, 102), (54, 102), (17, 98), (66, 89), (23, 63), (66, 45), (66, 59), (25, 25), (66, 25)):
        b.mark(x, y, x, y, 'Z')
    return dump(b, path, 'rampart', '성벽 정원',
                '좀비탈출 모드. 정원 미로를 지그재그로 돌지, 서쪽 성벽 위를 걸으며 내려다볼지 고른다. 성벽 위 발판은 미로의 수문을 열고, '
                '탑 꼭대기 발판은 해자 다리를 내린다. 창살문 앞에서 버티거나 안쪽 성벽 위로 돌아 넘어간다.', 330)


# ------------------------------------------------------------------ 3. 공사장 옥상

def highrise(path):
    b = B(116, 72)
    # 거리(시작)
    b.room(4, 30, 17, 43)
    b.start(10, 37)
    b.room(18, 32, 19, 33)
    b.room(18, 38, 21, 41)
    # 골조 건물: 1층은 슬래브 아래(기둥 사이), 2층은 슬래브 위. 조작대(2층 덩어리)는 아래에서 닿지 않는다
    b.room(22, 22, 49, 49, 'u')
    b.room(22, 32, 23, 33, '1')
    b.stairs(20, 32, 21, 33)                    # ① 거리 → 2층 슬래브
    b.room(40, 23, 44, 25, '1')                 # 조작대
    for x, y in ((28, 27), (28, 37), (28, 45), (36, 30), (36, 42), (44, 34), (44, 45), (33, 24)):
        b.wall(x, y, x + 1, y + 1)              # 기둥
    b.carve(50, 36, 51, 37)
    b.g((50, 36, 51, 37), (40, 23, 44, 25), 2, 'hold', opt=True)            # G1: 2층 조작대 → 1층 공사 셔터
    b.carve(50, 46, 51, 47)
    b.g((50, 46, 51, 47), (50, 46, 51, 47), 3, 'cycle')           # 호이스트 문(여닫이)
    # 마당과 크레인. 동쪽 담은 1층으로는 넘지 못한다 — 3층 크레인 팔로만 건넌다
    b.room(52, 22, 70, 49)
    b.room(50, 26, 58, 27, '1')                 # 비계 다리(2층): 슬래브 → 마당 위
    b.wall(52, 28, 52, 29)
    b.wall(55, 28, 55, 29)
    b.stairs(53, 28, 54, 29)                    # ② 마당 → 비계 다리
    b.ladder(59, 26, 59, 27)                    # ③ 비계 다리 → 3층 발판
    b.room(60, 26, 61, 33, '2')
    b.room(56, 34, 59, 35, '2')                 # 크레인 기둥
    b.level(55, 34, 55, 35, 'l')                # ④ 마당 → 크레인 기둥(호이스트 사다리: 비계 다리의 발판을 밟아야 내려온다)
    b.g((55, 34, 55, 35), (55, 26, 57, 27), 3, 'ladder', opt=True)          # G2
    b.room(60, 34, 70, 35, 'w')                 # 크레인 팔(아래로 지나다닌다)
    b.wall(71, 22, 73, 49)
    b.room(71, 34, 73, 35, '2')                 # 담 위를 지나는 팔
    b.carve(71, 44, 73, 45)
    b.g((71, 44, 73, 45), (71, 44, 73, 45), 5, 'cycle')           # 승강 문: 5초마다 여닫힌다(열려 있으면 1층이 빠르고, 닫혀 있으면 3층이 빠르다)
    b.room(74, 22, 95, 49)
    b.level(74, 34, 84, 35, 'w')
    b.props((64, 43), (66, 26), (80, 27), (88, 44), (78, 42), (90, 29))
    # 출구 셔터와 탈출구
    b.carve(96, 35, 97, 36)
    b.g((96, 35, 96, 36), (92, 33, 95, 38), 8, 'latch')           # 출구 레버: 꾹 누른다(놓으면 처음부터)
    b.room(98, 30, 107, 41)
    b.mark(103, 34, 105, 37, 'E')
    b.label('1', 20, 32)
    b.label('2', 53, 28)
    b.label('3', 59, 26)
    b.label('4', 55, 34)
    b.label('A', 50, 36)
    b.label('a', 40, 23)
    b.label('K', 50, 46)
    b.label('b', 55, 26)
    b.label('C', 96, 35)
    b.label('c', 92, 33)
    b.label('L', 71, 44)
    line(b, '!', 89, 24, 89, 47)
    line(b, '?', 74, 44, 74, 45, 1)
    line(b, '?', 85, 34, 85, 35, 1)
    for x, y in ((5, 31), (5, 42), (16, 31), (16, 42), (53, 48), (69, 23), (53, 23), (75, 48), (75, 23)):
        b.mark(x, y, x, y, 'Z')
    return dump(b, path, 'highrise', '공사장 옥상',
                '좀비탈출 모드. 동쪽 담은 3층 크레인 팔로만 넘는다. 슬래브 아래 1층으로 갈지 위 2층으로 갈지 고르고, 2층 조작대는 1층 셔터를, '
                '비계 다리의 발판은 마당의 호이스트 사다리를 내려 준다. 팔에서 떨어지면 마당의 계단으로 다시 올라온다.', 300)


if __name__ == '__main__':
    out = sys.argv[1]
    maps = [bazaar(out + '/bazaar.json'), rampart(out + '/rampart.json'), highrise(out + '/highrise.json')]
    if len(sys.argv) > 2:
        NL = chr(10)
        with open(sys.argv[2], 'w', encoding='utf-8', newline='') as f:
            f.write(INTRO)
            for m in maps:
                f.write(NL + '## %s (`%s`, %d×%d)' % (m['name'], m['id'], m['w'], m['h']) + NL)
                f.write(DOC[m['id']][0])
                p = plans(m)
                f.write(NL + '### ② 층별 평면도(같은 좌표)' + NL + NL)
                for floor in (1, 2, 3):
                    f.write('**%d층**' % floor + NL + NL + '```' + NL + p[floor] + NL + '```' + NL + NL)
                f.write('### 확대 도면' + NL + NL)
                for title, box in ZOOMS[m['id']]:
                    f.write('**' + title + '** — `p` 버티는 자리 · `?` 좀비가 처음 보이는 자리 · `!` 후퇴선 · 소문자 = 조작 위치 · `E` 탈출 판정 칸' + NL + NL)
                    f.write('```' + NL + zoom(m, *box) + NL + '```' + NL + NL)
                f.write(DOC[m['id']][1])
            f.write(OUTRO)
