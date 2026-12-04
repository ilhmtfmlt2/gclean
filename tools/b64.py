import sys, base64
sys.stdout.write(base64.b64decode(sys.stdin.read()).decode('utf-8', 'replace'))
