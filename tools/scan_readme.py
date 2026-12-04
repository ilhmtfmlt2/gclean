import os, sys, io

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

root = r'd:\Ai\Gclean\refs\src'
only = sys.argv[1:] if len(sys.argv) > 1 else None

for name in sorted(os.listdir(root)):
    d = os.path.join(root, name)
    if not os.path.isdir(d):
        continue
    if only and name not in only:
        continue
    print('=' * 20, name, '=' * 20)
    readme = None
    for cand in ('README.md', 'readme.md', 'Readme.md'):
        p = os.path.join(d, cand)
        if os.path.exists(p):
            readme = p
            break
    if not readme:
        print('(no README)')
        continue
    try:
        content = open(readme, encoding='utf-8', errors='replace').read()
    except Exception as e:
        print('read fail', e)
        continue
    lines = [l for l in content.split('\n')
             if l.strip() and 'img.shields.io' not in l and not l.strip().startswith('[![')]
    print('\n'.join(lines[:70]))
    print()
