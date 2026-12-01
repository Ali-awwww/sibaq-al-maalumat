// v1.5.8 wiring test — proves the host settings are WIRED end to end, not just displayed.
// Loads the real app.js in a Node vm (two/three/five "phones") with a fake Supabase
// backend shared between them, then drives the real functions:
//   room creation -> guest read -> match start -> timer -> runners -> total-time expiry.
// Run: node tools/test-v158-wiring.mjs   (exit 0 = all pass, exit 1 = any fail)
import fs from 'node:fs';
import vm from 'node:vm';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const APP_JS = fs.readFileSync(path.join(ROOT, 'app.js'), 'utf8');
const QUESTIONS_JS = fs.readFileSync(path.join(ROOT, 'questions.js'), 'utf8');

let PASS = 0;
let FAIL = 0;
const failures = [];
function assert(name, cond, detail = '') {
  if (cond) { PASS += 1; console.log(`  PASS  ${name}`); }
  else { FAIL += 1; failures.push(name); console.log(`  FAIL  ${name}${detail ? ` — ${detail}` : ''}`); }
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// ---------------------------------------------------------------- fake Supabase
const backend = { rooms: [], matches: [], results: [], profiles: [], questions: [], channels: [], failRoomsInsert: null, roomsInsertAttempts: 0 };
let nextId = 1;

class FakeChannel {
  constructor(name) { this.name = name; this.handlers = []; backend.channels.push(this); }
  on(_event, _filter, cb) { this.handlers.push(cb); return this; }
  subscribe() { return this; }
  emit(payload) { for (const h of [...this.handlers]) h(payload); }
}

class FakeQuery {
  constructor(table) {
    this.table = table; this.filters = []; this.op = null; this.payload = null;
    this.selectCols = '*'; this.orderBy = null; this.limitN = null; this.singleMode = null;
  }
  _rows() { if (!backend[this.table]) backend[this.table] = []; return backend[this.table]; }
  select(cols = '*') { this.selectCols = cols; if (!this.op) this.op = 'select'; return this; }
  insert(row) { this.op = 'insert'; this.payload = row; return this; }
  upsert(row) { this.op = 'upsert'; this.payload = row; return this; }
  update(patch) { this.op = 'update'; this.payload = patch; return this; }
  delete() { this.op = 'delete'; return this; }
  eq(col, val) { this.filters.push([col, val, 'eq']); return this; }
  neq(col, val) { this.filters.push([col, val, 'neq']); return this; }
  order(col, opts) { this.orderBy = { col, asc: opts?.ascending !== false }; return this; }
  limit(n) { this.limitN = n; return this; }
  _filtered() {
    let rows = this._rows();
    for (const [c, v, op] of this.filters) rows = rows.filter((r) => (op === 'eq' ? r[c] === v : r[c] !== v));
    if (this.orderBy) {
      const { col, asc } = this.orderBy;
      rows = [...rows].sort((a, b) => (a[col] < b[col] ? -1 : a[col] > b[col] ? 1 : 0) * (asc ? 1 : -1));
    }
    if (this.limitN != null) rows = rows.slice(0, this.limitN);
    return rows;
  }
  _exec() {
    if (this.op === 'insert') {
      backend.roomsInsertAttempts = (backend.roomsInsertAttempts || 0) + 1;
      // Test-only fault injection: make the rooms insert fail (e.g. a missing
      // settings column) so sbCreateRoom's failure path can be proven.
      if (this.table === 'rooms' && backend.failRoomsInsert) {
        return { data: null, error: backend.failRoomsInsert };
      }
      const rows = Array.isArray(this.payload) ? this.payload : [this.payload];
      const inserted = rows.map((r) => ({ id: nextId++, created_at: new Date().toISOString(), ...r }));
      this._rows().push(...inserted);
      return { data: inserted[0], error: null };
    }
    if (this.op === 'upsert') {
      const rows = Array.isArray(this.payload) ? this.payload : [this.payload];
      const out = [];
      for (const r of rows) {
        const existing = r.id != null ? this._rows().find((x) => x.id === r.id) : null;
        if (existing) { Object.assign(existing, r); out.push(existing); }
        else { const row = { id: nextId++, created_at: new Date().toISOString(), ...r }; this._rows().push(row); out.push(row); }
      }
      return { data: out[0], error: null };
    }
    if (this.op === 'update') {
      const rows = this._filtered();
      for (const r of rows) Object.assign(r, this.payload);
      return { data: rows, error: null };
    }
    if (this.op === 'delete') {
      const rows = this._filtered(); const all = this._rows();
      for (const r of rows) { const i = all.indexOf(r); if (i >= 0) all.splice(i, 1); }
      return { data: rows, error: null };
    }
    const rows = this._filtered();
    if (this.singleMode === 'single') {
      if (!rows.length) return { data: null, error: { message: 'No rows' } };
      return { data: rows[0], error: null };
    }
    if (this.singleMode === 'maybeSingle') return { data: rows[0] || null, error: null };
    return { data: rows, error: null };
  }
  single() { this.singleMode = 'single'; return Promise.resolve(this._exec()); }
  maybeSingle() { this.singleMode = 'maybeSingle'; return Promise.resolve(this._exec()); }
  then(res, rej) { return Promise.resolve(this._exec()).then(res, rej); }
}

function makeFakeClient(userId) {
  return {
    auth: {
      getSession: async () => ({ data: { session: { user: { id: userId, email: `${userId}@example.com` } } }, error: null }),
      refreshSession: async () => ({ data: { session: { user: { id: userId } } }, error: null }),
      onAuthStateChange: () => ({ data: { subscription: { unsubscribe() {} } } }),
      signInWithOAuth: async () => ({ data: {}, error: null }),
      signOut: async () => ({}),
    },
    from: (table) => new FakeQuery(table),
    channel: (name) => new FakeChannel(name),
    removeChannel: () => Promise.resolve({}),
  };
}

// ---------------------------------------------------------------- DOM stubs
function makeStorage() {
  const map = new Map();
  return {
    getItem: (k) => (map.has(k) ? map.get(k) : null),
    setItem: (k, v) => { map.set(k, String(v)); },
    removeItem: (k) => { map.delete(k); },
    clear: () => { map.clear(); },
    key: (i) => [...map.keys()][i] ?? null,
    get length() { return map.size; },
  };
}
function makeStyle() {
  const store = {};
  const style = {
    setProperty: (k, v) => { store[k] = String(v); },
    getPropertyValue: (k) => store[k] ?? '',
    removeProperty: (k) => { delete store[k]; },
  };
  return new Proxy(style, {
    get(t, k) { if (k in t) return t[k]; return store[k]; },
    set(t, k, v) { store[k] = v; return true; },
  });
}
function makeEl(tag = 'div') {
  const el = {
    tagName: String(tag).toUpperCase(),
    children: [],
    _listeners: {},
    _qsCache: new Map(),
    classList: {
      _set: new Set(),
      add(...c) { c.forEach((x) => el.classList._set.add(x)); },
      remove(...c) { c.forEach((x) => el.classList._set.delete(x)); },
      toggle(c, force) { const has = el.classList._set.has(c); const next = force !== undefined ? force : !has; if (next) el.classList._set.add(c); else el.classList._set.delete(c); return next; },
      contains(c) { return el.classList._set.has(c); },
    },
    style: makeStyle(),
    dataset: {},
    textContent: '',
    innerHTML: '',
    value: '',
    hidden: false,
    disabled: false,
    _track: null,
    closest(sel) {
      if (sel === '[data-action]') return el.dataset && el.dataset.action ? el : null;
      if (sel === '.track-line') { if (!el._track) el._track = makeEl('div'); return el._track; }
      return null;
    },
    matches() { return false; },
    querySelector(sel) {
      if (!el._qsCache.has(sel)) el._qsCache.set(sel, makeEl());
      return el._qsCache.get(sel);
    },
    querySelectorAll() { return []; },
    getElementsByClassName() { return []; },
    getElementsByTagName() { return []; },
    addEventListener(type, cb) { (el._listeners[type] = el._listeners[type] || []).push(cb); },
    removeEventListener() {},
    appendChild(c) { el.children.push(c); return c; },
    append(...c) { el.children.push(...c); },
    remove() {},
    click() {},
    focus() {},
    blur() {},
    select() {},
    getContext() { return new Proxy({}, { get: () => () => {}, set: () => true }); },
    getBoundingClientRect() { return { width: 100, height: 100, top: 0, left: 0, right: 100, bottom: 100 }; },
    setAttribute(k, v) { el.dataset[k] = v; },
    getAttribute(k) { return el.dataset[k] ?? null; },
    removeAttribute() {},
    scrollIntoView() {},
  };
  return el;
}
function makeDocument() {
  const cache = new Map();
  const byKey = (sel) => {
    const key = String(sel).replace(/^#/, '');
    if (!cache.has(key)) cache.set(key, makeEl());
    return cache.get(key);
  };
  const docEl = makeEl('html');
  const body = makeEl('body');
  const listeners = {};
  const doc = {
    documentElement: docEl,
    body,
    head: makeEl('head'),
    title: '',
    hidden: false,
    visibilityState: 'visible',
    querySelector: (sel) => byKey(sel),
    querySelectorAll: () => [],
    getElementById: (id) => byKey(id),
    getElementsByClassName: () => [],
    getElementsByTagName: () => [],
    createElement: (tag) => makeEl(tag),
    addEventListener(type, cb) { (listeners[type] = listeners[type] || []).push(cb); },
    removeEventListener() {},
    // Test-only: drive the app's real document click handler with a fake target.
    __dispatchClick(target) {
      const event = { target, preventDefault() {}, stopPropagation() {} };
      for (const cb of [...(listeners.click || [])]) cb(event);
    },
  };
  return doc;
}

// ---------------------------------------------------------------- one "phone"
function makeApp(userId, { capacitor = true, launchUrl = null, supabase = true } = {}) {
  const sandbox = {
    console,
    setTimeout, clearTimeout, setInterval, clearInterval, setImmediate,
    performance, URL, URLSearchParams,
    fetch: async () => ({ ok: false, status: 0, json: async () => ({}), text: async () => '' }),
    requestAnimationFrame: (cb) => setTimeout(() => cb(performance.now()), 16),
    cancelAnimationFrame: (id) => clearTimeout(id),
    matchMedia: (q) => ({ matches: false, media: q, addEventListener() {}, removeEventListener() {}, addListener() {}, removeListener() {} }),
    Notification: Object.assign(function Notification() {}, { permission: 'default', requestPermission: async () => 'default' }),
    addEventListener() {}, removeEventListener() {}, dispatchEvent: () => true,
    scrollTo() {}, open: () => null,
    innerWidth: 390, innerHeight: 844, devicePixelRatio: 2,
    localStorage: makeStorage(),
    sessionStorage: makeStorage(),
    navigator: { onLine: true, language: 'ar', userAgent: 'test', clipboard: { writeText: async () => {} } },
    // Native phone = Capacitor WebView (origin https://localhost, no port); web = a real https host.
    location: capacitor
      ? { origin: 'https://localhost', protocol: 'https:', hostname: 'localhost', port: '', pathname: '/', search: '', href: 'https://localhost/', hash: '' }
      : { origin: 'https://sibaq.example.com', protocol: 'https:', hostname: 'sibaq.example.com', port: '', pathname: '/', search: '', href: 'https://sibaq.example.com/', hash: '' },
    SIBAQ_CONFIG: supabase
      ? { SUPABASE_URL: 'https://fake.supabase.co', SUPABASE_ANON_KEY: 'fake-anon-key', GOOGLE_CLIENT_ID: '' }
      : { SUPABASE_URL: '', SUPABASE_ANON_KEY: '', GOOGLE_CLIENT_ID: '' },
    __appUrlOpenHandler: null,
    __fakeClient: makeFakeClient(userId),
    __userId: userId,
  };
  sandbox.document = makeDocument();
  sandbox.window = sandbox;
  if (capacitor) {
    sandbox.Capacitor = {
      // Real Capacitor exposes isNativePlatform(); the app's native detection uses it.
      isNativePlatform: () => true,
      Plugins: {
        App: {
          addListener: (event, cb) => { if (event === 'appUrlOpen') sandbox.__appUrlOpenHandler = cb; return Promise.resolve({ remove: async () => {} }); },
          getLaunchUrl: async () => (launchUrl ? { url: launchUrl } : { url: null }),
        },
        Browser: { open: async () => ({}) },
      },
    };
  }
  const ctx = vm.createContext(sandbox);
  vm.runInContext(QUESTIONS_JS, ctx, { filename: 'questions.js' });
  vm.runInContext(APP_JS, ctx, { filename: 'app.js' });
  // Inject the fake Supabase client + signed-in user (same lexical scope as app.js).
  vm.runInContext(`supabaseClient = __fakeClient; supabaseUser = { id: __userId, email: __userId + '@example.com' };`, ctx);
  // Test-only click driver: dispatches a synthetic click through the app's REAL
  // document click handler (the same handler a finger tap hits on the phone).
  vm.runInContext(`
    window.__clickAction = function (action, value) {
      const el = {
        dataset: { action: action, value: value == null ? '' : String(value) },
        closest: function (sel) { return sel === '[data-action]' ? el : null; },
        matches: function () { return false; },
      };
      document.__dispatchClick(el);
    };
    window.__clickPrimary = function () { __clickAction('confirm-primary'); };
    window.__clickSecondary = function () { __clickAction('confirm-secondary'); };
  `, ctx);
  const run = (code) => vm.runInContext(code, ctx);
  const runAsync = async (code) => { const v = vm.runInContext(code, ctx); return await Promise.resolve(v); };
  const get = (expr) => vm.runInContext(expr, ctx);
  return { ctx, sandbox, run, runAsync, get, userId };
}

// Answer the current question correctly (mcq or order type).
const ANSWER_HELPER = `
  (function answerCurrentCorrectly() {
    const q = state.currentQuestion;
    if (!q) return false;
    if (q.type === 'order') { state.orderPicked = [...(q.correctOrder || [])]; handleAnswer(0); }
    else { handleAnswer(q.correct); }
    return true;
  })()
`;
// ---------------------------------------------------------------- tests
async function main() {
  console.log('== v1.5.9 wiring test ==');
  const tick = () => sleep(60);

  // --- 0. version strings + bank size (verified, not assumed) ---
  console.log('-- versions & bank --');
  const PKG = JSON.parse(fs.readFileSync(path.join(ROOT, 'package.json'), 'utf8'));
  assert('package.json version is 1.5.9', PKG.version === '1.5.9', PKG.version);
  const UPDATE_CHECK_JS = fs.readFileSync(path.join(ROOT, 'update-check.js'), 'utf8');
  assert('update-check CURRENT_VERSION is 1.5.9', UPDATE_CHECK_JS.includes("CURRENT_VERSION = '1.5.9'"), '');
  assert('no v1.5.8 left in app.js', !APP_JS.includes('v1.5.8'), '');
  assert('no v1.5.8 left in update-check.js', !UPDATE_CHECK_JS.includes('1.5.8'), '');
  assert('no v1.5.8 left in index.html', !fs.readFileSync(path.join(ROOT, 'index.html'), 'utf8').includes('v1.5.8'), '');
  assert('no v1.5.8 left in build.gradle', !fs.readFileSync(path.join(ROOT, 'android/app/build.gradle'), 'utf8').includes('1.5.8'), '');
  assert('build.gradle versionCode is 18', fs.readFileSync(path.join(ROOT, 'android/app/build.gradle'), 'utf8').includes('versionCode 18'), '');
  assert('build.gradle versionName is 1.5.9', fs.readFileSync(path.join(ROOT, 'android/app/build.gradle'), 'utf8').includes('versionName "1.5.9"'), '');
  const RELEASE_YML = fs.readFileSync(path.join(ROOT, '.github/workflows/release.yml'), 'utf8');
  assert('release.yml has no v1.5.8 artifact names', !/sibaq-al-maalumat-(web-)?v1\.5\.8/.test(RELEASE_YML) && !/gh release create v1\.5\.8/.test(RELEASE_YML), '');
  assert('release.yml notes mention v1.5.9', RELEASE_YML.includes('v1.5.9'), '');

  const host = makeApp('host-user-1', { capacitor: true });
  const guest = makeApp('guest-user-2', { capacitor: true });
  assert('runtime footer shows v1.5.9', host.get(`document.getElementById('appVersionFooter').textContent`).includes('v1.5.9'), host.get(`document.getElementById('appVersionFooter').textContent`));
  assert('bank is EXACTLY 1000 questions (35 base + 965 extra)', host.get('QUESTION_BANK.length') === 1000, `bank=${host.get('QUESTION_BANK.length')}`);
  assert('bank has 1000 unique questions (no dupes)', host.get(`new Set(QUESTION_BANK.map(q => q.question)).size`) === 1000, '');
  assert('count options are 5/10/15/20/30/50/100/200/500/1000', JSON.stringify(host.get('roomQuestionCountOptions()')) === JSON.stringify([5, 10, 15, 20, 30, 50, 100, 200, 500, 1000]), JSON.stringify(host.get('roomQuestionCountOptions()')));
  assert('count options max IS the full bank', host.get('roomQuestionCountOptions()')[9] === host.get('QUESTION_BANK.length'), '');
  assert('picker shows the full-bank chip "الكل (1000)"', host.get(`roomSettingsPickerHtml()`).includes('الكل (1000)'), '');
  assert('picker puts count chips in a dedicated container', host.get(`roomSettingsPickerHtml()`).includes('room-count-box'), '');
  assert('picker has all three rows', host.get(`roomSettingsPickerHtml()`).includes('عدد الأسئلة') && host.get(`roomSettingsPickerHtml()`).includes('وقت كل سؤال') && host.get(`roomSettingsPickerHtml()`).includes('وقت المباراة كلها'), '');
  // BUG 1 regression (render level): the fresh picker HTML must mark exactly
  // one chip per row as selected — the defaults 10 / 15s / no-limit.
  const selectedInPicker = (html, action) => {
    const out = [];
    for (const m of html.matchAll(new RegExp(`<button[^>]*data-action="${action}"[^>]*>`, 'g'))) {
      if (/ selected/.test(m[0])) out.push(/data-value="([^"]*)"/.exec(m[0])[1]);
    }
    return out;
  };
  const freshPicker = host.get(`roomSettingsPickerHtml()`);
  assert('fresh picker HTML: exactly one count chip selected — the default 10', JSON.stringify(selectedInPicker(freshPicker, 'room-set-count')) === JSON.stringify(['10']), JSON.stringify(selectedInPicker(freshPicker, 'room-set-count')));
  assert('fresh picker HTML: exactly one seconds chip selected — 15', JSON.stringify(selectedInPicker(freshPicker, 'room-set-seconds')) === JSON.stringify(['15']), '');
  assert('fresh picker HTML: exactly one total chip selected — none', JSON.stringify(selectedInPicker(freshPicker, 'room-set-total')) === JSON.stringify(['none']), '');
  // BUG 2: the native app shares a tappable https showcase link, never the
  // raw custom scheme (WhatsApp cannot tap sibaqalmaalumat://).
  assert('native invite link is the tappable https showcase link', host.get(`buildRoomInviteLink('ABC123')`) === 'https://apps-showcase.pages.dev/sibaq/?room=ABC123', host.get(`buildRoomInviteLink('ABC123')`));
  assert('native invite link carries the room code', host.get(`buildRoomInviteLink('WC96HB')`).endsWith('?room=WC96HB'), '');
  assert('native invite link contains NO raw custom scheme', !host.get(`buildRoomInviteLink('ABC123')`).includes('sibaqalmaalumat://'), '');
  assert('showcase invite link parses back to the room code', host.get(`extractRoomCodeFromUrl('https://apps-showcase.pages.dev/sibaq/?room=WC96HB')`) === 'WC96HB', '');
  assert('roomRaceSettings accepts 100', host.get(`JSON.stringify(roomRaceSettings({question_count:100,question_seconds:15,match_seconds:null}))`) === JSON.stringify({ count: 100, seconds: 15, totalSeconds: null }), '');
  assert('roomRaceSettings accepts the full bank 1000', host.get(`roomRaceSettings({question_count:1000,question_seconds:15,match_seconds:null}).count`) === 1000, '');
  assert('roomRaceSettings rejects 1001 -> 10', host.get(`roomRaceSettings({question_count:1001,question_seconds:15,match_seconds:null}).count`) === 10, '');
  assert('roomRaceSettings rejects 0 -> 10', host.get(`roomRaceSettings({question_count:0,question_seconds:15,match_seconds:null}).count`) === 10, '');
  assert('seededPick(100) returns 100 unique questions', host.get(`(() => { const p = seededPick(roomSeed('ABC123'), 100); return p.length === 100 && new Set(p.map(q => q.question)).size === 100; })()`), '');
  assert('seededPick(1000) returns the full bank, unique, no crash', host.get(`(() => { const p = seededPick(roomSeed('ABC123'), 1000); return p.length === 1000 && new Set(p.map(q => q.question)).size === 1000; })()`), '');
  assert('seededPick is deterministic per code', host.get(`JSON.stringify(seededPick(roomSeed('ABC123'), 100).map(q=>q.question)) === JSON.stringify(seededPick(roomSeed('ABC123'), 100).map(q=>q.question))`), '');

  // --- 1. CHOICE-FIRST flow (Supabase): choice dialog shows NO settings ---
  console.log('-- choice-first flow (Supabase) --');
  const hostFlow = host.runAsync(`openRoom()`);
  await tick();
  assert('choice dialog title is Friends Rooms', host.get(`ui.modalTitle.textContent`).includes('غرف الأصدقاء'), host.get(`ui.modalTitle.textContent`));
  assert('choice dialog shows NO settings picker', !host.get(`ui.modalBody.innerHTML`).includes('room-count-box') && !host.get(`ui.modalBody.innerHTML`).includes('عدد الأسئلة'), host.get(`ui.modalBody.innerHTML`).slice(0, 200));
  assert('choice dialog offers Create as primary', host.get(`ui.modalPrimary.textContent`).includes('إنشاء غرفة'), host.get(`ui.modalPrimary.textContent`));
  assert('choice dialog keeps the spectate entry', host.get(`ui.modalBody.innerHTML`).includes('spectate-room'), '');
  // Host picks CREATE -> settings dialog appears.
  host.run(`__clickPrimary();`);
  await tick();
  assert('create -> settings dialog title', host.get(`ui.modalTitle.textContent`).includes('إعدادات المباراة'), host.get(`ui.modalTitle.textContent`));
  assert('settings dialog shows the count container', host.get(`ui.modalBody.innerHTML`).includes('room-count-box'), '');
  assert('settings dialog shows the full-bank chip', host.get(`ui.modalBody.innerHTML`).includes('الكل (1000)'), '');
  assert('settings confirm button creates the room', host.get(`ui.modalPrimary.textContent`).includes('إنشاء الغرفة'), host.get(`ui.modalPrimary.textContent`));
  // Large-count total-time default: pick total 60s first, then 100 questions -> total becomes no-limit.
  host.run(`__clickAction('room-set-total', 60);`);
  await tick();
  assert('total 60s selected', host.get(`pendingRoomSettings.totalSeconds`) === 60, `got ${host.get(`pendingRoomSettings.totalSeconds`)}`);
  host.run(`__clickAction('room-set-count', 100);`);
  await tick();
  assert('count 100 selected', host.get(`pendingRoomSettings.count`) === 100, `got ${host.get(`pendingRoomSettings.count`)}`);
  assert('100 questions auto-defaults total time to no-limit', host.get(`pendingRoomSettings.totalSeconds`) === null, `got ${host.get(`pendingRoomSettings.totalSeconds`)}`);
  // A small count keeps an explicit total: pick 30 + total 300 -> stays 300.
  host.run(`__clickAction('room-set-total', 300);`);
  host.run(`__clickAction('room-set-count', 30);`);
  await tick();
  assert('30 questions keeps explicit total 300', host.get(`pendingRoomSettings.totalSeconds`) === 300, `got ${host.get(`pendingRoomSettings.totalSeconds`)}`);
  host.run(`__clickAction('room-set-count', 100);`);
  await tick();
  assert('back to 100 questions -> total no-limit again', host.get(`pendingRoomSettings.totalSeconds`) === null, '');
  // BUG 1 regression (state -> render link): re-rendering the picker after
  // the clicks must mark the TAPPED chip selected in the HTML itself.
  const pickerAfterClicks = host.get(`roomSettingsPickerHtml()`);
  assert('re-rendered picker after clicks marks count 100 selected', JSON.stringify(selectedInPicker(pickerAfterClicks, 'room-set-count')) === JSON.stringify(['100']), JSON.stringify(selectedInPicker(pickerAfterClicks, 'room-set-count')));
  assert('re-rendered picker after clicks marks seconds 15 selected', JSON.stringify(selectedInPicker(pickerAfterClicks, 'room-set-seconds')) === JSON.stringify(['15']), '');
  assert('re-rendered picker after clicks marks total none selected', JSON.stringify(selectedInPicker(pickerAfterClicks, 'room-set-total')) === JSON.stringify(['none']), '');

  // Confirm creation -> room is created with the chosen settings, then wait for guest.
  host.run(`__clickPrimary();`);
  await tick();
  await tick();
  const createdRoom = backend.rooms[backend.rooms.length - 1];
  assert('room created in Supabase backend', !!createdRoom, '');
  assert('room stores count=100', createdRoom.question_count === 100, `got ${createdRoom.question_count}`);
  assert('room stores seconds=15 (default)', createdRoom.question_seconds === 15, `got ${createdRoom.question_seconds}`);
  assert('room stores total=null (auto no-limit)', createdRoom.match_seconds === null, `got ${createdRoom.match_seconds}`);
  const code100 = createdRoom.code;
  assert('room code is 6 chars', /^[A-Z0-9]{6}$/.test(code100), code100);
  assert('Room Created dialog shows the tappable https invite link', host.get(`ui.modalBody.innerHTML`).includes(`https://apps-showcase.pages.dev/sibaq/?room=${code100}`), host.get(`ui.modalBody.innerHTML`).slice(0, 300));
  assert('Room Created dialog shows NO raw custom-scheme link', !host.get(`ui.modalBody.innerHTML`).includes('sibaqalmaalumat://'), '');
  assert('Room Created dialog still shows the room code for manual join', host.get(`ui.modalBody.innerHTML`).includes(code100), '');
  // "Room Created" confirm -> close it to reach the waiting modal.
  host.run(`__clickSecondary();`);
  await tick();
  assert('waiting modal shows the room settings', host.get(`ui.modalBody.innerHTML`).includes('100 أسئلة'), host.get(`ui.modalBody.innerHTML`).slice(0, 200));

  // --- 1b. sbCreateRoom: a settings-insert failure is VISIBLE, never a silent default room ---
  // (v1.5.8 bug's hiding place: the old code retried the insert WITHOUT the
  // settings columns, so the room came out 10/15/no-limit and the host saw
  // "the settings don't apply". v1.5.9 returns the failure instead.)
  console.log('-- sbCreateRoom failure is visible, never a silent default room --');
  const failHost = makeApp('fail-host-9', { capacitor: true });
  backend.failRoomsInsert = { message: "Could not find the 'question_count' column of 'rooms' in the schema cache" };
  backend.roomsInsertAttempts = 0;
  const roomsBeforeFail = backend.rooms.length;
  const failed = await failHost.runAsync(`window.sibaqSupabase.createRoom('friend', { count: 20, seconds: 20, totalSeconds: 120 })`);
  assert('settings-insert failure returns ok:false (no room)', failed.ok === false, JSON.stringify(failed).slice(0, 200));
  assert('failure reason tells the host the settings could not be saved', /أعمدة الإعدادات|settings columns/.test(failed.reason || ''), failed.reason || '');
  assert('NO silent retry insert happened (exactly 1 insert attempt)', backend.roomsInsertAttempts === 1, `attempts=${backend.roomsInsertAttempts}`);
  assert('no default room was created by the failure', backend.rooms.length === roomsBeforeFail, `rooms=${backend.rooms.length}`);
  backend.failRoomsInsert = null;
  const recovered = await failHost.runAsync(`window.sibaqSupabase.createRoom('friend', { count: 20, seconds: 20, totalSeconds: 120 })`);
  assert('after the fault clears, creation works with the chosen settings', recovered.ok === true && recovered.room.question_count === 20 && recovered.room.question_seconds === 20 && recovered.room.match_seconds === 120, JSON.stringify(recovered).slice(0, 200));

  // --- 2. guest joins the 100-question room via deep link; both sides identical ---
  console.log('-- 100-question race, host + guest --');
  const matchesBefore = backend.matches.length;
  await guest.runAsync(`(async () => { const h = __appUrlOpenHandler; if (h) h({ url: 'sibaqalmaalumat://?room=${code100}' }); })()`);
  await sleep(300);
  assert('exactly one match created', backend.matches.length === matchesBefore + 1, `matches=${backend.matches.length}`);
  assert('guest mode is online', guest.get('state.mode') === 'online', guest.get('state.mode'));
  assert('guest raceTotal is 100 (not 10)', guest.get('state.raceTotal') === 100, `got ${guest.get('state.raceTotal')}`);
  assert('guest has 100 questions', guest.get('state.questions.length') === 100, `got ${guest.get('state.questions.length')}`);
  assert('guest 100 questions are unique', guest.get(`new Set(state.questions.map(q => q.question)).size`) === 100, '');
  assert('guest has NO total-time clock (auto no-limit)', guest.get('state.matchSeconds') === null && guest.get('state.matchTimerId') === null, '');
  await hostFlow; // host wait resolves, host race starts
  assert('host raceTotal is 100', host.get('state.raceTotal') === 100, `got ${host.get('state.raceTotal')}`);
  assert('host has 100 questions', host.get('state.questions.length') === 100, `got ${host.get('state.questions.length')}`);
  const hostQs100 = host.get('JSON.stringify(state.questions.map(q => q.question))');
  const guestQs100 = guest.get('JSON.stringify(state.questions.map(q => q.question))');
  assert('host and guest get the SAME 100 questions', hostQs100 === guestQs100, '');
  assert('host eyebrow shows 100 questions', host.get('ui.raceEyebrow.textContent').includes('100 أسئلة'), host.get('ui.raceEyebrow.textContent'));

  // --- 3. runners with 100 questions: 1% per correct, finish at 100 ---
  console.log('-- runners: 100 questions = 1% per correct --');
  await host.runAsync(ANSWER_HELPER);
  assert('100q progress after 1 correct is 0.1/10', host.get('state.playerProgress') === 0.1, `got ${host.get('state.playerProgress')}`);
  assert('100q track ratio after 1 correct is 0.01', Math.abs(parseFloat(host.get(`ui.playerRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`)) - 0.01) < 0.001, host.get(`ui.playerRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`));
  for (let i = 0; i < 99; i++) {
    await host.runAsync(`advanceQuestion();`);
    await host.runAsync(ANSWER_HELPER);
  }
  assert('100q progress after 100 correct is 10/10', host.get('state.playerProgress') === 10, `got ${host.get('state.playerProgress')}`);
  assert('100q track ratio after 100 correct is 1.0', Math.abs(parseFloat(host.get(`ui.playerRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`)) - 1) < 0.001, '');
  await host.runAsync(`advanceQuestion();`);
  assert('100q race finishes after 100 questions', host.get('state.gameOver') === true, '');

  // --- 4. FULL BANK (1000): host creates, guest joins, identical unique sets ---
  console.log('-- full-bank race (1000 questions) --');
  const room1000 = await host.runAsync(`window.sibaqSupabase.createRoom('friend', { count: 1000, seconds: 15, totalSeconds: null })`);
  assert('full-bank room created', room1000.ok === true && room1000.room.question_count === 1000, JSON.stringify(room1000).slice(0, 200));
  const guest2 = makeApp('guest2-user-4', { capacitor: true });
  const match1000 = await guest2.runAsync(`window.sibaqSupabase.createMatch(${JSON.stringify(room1000.room)}, 'host-user-1', 'friend')`);
  await guest2.runAsync(`window.sibaqSupabase.startOnlineRace(${JSON.stringify(room1000.room)}, ${JSON.stringify(match1000.match)}, 'Host', false)`);
  await host.runAsync(`window.sibaqSupabase.startOnlineRace(${JSON.stringify(room1000.room)}, ${JSON.stringify(match1000.match)}, 'Guest2', true)`);
  assert('full-bank guest raceTotal is 1000', guest2.get('state.raceTotal') === 1000, `got ${guest2.get('state.raceTotal')}`);
  assert('full-bank guest has 1000 questions', guest2.get('state.questions.length') === 1000, `got ${guest2.get('state.questions.length')}`);
  assert('full-bank guest questions are all unique', guest2.get(`new Set(state.questions.map(q => q.question)).size`) === 1000, '');
  assert('full-bank host has 1000 questions', host.get('state.questions.length') === 1000, `got ${host.get('state.questions.length')}`);
  assert('full-bank host and guest get the SAME 1000 questions', host.get('JSON.stringify(state.questions.map(q => q.question))') === guest2.get('JSON.stringify(state.questions.map(q => q.question))'), '');
  await host.runAsync(ANSWER_HELPER);
  assert('1000q progress after 1 correct is 0.01/10', host.get('state.playerProgress') === 0.01, `got ${host.get('state.playerProgress')}`);
  assert('1000q track ratio after 1 correct is 0.001', Math.abs(parseFloat(host.get(`ui.playerRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`)) - 0.001) < 0.0001, host.get(`ui.playerRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`));

  // --- 5. JOIN path (Supabase): no settings shown, host settings govern ---
  // (Fresh room: the 100-question room above is finished by now, and a finished
  // room is no longer joinable — correct app behaviour, not a test artifact.)
  console.log('-- join path: no settings shown, host settings govern --');
  const roomJoin = await host.runAsync(`window.sibaqSupabase.createRoom('friend', { count: 100, seconds: 15, totalSeconds: null })`);
  assert('join-test room created', roomJoin.ok === true && roomJoin.room.question_count === 100, '');
  const codeJoin = roomJoin.room.code;
  const hostQsJoin = host.get(`JSON.stringify(seededPick(roomSeed('${codeJoin}'), 100).map(q => q.question))`);
  const joiner = makeApp('joiner-user-6', { capacitor: true });
  const joinFlow = joiner.runAsync(`openRoom()`);
  await tick();
  assert('joiner choice dialog shows NO settings', !joiner.get(`ui.modalBody.innerHTML`).includes('room-count-box') && !joiner.get(`ui.modalBody.innerHTML`).includes('عدد الأسئلة'), '');
  joiner.run(`__clickSecondary();`); // الانضمام برمز
  await tick();
  assert('joiner sees the code prompt, not settings', joiner.get(`ui.modalBody.innerHTML`).includes('أدخل رمز الغرفة') && !joiner.get(`ui.modalBody.innerHTML`).includes('room-count-box'), joiner.get(`ui.modalBody.innerHTML`).slice(0, 200));
  assert('joiner settings are still the untouched defaults', joiner.get(`JSON.stringify(pendingRoomSettings)`) === JSON.stringify({ count: 10, seconds: 15, totalSeconds: null }), joiner.get(`JSON.stringify(pendingRoomSettings)`));
  joiner.run(`document.getElementById('modalPromptInput').value = '${codeJoin}';`);
  joiner.run(`__clickPrimary();`);
  await sleep(300);
  await joinFlow;
  assert('joiner is online in the host room', joiner.get('state.mode') === 'online', joiner.get('state.mode'));
  assert('joiner raceTotal is the HOST 100, not the joiner default 10', joiner.get('state.raceTotal') === 100, `got ${joiner.get('state.raceTotal')}`);
  assert('joiner has the host 100 questions', joiner.get('state.questions.length') === 100, `got ${joiner.get('state.questions.length')}`);
  assert('joiner questions match the host questions', joiner.get('JSON.stringify(state.questions.map(q => q.question))') === hostQsJoin, '');
  assert('host room record unchanged by the join', backend.rooms.find((r) => r.code === codeJoin).question_count === 100, '');

  // --- 6. LOCAL branch (no Supabase): choice -> create -> settings -> room; join sees no settings ---
  console.log('-- local branch (no Supabase) --');
  const local = makeApp('local-user-7', { capacitor: true, supabase: false });
  const localFlow = local.runAsync(`openRoom()`);
  await tick();
  assert('local choice dialog shows NO settings', !local.get(`ui.modalBody.innerHTML`).includes('room-count-box'), '');
  assert('local choice dialog notes rooms are local-only', local.get(`ui.modalBody.innerHTML`).includes('محلية على هذا الجهاز'), '');
  local.run(`__clickPrimary();`); // إنشاء غرفة
  await tick();
  assert('local create -> settings dialog appears', local.get(`ui.modalBody.innerHTML`).includes('room-count-box'), '');
  local.run(`__clickAction('room-set-count', 50);`);
  local.run(`__clickAction('room-set-seconds', 20);`);
  await tick();
  assert('local settings picked: 50 questions', local.get(`pendingRoomSettings.count`) === 50, '');
  assert('local settings picked: 20s per question', local.get(`pendingRoomSettings.seconds`) === 20, '');
  local.run(`__clickPrimary();`); // إنشاء الغرفة
  await tick();
  await tick();
  // Read the rooms array back through the app's own key (ROOMS_KEY).
  const localRoomList = local.get(`JSON.parse(localStorage.getItem(ROOMS_KEY) || '[]')`);
  assert('local room stored', Array.isArray(localRoomList) && localRoomList.length === 1, JSON.stringify(localRoomList).slice(0, 200));
  assert('local room stores count=50', localRoomList[0].question_count === 50, `got ${localRoomList[0].question_count}`);
  assert('local room stores seconds=20', localRoomList[0].question_seconds === 20, `got ${localRoomList[0].question_seconds}`);
  const localCode = localRoomList[0].code;
  assert('local "Room Created" dialog shows the settings', local.get(`ui.modalBody.innerHTML`).includes('50 أسئلة'), local.get(`ui.modalBody.innerHTML`).slice(0, 200));
  assert('local "Room Created" dialog shows the tappable https invite link', local.get(`ui.modalBody.innerHTML`).includes(`https://apps-showcase.pages.dev/sibaq/?room=${localCode}`), local.get(`ui.modalBody.innerHTML`).slice(0, 300));
  local.run(`__clickPrimary();`); // نسخ الرابط مجدداً -> done
  await tick();
  await localFlow;
  // Same device joins its own local room: choice -> join -> prompt, never settings.
  // (pendingRoomSettings still holds 50 from this device's earlier create step —
  // the join path must not touch it at all, and the room's own 50 governs.)
  const settingsBeforeJoin = local.get(`pendingRoomSettings.count`);
  const localJoinFlow = local.runAsync(`openRoom()`);
  await tick();
  assert('local join choice shows NO settings', !local.get(`ui.modalBody.innerHTML`).includes('room-count-box'), '');
  local.run(`__clickSecondary();`);
  await tick();
  assert('local join shows the code prompt only', local.get(`ui.modalBody.innerHTML`).includes('أدخل رمز الغرفة') && !local.get(`ui.modalBody.innerHTML`).includes('room-count-box'), '');
  local.run(`document.getElementById('modalPromptInput').value = '${localCode}';`);
  local.run(`__clickPrimary();`);
  await tick();
  await localJoinFlow;
  assert('local join finds the room and shows its settings (50)', local.get(`ui.modalBody.innerHTML`).includes('50 أسئلة'), local.get(`ui.modalBody.innerHTML`).slice(0, 300));
  assert('local join path never touches the settings (still the create-step value)', local.get(`pendingRoomSettings.count`) === settingsBeforeJoin, `before=${settingsBeforeJoin} after=${local.get(`pendingRoomSettings.count`)}`);

  // --- 7. profile sheet carries v1.5.9 ---
  console.log('-- profile sheet version --');
  host.run(`openProfile();`);
  await tick();
  assert('profile sheet shows v1.5.9', host.get(`ui.modalBody.innerHTML`).includes('v1.5.9'), host.get(`ui.modalBody.innerHTML`).slice(0, 120));

  // --- 8. reviewer fixes: spectator uses the room's settings; prompt/confirm settle; hint wording ---
  console.log('-- reviewer fixes --');
  // Fix 1: spectating the local 50-question room created above must use 50, not the old hardcoded 10.
  local.run(`startSpectatorMode('${localCode}');`);
  await tick();
  assert('spectator of a local 50-question room uses 50 (not 10)', local.get(`state.raceTotal`) === 50, `got ${local.get(`state.raceTotal`)}`);
  assert('spectator questions are the room\'s 50', local.get(`state.questions.length`) === 50, `got ${local.get(`state.questions.length`)}`);
  assert('spectator questions match the room seed (same 50 for both players)', JSON.stringify(local.get(`state.questions.map((q) => q.id)`)) === JSON.stringify(local.get(`seededPick(roomSeed('${localCode}'), 50).map((q) => q.id)`)), '');
  // Fix 2: the hint must state the total CAN be changed after picking 100+.
  assert('settings hint states the total can be changed afterwards', local.get(`roomSettingsPickerHtml()`).includes('ويمكنك تغييره بعدها'), '');
  // Fix 4: opening a prompt over a pending confirm settles the confirm (no leaked promise).
  local.run(`var __choiceSettled = 'pending'; openRoomChoiceStep().then((v) => { __choiceSettled = String(v); });`);
  await tick();
  await tick();
  local.run(`openSpectatorModal();`);
  await tick();
  await tick();
  assert('opening the spectator prompt settles the pending choice promise (no leak)', local.get(`__choiceSettled`) === 'null', `got ${local.get(`__choiceSettled`)}`);
  local.run(`closeModal();`);
  await tick();

  console.log(`\n== ${PASS} passed, ${FAIL} failed ==`);
  if (FAIL) { console.log('FAILED:', failures.join(', ')); process.exit(1); }
  process.exit(0);
}

main().catch((err) => { console.error('HARNESS ERROR', err); process.exit(1); });
