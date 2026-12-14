// اختبار أمان خادم التطوير: يجب ألا يُخدم أي ملف خارج dist/.
// يشغّل server.mjs على منفذ عشوائي ويطلب مسارات حساسة ومسارات التطبيق.
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { readFile, writeFile, rm } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const repoRoot = join(dirname(fileURLToPath(import.meta.url)), '..');
const port = 20000 + Math.floor(Math.random() * 20000);
const base = `http://127.0.0.1:${port}`;
let server;
let originalEnv = null;

before(async () => {
  // احفظ .env الأصلي إن وُجد وأعده بعد الاختبار — لا تمسح ملفاً حقيقياً أبداً.
  try { originalEnv = await readFile(join(repoRoot, '.env')); } catch { originalEnv = null; }
  if (originalEnv === null) {
    await writeFile(join(repoRoot, '.env'), 'TEST_SECRET=do-not-serve\n');
  }
  server = spawn(process.execPath, ['server.mjs'], {
    cwd: repoRoot,
    env: { ...process.env, PORT: String(port) },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  // انتظر حتى يستمع الخادم فعلياً.
  for (let i = 0; i < 50; i++) {
    try {
      const res = await fetch(`${base}/`);
      if (res.status > 0) return;
    } catch { /* لم يبدأ بعد */ }
    await new Promise((r) => setTimeout(r, 100));
  }
  throw new Error('server did not start');
});

after(async () => {
  server?.kill();
  if (originalEnv !== null) {
    await writeFile(join(repoRoot, '.env'), originalEnv);
  } else {
    await rm(join(repoRoot, '.env'), { force: true });
  }
});

async function status(path) {
  const res = await fetch(`${base}${path}`);
  await res.text();
  return res.status;
}

test('التطبيق نفسه ما زال يُخدم', async () => {
  assert.equal(await status('/'), 200);
  assert.equal(await status('/index.html'), 200);
  assert.equal(await status('/app.js'), 200);
  assert.equal(await status('/styles.css'), 200);
});

test('ملفات المستودع الحساسة لا تُخدم', async () => {
  for (const path of [
    '/.git/config',
    '/supabase/confirm-v1513.sql',
    '/.env',
    '/package.json',
    '/server.mjs',
    '/tools/generate-seed.mjs',
  ]) {
    const code = await status(path);
    assert.ok(code === 403 || code === 404, `${path} returned ${code}`);
  }
});

test('مسارات الترميز والالتفاف لا تخرج عن dist', async () => {
  for (const path of [
    '/%2e%2e/package.json',
    '/..%2fpackage.json',
    '/%2eenv',
    '/.%2e/package.json',
    '/dist/../package.json',
    '/....//package.json',
  ]) {
    const code = await status(path);
    assert.ok(code === 403 || code === 404, `${path} returned ${code}`);
  }
});

test('ملف غير موجود يعيد 404 لا index.html', async () => {
  assert.equal(await status('/no-such-file.js'), 404);
});
