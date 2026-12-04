import re, sys
s = open(sys.argv[1], encoding='utf-8').read()
for kw in sys.argv[2:]:
    print('---', kw, '---')
    for m in re.finditer(r'<node[^>]*>', s):
        if kw in m.group(0):
            print(m.group(0)[:200])
