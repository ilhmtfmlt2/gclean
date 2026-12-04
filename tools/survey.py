import re
import sys
import io

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

path = r'd:\Ai\Gclean\ui.xml'
s = open(path, encoding='utf-8').read()

print('=== 按 resource-id 分组 ===')
ids = {}
for n in re.findall(r'<node[^>]*>', s):
    rid = re.search(r'resource-id="([^"]*)"', n)
    cls = re.search(r'class="([^"]*)"', n)
    txt = re.search(r'text="([^"]*)"', n)
    bnd = re.search(r'bounds="(\[[0-9,\[\]]+\])"', n)
    key = rid.group(1) if rid else '(none)'
    ids.setdefault(key, []).append((
        cls.group(1) if cls else '?',
        txt.group(1)[:16] if txt else '',
        bnd.group(1) if bnd else '',
    ))

for key, items in sorted(ids.items(), key=lambda kv: -len(kv[1])):
    print(f'\n{key}  x{len(items)}')
    for cls, txt, bnd in items[:4]:
        print(f'   {cls:50s} {txt:16s} {bnd}')

print('\n\n=== 疑似列表容器（class 含 Recycler/List/Scroll） ===')
for n in re.findall(r'<node[^>]*>', s):
    cls = re.search(r'class="([^"]*)"', n)
    if not cls:
        continue
    c = cls.group(1)
    if any(k in c for k in ('RecyclerView', 'ListView', 'ScrollView', 'ViewGroup')):
        rid = re.search(r'resource-id="([^"]*)"', n)
        bnd = re.search(r'bounds="(\[[0-9,\[\]]+\])"', n)
        print(f'  {c:50s} id={rid.group(1) if rid else "-":40s} {bnd.group(1) if bnd else ""}')
