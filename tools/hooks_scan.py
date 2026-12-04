import re
import os
import sys
import io
import glob

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

root = r'd:\Ai\Gclean\refs\src'
projects = ['hongguo', 'readguo', 'mytomato', 'FanqieHook', 'clear-tomato', 'squemaFQH', 'Peeler']

# 抓 com.dragon.read.* / com.phoenix.read.* 的类名，以及 hook 常见方法名
pat = re.compile(r'L?(com\.(?:dragon|phoenix|kylin)\.read[A-Za-z0-9_.$]*)')

keyword = sys.argv[1] if len(sys.argv) > 1 else ''

for p in projects:
    proj = os.path.join(root, p)
    if not os.path.isdir(proj):
        continue
    hits = {}
    for f in glob.glob(os.path.join(proj, '**', '*.kt'), recursive=True) + \
             glob.glob(os.path.join(proj, '**', '*.java'), recursive=True):
        try:
            s = open(f, encoding='utf-8', errors='ignore').read()
        except Exception:
            continue
        for m in pat.findall(s):
            name = m.rstrip('.')
            if keyword and keyword.lower() not in name.lower():
                continue
            hits.setdefault(name, set()).add(os.path.basename(f))
    if not hits:
        continue
    print('=' * 12, p, '(%d)' % len(hits))
    for name in sorted(hits):
        print('  ', name, ' <-', ','.join(sorted(hits[name])[:2]))
