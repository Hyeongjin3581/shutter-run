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

def stalls(b, xs, y0, y1, step=4):
    """매대 줄(엄폐물): 세로 줄마다 2칸짜리 매대를 step칸 간격으로 놓는다. 줄 사이로 물러나며 싸운다"""
    for x in xs:
        for y in range(y0, y1, step):
            b.props((x, y), (x, y + 1))


def bazaar(path):
    """시장 골목(3차): 광장을 한 바퀴 돌아 광장 옆 하역장으로 돌아오는 고리. 개편 전 맵은 server/src/test/resources/maps/old-bazaar.json"""
    b = B(196, 96)
    # 하역장(탈출 차량): 시작 광장 바로 북쪽. 광장 쪽 정문은 끝까지 막힌 벽이고, 안쪽 시장 홀의 체인 셔터로만 열린다
    b.room(8, 28, 25, 41)
    b.mark(10, 32, 13, 37, 'E')
    # 시작 광장과 남쪽의 좀비 우리(좀비는 여기서 풀려나 긴 골목을 지나 광장으로 온다)
    b.room(8, 46, 25, 63)
    b.start(16, 54)
    b.room(4, 78, 30, 84)                       # 좀비 우리: 동쪽 끝에서 풀려나 골목을 돌아 광장으로 온다(후발대가 자리 잡을 시간)
    b.carve(14, 64, 15, 77)
    b.carve(26, 51, 29, 58)                     # 광장 동문(8칸 폭: 출발에서 몰리지 않는다)
    # 노천 시장(1층): 매대 다섯 줄. 북쪽 가장자리를 따라 2층 발코니가 지나간다(시장만 내려다보고, 시장으로만 뛰어내린다)
    b.room(30, 46, 95, 74)
    stalls(b, (40, 50, 60, 70, 80), 49, 73)
    b.room(33, 43, 95, 45, '1')
    b.wall(32, 46, 32, 47)
    b.wall(35, 46, 35, 47)
    b.stairs(33, 46, 34, 47)                    # ① 시장 서쪽 → 발코니
    # 첫 방어: 시장 동쪽 끝의 철문. 발판에서 15초 버틴다(좀비는 광장 동문에서부터 보인다)
    b.carve(96, 58, 97, 61)
    b.g((96, 58, 97, 61), (86, 54, 95, 65), 18, 'hold')
    # 안뜰 → 아파트 마당(아케이드 건물: 아래로 지나가고 지붕 위로도 걷는다)
    b.room(98, 50, 120, 70)
    b.props((104, 54), (112, 66), (108, 60), (116, 56))
    b.carve(121, 58, 124, 61)
    b.room(125, 46, 160, 74)
    b.zone(121, 58, 129, 61, 'wire')            # 안뜰 → 아파트 마당 길목의 철조망: 사람은 거의 그대로, 좀비는 크게 느려진다(벌어진 거리를 되찾는 곳)
    b.room(134, 54, 149, 66, 'u')
    b.room(132, 59, 133, 60, '1')
    b.wall(130, 58, 131, 58)
    b.wall(130, 61, 131, 61)
    b.stairs(130, 59, 131, 60)                  # ② 아파트 마당 → 아케이드 지붕(2층)
    b.room(148, 59, 149, 60, '1')               # 지붕 동쪽 끝의 발판 자리(아래에서는 닿지 않는다)
    b.props((128, 50), (129, 70), (156, 70), (158, 50))
    # 운하: 널다리(곧다. 건넌 사람이 옆의 발판을 밟으면 2초 뒤 무너진다) · 서쪽 육교(2층, 무너지지 않는다)
    b.carve(140, 44, 143, 45)
    b.room(125, 30, 160, 43)
    b.wall(125, 34, 139, 39)                    # 운하는 걸어서 못 건넌다(물): 널다리·육교·3층 지붕길뿐이다
    b.wall(142, 34, 150, 39)
    b.wall(155, 34, 160, 39)
    b.room(128, 34, 129, 39, '1')
    b.wall(127, 40, 127, 41)
    b.wall(130, 40, 130, 41)
    b.stairs(128, 40, 129, 41)                  # ④ 운하 남쪽 → 육교
    b.wall(127, 32, 127, 33)
    b.wall(130, 32, 130, 33)
    b.stairs(128, 32, 129, 33)                  # ⑤ 육교 → 운하 북쪽
    b.g((140, 34, 141, 39), (145, 30, 147, 32), 2, 'collapse')
    # 3층 지붕길(지름길): 아케이드 지붕의 발판을 밟으면 사다리가 내려온다. 운하를 건너뛰어 북쪽 둑으로 뛰어내린다
    b.level(150, 59, 150, 60, 'l')              # ③ 사다리
    b.room(151, 34, 154, 62, '2')
    b.g((150, 59, 150, 60), (148, 59, 149, 60), 4, 'ladder', opt=True)
    # 생선 시장 홀 → 시장 안쪽 홀(체인 셔터)
    b.carve(121, 30, 124, 33)
    b.room(74, 14, 120, 40)
    stalls(b, (84, 94, 104, 112), 17, 38)
    b.carve(71, 25, 73, 28)
    b.carve(71, 16, 73, 17)
    b.room(28, 14, 70, 41)
    b.g((71, 25, 73, 28), (64, 22, 67, 31), 2, 'break')              # 곧은 문: 처음 들어선 뒤 4초가 지나면 무너져 막힌다
    stalls(b, (40, 48, 56), 17, 40)
    # 측면 문: 누가 체인 자리에 들어선 뒤 14초가 지나면 노천 시장 쪽 문이 열린다(뒤처진 좀비의 지름길 — 한 곳만 지키며 버틸 수 없다)
    b.carve(30, 42, 31, 45)
    b.g((30, 43, 31, 44), (28, 31, 31, 40), 14, 'hold', opt=True)
    # 체인 셔터(붙들고 있는 동안만 올라간다. 놓으면 내려온다) → 하역장
    b.carve(26, 34, 27, 37)
    b.g((26, 34, 27, 37), (28, 31, 31, 40), 10, 'winch')
    for x, y in ((19, 79), (19, 83), (21, 81), (22, 79), (22, 83), (99, 69), (119, 51), (126, 73), (159, 47), (119, 15), (75, 39)):
        b.mark(x, y, x, y, 'Z')
    for ch, x, y in (('1', 33, 46), ('2', 130, 59), ('3', 150, 59), ('4', 128, 40), ('5', 128, 32), ('A', 96, 58), ('a', 86, 54),
                     ('b', 148, 59), ('D', 140, 34), ('d', 145, 30), ('F', 71, 25), ('f', 64, 22), ('V', 30, 43), ('W', 26, 34), ('w', 28, 31)):
        b.label(ch, x, y)
    line(b, '!', 75, 48, 75, 72)
    line(b, '!', 65, 48, 65, 72)
    line(b, '?', 30, 51, 30, 58, 1)
    line(b, '!', 44, 16, 44, 40)
    line(b, '!', 36, 16, 36, 40)
    line(b, '?', 70, 25, 70, 28, 1)
    line(b, '?', 70, 16, 70, 17, 1)
    return dump(b, path, 'bazaar', '시장 골목',
                '좀비탈출 모드. 탈출 차량은 시작 광장 바로 옆 하역장에 있지만 정문은 막혀 있다 — 시장을 한 바퀴 돌아 안쪽 홀의 체인 셔터를 올려야 한다. '
                '노천 시장 끝의 철문 앞에서 버티고, 운하는 무너지는 널다리·육교·3층 지붕길 가운데 골라 건넌다.', 330)


# ------------------------------------------------------------------ 2. 성벽 정원

def rampart(path):
    """성벽 정원(3차): 안뜰에서 출발해 성을 한 바퀴 돌아 안뜰 옆 권양기 방으로 돌아온다. 도개교를 내려 성 밖으로 나간다"""
    b = B(152, 96)
    # 성 밖 들판(탈출 칸)과 해자 위의 도개교. 같은 칸에 장치가 둘이다: 무너지는(다시 올라가는) 다리가 먼저, 권양기가 나중
    b.room(6, 22, 17, 43)
    b.mark(8, 30, 11, 35, 'E')
    b.carve(18, 31, 29, 34)
    b.g((18, 31, 29, 34), (13, 24, 15, 26), 3, 'collapse', opt=True)     # 건넌 사람이 옆의 발판을 밟으면 3초 뒤 다리가 올라가 끝까지 막힌다
    b.g((18, 31, 29, 34), (30, 28, 33, 37), 10, 'crank')                 # 권양기(진행 유지)
    # 권양기 방과 시작 안뜰(사이의 벽은 처음에 막혀 있다)
    b.room(30, 26, 49, 39)
    b.room(30, 44, 49, 61)
    b.start(40, 53)
    b.carve(40, 40, 41, 43)
    b.g((40, 41, 41, 42), (30, 28, 33, 37), 14, 'hold', opt=True)        # 측면 문: 권양기 자리에 누가 들어선 뒤 14초
    # 좀비 우리(남쪽 지하 감옥)
    b.room(26, 76, 60, 82)
    b.carve(38, 62, 39, 75)
    b.carve(50, 49, 53, 56)
    # 정원(1층): 생울타리 세 줄이 엄폐물이다
    b.room(54, 44, 100, 74)
    for x in (64, 74, 84):
        b.wall(x, 48, x, 53)
        b.wall(x, 58, x, 63)
        b.wall(x, 68, x, 71)
    b.props((60, 66), (70, 46), (79, 72), (91, 50), (93, 67))
    # 첫 방어: 성벽 위(2층). 길 자체가 성벽을 넘어간다 — 계단으로 올라 성벽 위 발판에서 버티고, 건너편 계단 아래의 창살문이 열리면 내려간다
    b.wall(99, 57, 100, 57)
    b.wall(99, 60, 100, 60)
    b.stairs(99, 58, 100, 59)                   # ① 정원 → 성벽 위
    b.room(101, 46, 104, 72, '1')
    b.level(100, 47, 100, 47, 'l')              # ② 정원 북쪽 사다리 → 성벽 위(좀비의 두 번째 진입로)
    b.stairs(105, 62, 106, 63)                  # ③ 성벽 위 → 바깥마당 쪽 문간
    b.carve(107, 62, 110, 63)
    b.g((109, 62, 110, 63), (101, 54, 104, 67), 18, 'hold')
    # 바깥마당 → 북쪽 마당(탑) → 권양기 방
    b.room(111, 44, 140, 74)
    b.props((118, 50), (130, 56), (122, 68), (134, 70), (116, 60))
    b.carve(124, 40, 127, 43)
    b.room(60, 14, 140, 39)
    b.room(96, 20, 101, 25, '2')                # 탑(3층): 북쪽 마당과 권양기 방으로 가는 길이 내려다보인다
    b.level(95, 22, 95, 23, 'l')                # ④ 탑 사다리
    b.props((70, 20), (80, 32), (88, 18), (110, 30), (120, 20), (130, 33), (66, 30))
    b.carve(50, 31, 59, 34)
    b.g((57, 31, 58, 34), (46, 27, 48, 28), 8, 'shut', opt=True)         # 창살 내리기: 권양기 방 구석의 발판을 밟으면 8초 닫힌다
    for x, y in ((45, 79), (45, 81), (47, 77), (48, 80), (50, 78), (139, 73), (139, 15), (61, 38)):
        b.mark(x, y, x, y, 'Z')
    for ch, x, y in (('1', 99, 58), ('2', 100, 47), ('3', 105, 62), ('4', 95, 22), ('A', 109, 62), ('a', 101, 54), ('R', 57, 31),
                     ('r', 46, 27), ('V', 40, 41), ('C', 18, 31), ('c', 30, 28), ('d', 13, 24)):
        b.label(ch, x, y)
    line(b, '?', 54, 49, 54, 56, 1)
    line(b, '!', 101, 57, 104, 57, 1)
    line(b, '!', 101, 68, 104, 68, 1)
    line(b, '!', 42, 27, 42, 38)
    line(b, '?', 49, 31, 49, 34, 1)
    line(b, '?', 40, 39, 41, 39, 1)
    return dump(b, path, 'rampart', '성벽 정원',
                '좀비탈출 모드. 도개교는 시작 안뜰 바로 옆에 올라가 있다 — 성을 한 바퀴 돌아 권양기 방에서 꾹 돌려 내려야 한다. '
                '길이 성벽 위를 넘어가므로 첫 방어는 성벽 위에서 정원을 내려다보며 한다. 다리를 건넌 뒤 언제 다시 올릴지가 마지막 판단이다.', 300)


# ------------------------------------------------------------------ 3. 공사장 옥상

def highrise(path):
    """공사장 옥상(3차): 서쪽 거리에서 동쪽 끝 하역 승강기까지 길게 뻗은 공사장. 담은 3층 크레인 팔이나 여닫히는 승강 문으로 넘는다"""
    b = B(222, 64)
    b.room(6, 24, 23, 41)
    b.start(14, 32)
    b.room(6, 54, 60, 60)                       # 좀비 우리(가림막 뒤. 건물과는 벽으로 떨어져 있다)
    b.carve(14, 42, 15, 53)
    b.carve(24, 29, 27, 36)
    b.carve(24, 22, 25, 23)
    # 골조 건물: 슬래브 아래(1층, 기둥 사이 — 빠르지만 위에서 보이지 않는다)와 슬래브 위(2층 — 마당이 내려다보인다)
    b.room(28, 14, 100, 50, 'u')
    b.room(28, 22, 29, 23, '1')
    b.stairs(26, 22, 27, 23)                    # ① 거리 → 슬래브 위
    for x in range(36, 90, 10):
        for y in (20, 30, 40):
            b.wall(x, y, x + 1, y + 1)
    # 첫 방어: 건물 동쪽 끝의 승강 문. 발판은 슬래브 위·아래 어느 층에 서 있어도 된다(위에서 뛰어내려도 문 앞이다)
    b.carve(101, 30, 104, 33)
    b.g((103, 30, 104, 33), (88, 26, 102, 37), 18, 'hold')
    # 마당과 크레인: 동쪽 담은 3층 팔이나 5초마다 여닫히는 승강 문으로만 넘는다
    b.room(105, 14, 150, 50)
    b.room(124, 31, 127, 32, '2')               # 크레인 기둥
    b.level(123, 31, 123, 32, 'l')              # ② 마당 → 3층
    b.room(128, 31, 150, 32, 'w')               # 크레인 팔(아래로 지나다닌다)
    b.wall(151, 14, 153, 50)
    b.room(151, 31, 153, 32, '2')
    b.carve(151, 44, 153, 45)
    b.g((151, 44, 153, 45), (151, 44, 153, 45), 5, 'cycle')
    b.room(154, 14, 200, 50)
    b.level(154, 31, 166, 32, 'w')
    b.props((112, 20), (116, 44), (136, 22), (140, 42), (160, 22), (172, 44), (184, 20), (178, 30), (190, 40))
    # 하역 승강기(최종): 레버를 꾹 누른다(놓으면 처음부터)
    b.carve(201, 30, 202, 33)
    b.g((201, 30, 202, 33), (195, 27, 200, 36), 6, 'latch')
    b.room(203, 22, 213, 42)
    b.mark(207, 29, 210, 34, 'E')
    for x, y in ((20, 55), (20, 59), (22, 57), (24, 55), (24, 59), (106, 49), (149, 15), (155, 49), (199, 15)):
        b.mark(x, y, x, y, 'Z')
    for ch, x, y in (('1', 26, 22), ('2', 123, 31), ('A', 103, 30), ('a', 88, 26), ('L', 151, 44), ('C', 201, 30), ('c', 195, 27)):
        b.label(ch, x, y)
    line(b, '?', 28, 29, 28, 36, 1)
    line(b, '!', 84, 16, 84, 48)
    line(b, '!', 92, 16, 92, 48)
    line(b, '!', 188, 16, 188, 48)
    line(b, '?', 154, 44, 154, 45, 1)
    line(b, '?', 167, 31, 167, 32, 1)
    return dump(b, path, 'highrise', '공사장 옥상',
                '좀비탈출 모드. 서쪽 거리에서 동쪽 끝 하역 승강기까지 간다. 슬래브 아래는 빠르지만 위에서 보이지 않고, 위는 느리지만 마당이 내려다보인다. '
                '담은 3층 크레인 팔로 넘거나 5초마다 여닫히는 승강 문을 기다린다 — 지금 건널지, 내려가 돌아갈지 고른다.', 300)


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
                f.write(NL + '### 층별 평면도(같은 좌표)' + NL + NL)
                for floor in (1, 2, 3):
                    f.write('**%d층**' % floor + NL + NL + '```' + NL + p[floor] + NL + '```' + NL + NL)
                f.write('### 확대 도면' + NL + NL)
                for title, box in ZOOMS[m['id']]:
                    f.write('**' + title + '** — `p` 버티는 자리 · `?` 좀비가 처음 보이는 자리 · `!` 후퇴선 · 소문자 = 조작 위치 · `E` 탈출 판정 칸' + NL + NL)
                    f.write('```' + NL + zoom(m, *box) + NL + '```' + NL + NL)
                f.write(DOC[m['id']][1])
            f.write(OUTRO)
