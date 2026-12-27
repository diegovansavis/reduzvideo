#!/usr/bin/env node
// Publica o ReduzVídeo no Worker `reduzvideo` (assets estáticos) na Cloudflare do Diego.
import { createHash } from 'node:crypto';
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { gzipSync } from 'node:zlib';
import { dirname, join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = dirname(fileURLToPath(import.meta.url));
const web = join(root, 'web');
const TYPES = { html: 'text/html; charset=utf-8', js: 'text/javascript; charset=utf-8', css: 'text/css; charset=utf-8', json: 'application/json', png: 'image/png', svg: 'image/svg+xml', gif: 'image/gif', mp3: 'audio/mpeg', apk: 'application/vnd.android.package-archive' };
function walk(dir) { return readdirSync(dir).flatMap(n => { const p = join(dir, n); return statSync(p).isDirectory() ? walk(p) : [p]; }); }
const assets = walk(web).map(p => {
  const rel = relative(web, p);
  const bytes = readFileSync(p);
  const ext = rel.split('.').pop();
  const type = TYPES[ext] || 'application/octet-stream';
  const hash = createHash('sha256').update(bytes.toString('base64') + ext + '|' + type).digest('hex').slice(0, 32);
  return { path: '/' + rel, type, size: bytes.length, hash, gz: gzipSync(bytes, { level: 9 }).toString('base64') };
});
function runCloudflare(code) {
  const r = spawnSync('/opt/hatch/bin/cloudflare', ['execute', '--arguments-json', JSON.stringify({ code })], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
  if (r.error) throw new Error('spawn cloudflare: ' + r.error.message);
  const m = (r.stdout || '').match(/\{[\s\S]*\}/);
  if (!m) { process.stdout.write(r.stdout || ''); process.stderr.write(r.stderr || ''); throw new Error('cloudflare sem JSON'); }
  const parsed = JSON.parse(m[0]);
  return JSON.parse(parsed.content[0].text);
}
const manifest = {};
for (const a of assets) manifest[a.path] = { hash: a.hash, size: a.size };
const session = runCloudflare(`async () => {
  const session = await cloudflare.request({ method: 'POST', path: '/accounts/' + accountId + '/workers/scripts/reduzvideo/assets-upload-session', body: { manifest: ${JSON.stringify(manifest)} } });
  return { jwt: session.result.jwt, buckets: session.result.buckets || [] };
}`);
const needed = new Set(session.buckets.flat());
let completionJwt = session.buckets.length ? null : session.jwt;
for (const a of assets.filter(x => needed.has(x.hash))) {
  const up = runCloudflare(`async () => {
    const gz = ${JSON.stringify(a.gz)};
    const bin = atob(gz); const buf = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) buf[i] = bin.charCodeAt(i);
    const stream = new Blob([buf]).stream().pipeThrough(new DecompressionStream('gzip'));
    const raw = new Uint8Array(await new Response(stream).arrayBuffer());
    let out = ''; for (let i = 0; i < raw.length; i += 8192) out += String.fromCharCode(...raw.subarray(i, i + 8192));
    const form = new FormData();
    form.append(${JSON.stringify(a.hash)}, new Blob([btoa(out)], { type: ${JSON.stringify(a.type)} }), ${JSON.stringify(a.path.split('/').pop())});
    const up = await cloudflare.request({ method: 'POST', path: '/accounts/' + accountId + '/workers/assets/upload', query: { base64: true }, headers: { Authorization: 'Bearer ' + ${JSON.stringify(session.jwt)} }, body: form });
    return { jwt: up && up.result ? up.result.jwt : null };
  }`);
  if (up.jwt) completionJwt = up.jwt;
  console.log('uploaded', a.path, a.size);
}
if (!completionJwt) throw new Error('upload sem completion jwt');
const bindings = [{ type: 'assets', name: 'ASSETS' }];
const workerCode = readFileSync(join(root, 'worker.js'), 'utf8');
const put = runCloudflare(`async () => {
  const form = new FormData();
  const metadata = {
    main_module: 'worker.js',
    assets: { jwt: ${JSON.stringify(completionJwt)}, config: { html_handling: 'auto-trailing-slash', run_worker_first: ['/api/*'] } },
    bindings: ${JSON.stringify(bindings)},
    compatibility_date: '2026-12-24',
    workers_dev: true,
  };
  form.append('metadata', new Blob([JSON.stringify(metadata)], { type: 'application/json' }));
  form.append('worker.js', new Blob([${JSON.stringify(workerCode)}], { type: 'application/javascript+module' }), 'worker.js');
  const put = await cloudflare.request({ method: 'PUT', path: '/accounts/' + accountId + '/workers/scripts/reduzvideo', body: form });
  return { ok: !!(put && put.success !== false), errors: put && put.errors };
}`);
console.log(JSON.stringify({ assets: assets.length, put }));
// Garante o subdomínio workers.dev ligado (POST; PUT dá 405 neste auth).
try {
  runCloudflare(`async () => cloudflare.request({ method: 'POST', path: '/accounts/' + accountId + '/workers/scripts/reduzvideo/subdomain', body: { enabled: true, previews_enabled: true } })`);
  console.log('subdomain enabled');
} catch (e) { console.log('subdomain:', e.message); }
