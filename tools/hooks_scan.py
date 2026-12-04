"""在参考项目里搜某个类名片段的 hook 实现。

用法: py hooks_scan.py <关键词>
"""
import glob
import io
import os
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

kw = sys.argv[1]
root = r'd:\Ai\Gclean\refs\src'
for f in glob.glob(os.path.join(root, '**', '*.kt'), recursive=True) + \
         glob.glob(os.path.join(root, '**', '*.java'), recursive=True):
    try:
        s = open(f, encoding='utf-8', errors='ignore').read()
    except Exception:
        continue
    if kw.lower() not in s.lower():
        continue
    rel = os.path.relpath(f, root)
    print(f'--- {rel}')
    for i, line in enumerate(s.splitlines(), 1):
        if kw.lower() in line.lower():
            print(f'  {i}: {line.strip()[:150]}')
