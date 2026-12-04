import re
import sys
import io

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

s = open(r'd:\Ai\Gclean\ui.xml', encoding='utf-8').read()

print('=== 类名或文字含 gold/coin/金币 的节点 ===')
for n in re.findall(r'<node[^>]*>', s):
    cls = re.search(r'class="([^"]*)"', n)
    rid = re.search(r'resource-id="([^"]*)"', n)
    txt = re.search(r'text="([^"]*)"', n)
    bnd = re.search(r'bounds="(\[[0-9,\[\]]+\])"', n)
    c = cls.group(1) if cls else ''
    r = rid.group(1) if rid else ''
    t = txt.group(1) if txt else ''
    b = bnd.group(1) if bnd else ''
    low = (c + r + t).lower()
    if any(k in low for k in ('gold', 'coin', 'pendant', 'cash', 'reward')) or any(k in t for k in ('金币', '红包', '签到', '领')):
        print(f'  {c:50s} {r:36s} {t[:20]:20s} {b}')

print()
print('=== 首页悬浮/挂件类（class 含 Float/Pendant/Widget/Ball） ===')
for n in re.findall(r'<node[^>]*>', s):
    cls = re.search(r'class="([^"]*)"', n)
    bnd = re.search(r'bounds="(\[[0-9,\[\]]+\])"', n)
    if not cls:
        continue
    c = cls.group(1)
    if any(k in c.lower() for k in ('float', 'pendant', 'widget', 'ball')):
        rid = re.search(r'resource-id="([^"]*)"', n)
        print(f'  {c:50s} {rid.group(1) if rid else "-":36s} {bnd.group(1) if bnd else ""}')
