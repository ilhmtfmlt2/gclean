import re, sys, io

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

path = sys.argv[1]
want = sys.argv[2:]

s = open(path, encoding='utf-8').read()
nodes = re.findall(r'<node[^>]*>', s)


def bounds(n):
    m = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
    if not m:
        return None
    x1, y1, x2, y2 = map(int, m.groups())
    return x1, y1, x2, y2


def text(n):
    m = re.search(r'text="([^"]*)"', n)
    return m.group(1) if m else ''


print('--- switches ---')
for n in nodes:
    if 'android.widget.Switch' not in n and 'Switch"' not in n:
        continue
    b = bounds(n)
    if not b:
        continue
    x1, y1, x2, y2 = b
    ck = re.search(r'checked="(\w+)"', n)
    print('center=(%d,%d) checked=%s'
          % ((x1 + x2) // 2, (y1 + y2) // 2, ck.group(1) if ck else '?'))

print('--- texts ---')
for n in nodes:
    t = text(n)
    b = bounds(n)
    if not t.strip() or not b:
        continue
    if want and not any(w in t for w in want):
        continue
    x1, y1, x2, y2 = b
    print('%-24s center=(%d,%d)' % (t[:24], (x1 + x2) // 2, (y1 + y2) // 2))
