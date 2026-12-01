// Real-browser click test for Sibaq v1.5.9 — the visual regression test for BUG 1.
//
// Drives the REAL app in headless Chromium (system binary, CDP over the
// built-in WebSocket — no npm dependencies) with a real DOM, real CSS and
// REAL touch taps (Input.dispatchTouchEvent, so :hover sticks the way it
// does after a finger tap on a phone). Asserts not just the `selected`
// CLASS but the PAINTED state: after tapping a chip, its computed
// backgroundImage must still be the green gradient. That is the exact
// failure of v1.5.8: the class was set, but .ghost-button:hover (0,3,0)
// outranked .room-opt.selected (0,2,0), so the tapped chip looked
// unselected/dimmed and the host concluded the settings did not apply.
//
// Two serves:
//   A) the real work/main tree (Supabase branch) — dialog + taps only.
//   B) a /tmp copy with SUPABASE_CONFIGURED=false (app.js byte-identical)
//      — full local E2E to the stored room record.
//
// Run: node tools/test-v159-browser-clicks.mjs   (exit 0 = all pass)
import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawn, execSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const CHROME_CANDIDATES = (() => {
  const out = [];
  const base = path.join(os.homedir(), '.cache', 'ms-playwright');
  try {
    for (const d of fs.readdirSync(base)) {
      const p = path.join(base, d, 'chrome-linux', 'chrome');
      if (fs.existsSync(p)) out.push(p);
    }
  } catch { /* no playwright cache */ }
  for (const name of ['chromium', 'chromium-browser', 'google-chrome', 'google-chrome-stable']) {
    try { out.push(execSync(`which ${name}`, { encoding: 'utf8' }).trim()); } catch { /* not on PATH */ }
  }
  return out.filter(Boolean);
})();
const CHROME = CHROME_CANDIDATES[0];
if (!CHROME) {
  console.error('BROWSER TEST SKIPPED: no Chromium binary found (looked in ~/.cache/ms-playwright and PATH).');
  process.exit(2);
}

const MIME = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json', '.png': 'image/png', '.svg': 'image/svg+xml' };
function serve(dir) {
  const server = http.createServer((req, res) => {
    const url = decodeURIComponent(req.url.split('?')[0]);
    const fp = path.join(dir, url === '/' ? 'index.html' : url);
    if (!fp.startsWith(dir) || !fs.existsSync(fp) || fs.statSync(fp).isDirectory()) { res.writeHead(404); res.end('nf'); return; }
    res.writeHead(200, { 'Content-Type': MIME[path.extname(fp)] || 'application/octet-stream' });
    fs.createReadStream(fp).pipe(res);
  });
  return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve({ server, port: server.address().port })));
}

let PASS = 0, FAIL = 0;
const failures = [];
function assert(name, cond, detail = '') {
  if (cond) { PASS++; console.log(`  PASS  ${name}`); }
  else { FAIL++; failures.push(name); console.log(`  FAIL  ${name}${detail ? ' — ' + detail : ''}`); }
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

class CDP {
  constructor(wsUrl) {
    this.ws = new WebSocket(wsUrl);
    this.id = 0;
    this.pending = new Map();
    this.ready = new Promise((res, rej) => {
      this.ws.onopen = res;
      this.ws.onerror = (e) => rej(new Error('CDP websocket error: ' + (e.message || 'unknown')));
    });
    this.ws.onmessage = (ev) => {
      const msg = JSON.parse(ev.data);
      if (msg.id && this.pending.has(msg.id)) {
        const { res, rej } = this.pending.get(msg.id);
        this.pending.delete(msg.id);
        if (msg.error) rej(new Error(msg.error.message));
        else res(msg.result);
      }
    };
  }
  async send(method, params = {}) {
    await this.ready;
    const id = ++this.id;
    const p = new Promise((res, rej) => this.pending.set(id, { res, rej }));
    this.ws.send(JSON.stringify({ id, method, params }));
    return p;
  }
  async eval(expr) {
    const r = await this.send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true });
    if (r.exceptionDetails) throw new Error('page eval failed: ' + JSON.stringify(r.exceptionDetails).slice(0, 300));
    return r.result ? r.result.value : undefined;
  }
  async waitFor(expr, timeout = 8000) {
    const deadline = Date.now() + timeout;
    for (;;) {
      try { if (await this.eval(expr)) return true; } catch { /* keep waiting */ }
      if (Date.now() > deadline) throw new Error('timeout waiting for: ' + expr);
      await sleep(120);
    }
  }
  async tap(selector) {
    const rect = await this.eval(`(() => { const el = document.querySelector(${JSON.stringify(selector)}); if (!el) return null; el.scrollIntoView({ block: 'center' }); const r = el.getBoundingClientRect(); return { x: r.x + r.width / 2, y: r.y + r.height / 2 }; })()`);
    if (!rect) throw new Error('no element to tap: ' + selector);
    await this.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x: rect.x, y: rect.y, id: 1 }] });
    await this.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
    await sleep(250);
  }
}

async function chipStates(cdp) {
  return cdp.eval(`(() => {
    const out = {};
    for (const action of ['room-set-count', 'room-set-seconds', 'room-set-total']) {
      out[action] = [...document.querySelectorAll('[data-action="' + action + '"]')].map((el) => ({
        value: el.dataset.value, text: el.textContent.trim(),
        selected: el.classList.contains('selected'),
        gradient: getComputedStyle(el).backgroundImage.includes('gradient'),
      }));
    }
    return out;
  })()`);
}
const selOf = (st, a) => st[a].filter((c) => c.selected).map((c) => c.value);
const gradOf = (st, a) => st[a].filter((c) => c.gradient).map((c) => c.value);

async function launch(debugPort, width, height) {
  const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'sibaq-chrome-'));
  const proc = spawn(CHROME, ['--headless=new', '--no-sandbox', '--disable-gpu', `--user-data-dir=${profile}`, `--remote-debugging-port=${debugPort}`, '--window-size=800,600', 'about:blank'], { stdio: 'ignore' });
  const list = await (async () => {
    const deadline = Date.now() + 15000;
    for (;;) {
      try {
        const res = await fetch(`http://127.0.0.1:${debugPort}/json/list`);
        const targets = await res.json();
        const page = targets.find((t) => t.type === 'page');
        if (page) return page;
      } catch { /* not up yet */ }
      if (Date.now() > deadline) throw new Error('Chromium DevTools did not come up');
      await sleep(200);
    }
  })();
  const cdp = new CDP(list.webSocketDebuggerUrl);
  await cdp.send('Runtime.enable');
  await cdp.send('Page.enable');
  await cdp.send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 2, mobile: true });
  await cdp.send('Emulation.setTouchEmulationEnabled', { enabled: true, maxTouchPoints: 5 });
  return { proc, profile, cdp };
}
// Navigate to the app. With native:true, stub window.Capacitor before any
// page script runs, so the app takes its true native (phone) branch.
async function goto(cdp, url, { native = false } = {}) {
  if (native) {
    await cdp.send('Page.addScriptToEvaluateOnNewDocument', { source: `
      window.Capacitor = {
        isNativePlatform: () => true,
        Plugins: {
          App: {
            addListener: (event, cb) => { if (event === 'appUrlOpen') window.__appUrlOpenHandler = cb; return Promise.resolve({ remove: async () => {} }); },
            getLaunchUrl: async () => ({ url: null }),
          },
          Browser: { open: async () => ({}) },
        },
      };` });
  }
  await cdp.send('Page.navigate', { url });
  await cdp.waitFor(`document.readyState === 'complete'`);
  await sleep(1200);
}
async function closeLaunched({ proc, profile }) {
  try { proc.kill('SIGKILL'); } catch { /* already dead */ }
  try { fs.rmSync(profile, { recursive: true, force: true }); } catch { /* ignore */ }
}

async function main() {
  console.log('== v1.5.9 real-browser click test (Chromium: ' + CHROME + ') ==');
  // ---- local copy (identical app code, Supabase disabled) ----
  const LOCAL_COPY = fs.mkdtempSync(path.join(os.tmpdir(), 'sibaq-local-'));
  for (const f of ['app.js', 'index.html', 'styles.css', 'features.css', 'questions.js', 'update-check.js']) {
    fs.copyFileSync(path.join(ROOT, f), path.join(LOCAL_COPY, f));
  }
  fs.writeFileSync(path.join(LOCAL_COPY, 'config.js'), `window.SIBAQ_CONFIG = { SUPABASE_URL: '', SUPABASE_ANON_KEY: '', GOOGLE_CLIENT_ID: '' };\n`);
  assert('local test copy app.js is byte-identical to work/main/app.js',
    fs.readFileSync(path.join(LOCAL_COPY, 'app.js'), 'utf8') === fs.readFileSync(path.join(ROOT, 'app.js'), 'utf8'));

  const real = await serve(ROOT);
  const local = await serve(LOCAL_COPY);

  // ================= A) REAL TREE, Supabase branch, 360px touch =================
  console.log('-- A) real tree (Supabase branch): fresh dialog + real touch taps --');
  const a = await launch(9333, 360, 800);
  await goto(a.cdp, `http://127.0.0.1:${real.port}/index.html`);
  try {
    const footer = await a.cdp.eval(`document.getElementById('appVersionFooter')?.textContent || ''`);
    assert('A: app boots, footer shows v1.5.9', footer.includes('v1.5.9'), footer);
    await a.cdp.tap('[data-action="start-room"]');
    await a.cdp.waitFor(`(document.getElementById('modalTitle')?.textContent || '').includes('غرف الأصدقاء')`);
    const choiceBody = await a.cdp.eval(`document.getElementById('modalBody')?.innerHTML || ''`);
    assert('A: choice dialog has NO settings picker', !choiceBody.includes('room-count-box') && !choiceBody.includes('عدد الأسئلة'));
    await a.cdp.tap('.modal-primary'); // إنشاء غرفة
    await a.cdp.waitFor(`(document.getElementById('modalTitle')?.textContent || '').includes('إعدادات المباراة')`);
    const fresh = await chipStates(a.cdp);
    assert('A: FRESH — count "10" selected AND green', selOf(fresh, 'room-set-count').join(',') === '10' && gradOf(fresh, 'room-set-count').join(',') === '10', JSON.stringify(fresh['room-set-count']));
    assert('A: FRESH — seconds "15" selected AND green', selOf(fresh, 'room-set-seconds').join(',') === '15' && gradOf(fresh, 'room-set-seconds').join(',') === '15', '');
    assert('A: FRESH — total "none" selected AND green', selOf(fresh, 'room-set-total').join(',') === 'none' && gradOf(fresh, 'room-set-total').join(',') === 'none', '');
    assert('A: FRESH — no horizontal overflow at 360px', await a.cdp.eval(`document.documentElement.scrollWidth <= window.innerWidth + 1`), '');
    // Reviewer fix 3: the total-time row must not leave a small lone chip on a
    // second row — with flex-grow the last-row chip stretches to the full row width.
    const totalRows = await a.cdp.eval(`(() => {
      const els = [...document.querySelectorAll('[data-action="room-set-total"]')];
      if (!els.length) return null;
      const container = Math.round(els[0].parentElement.getBoundingClientRect().width);
      const rows = {};
      els.forEach((el) => { const r = el.getBoundingClientRect(); const k = Math.round(r.y); (rows[k] = rows[k] || []).push(Math.round(r.width)); });
      const keys = Object.keys(rows).sort((x, y) => x - y);
      const last = rows[keys[keys.length - 1]];
      return { lastCount: last.length, lastWidth: last[0], container, rows: keys.map((k) => rows[k]) };
    })()`);
    assert('A: total-time row has no small lone orphan chip (last-row chip fills the row)', !totalRows || totalRows.lastCount !== 1 || totalRows.lastWidth >= totalRows.container - 12, JSON.stringify(totalRows));
    // THE BUG-1 REGRESSION: tap a chip — it must STAY visibly green while
    // still hovered by the sticky touch hover (class AND painted gradient).
    await a.cdp.tap('[data-action="room-set-count"][data-value="20"]');
    let st = await chipStates(a.cdp);
    assert('A: TAP 20 -> count "20" selected', selOf(st, 'room-set-count').join(',') === '20', JSON.stringify(selOf(st, 'room-set-count')));
    assert('A: TAP 20 -> count "20" STAYS GREEN (gradient painted under sticky hover)', gradOf(st, 'room-set-count').join(',') === '20', JSON.stringify(gradOf(st, 'room-set-count')));
    assert('A: TAP 20 -> "10" deselected and not green', !selOf(st, 'room-set-count').includes('10') && !gradOf(st, 'room-set-count').includes('10'), '');
    await a.cdp.tap('[data-action="room-set-count"][data-value="1000"]');
    st = await chipStates(a.cdp);
    assert('A: TAP "الكل (1000)" -> selected AND green', selOf(st, 'room-set-count').join(',') === '1000' && gradOf(st, 'room-set-count').join(',') === '1000', JSON.stringify(st['room-set-count']));
    await a.cdp.tap('[data-action="room-set-seconds"][data-value="20"]');
    st = await chipStates(a.cdp);
    assert('A: TAP seconds 20 -> selected AND green', selOf(st, 'room-set-seconds').join(',') === '20' && gradOf(st, 'room-set-seconds').join(',') === '20', '');
    await a.cdp.tap('[data-action="room-set-total"][data-value="60"]');
    st = await chipStates(a.cdp);
    assert('A: TAP total 60 -> selected AND green', selOf(st, 'room-set-total').join(',') === '60' && gradOf(st, 'room-set-total').join(',') === '60', '');
    await a.cdp.tap('[data-action="room-set-count"][data-value="100"]');
    st = await chipStates(a.cdp);
    assert('A: TAP count 100 -> total auto-returns to "none" (selected AND green)', selOf(st, 'room-set-total').join(',') === 'none' && gradOf(st, 'room-set-total').join(',') === 'none', JSON.stringify(st['room-set-total']));
    assert('A: TAP count 100 -> count "100" selected AND green', selOf(st, 'room-set-count').join(',') === '100' && gradOf(st, 'room-set-count').join(',') === '100', '');
  } finally { await closeLaunched(a); }

  // ================= B) LOCAL COPY: full E2E to the stored room record =================
  console.log('-- B) local copy (no Supabase): real taps -> room record in localStorage --');
  const b = await launch(9334, 390, 844);
  await goto(b.cdp, `http://127.0.0.1:${local.port}/index.html`, { native: true });
  try {
    await b.cdp.tap('[data-action="start-room"]');
    await b.cdp.waitFor(`(document.getElementById('modalTitle')?.textContent || '').includes('غرف الأصدقاء')`);
    const choiceB = await b.cdp.eval(`document.getElementById('modalBody')?.innerHTML || ''`);
    assert('B: local choice dialog has NO settings', !choiceB.includes('room-count-box'));
    await b.cdp.tap('.modal-primary'); // إنشاء غرفة
    await b.cdp.waitFor(`(document.getElementById('modalTitle')?.textContent || '').includes('إعدادات المباراة')`);
    await b.cdp.tap('[data-action="room-set-count"][data-value="20"]');
    await b.cdp.tap('[data-action="room-set-seconds"][data-value="20"]');
    await b.cdp.tap('[data-action="room-set-total"][data-value="120"]');
    const picked = await chipStates(b.cdp);
    assert('B: after taps — 20/20/120 selected AND green',
      selOf(picked, 'room-set-count').join(',') === '20' && gradOf(picked, 'room-set-count').join(',') === '20'
      && selOf(picked, 'room-set-seconds').join(',') === '20' && gradOf(picked, 'room-set-seconds').join(',') === '20'
      && selOf(picked, 'room-set-total').join(',') === '120' && gradOf(picked, 'room-set-total').join(',') === '120',
      JSON.stringify(picked));
    await b.cdp.tap('.modal-primary'); // إنشاء الغرفة
    await b.cdp.waitFor(`(document.getElementById('modalTitle')?.textContent || '').includes('تم إنشاء الغرفة')`);
    const createdBody = await b.cdp.eval(`document.getElementById('modalBody')?.innerHTML || ''`);
    assert('B: "Room Created" dialog shows 20 أسئلة', createdBody.includes('20 أسئلة'), createdBody.slice(0, 200));
    assert('B: "Room Created" dialog shows the tappable https invite link', /https:\/\/apps-showcase\.pages\.dev\/sibaq\/\?room=[A-Z0-9]{6}/.test(createdBody), createdBody.slice(0, 300));
    assert('B: "Room Created" dialog shows NO raw custom-scheme link', !createdBody.includes('sibaqalmaalumat://'), '');
    const stored = await b.cdp.eval(`(() => { for (let i = 0; i < localStorage.length; i++) { const v = localStorage.getItem(localStorage.key(i)); if (v && v.includes('question_count')) return JSON.parse(v); } return null; })()`);
    assert('B: a room record is stored in localStorage', Array.isArray(stored) && stored.length === 1, JSON.stringify(stored)?.slice(0, 150));
    if (stored) {
      assert('B: stored room question_count is the TAPPED 20 (not default 10)', stored[0].question_count === 20, `got ${stored[0].question_count}`);
      assert('B: stored room question_seconds is the TAPPED 20 (not default 15)', stored[0].question_seconds === 20, `got ${stored[0].question_seconds}`);
      assert('B: stored room match_seconds is the TAPPED 120', stored[0].match_seconds === 120, `got ${stored[0].match_seconds}`);
    }
    // Join path: choice -> join -> code prompt, never settings.
    await b.cdp.tap('.modal-primary'); // نسخ الرابط مجدداً -> done
    await sleep(400);
    const codeB = stored[0].code;
    await b.cdp.tap('[data-action="start-room"]');
    await b.cdp.waitFor(`(document.getElementById('modalTitle')?.textContent || '').includes('غرف الأصدقاء')`);
    await b.cdp.tap('.modal-secondary'); // الانضمام برمز
    await b.cdp.waitFor(`(document.getElementById('modalBody')?.innerHTML || '').includes('أدخل رمز الغرفة')`);
    const joinBody = await b.cdp.eval(`document.getElementById('modalBody')?.innerHTML || ''`);
    assert('B: join shows the code prompt, never settings', joinBody.includes('أدخل رمز الغرفة') && !joinBody.includes('room-count-box'), joinBody.slice(0, 150));
    await b.cdp.eval(`document.getElementById('modalPromptInput').value = ${JSON.stringify(codeB)};`);
    await b.cdp.tap('.modal-primary');
    await b.cdp.waitFor(`(document.getElementById('modalBody')?.innerHTML || '').includes('20 أسئلة')`);
    assert('B: joining the room shows its stored settings (20 أسئلة)', true, '');
  } finally { await closeLaunched(b); }

  // ================= C) 720px: settings dialog still clean =================
  console.log('-- C) 720px layout --');
  const c = await launch(9335, 720, 900);
  await goto(c.cdp, `http://127.0.0.1:${real.port}/index.html`);
  try {
    await c.cdp.tap('[data-action="start-room"]');
    await c.cdp.waitFor(`(document.getElementById('modalTitle')?.textContent || '').includes('غرف الأصدقاء')`);
    await c.cdp.tap('.modal-primary');
    await c.cdp.waitFor(`(document.getElementById('modalTitle')?.textContent || '').includes('إعدادات المباراة')`);
    assert('C: no horizontal overflow at 720px', await c.cdp.eval(`document.documentElement.scrollWidth <= window.innerWidth + 1`), '');
    const st720 = await chipStates(c.cdp);
    assert('C: 720px fresh — count "10" selected AND green', selOf(st720, 'room-set-count').join(',') === '10' && gradOf(st720, 'room-set-count').join(',') === '10', '');
  } finally { await closeLaunched(c); }

  real.server.close();
  local.server.close();
  fs.rmSync(LOCAL_COPY, { recursive: true, force: true });
  console.log(`\n== ${PASS} passed, ${FAIL} failed ==`);
  if (FAIL) { console.log('FAILED:', failures.join(', ')); process.exit(1); }
  process.exit(0);
}

main().catch((err) => { console.error('BROWSER TEST ERROR', err); process.exit(1); });
