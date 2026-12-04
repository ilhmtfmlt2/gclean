import glob
import os
import sys

d = r'd:\Ai\Gclean\apk\kylin_extract'
needles = [
    b'tryShowLowTakeCashFloatingView',
    b'LowTakeCash',
    b'TakeCashFloating',
    b'cashfloating',
]
for f in glob.glob(os.path.join(d, 'classes*.dex')):
    data = open(f, 'rb').read()
    for needle in needles:
        if needle in data:
            print(os.path.basename(f), needle.decode())

print('done')
