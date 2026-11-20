"""바닥 높이 계산의 기준 구현(파이썬). 서버(Java)와 화면(TypeScript)이 똑같이 구현해야 하는 규칙을 그대로 적은 것이다.
사용: python -I heights_ref.py <맵 json> [x y ...]   → 높이를 출력
      python -I heights_ref.py --vectors <맵 json>... → 검사용 표(JSON)를 출력
규칙은 docs/heights-spec.md 2장.
"""
import json, sys

UPPER_H = 1.6
BOX_H = 0.8
# 그 밖의 평평한 칸: 울타리 f, 문 d, 큰 상자 B, 3층 2
FLAT_H = {'1': 1.6, 'b': 0.8, 'f': 0.8, 'd': 1.6, 'c': 1.6, 'B': 2.4, '2': 3.2, 'u': 0.0, 'w': 0.0}
# 건물 안(바닥 0) 위에 한 겹 더 있는 바닥(지붕)의 높이
ROOF_H = {'u': 1.6, 'w': 3.2}
DIRS = [(1, 0), (-1, 0), (0, 1), (0, -1)]


class Heights:
    def __init__(self, m):
        self.w, self.h = m['w'], m['h']
        w, h = self.w, self.h
        rows = m['rows']
        lv = m.get('levels')
        # kind: '#' 벽, '0' 1층, '1' 2층, '2' 3층, 's' 계단, 'b' 낮은 상자, 'f' 울타리, 'd' 문, 'B' 큰 상자, 'l' 사다리, 'u'·'w' 건물 안(지붕 1.6·3.2)
        self.kind = [['#'] * w for _ in range(h)]
        for y in range(h):
            for x in range(w):
                if rows[y][x] == '#':
                    continue
                c = lv[y][x] if lv else '0'
                self.kind[y][x] = c if c in '1sbfdB2luwc' else '0'
        # lift: 1층·상자 0, 2층 1, 계단은 0~1 사이
        lift = [[1.0 if self.kind[y][x] == '1' else 0.0 for x in range(w)] for y in range(h)]

        def steps(target):
            d = [[0] * w for _ in range(h)]
            queue = []
            for y in range(h):
                for x in range(w):
                    if self.kind[y][x] != 's':
                        continue
                    for dx, dy in DIRS:
                        nx, ny = x + dx, y + dy
                        if 0 <= nx < w and 0 <= ny < h and (self.kind[ny][nx] == target or (target == '0' and self.kind[ny][nx] in 'uw')):
                            d[y][x] = 1
                            queue.append((x, y))
                            break
            head = 0
            while head < len(queue):
                x, y = queue[head]
                head += 1
                for dx, dy in DIRS:
                    nx, ny = x + dx, y + dy
                    if 0 <= nx < w and 0 <= ny < h and self.kind[ny][nx] == 's' and d[ny][nx] == 0:
                        d[ny][nx] = d[y][x] + 1
                        queue.append((nx, ny))
            return d

        down = steps('0')
        up = steps('1')
        for y in range(h):
            for x in range(w):
                if self.kind[y][x] != 's':
                    continue
                a, b = down[y][x], up[y][x]
                lift[y][x] = (a - 0.5) / (a + b - 1) if a > 0 and b > 0 else 0.25 if a > 0 else 0.75 if b > 0 else 0.5
        self.lift = lift
        # 계단 칸: (ux, uy, low, high)
        self.stairs = {}
        for y in range(h):
            for x in range(w):
                if self.kind[y][x] != 's':
                    continue
                v = lift[y][x]
                ux, uy, hi = 0, -1, -1.0
                lux, luy, lo = 0, 1, 2.0
                for dx, dy in DIRS:
                    if self.kind_at(x + dx, y + dy) == '#':
                        continue
                    nv = lift[y + dy][x + dx]
                    if nv > v and nv > hi:
                        hi, ux, uy = nv, dx, dy
                    if nv < v and nv < lo:
                        lo, lux, luy = nv, dx, dy
                if hi < 0:
                    ux, uy = -lux, -luy
                hi_kind = self.kind_at(x + ux, y + uy) if hi >= 0 else '#'
                back = self.kind_at(x - ux, y - uy)
                lo_kind = back if lo <= 1 else '#'
                high = (v if hi < 0 else (v + hi) / 2 if hi_kind == 's' else hi) * UPPER_H
                low_n = lift[y - uy][x - ux] if back != '#' else v
                low = ((v + low_n) / 2 if lo_kind == 's' else v if lo_kind == '#' else low_n) * UPPER_H
                self.stairs[(x, y)] = (ux, uy, low, high)
        # 사다리 칸의 바닥: 상하좌우로 맞닿은 칸(벽·사다리 제외) 중심 높이의 최솟값. 없으면 0
        self.ladders = {}
        for y in range(h):
            for x in range(w):
                if self.kind[y][x] != 'l':
                    continue
                hs = [self.floor_in_tile(x + dx, y + dy, x + dx + 0.5, y + dy + 0.5)
                      for dx, dy in DIRS if self.kind_at(x + dx, y + dy) not in '#l']
                self.ladders[(x, y)] = min(hs) if hs else 0.0

    def kind_at(self, x, y):
        if x < 0 or y < 0 or x >= self.w or y >= self.h:
            return '#'
        return self.kind[y][x]

    def floor_in_tile(self, tx, ty, x, y):
        """칸 (tx, ty)의 바닥 높이를 (x, y)에서 잰 값. (x, y)는 그 칸 안으로 잘라서 쓴다. 벽·맵 밖은 0"""
        k = self.kind_at(tx, ty)
        if k == '#' or k == '0':
            return 0.0
        if k in FLAT_H:
            return FLAT_H[k]
        if k == 'l':
            return self.ladders[(tx, ty)]
        ux, uy, low, high = self.stairs[(tx, ty)]
        fx = min(1.0, max(0.0, x - tx))
        fy = min(1.0, max(0.0, y - ty))
        t = (fx if ux > 0 else 1 - fx) if ux != 0 else (fy if uy > 0 else 1 - fy)
        return low + (high - low) * t

    def floor_at(self, x, y):
        import math
        return self.floor_in_tile(math.floor(x), math.floor(y), x, y)


if __name__ == '__main__':
    if sys.argv[1] == '--vectors':
        out = {}
        for path in sys.argv[2:]:
            m = json.load(open(path, encoding='utf-8'))
            hs = Heights(m)
            pts = []
            seen = 0
            for (x, y) in sorted(hs.stairs):
                for fx, fy in ((0.5, 0.5), (0.1, 0.2), (0.9, 0.75)):
                    pts.append([x + fx, y + fy, round(hs.floor_at(x + fx, y + fy), 6)])
            for y in range(m['h']):
                for x in range(m['w']):
                    if hs.kind[y][x] in '1b' and seen < 6 and (x * 7 + y * 13) % 11 == 0:
                        pts.append([x + 0.5, y + 0.5, round(hs.floor_at(x + 0.5, y + 0.5), 6)])
                        seen += 1
                    elif hs.kind[y][x] in 'fdB2luwc':  # 새 종류는 모두 넣는다
                        pts.append([x + 0.5, y + 0.5, round(hs.floor_at(x + 0.5, y + 0.5), 6)])
                        seen += 1
            pts.append([1.5, 1.5, round(hs.floor_at(1.5, 1.5), 6)])
            out[m['id']] = pts
        print(json.dumps(out))
    else:
        hs = Heights(json.load(open(sys.argv[1], encoding='utf-8')))
        args = list(map(float, sys.argv[2:]))
        for i in range(0, len(args), 2):
            print(args[i], args[i + 1], hs.floor_at(args[i], args[i + 1]))
