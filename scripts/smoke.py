"""Checks a running KPI365 deployment from the outside.

    python scripts/smoke.py https://kpi365.vercel.app

Set SMOKE_EMAIL and SMOKE_PASSWORD in your own shell to also check signing in and the refresh cookie;
nothing is stored or printed. Standard library only.
"""
import http.cookiejar
import json
import os
import sys
import urllib.error
import urllib.request

BASE = (sys.argv[1] if len(sys.argv) > 1 else 'http://localhost:5173').rstrip('/')
LOCAL = BASE.startswith('http://localhost') or BASE.startswith('http://127.')
jar = http.cookiejar.CookieJar()
opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
results = []


def request(method, path, body=None, headers=None):
    req = urllib.request.Request(BASE + path, method=method, data=None if body is None else json.dumps(body).encode(),
                                 headers={'Content-Type': 'application/json', **(headers or {})})
    try:
        with opener.open(req, timeout=30) as r:
            return r.status, r.headers, r.read().decode()
    except urllib.error.HTTPError as e:
        return e.code, e.headers, e.read().decode()


def check(name, ok, detail=''):
    results.append(ok is not False)  # a skipped check is not a failure
    print(f"{'PASS' if ok is True else 'SKIP' if ok is None else 'FAIL'}  {name}{'  - ' + detail if detail else ''}")


status, _, body = request('GET', '/login')
check('app_loads', status == 200 and '<div id="root">' in body, f'status {status}')

status, _, body = request('GET', '/reviews/smoke-check')
check('deepLink_servesApp', status == 200 and '<div id="root">' in body, f'status {status}')

status, _, body = request('POST', '/api/auth/refresh')
try:
    code = json.loads(body).get('code')
except ValueError:
    code = None
check('api_reachesBackend', status == 401 and code == 'INVALID_REFRESH', f'status {status}, code {code}')

_, headers, _ = request('GET', '/login')
wanted = ['X-Content-Type-Options', 'Referrer-Policy', 'X-Frame-Options']
missing = [h for h in wanted if not headers.get(h)]
check('headers_present', None if LOCAL else not missing, 'dev server' if LOCAL else ', '.join(missing))

email, password = os.environ.get('SMOKE_EMAIL'), os.environ.get('SMOKE_PASSWORD')
if not (email and password):
    check('refresh_roundTripsThroughVercel', None, 'set SMOKE_EMAIL and SMOKE_PASSWORD to run')
else:
    status, headers, body = request('POST', '/api/auth/login', {'email': email, 'password': password})
    cookie = ' '.join(headers.get_all('Set-Cookie') or [])
    attrs_ok = all(a in cookie for a in ['kpi365_refresh=', 'HttpOnly', 'SameSite=Strict', 'Path=/api/auth']) \
        and (LOCAL or 'Secure' in cookie)
    status2, _, body2 = request('POST', '/api/auth/refresh')
    renewed = status2 == 200 and 'accessToken' in body2
    check('refresh_roundTripsThroughVercel', status == 200 and attrs_ok and renewed,
          f'login {status}, cookie attributes {"ok" if attrs_ok else "wrong"}, refresh {status2}')
    request('POST', '/api/auth/logout')

sys.exit(0 if all(results) else 1)
