import re, sys
s = open(sys.argv[1], encoding='utf-8').read()
key = sys.argv[2]
for m in re.finditer(r'text="([^"]*%s[^"]*)"[^>]*bounds="(\[\d+,\d+\]\[\d+,\d+\])"' % re.escape(key), s):
    b = re.search(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', m.group(2))
    x1, y1, x2, y2 = map(int, b.groups())
    print('%s center=(%d,%d)' % (m.group(1), (x1 + x2) // 2, (y1 + y2) // 2))
