import re
import glob
import os
import sys
import io

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

dex_dir = r'd:\Ai\Gclean\apk\extract74'
pattern = sys.argv[1] if len(sys.argv) > 1 else 'Dialog'

regex = re.compile(rb'L(com/[A-Za-z0-9_/$]*' + pattern.encode() + rb'[A-Za-z0-9_/$]*);')
out = set()
for f in glob.glob(os.path.join(dex_dir, 'classes*.dex')):
    try:
        out.update(regex.findall(open(f, 'rb').read()))
    except Exception:
        pass

for x in sorted(out):
    print(x.decode())
print('--- total:', len(out))
