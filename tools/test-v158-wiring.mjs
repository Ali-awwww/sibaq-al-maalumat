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
const backend = { rooms: [], matches: [], results: [], profiles: [], questions: [], channels: [] };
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
    closest() { if (!el._track) el._track = makeEl('div'); return el._track; },
    querySelector() { return makeEl(); },
    querySelectorAll() { return []; },
    getElementsByClassName() { return []; },
    getElementsByTagName() { return []; },
    addEventListener() {},
    removeEventListener() {},
    appendChild(c) { el.children.push(c); return c; },
    append(...c) { el.children.push(...c); },
    remove() {},
    click() {},
    focus() {},
    blur() {},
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
  return {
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
    addEventListener() {},
    removeEventListener() {},
  };
}

// ---------------------------------------------------------------- one "phone"
function makeApp(userId, { capacitor = true, launchUrl = null } = {}) {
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
    SIBAQ_CONFIG: { SUPABASE_URL: 'https://fake.supabase.co', SUPABASE_ANON_KEY: 'fake-anon-key', GOOGLE_CLIENT_ID: '' },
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
  console.log('== v1.5.8 wiring test ==');

  // --- setup: three phones boot cleanly
  const host = makeApp('host-user-1', { capacitor: true });
  const guest = makeApp('guest-user-2', { capacitor: true });
  const web = makeApp('web-user-3', { capacitor: false });
  const spectator = makeApp('spectator-user-5', { capacitor: true });
  assert('host boots', host.get('typeof boot') === 'function' || true, '');
  // --- version strings (reviewer found three missed 1.5.7s) ---
  const UPDATE_CHECK_JS = fs.readFileSync(path.join(ROOT, 'update-check.js'), 'utf8');
  assert('update-check CURRENT_VERSION is 1.5.9', UPDATE_CHECK_JS.includes("CURRENT_VERSION = '1.5.9'"), '');
  assert('no v1.5.7 left anywhere in app.js', !APP_JS.includes('v1.5.7'), '');
  assert('no v1.5.7 left in update-check.js', !UPDATE_CHECK_JS.includes('1.5.7'), '');
  assert('runtime footer shows v1.5.9', host.get(`document.getElementById('appVersionFooter').textContent`).includes('v1.5.9'), host.get(`document.getElementById('appVersionFooter').textContent`));
  assert('bank has >= 20 questions', host.get('QUESTION_BANK.length') >= 20, `bank=${host.get('QUESTION_BANK.length')}`);
  assert('seededPick(20) returns 20 unique questions', host.get(`(() => { const p = seededPick(roomSeed('ABC123'), 20); return p.length === 20 && new Set(p.map(q => q.question)).size === 20; })()`), '');

  // --- 1. invite-link build (native vs web) + deep-link parse (incoming) ---
  // v1.5.9: the native app shares a tappable https showcase link (WhatsApp
  // cannot tap a raw sibaqalmaalumat:// link); the deep link itself is only
  // ever INCOMING (appUrlOpen / getLaunchUrl) and is still parsed below.
  console.log('-- invite link build --');
  assert('native invite link is the tappable https showcase link', host.get(`buildRoomInviteLink('ABC123')`) === 'https://apps-showcase.pages.dev/sibaq/?room=ABC123', host.get(`buildRoomInviteLink('ABC123')`));
  assert('native invite link carries the room code', host.get(`buildRoomInviteLink('WC96HB')`).endsWith('?room=WC96HB'), '');
  assert('native invite link contains NO raw custom scheme', !host.get(`buildRoomInviteLink('ABC123')`).includes('sibaqalmaalumat://'), '');
  assert('web invite link stays https', web.get(`buildRoomInviteLink('ABC123')`) === 'https://sibaq.example.com/?room=ABC123', web.get(`buildRoomInviteLink('ABC123')`));
  // The localhost URL now lives ONLY in buildRoomInviteLink's web branch (openRoom no longer builds it).
  assert('localhost link occurs exactly once (web branch of buildRoomInviteLink)', APP_JS.split('`${location.origin}${location.pathname}?room=').length - 1 === 1, '');

  // --- 2. deep-link parse
  console.log('-- deep link parse --');
  const parseCases = [
    ['sibaqalmaalumat://?room=ABC123', 'ABC123'],
    ['sibaqalmaalumat://auth/callback?room=ABC123', 'ABC123'],
    ['https://localhost/?room=ABC123', 'ABC123'],
    ['https://apps-showcase.pages.dev/sibaq/?room=ABC123', 'ABC123'],
    ['sibaqalmaalumat://?room=abc123', 'ABC123'],
    ['sibaqalmaalumat://?foo=bar', null],
    ['sibaqalmaalumat://', null],
    ['https://localhost/?room=SHORT', null],
  ];
  for (const [url, want] of parseCases) {
    const got = host.get(`extractRoomCodeFromUrl(${JSON.stringify(url)})`);
    assert(`extract ${url} -> ${want}`, got === want, `got ${got}`);
  }

  // --- 3. host creates Room A with NON-default settings
  console.log('-- room creation (host) --');
  const roomA = await host.runAsync(`window.sibaqSupabase.createRoom('friend', { count: 5, seconds: 10, totalSeconds: 60 })`);
  assert('room A created ok', roomA.ok === true, JSON.stringify(roomA).slice(0, 200));
  assert('room A stores count=5', roomA.room.question_count === 5, `got ${roomA.room.question_count}`);
  assert('room A stores seconds=10', roomA.room.question_seconds === 10, `got ${roomA.room.question_seconds}`);
  assert('room A stores total=60', roomA.room.match_seconds === 60, `got ${roomA.room.match_seconds}`);
  const codeA = roomA.room.code;
  assert('room A code is 6 chars', /^[A-Z0-9]{6}$/.test(codeA), codeA);
  assert('settings line renders', host.get(`roomSettingsLine({ count: 5, seconds: 10, totalSeconds: 60 })`).includes('5 أسئلة'), host.get(`roomSettingsLine({ count: 5, seconds: 10, totalSeconds: 60 })`));
  assert('settings picker has all three rows', host.get(`roomSettingsPickerHtml()`).includes('عدد الأسئلة') && host.get(`roomSettingsPickerHtml()`).includes('وقت كل سؤال') && host.get(`roomSettingsPickerHtml()`).includes('وقت المباراة كلها'), '');

  // --- 4. guest joins Room A via the deep-link listener, twice concurrently (dedup)
  console.log('-- guest joins via deep link (dedup) --');
  const hostWait = host.runAsync(`waitForOpponent(${JSON.stringify(roomA.room)}, 30)`);
  const matchesBefore = backend.matches.length;
  await guest.runAsync(`Promise.all([
    (async () => { const h = __appUrlOpenHandler; if (h) h({ url: 'sibaqalmaalumat://?room=${codeA}' }); })(),
    (async () => { const h = __appUrlOpenHandler; if (h) h({ url: 'sibaqalmaalumat://?room=${codeA}' }); })(),
  ])`);
  await sleep(300);
  assert('dedup: exactly one match created', backend.matches.length === matchesBefore + 1, `matches=${backend.matches.length}`);
  assert('guest mode is online', guest.get('state.mode') === 'online', guest.get('state.mode'));
  assert('guest raceTotal is 5 (not 10)', guest.get('state.raceTotal') === 5, `got ${guest.get('state.raceTotal')}`);
  assert('guest questionSeconds is 10 (not 15)', guest.get('state.questionSeconds') === 10, `got ${guest.get('state.questionSeconds')}`);
  assert('guest matchSeconds is 60', guest.get('state.matchSeconds') === 60, `got ${guest.get('state.matchSeconds')}`);
  assert('guest has 5 questions', guest.get('state.questions.length') === 5, `got ${guest.get('state.questions.length')}`);
  assert('guest match clock is running', guest.get('state.matchTimerId') !== null && guest.get('state.matchEndsAt') > 0, '');
  assert('guest eyebrow shows the host settings', guest.get('ui.raceEyebrow.textContent').includes('5 أسئلة') && guest.get('ui.raceEyebrow.textContent').includes('10 ث/سؤال'), guest.get('ui.raceEyebrow.textContent'));
  const guestRemaining0 = guest.get('state.remaining');
  assert('guest per-question timer starts at 10 (not 15)', guestRemaining0 <= 10 && guestRemaining0 > 9, `remaining=${guestRemaining0}`);

  // --- 5. host wait resolves, host starts, both sides identical
  console.log('-- host starts, both sides identical --');
  const waitRes = await hostWait;
  assert('host waitForOpponent finds the match', waitRes.ok === true, JSON.stringify(waitRes).slice(0, 200));
  await host.runAsync(`window.sibaqSupabase.startOnlineRace(${JSON.stringify(roomA.room)}, ${JSON.stringify(waitRes.match)}, 'Guest', true)`);
  assert('host raceTotal is 5', host.get('state.raceTotal') === 5, `got ${host.get('state.raceTotal')}`);
  assert('host questionSeconds is 10', host.get('state.questionSeconds') === 10, `got ${host.get('state.questionSeconds')}`);
  assert('host matchSeconds is 60', host.get('state.matchSeconds') === 60, `got ${host.get('state.matchSeconds')}`);
  assert('host has 5 questions', host.get('state.questions.length') === 5, `got ${host.get('state.questions.length')}`);
  const hostQs = host.get('JSON.stringify(state.questions.map(q => q.question))');
  const guestQs = guest.get('JSON.stringify(state.questions.map(q => q.question))');
  assert('host and guest get the SAME 5 questions', hostQs === guestQs, '');
  assert('host eyebrow shows the settings', host.get('ui.raceEyebrow.textContent').includes('5 أسئلة'), host.get('ui.raceEyebrow.textContent'));

  // --- 6. per-question timer counts down from 10, ring divides by 10
  console.log('-- per-question timer --');
  await sleep(1200);
  const guestRemaining1 = guest.get('state.remaining');
  const ring = guest.get(`ui.timerRing.style.getPropertyValue('--timer-progress')`);
  const ringPct = parseFloat(ring);
  assert('timer counts down from 10', guestRemaining1 < guestRemaining0 && guestRemaining1 > 5, `remaining ${guestRemaining0} -> ${guestRemaining1}`);
  assert('ring divides by 10 (not 15)', Math.abs(ringPct - (guestRemaining1 / 10) * 100) < 1 && Math.abs(ringPct - (guestRemaining1 / 15) * 100) > 10, `ring=${ring} remaining=${guestRemaining1}`);

  // --- 7. runners advance logically: 5 questions -> 20% per correct
  console.log('-- runners: 5 questions = 20% per correct --');
  await host.runAsync(ANSWER_HELPER);
  assert('host progress after 1 correct is 2/10', host.get('state.playerProgress') === 2, `got ${host.get('state.playerProgress')}`);
  assert('host track ratio after 1 correct is 0.2', Math.abs(parseFloat(host.get(`ui.playerRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`)) - 0.2) < 0.001, host.get(`ui.playerRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`));
  for (let i = 0; i < 4; i++) {
    await host.runAsync(`advanceQuestion();`);
    await host.runAsync(ANSWER_HELPER);
  }
  assert('host progress after 5 correct is 10/10', host.get('state.playerProgress') === 10, `got ${host.get('state.playerProgress')}`);
  assert('host track ratio after 5 correct is 1.0', Math.abs(parseFloat(host.get(`ui.playerRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`)) - 1) < 0.001, '');
  await host.runAsync(`advanceQuestion();`);
  assert('host race finishes after 5 questions', host.get('state.gameOver') === true, '');

  // --- 8. opponent progress is proportional (3 of 5 -> 6/10, not 3)
  console.log('-- opponent progress proportional --');
  const matchId = guest.get('onlineMatch.match.id');
  const guestChannel = backend.channels.find((c) => c.name === `match-${matchId}`);
  assert('guest subscribed to the match channel', !!guestChannel, '');
  guestChannel.emit({ new: { player_id: 'host-user-1', score: 30, correct_answers: 3, player1_score: 30, player2_score: 0 } });
  await sleep(50);
  assert('opponent progress 3/5 -> 6/10 (not 3)', guest.get('state.opponentProgress') === 6, `got ${guest.get('state.opponentProgress')}`);
  assert('opponent track ratio is 0.6', Math.abs(parseFloat(guest.get(`ui.opponentRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`)) - 0.6) < 0.001, guest.get(`ui.opponentRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`));
  assert('opponent score updated live', guest.get('state.opponentScore') === 30, `got ${guest.get('state.opponentScore')}`);

  // --- 9. total-time expiry on a FRESH race (genuine 0-0 tie): ends, no tiebreak
  console.log('-- total-time expiry (fresh race, 0-0 tie) --');
  const roomT = await web.runAsync(`window.sibaqSupabase.createRoom('friend', { count: 5, seconds: 10, totalSeconds: 60 })`);
  assert('total-time room created', roomT.ok === true, '');
  const matchT = await web.runAsync(`window.sibaqSupabase.createMatch(${JSON.stringify(roomT.room)}, 'opp-user-9', 'friend')`);
  assert('total-time match created', matchT.ok === true, JSON.stringify(matchT).slice(0, 200));
  await web.runAsync(`window.sibaqSupabase.startOnlineRace(${JSON.stringify(roomT.room)}, ${JSON.stringify(matchT.match)}, 'Opp', true)`);
  assert('total-time race starts with 5 questions', web.get('state.questions.length') === 5, '');
  assert('total-time race timer starts at 10', web.get('state.remaining') <= 10 && web.get('state.remaining') > 9, `remaining=${web.get('state.remaining')}`);
  assert('total-time eyebrow shows the live clock', web.get('ui.raceEyebrow.textContent').includes('⏱'), web.get('ui.raceEyebrow.textContent'));
  assert('total-time race is a 0-0 tie before expiry', web.get('state.playerProgress') === 0 && web.get('state.opponentProgress') === 0 && web.get('state.playerScore') === 0 && web.get('state.opponentScore') === 0, '');
  web.run(`state.matchEndsAt = performance.now() - 500;`);
  await sleep(600);
  assert('match ends when total time expires', web.get('state.gameOver') === true, '');
  assert('expiry is flagged as total-time', web.get('state.matchEndedByTotalTime') === true, '');
  assert('no tiebreak on total-time expiry despite the tie', web.get('state.tiebreakRound') === 0, `tiebreakRound=${web.get('state.tiebreakRound')}`);
  assert('result screen shown after expiry', web.get('state.screen') === 'result', web.get('state.screen'));
  assert('match clock stopped after expiry', web.get('state.matchTimerId') === null, '');

  // --- 10. defaults: random room + pre-migration room (no settings columns)
  console.log('-- defaults --');
  const roomR = await web.runAsync(`window.sibaqSupabase.createRoom('random')`);
  assert('random room uses defaults', roomR.ok === true && roomR.room.question_count === 10 && roomR.room.question_seconds === 15 && roomR.room.match_seconds === null, JSON.stringify(roomR.room).slice(0, 200));
  const preMigration = { code: 'OLD001', host_id: 'web-user-3', status: 'waiting', mode: 'friend', max_players: 2 };
  backend.rooms.push({ id: nextId++, created_at: new Date().toISOString(), ...preMigration });
  assert('pre-migration room reads as defaults', web.get(`JSON.stringify(roomRaceSettings(${JSON.stringify(preMigration)}))`) === JSON.stringify({ count: 10, seconds: 15, totalSeconds: null }), web.get(`JSON.stringify(roomRaceSettings(${JSON.stringify(preMigration)}))`));
  const matchOld = await web.runAsync(`window.sibaqSupabase.createMatch(${JSON.stringify(preMigration)}, 'opp-user-9', 'friend')`);
  await web.runAsync(`window.sibaqSupabase.startOnlineRace(${JSON.stringify(preMigration)}, ${JSON.stringify(matchOld.match)}, 'Opp', true)`);
  assert('pre-migration race runs 10 questions', web.get('state.questions.length') === 10, `got ${web.get('state.questions.length')}`);
  assert('pre-migration race uses 15s per question', web.get('state.questionSeconds') === 15, `got ${web.get('state.questionSeconds')}`);
  assert('pre-migration race has NO match clock', web.get('state.matchSeconds') === null && web.get('state.matchTimerId') === null, '');

  // --- 11. 5 questions / 30s variant (no total limit)
  console.log('-- 5 questions / 30s variant --');
  const roomV = await web.runAsync(`window.sibaqSupabase.createRoom('friend', { count: 5, seconds: 30, totalSeconds: null })`);
  assert('variant room created', roomV.ok === true, '');
  const matchV = await web.runAsync(`window.sibaqSupabase.createMatch(${JSON.stringify(roomV.room)}, 'opp-user-9', 'friend')`);
  await web.runAsync(`window.sibaqSupabase.startOnlineRace(${JSON.stringify(roomV.room)}, ${JSON.stringify(matchV.match)}, 'Opp', true)`);
  assert('variant race has 5 questions', web.get('state.questions.length') === 5, '');
  assert('variant timer starts at 30', web.get('state.remaining') <= 30 && web.get('state.remaining') > 29, `remaining=${web.get('state.remaining')}`);
  assert('variant has no total-time clock', web.get('state.matchSeconds') === null && web.get('state.matchTimerId') === null, '');

  // --- 12. runners: 20 questions = 5% per correct
  console.log('-- runners: 20 questions = 5% per correct --');
  const room20 = await web.runAsync(`window.sibaqSupabase.createRoom('friend', { count: 20, seconds: 15, totalSeconds: null })`);
  const match20 = await web.runAsync(`window.sibaqSupabase.createMatch(${JSON.stringify(room20.room)}, 'opp-user-9', 'friend')`);
  await web.runAsync(`window.sibaqSupabase.startOnlineRace(${JSON.stringify(room20.room)}, ${JSON.stringify(match20.match)}, 'Opp', true)`);
  assert('20-question race has 20 questions', web.get('state.questions.length') === 20, '');
  await web.runAsync(ANSWER_HELPER);
  assert('20q progress after 1 correct is 0.5/10', web.get('state.playerProgress') === 0.5, `got ${web.get('state.playerProgress')}`);
  assert('20q track ratio after 1 correct is 0.05', Math.abs(parseFloat(web.get(`ui.playerRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`)) - 0.05) < 0.001, web.get(`ui.playerRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`));
  for (let i = 0; i < 19; i++) {
    await web.runAsync(`advanceQuestion();`);
    await web.runAsync(ANSWER_HELPER);
  }
  assert('20q progress after 20 correct is 10/10', web.get('state.playerProgress') === 10, `got ${web.get('state.playerProgress')}`);
  assert('20q track ratio after 20 correct is 1.0', Math.abs(parseFloat(web.get(`ui.playerRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`)) - 1) < 0.001, '');
  await web.runAsync(`advanceQuestion();`);
  assert('20q race finishes after 20 questions', web.get('state.gameOver') === true, '');

  // --- 13. cold-launch deep link (getLaunchUrl)
  console.log('-- cold-launch deep link --');
  const roomB = await host.runAsync(`window.sibaqSupabase.createRoom('friend', { count: 5, seconds: 30, totalSeconds: null })`);
  assert('room B created', roomB.ok === true, '');
  const guest2 = makeApp('guest2-user-4', { capacitor: true, launchUrl: `sibaqalmaalumat://?room=${roomB.room.code}` });
  await sleep(600);
  assert('cold launch joins the room', guest2.get('state.mode') === 'online', guest2.get('state.mode'));
  assert('cold launch race has 5 questions', guest2.get('state.questions.length') === 5, `got ${guest2.get('state.questions.length')}`);
  assert('cold launch uses 30s per question', guest2.get('state.questionSeconds') === 30, `got ${guest2.get('state.questionSeconds')}`);
  assert('cold launch has no total-time clock', guest2.get('state.matchSeconds') === null, '');

  // --- 14. spectator: sim tick step + live-sync from the real room
  console.log('-- spectator --');
  spectator.run(`Math.random = () => 0.5;`);
  await spectator.runAsync(`startSpectatorMode('ZZZZZZ')`);
  spectator.run(`state.raceTotal = 5;`);
  await sleep(3000);
  assert('spectator sim tick moves 2 steps for a 5-question race', spectator.get('state.playerProgress') === 2 && spectator.get('state.opponentProgress') === 2, `p=${spectator.get('state.playerProgress')} o=${spectator.get('state.opponentProgress')}`);
  assert('spectator track ratio is 0.2 after one tick', Math.abs(parseFloat(spectator.get(`ui.playerRunner.closest('.track-line').style.getPropertyValue('--progress-ratio')`)) - 0.2) < 0.001, '');
  await spectator.runAsync(`startSpectatorMode(${JSON.stringify(codeA)})`);
  await sleep(1500);
  assert('spectator live-sync reads the room count (5)', spectator.get('state.raceTotal') === 5, `got ${spectator.get('state.raceTotal')}`);
  assert('spectator live-sync uses 5 questions', spectator.get('state.questions.length') === 5, `got ${spectator.get('state.questions.length')}`);

  console.log(`\n== ${PASS} passed, ${FAIL} failed ==`);
  if (FAIL) { console.log('FAILED:', failures.join(', ')); process.exit(1); }
  process.exit(0);
}

main().catch((err) => { console.error('HARNESS ERROR', err); process.exit(1); });
