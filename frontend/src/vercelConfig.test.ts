import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

interface Rewrite { source: string; destination: string }
const config = JSON.parse(readFileSync(resolve(__dirname, '../vercel.json'), 'utf-8')) as {
  rewrites: Rewrite[];
  headers: { source: string; headers: { key: string; value: string }[] }[];
};

/** Vercel path patterns (":name*" and "(regex)") as a RegExp, enough to check which rule a path hits. */
function matcher(source: string) {
  const re = source.replace(/:\w+\*/g, '.*').replace(/:\w+/g, '[^/]+');
  return new RegExp(`^${re}$`);
}

function firstRuleFor(path: string) {
  return config.rewrites.find((r) => matcher(r.source).test(path));
}

test('vercelConfig_apiGoesToRailway', () => {
  const rule = firstRuleFor('/api/auth/refresh');
  expect(rule?.destination).toBe('https://kpi365-production.up.railway.app/api/:path*');
});

test('vercelConfig_spaFallback', () => {
  expect(firstRuleFor('/reviews/abc')?.destination).toBe('/index.html');
  expect(firstRuleFor('/accept-invite')?.destination).toBe('/index.html');
  expect(firstRuleFor('/assets/index-abc.js')).toBeUndefined(); // real files are served as they are
});

test('vercelConfig_securityHeaders', () => {
  const all = config.headers.find((h) => h.source === '/(.*)')?.headers.map((h) => h.key) ?? [];
  expect(all).toEqual(expect.arrayContaining(['X-Content-Type-Options', 'Referrer-Policy', 'X-Frame-Options']));
});
