import glob
import os
import sys
import io

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

root = r'd:\Ai\Gclean\refs\decoded\hgzen\sources'
keywords = sys.argv[1:] if len(sys.argv) > 1 else [
    'kylin.read', 'Pendant', 'GoldCoin', 'GoldCoinBox', 'FloatTips',
    'pages.main.z', 'polaris.cold.start', 'checkAdAvailable', 'adAvailableConfig',
]

for f in glob.glob(os.path.join(root, '**', '*.java'), recursive=True):
    if 'R$' in f or 'BuildConfig' in f:
        continue
    try:
        s = open(f, encoding='utf-8', errors='ignore').read()
    except Exception:
        continue
    for kw in keywords:
        if kw.lower() in s.lower():
            for i, line in enumerate(s.splitlines(), 1):
                if kw.lower() in line.lower():
                    rel = os.path.relpath(f, root)
                    print(f'{rel}:{i}: {line.strip()[:120]}')
            break
