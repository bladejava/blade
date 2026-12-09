"""Pixel scenes, painted on a grid and written as SVG. Colours are letters; each has a light and a dark value in site.css (--p-x)."""
import random
from html import escape
ELEPHANT = '''
......bbbbbbbb......
....bbbbbbbbbbbbbb..
...bbbbbbbbcccbbbbb.
..bbbbbbbbcccccbkbbb
..bbbbbbbbcccccbbbbb
.dbbbbbbbbcccccbbbbb
d.bbbbbbbbbcccbbw.bb
..bbbbbbbbbbbbb.w.bb
..bbbbbbbbbbbb....bb
..bbb.bbb.bbbb...bb.
..bbb.bbb..bbb......
..ddd.ddd..ddd......'''
BUG = '''
..k...k..
...kkk...
.rrrkrrr.
krkrkrkrk
.rrrkrrr.
krrrkrrrk
..k...k..'''
CLOUD = '''
....www......
..wwwwwww.ww.
wwwwwwwwwwwww
.wwwwwwwwwww.'''
SUN = '''
..yyyy..
.yyyyyy.
yyyyyyyy
yyyyyyyy
yyyyyyyy
yyyyyyyy
.yyyyyy.
..yyyy..'''
MOON = '''
..www...
.www....
www.....
www.....
www.....
wwww...w
.wwwwww.
..wwww..'''
TENT = '''
.........kk.........
........rrrr........
.......rrssrr.......
......rrrssrrr......
.....rrrskksrrr.....
....rrrrskksrrrr....
...rrrrskkkksrrrr...
..rrrrrskkkksrrrrr..
.rrrrrskkkkkksrrrrr.
rrrrrrskkkkkksrrrrrr'''
LAMP = '''
..yy..
..yy..
.yyyy.
.yyyy.
yyyyyy'''
FLOWERS = ['''
.......
.......
.......
.......
..g.g..
...h...
...h...''', '''
.......
.......
...g...
...h.g.
.g.hg..
..gh...
...h...''', '''
...r...
..rrr..
...h...
...h.g.
.g.hg..
..gh...
...h...''', '''
..r.r..
.rryrr.
..yry..
.rryrr.
..rhrg.
.g.hg..
..gh...''']
class Pic:
    def __init__(s, w, h): s.w, s.h, s.out, s.grid = w, h, [], {}
    def rect(s, x, y, w, h, c):
        for j in range(h):
            for i in range(w): s.grid[x+i, y+j] = c
        return s
    def put(s, x, y, art):
        for j, line in enumerate(art.strip('\n').split('\n')):
            for i, c in enumerate(line):
                if c != '.': s.grid[x+i, y+j] = c
        return s
    def flush(s, cls=''):  # everything painted so far becomes one group; runs of one colour become one path piece
        by = {}
        for (x, y), c in sorted(s.grid.items(), key=lambda k: (k[0][1], k[0][0])):
            runs = by.setdefault(c, [])
            if runs and runs[-1][1] == y and runs[-1][0] + runs[-1][2] == x: runs[-1][2] += 1
            else: runs.append([x, y, 1])
        s.out.append(f'<g{f" class={cls}" if cls else ""}>' + ''.join(f'<path fill="var(--p-{c})" d="{"".join(f"M{x} {y}h{n}v1h-{n}z" for x, y, n in r)}"/>' for c, r in by.items()) + '</g>'); s.grid = {}; return s
    def meadow(s, top, seed=3):
        r = random.Random(seed); s.rect(0, top, s.w, s.h - top, 'g')
        for x in range(s.w):
            for y in range(top - r.choice((0, 0, 1, 1, 2, 3)), top): s.grid[x, y] = r.choice('ggh')
            for y in range(top, s.h):
                if r.random() < .22: s.grid[x, y] = 'h'
                elif r.random() < .07: s.grid[x, y] = 'l'
        return s
    def svg(s, cls, label): return f'<svg class="pix {cls}" viewBox="0 0 {s.w} {s.h}" preserveAspectRatio="xMidYMax slice" shape-rendering="crispEdges" role="img" aria-label="{escape(label)}">{"".join(s.out)}</svg>'
def box(p, x, y):  # a shipping container, 24 x 12, with the Blade mark
    p.rect(x, y, 24, 12, 'r')
    for i in range(2, 23, 2): p.rect(x+i, y+2, 1, 8, 's')
    p.rect(x, y, 24, 1, 's').rect(x, y+11, 24, 1, 'k'); p.rect(x+8, y+3, 8, 6, 'r').rect(x+9, y+6, 2, 3, 'w').rect(x+12, y+5, 2, 4, 'w').rect(x+13, y+3, 2, 2, 'w'); return p
def shop(p, x, y):  # a small studio, 34 x 24
    p.rect(x+2, y+8, 30, 16, 'w').rect(x, y+3, 34, 2, 's')
    for i in range(0, 34): p.rect(x+i, y+5, 1, 4 if i // 4 % 2 else 5, 'w' if i // 4 % 2 else 'r')
    p.rect(x+5, y+12, 11, 8, 'k').rect(x+6, y+13, 9, 6, 'q').rect(x+8, y+16, 3, 3, 'r').rect(x+12, y+15, 2, 4, 'b').rect(x+20, y+12, 8, 12, 's').rect(x+21, y+13, 6, 6, 'q').rect(x+26, y+20, 1, 1, 'y'); return p
def gate(label):
    p = Pic(72, 34); p.put(6, 4, CLOUD).flush(); shop(p, 35, 6).flush(); p.meadow(28).flush()
    p.rect(29, 14, 3, 14, 'k').rect(28, 11, 5, 4, 'k').rect(29, 12, 3, 2, 'r')
    for i in range(17): p.rect(12+i, 18, 1, 3, 'w' if i // 3 % 2 else 'r')
    p.flush(); p.put(-3, 22, BUG).flush('bug'); return p.svg('gate', label)
def wait(label):
    p = Pic(72, 34); p.rect(0, 0, 72, 34, 'n')
    for x, y in ((6, 5), (18, 11), (27, 4), (44, 13), (63, 16), (36, 9), (10, 17)): p.rect(x, y, 1, 1, 'w')
    p.put(54, 4, MOON).flush('night'); p.put(53, 4, SUN).put(10, 6, CLOUD).flush('day'); p.meadow(28, 8).flush()
    p.put(25, 18, TENT).flush(); p.put(32, 23, LAMP).flush('night')
    for n, x in enumerate((9, 50)):
        for k, f in enumerate(FLOWERS): p.put(x, 21, f).flush(f'"f f{min(3, k)} b{n}"')
    return p.svg('wait', label)
def one(label):
    p = Pic(72, 34); p.put(4, 5, CLOUD).put(44, 3, CLOUD).flush(); p.meadow(28, 5).flush(); box(p, 9, 17).flush(); p.put(41, 17, ELEPHANT).flush('eleph'); return p.svg('one', label)
def push(label):
    p = Pic(224, 44); p.put(20, 6, CLOUD).put(92, 10, CLOUD).put(128, 5, CLOUD).put(160, 3, SUN.replace('y', 'o')).put(161, 3, MOON.replace('w', 'm')).flush(); shop(p, 176, 14).flush()
    p.rect(217, 8, 1, 30, 'k').rect(211, 8, 6, 4, 'r').flush(); p.meadow(38, 11).flush()
    p.rect(14, 20, 24, 15, 'k').rect(15, 21, 22, 13, 'n').rect(11, 35, 30, 3, 'q').rect(11, 37, 30, 1, 'k').rect(18, 24, 2, 1, 'l').rect(19, 25, 2, 1, 'l').rect(18, 26, 2, 1, 'l').rect(22, 26, 3, 1, 'w').rect(26, 26, 4, 1, 'w').flush(); p.rect(31, 26, 2, 1, 'l').flush('blink')
    box(p, 0, 26); p.rect(24, 33, 6, 1, 'k').put(30, 26, ELEPHANT).flush('haul'); return p.svg('push1', label)
