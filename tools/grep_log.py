"""从 logcat 导出文件里过滤 Gclean 关键行。

用法: py grep_log.py [关键词1 关键词2 ...]
"""
import io
import sys

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

KW = sys.argv[1:] if len(sys.argv) > 1 else ['anti', 'install summary', '升级']
for line in open(r'd:\Ai\Gclean\log.txt', encoding='utf-8', errors='ignore'):
    if 'Gclean' not in line:
        continue
    if any(k.lower() in line.lower() for k in KW):
        print(line.rstrip()[:200])
