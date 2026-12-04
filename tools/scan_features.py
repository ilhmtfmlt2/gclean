"""扫描参考项目，提取所有对宿主类的 hook 点。

用法: py scan_features.py <project_root>
输出: 每个文件里出现的宿主类名 + 该文件的注释/函数名（推测功能）
"""
import glob
import os
import re
import sys
import io

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8', errors='replace')

# 宿主类名特征（红果/漫剧/番茄）
HOST_PATTERNS = [
    re.compile(r'"(com\.(?:dragon|phoenix|kylin)\.read[A-Za-z0-9_.$]*)'),
    re.compile(r'"(com\.bytedance\.(?:ug|polaris)\.[A-Za-z0-9_.$]*)'),
    re.compile(r'Class\.forName\("([A-Za-z0-9_.$]+)"\)'),
]

# 功能关键词（从注释/字符串里识别）
FEATURE_WORDS = [
    '金币', '红包', '挂件', '悬浮', '弹窗', '广告', '开屏', '全屏', '贴片',
    '签到', '奖励', '提现', '倍速', '画质', '清爽', '清屏', '手势', '横屏',
    '状态栏', '导航条', '菜单', '角标', 'splash', 'banner', 'feed', 'pendant',
    'float', 'dialog', 'reward', 'speed', 'resolution', 'refresh', 'comment',
    'integral', 'cash', 'sign', 'task',
]


def extract(path):
    try:
        s = open(path, encoding='utf-8', errors='ignore').read()
    except Exception:
        return None
    if 'hook' not in s.lower() and 'intercept' not in s.lower():
        return None
    classes = set()
    for pat in HOST_PATTERNS:
        for m in pat.finditer(s):
            cn = m.group(1)
            if cn.startswith(('java.', 'android.', 'kotlin.', 'androidx.')):
                continue
            classes.add(cn)
    if not classes:
        return None
    features = set()
    low = s.lower()
    for w in FEATURE_WORDS:
        if w.lower() in low:
            features.add(w)
    return sorted(classes), sorted(features)


def main():
    root = sys.argv[1]
    files = []
    for ext in ('*.kt', '*.java'):
        files += glob.glob(os.path.join(root, '**', ext), recursive=True)
    print(f'== {os.path.basename(root.rstrip(chr(92)))} ({len(files)} files) ==')
    for f in sorted(files):
        if 'Test' in f or 'test' in os.path.basename(f):
            continue
        r = extract(f)
        if not r:
            continue
        classes, feats = r
        rel = os.path.relpath(f, root)
        print(f'\n[{rel}]')
        print(f'  功能词: {", ".join(feats[:12])}')
        for c in classes[:14]:
            print(f'  - {c}')
        if len(classes) > 14:
            print(f'  ... 共 {len(classes)} 个类')


if __name__ == '__main__':
    main()
