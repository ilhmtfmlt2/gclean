import re, sys, io

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

s = open(sys.argv[1], encoding='utf-8').read()
nodes = re.findall(r'<node[^>]*>', s)
print('--- switches ---')
for n in nodes:
    if 'Switch' not in n:
        continue
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
    c = re.search(r'checked="(\w+)"', n)
    if b:
        x1, y1, x2, y2 = map(int, b.groups())
        print('center=(%d,%d) checked=%s' % ((x1 + x2) // 2, (y1 + y2) // 2,
                                             c.group(1) if c else '?'))
print('--- texts ---')
for n in nodes:
    t = re.search(r'text="([^"]+)"', n)
    b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
    if t and t.group(1).strip() and b:
        x1, y1, x2, y2 = map(int, b.groups())
        print('%-28s y=%d' % (t.group(1)[:28], (y1 + y2) // 2))
