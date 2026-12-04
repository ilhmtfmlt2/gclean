import re, sys

s = open(sys.argv[1], encoding='utf-8').read()
nodes = re.findall(r'<node[^>]*>', s)
print('--- switches ---')
for n in nodes:
    if 'Switch' not in n:
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
    if not b:
        continue
    x1, y1, x2, y2 = map(int, b.groups())
    print('center=(%d,%d)' % ((x1 + x2) // 2, (y1 + y2) // 2))
print('--- texts ---')
for n in nodes:
    t = re.search(r'text="([^"]+)"', n)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
    if t and t.group(1) and b:
        x1, y1, x2, y2 = map(int, b.groups())
        print('%-24s y=%d' % (t.group(1), (y1 + y2) // 2))
