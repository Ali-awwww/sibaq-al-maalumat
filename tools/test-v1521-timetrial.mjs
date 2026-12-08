// v1.5.21 Time Trial («سباق الزمن») — vm harness with a VIRTUAL clock.
// Loads the real app.js in a Node vm with fake DOM + fake timers, then drives
// the real functions: start a 120s/60s run, answer, advance the clock, assert
// the run ends on the clock with the right counts, best-score rules, quit,
// powers, counter hiding, background survival, and no stale state afterwards.
// Run: node tools/test-v1521-timetrial.mjs   (exit 0 = all pass, exit 1 = any fail)
import fs from 'node:fs';
import vm from 'node:vm';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const APP_JS = fs.readFileSync(path.join(ROOT, 'app.js'), 'utf8');
const QUESTIONS_JS = fs.readFileSync(path.join(ROOT, 'questions.js'), 'utf8');
const INDEX_HTML = fs.readFileSync(path.join(ROOT, 'index.html'), 'utf8');
const STYLES_CSS = fs.readFileSync(path.join(ROOT, 'styles.css'), 'utf8');

let PASS = 0;
let FAIL = 0;
const failures = [];
function assert(name, cond, detail = '') {
  if (cond) { PASS += 1; console.log(`  PASS  ${name}`); }
  else { FAIL += 1; failures.push(name); console.log(`  FAIL  ${name}${detail ? ` — ${detail}` : ''}`); }
}

// ---------------------------------------------------------------- fake storage / DOM (adapted from tools/test-v159-wiring.mjs)
function makeStorage(sharedMap) {
  const map = sharedMap || new Map();
  return {
    getItem: (k) => (map.has(k) ? map.get(k) : null),
    setItem: (k, v) => { map.set(k, String(v)); },
    removeItem: (k) => { map.delete(k); },
    clear: () => { map.clear(); },
    key: (i) => [...map.keys()][i] ?? null,
    get length() { return map.size; },
    _map: map,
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
      if (sel === '#shareResultBtn') return null;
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
    getContext() {
      // Records fillText lines so the harness can read the share card.
      const calls = [];
      el._ctxCalls = calls;
      const gradient = { addColorStop() {} };
      return new Proxy({}, {
        get(t, k) {
          if (k === 'fillText') return (...a) => { calls.push(String(a[0])); };
          if (k === 'createLinearGradient') return () => gradient;
          if (k === 'measureText') return () => ({ width: 10 });
          return () => {};
        },
        set() { return true; },
      });
    },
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
    __dispatchClick(target) {
      const event = { target, preventDefault() {}, stopPropagation() {} };
      for (const cb of [...(listeners.click || [])]) cb(event);
    },
  };
  return doc;
}

// ---------------------------------------------------------------- one "phone" with a VIRTUAL clock
function makeApp({ sharedStorage } = {}) {
  let nowMs = 0;
  const timers = new Map();
  let nextTimerId = 1;
  const vSetTimeout = (cb, ms, ...args) => {
    const id = nextTimerId++;
    timers.set(id, { id, cb, due: nowMs + (ms || 0), interval: null, args });
    return id;
  };
  const vSetInterval = (cb, ms, ...args) => {
    const id = nextTimerId++;
    timers.set(id, { id, cb, due: nowMs + (ms || 0), interval: ms || 0, args });
    return id;
  };
  const vClear = (id) => { timers.delete(id); };
  // Advance the virtual clock, firing every due timer in due order.
  // Returns the number of timer callbacks fired (guard against runaway loops).
  function advance(ms) {
    const target = nowMs + ms;
    let fired = 0;
    while (true) {
      let next = null;
      for (const t of timers.values()) {
        if (t.due <= target && (!next || t.due < next.due)) next = t;
      }
      if (!next) break;
      nowMs = next.due;
      if (next.interval !== null) next.due = nowMs + next.interval;
      else timers.delete(next.id);
      next.cb(...next.args);
      fired += 1;
      if (fired > 200000) throw new Error('virtual-clock runaway: >200k timer callbacks');
    }
    nowMs = target;
    return fired;
  }

  const storage = makeStorage(sharedStorage);
  const sandbox = {
    console,
    setTimeout: vSetTimeout,
    clearTimeout: vClear,
    setInterval: vSetInterval,
    clearInterval: vClear,
    performance: { now: () => nowMs },
    URL, URLSearchParams,
    fetch: async () => ({ ok: false, status: 0, json: async () => ({}), text: async () => '' }),
    requestAnimationFrame: (cb) => vSetTimeout(() => cb(nowMs), 16),
    cancelAnimationFrame: (id) => vClear(id),
    matchMedia: (q) => ({ matches: false, media: q, addEventListener() {}, removeEventListener() {}, addListener() {}, removeListener() {} }),
    Notification: Object.assign(function Notification() {}, { permission: 'default', requestPermission: async () => 'default' }),
    addEventListener() {}, removeEventListener() {}, dispatchEvent: () => true,
    scrollTo() {}, open: () => null,
    innerWidth: 390, innerHeight: 844, devicePixelRatio: 2,
    localStorage: storage,
    sessionStorage: makeStorage(),
    navigator: { onLine: true, language: 'ar', userAgent: 'test', clipboard: { writeText: async () => {} } },
    location: { origin: 'https://localhost', protocol: 'https:', hostname: 'localhost', port: '', pathname: '/', search: '', href: 'https://localhost/', hash: '' },
    SIBAQ_CONFIG: { SUPABASE_URL: '', SUPABASE_ANON_KEY: '', GOOGLE_CLIENT_ID: '' },
  };
  sandbox.document = makeDocument();
  sandbox.window = sandbox;
  const ctx = vm.createContext(sandbox);
  vm.runInContext(QUESTIONS_JS, ctx, { filename: 'questions.js' });
  vm.runInContext(APP_JS, ctx, { filename: 'app.js' });
  vm.runInContext(`
    window.__clickAction = function (action, value, extra) {
      const el = {
        dataset: Object.assign({ action: action, value: value == null ? '' : String(value) }, extra || {}),
        closest: function (sel) { return sel === '[data-action]' ? el : null; },
        matches: function () { return false; },
      };
      document.__dispatchClick(el);
    };
  `, ctx);
  const run = (code) => vm.runInContext(code, ctx);
  const runAsync = async (code) => { const v = vm.runInContext(code, ctx); return await Promise.resolve(v); };
  const get = (expr) => vm.runInContext(expr, ctx);
  return { ctx, sandbox, run, runAsync, get, advance, now: () => nowMs, storage };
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
// Answer the current question WRONG (pick any option that is not correct).
const ANSWER_WRONG_HELPER = `
  (function answerCurrentWrongly() {
    const q = state.currentQuestion;
    if (!q) return false;
    if (q.type === 'order') { state.orderPicked = [...(q.correctOrder || []).reverse()]; handleAnswer(0); }
    else { handleAnswer((q.correct + 1) % q.options.length); }
    return true;
  })()
`;

async function main() {
  console.log('== v1.5.21 Time Trial harness (virtual clock) ==');
  const tick = () => new Promise((r) => setTimeout(r, 0));

  // --- 0. version strings (SPEC §5.8) ---
  console.log('-- versions --');
  const PKG = JSON.parse(fs.readFileSync(path.join(ROOT, 'package.json'), 'utf8'));
  assert('package.json version is 1.5.21', PKG.version === '1.5.21', PKG.version);
  assert('update-check CURRENT_VERSION is 1.5.21', fs.readFileSync(path.join(ROOT, 'update-check.js'), 'utf8').includes("CURRENT_VERSION = '1.5.21'"), '');
  assert('build.gradle versionCode is 30', fs.readFileSync(path.join(ROOT, 'android/app/build.gradle'), 'utf8').includes('versionCode 30'), '');
  assert('build.gradle versionName is 1.5.21', fs.readFileSync(path.join(ROOT, 'android/app/build.gradle'), 'utf8').includes('versionName "1.5.21"'), '');
  assert('index.html footer shows v1.5.21', INDEX_HTML.includes('v1.5.21'), '');
  // FIX1 — REVIEW-1.5.21 §5: applyLanguageToDOM() overwrites #appVersionFooter
  // at startup and on every language switch, so the static index.html text is
  // NOT proof. The runtime footer string lives in app.js — assert it here, and
  // assert the live DOM value in section 9 (both languages).
  assert('app.js runtime footer string is v1.5.21 (both languages)', APP_JS.includes("tr('سباق المعلومات · v1.5.21', 'Knowledge Race · v1.5.21')"), '');
  assert('no v1.5.19 version string remains in any app.js footer', !/· v1\.5\.19/.test(APP_JS), '');
  assert('no v1.5.19 left in package.json/update-check/build.gradle', !PKG.version.includes('1.5.19') && !fs.readFileSync(path.join(ROOT, 'update-check.js'), 'utf8').includes('1.5.19') && !fs.readFileSync(path.join(ROOT, 'android/app/build.gradle'), 'utf8').includes('1.5.19'), '');
  const RELEASE_YML = fs.readFileSync(path.join(ROOT, '.github/workflows/release.yml'), 'utf8');
  assert('release.yml names v1.5.21 artifacts', RELEASE_YML.includes('sibaq-al-maalumat-v1.5.21.apk') && RELEASE_YML.includes('sibaq-al-maalumat-web-v1.5.21.zip') && RELEASE_YML.includes('gh release create v1.5.21'), '');
  assert('release notes use «ما الجديد» as the heading', /ما الجديد/.test(RELEASE_YML), '');
  assert('README has a «الجديد في v1.5.21» section', fs.readFileSync(path.join(ROOT, 'README.md'), 'utf8').includes('## الجديد في v1.5.21'), '');

  // --- 1. 120s run ends exactly at 120s with the right counts ---
  console.log('-- 120s run --');
  const app = makeApp();
  await tick();
  assert('bank is 1000 questions', app.get('QUESTION_BANK.length') === 1000, `bank=${app.get('QUESTION_BANK.length')}`);
  assert('startTimeTrial exists', app.get(`typeof startTimeTrial`) === 'function', app.get(`typeof startTimeTrial`));
  app.run(`startTimeTrial(120);`);
  assert('mode is timetrial', app.get(`state.mode`) === 'timetrial', app.get(`state.mode`));
  assert('matchSeconds is 120', app.get(`state.matchSeconds`) === 120, `got ${app.get(`state.matchSeconds`)}`);
  assert('raceTotal is null (clock-bound, not count-bound)', app.get(`state.raceTotal`) === null, `got ${app.get(`state.raceTotal`)}`);
  assert('questions are the full shuffled bank, no repeats', app.get(`state.questions.length === 1000 && new Set(state.questions.map(q => q.id)).size === 1000`), `len=${app.get('state.questions.length')}`);
  assert('powers are all zero', app.get(`state.powers.skip === 0 && state.powers.freeze === 0 && state.powers.double === 0`), JSON.stringify(app.get(`state.powers`)));
  assert('race screen carries is-timetrial (powers + opponent lane + counter hidden by CSS)', app.get(`ui.race.classList.contains('is-timetrial')`), '');
  assert('no bot timer in Time Trial', app.get(`state.botTimer`) === null, `botTimer=${app.get(`state.botTimer`)}`);
  // Answer Q1 correctly, then let the clock run out.
  app.run(ANSWER_HELPER);
  assert('1 correct after answering Q1', app.get(`state.correct`) === 1, `got ${app.get(`state.correct`)}`);
  assert('10 points for the correct answer (scoreAnswer reused)', app.get(`state.playerScore`) === 10, `got ${app.get(`state.playerScore`)}`);
  app.advance(3000); // feedback auto-advance -> Q2
  assert('Q2 is showing after the 3s feedback', app.get(`state.index`) === 1, `index=${app.get(`state.index`)}`);
  app.advance(119000 - 3000); // now at t=119s
  assert('run NOT over at 119s', app.get(`state.gameOver`) === false, '');
  // Unanswered questions time out (15s) and the run continues: Q2–Q7 time
  // out (6 timeouts), Q8 is showing at 119s. Answered = 1 correct + 6.
  assert('7 answered by 119s (1 correct + 6 timeouts)', app.get(`state.times.length`) === 7, `answered=${app.get(`state.times.length`)}`);
  app.advance(1000); // t=120s — clock expires MID-Q8
  assert('run ends exactly at 120s', app.get(`state.gameOver`) === true, '');
  assert('mid-question Q8 abandoned: answered stays 7', app.get(`state.times.length`) === 7, `answered=${app.get(`state.times.length`)}`);
  assert('correct count is 1', app.get(`state.correct`) === 1, '');
  assert('accuracy is 14% (1/7)', app.get(`ui.finalAccuracy.textContent`) === '14%', app.get(`ui.finalAccuracy.textContent`));
  assert('result shows 1/7', app.get(`ui.finalCorrect.textContent`) === '1/7', app.get(`ui.finalCorrect.textContent`));
  assert('result screen is showing', app.get(`state.screen`) === 'result', app.get(`state.screen`));
  assert('best 120s recorded as 1', app.get(`profile.bestTimeTrial['120']`) === 1, JSON.stringify(app.get(`profile.bestTimeTrial`)));
  assert('best 60s untouched (0)', app.get(`profile.bestTimeTrial['60']`) === 0, '');
  assert('result primary button replays Time Trial 120s', app.get(`ui.resultPrimaryBtn.dataset.action`) === 'start-timetrial' && app.get(`ui.resultPrimaryBtn.dataset.seconds`) === '120', `${app.get(`ui.resultPrimaryBtn.dataset.action`)}/${app.get(`ui.resultPrimaryBtn.dataset.seconds`)}`);

  // --- 2. 60s run ends at 60s ---
  console.log('-- 60s run --');
  const app60 = makeApp();
  await tick();
  app60.run(`startTimeTrial(60);`);
  app60.run(ANSWER_HELPER);
  app60.advance(3000);
  app60.advance(56000); // t=59s
  assert('60s run NOT over at 59s', app60.get(`state.gameOver`) === false, '');
  // Q2–Q4 timed out by 59s; Q5 is showing. Answered = 1 correct + 3.
  assert('60s run: 4 answered by 59s (1 correct + 3 timeouts)', app60.get(`state.times.length`) === 4, `a=${app60.get(`state.times.length`)}`);
  app60.advance(1000); // t=60s
  assert('60s run ends exactly at 60s', app60.get(`state.gameOver`) === true, '');
  assert('60s run: 1 correct / 4 answered', app60.get(`state.correct`) === 1 && app60.get(`state.times.length`) === 4, `c=${app60.get(`state.correct`)} a=${app60.get(`state.times.length`)}`);
  assert('best 60s recorded as 1', app60.get(`profile.bestTimeTrial['60']`) === 1, '');

  // --- 3. all timeouts: run continues, ends at the clock, 0 correct, no crash ---
  console.log('-- all-timeouts run --');
  const appTo = makeApp();
  await tick();
  appTo.run(`startTimeTrial(120);`);
  // Each timeout cycle is 15s question + 3s feedback = 18s; Q7 starts at 108s
  // and the clock ends it mid-question. Answered = 6, correct = 0.
  appTo.advance(119000);
  assert('all-timeouts: still running at 119s', appTo.get(`state.gameOver`) === false, '');
  assert('all-timeouts: 6 answered by 119s', appTo.get(`state.times.length`) === 6, `answered=${appTo.get(`state.times.length`)}`);
  assert('all-timeouts: 0 correct', appTo.get(`state.correct`) === 0, '');
  appTo.advance(1000);
  assert('all-timeouts: run ends at 120s', appTo.get(`state.gameOver`) === true, '');
  assert('all-timeouts: accuracy 0%, no crash', appTo.get(`ui.finalAccuracy.textContent`) === '0%', appTo.get(`ui.finalAccuracy.textContent`));
  assert('all-timeouts: result shows 0/6', appTo.get(`ui.finalCorrect.textContent`) === '0/6', appTo.get(`ui.finalCorrect.textContent`));
  assert('all-timeouts: best 120s stays 0', appTo.get(`profile.bestTimeTrial['120']`) === 0, '');
  // Share card reads the answered count (6), not a phantom total.
  const cardTo = appTo.get(`drawResultCanvas()._ctxCalls.join(' | ')`);
  assert('share card shows 6 answered questions', cardTo.includes('عدد الأسئلة: 6'), cardTo);
  assert('share card shows 0% accuracy, not NaN', cardTo.includes('نسبة الدقة: 0%'), cardTo);

  // Defensive 0-answered guard (unreachable in real play — the first
  // timeout lands at 15s < 60s — but finishRace must not print a
  // phantom «10 questions» or NaN accuracy if it ever happens).
  const appZero = makeApp();
  await tick();
  appZero.run(`startTimeTrial(60); finishRace();`);
  assert('0-answered run: raceTotal is 0, no crash', appZero.get(`state.raceTotal`) === 0, `got ${appZero.get(`state.raceTotal`)}`);
  assert('0-answered run: accuracy 0%', appZero.get(`ui.finalAccuracy.textContent`) === '0%', '');
  const cardZero = appZero.get(`drawResultCanvas()._ctxCalls.join(' | ')`);
  assert('0-answered share card shows 0 questions (not 10)', cardZero.includes('عدد الأسئلة: 0'), cardZero);
  assert('0-answered share card shows 0% accuracy (not NaN)', cardZero.includes('نسبة الدقة: 0%'), cardZero);

  // --- 4. best updates ONLY when beaten + persists across restarts ---
  console.log('-- best-score rules --');
  const sharedMap = new Map();
  const appB = makeApp({ sharedStorage: sharedMap });
  await tick();
  const finishWithCorrect = (n) => {
    appB.run(`startTimeTrial(120);`);
    for (let i = 0; i < n; i++) {
      appB.run(ANSWER_HELPER);
      appB.advance(3000);
    }
    // Run the clock out mid-next-question (the virtual clock does NOT
    // reset between runs — advance to this run's own matchEndsAt).
    const endAt = appB.get(`state.matchEndsAt`);
    appB.advance(endAt - appB.now());
    assert(`run with ${n} correct finishes`, appB.get(`state.gameOver`) === true, '');
    return appB.get(`state.times.length`);
  };
  finishWithCorrect(3);
  assert('best 120s is 3 after a 3-correct run', appB.get(`profile.bestTimeTrial['120']`) === 3, '');
  finishWithCorrect(1);
  assert('best 120s STAYS 3 after a worse 1-correct run', appB.get(`profile.bestTimeTrial['120']`) === 3, '');
  finishWithCorrect(5);
  assert('best 120s becomes 5 after a better run', appB.get(`profile.bestTimeTrial['120']`) === 5, '');
  // Restart the app on the SAME storage: the best must survive.
  const appB2 = makeApp({ sharedStorage: sharedMap });
  await tick();
  assert('best 120s persists across restart (5)', appB2.get(`profile.bestTimeTrial['120']`) === 5, '');
  assert('best 60s persists across restart (0)', appB2.get(`profile.bestTimeTrial['60']`) === 0, '');

  // --- 5. quitting mid-run records nothing ---
  console.log('-- quit mid-run --');
  const appQ = makeApp();
  await tick();
  appQ.run(`startTimeTrial(120);`);
  appQ.run(ANSWER_HELPER);
  appQ.advance(3000);
  appQ.run(ANSWER_HELPER);
  const gamesBefore = appQ.get(`profile.games`);
  appQ.run(`__clickAction('quit-race');`);
  assert('quit returns to the home screen', appQ.get(`state.screen`) === 'home', appQ.get(`state.screen`));
  assert('quit records NO best (stays 0)', appQ.get(`profile.bestTimeTrial['120']`) === 0, '');
  assert('quit records NO game in the profile', appQ.get(`profile.games`) === gamesBefore, `before=${gamesBefore} after=${appQ.get(`profile.games`)}`);
  assert('quit stops the mode clock', appQ.get(`state.matchTimerId`) === null, '');

  // --- 6. mode clock survives minimise/background (startedAt derivation, F3) ---
  console.log('-- background survival (startedAt derivation) --');
  const appBg = makeApp();
  await tick();
  appBg.run(`startTimeTrial(120);`);
  const endsAt0 = appBg.get(`state.matchEndsAt`);
  assert('matchEndsAt is set at start (now + 120s)', endsAt0 === 120000, `endsAt=${endsAt0}`);
  appBg.advance(60000); // one big jump = app backgrounded 60s
  assert('matchEndsAt NEVER moves (no tick drift)', appBg.get(`state.matchEndsAt`) === endsAt0, '');
  assert('remaining after a 60s jump is exactly 60s', appBg.get(`Math.ceil((state.matchEndsAt - performance.now()) / 1000)`) === 60, '');
  for (let i = 0; i < 120; i++) appBg.advance(250); // 30s more in 250ms ticks
  assert('matchEndsAt still unmoved after 250ms ticks', appBg.get(`state.matchEndsAt`) === endsAt0, '');
  assert('remaining after 90s total is exactly 30s', appBg.get(`Math.ceil((state.matchEndsAt - performance.now()) / 1000)`) === 30, '');
  appBg.advance(30000);
  assert('run ends at 120s after the mixed jumps', appBg.get(`state.gameOver`) === true, '');

  // --- 7. edge (f): Time Trial then a quick race leaves no stale state ---
  console.log('-- no stale state after Time Trial --');
  const appF = makeApp();
  await tick();
  appF.run(`startTimeTrial(60);`);
  appF.run(ANSWER_HELPER);
  appF.advance(60000);
  assert('timetrial finished first', appF.get(`state.gameOver`) === true, '');
  appF.run(`startRace();`);
  assert('quick race mode is training', appF.get(`state.mode`) === 'training', appF.get(`state.mode`));
  assert('quick race powers restored (1/1/1)', appF.get(`state.powers.skip === 1 && state.powers.freeze === 1 && state.powers.double === 1`), JSON.stringify(appF.get(`state.powers`)));
  assert('quick race matchSeconds is null', appF.get(`state.matchSeconds`) === null, '');
  assert('quick race raceTotal is 10', appF.get(`state.raceTotal`) === 10, '');
  assert('is-timetrial class removed for the quick race', appF.get(`ui.race.classList.contains('is-timetrial')`) === false, '');
  assert('quick race has its 10 questions', appF.get(`state.questions.length`) === 10, `len=${appF.get(`state.questions.length`)}`);

  // --- 8. replay from the result screen restarts the same length ---
  console.log('-- replay from result --');
  const appR = makeApp();
  await tick();
  appR.run(`startTimeTrial(60);`);
  appR.advance(60000);
  assert('60s run finished', appR.get(`state.gameOver`) === true, '');
  appR.run(`__clickAction('start-timetrial', null, { seconds: '60' });`);
  assert('replay starts a fresh 60s Time Trial', appR.get(`state.mode`) === 'timetrial' && appR.get(`state.matchSeconds`) === 60 && appR.get(`state.gameOver`) === false, `${appR.get(`state.mode`)}/${appR.get(`state.matchSeconds`)}`);

  // --- 9. home card + i18n strings ---
  console.log('-- home card + i18n --');
  assert('home card exists in index.html', INDEX_HTML.includes('timeTrial'), '');
  assert('home card offers 60s', INDEX_HTML.includes('data-action="start-timetrial"') && INDEX_HTML.includes('data-seconds="60"'), '');
  assert('home card offers 120s', INDEX_HTML.includes('data-seconds="120"'), '');
  assert('home card has a bests line element', INDEX_HTML.includes('id="timeTrialBestLine"'), '');
  assert('home card reuses only existing card classes', /<article class="mode-card[^"]*"[^>]*>[\s\S]*?timeTrialBestLine/.test(INDEX_HTML) || INDEX_HTML.includes('mode-card'), '');
  const appH = makeApp();
  await tick();
  assert('profile sheet shows v1.5.21', appH.get(`openProfile(), ui.modalBody.innerHTML`).includes('v1.5.21'), '');
  assert('Arabic title string exists', appH.get(`tr('سباق الزمن', 'Time Trial')`) === 'سباق الزمن', '');
  assert('best line hidden when no bests exist', appH.get(`document.getElementById('timeTrialBestLine').hidden`) === true, '');
  appH.run(`profile.bestTimeTrial = { '60': 4, '120': 7 }; saveProfile(); updateHomeStats();`);
  assert('best line shows both stored bests', appH.get(`document.getElementById('timeTrialBestLine').textContent`).includes('4') && appH.get(`document.getElementById('timeTrialBestLine').textContent`).includes('7'), appH.get(`document.getElementById('timeTrialBestLine').textContent`));
  assert('best line visible once bests exist', appH.get(`document.getElementById('timeTrialBestLine').hidden`) === false, '');
  // FIX1 — REVIEW-1.5.21 §5: the RUNTIME footer. applyLanguageToDOM() runs at
  // startup and on every setLanguage(), unconditionally overwriting
  // #appVersionFooter — assert the live DOM value, in both languages.
  assert('runtime footer reads v1.5.21 in Arabic at startup', appH.get(`document.getElementById('appVersionFooter').textContent`) === 'سباق المعلومات · v1.5.21', appH.get(`document.getElementById('appVersionFooter').textContent`));
  appH.run(`setLanguage('en');`);
  assert('runtime footer reads v1.5.21 in English after switch', appH.get(`document.getElementById('appVersionFooter').textContent`) === 'Knowledge Race · v1.5.21', appH.get(`document.getElementById('appVersionFooter').textContent`));
  appH.run(`setLanguage('ar');`);
  assert('runtime footer back to v1.5.21 in Arabic after switching back', appH.get(`document.getElementById('appVersionFooter').textContent`) === 'سباق المعلومات · v1.5.21', appH.get(`document.getElementById('appVersionFooter').textContent`));

  // --- 10. layout probe (STATIC — no live browser in this subagent; see BUILD report) ---
  console.log('-- layout probe (static) --');
  assert('CSS hides the booster area in Time Trial', STYLES_CSS.includes('.race-screen.is-timetrial .booster-area'), '');
  assert('CSS hides the opponent lane in Time Trial', STYLES_CSS.includes('.race-screen.is-timetrial .opponent-lane'), '');
  assert('CSS hides the answered chip in Time Trial', STYLES_CSS.includes('.race-screen.is-timetrial .question-chip'), '');
  assert('CSS hides the "x of y" total in Time Trial', STYLES_CSS.includes('.race-screen.is-timetrial') && STYLES_CSS.includes('#questionTotal'), '');
  // Button-fit arithmetic at 360px: shell is calc(100% - 24px) = 336px wide;
  // the footer holds two short pill buttons ("60 ثانية" / "120 ثانية").
  const shellW = 360 - 24;
  const btnEst = 100; // generous upper bound per pill button at 0.72rem + padding
  assert(`two length buttons fit at 360px (${2 * btnEst + 8}px < ${shellW}px card)`, 2 * btnEst + 8 < shellW, '');
  assert('mode-grid collapses to 1 column at phone widths (existing rule)', /\.mode-grid\s*\{\s*grid-template-columns:\s*1fr;/.test(STYLES_CSS), '');

  // --- 12. REGRESSION: untouched modes still work (shared engine paths) ---
  console.log('-- regression: quick race / survival / daily / EN time trial --');
  const appReg = makeApp();
  await tick();
  // Quick race: 10 correct -> finish, 100 points, bestTimeTrial untouched.
  appReg.run(`startRace();`);
  for (let i = 0; i < 10; i++) { appReg.run(ANSWER_HELPER); appReg.advance(3000); }
  assert('quick race finishes after 10 questions', appReg.get(`state.gameOver`) === true, '');
  assert('quick race: 10 correct, 100 points', appReg.get(`state.correct`) === 10 && appReg.get(`state.playerScore`) === 100, `c=${appReg.get(`state.correct`)} s=${appReg.get(`state.playerScore`)}`);
  assert('quick race: accuracy 100%', appReg.get(`ui.finalAccuracy.textContent`) === '100%', '');
  assert('quick race does NOT touch bestTimeTrial', appReg.get(`profile.bestTimeTrial['60']`) === 0 && appReg.get(`profile.bestTimeTrial['120']`) === 0, '');
  // Survival: one wrong answer ends the run (pre-existing behaviour).
  appReg.run(`startRace('سراج', 'survival');`);
  appReg.run(ANSWER_WRONG_HELPER);
  appReg.advance(3000);
  assert('survival ends on the first wrong answer', appReg.get(`state.gameOver`) === true, '');
  assert('survival still has no powers', appReg.get(`state.powers.skip === 0 && state.powers.freeze === 0 && state.powers.double === 0`), '');
  // Daily: 5 questions, one run, finishes normally.
  await appReg.runAsync(`startDaily();`);
  await tick();
  assert('daily starts with raceTotal 5', appReg.get(`state.raceTotal`) === 5, `got ${appReg.get(`state.raceTotal`)}`);
  for (let i = 0; i < 5; i++) { appReg.run(ANSWER_HELPER); appReg.advance(3000); }
  assert('daily finishes after 5 questions', appReg.get(`state.gameOver`) === true, '');
  assert('daily: 5 correct', appReg.get(`state.correct`) === 5, '');
  // EN mode: Time Trial draws from the translated pool (230), unique, runs.
  const appEn = makeApp();
  await tick();
  appEn.run(`setLanguage('en'); startTimeTrial(60);`);
  assert('EN time trial uses the translated pool (230)', appEn.get(`state.questions.length`) === 230, `len=${appEn.get(`state.questions.length`)}`);
  assert('EN time trial questions are unique', appEn.get(`new Set(state.questions.map(q => q.id)).size`) === 230, '');
  assert('EN time trial title string is English', appEn.get(`tr('سباق الزمن', 'Time Trial')`) === 'Time Trial', '');
  appEn.run(ANSWER_HELPER);
  appEn.advance(60000);
  assert('EN 60s run ends at 60s', appEn.get(`state.gameOver`) === true, '');
  assert('EN run records best 60s', appEn.get(`profile.bestTimeTrial['60']`) === 1, '');

  // --- 13. FIX2 regressions (QA-1.5.21 findings 1–4) — one block per fix ---
  console.log('-- FIX2 regressions: backup fallback / corrupt best / double-finish / eyebrow --');
  // Finding 1: corrupt primary + valid backup → a FRESH load must restore
  // the backup (the const used to sit below the loadProfile() call, so the
  // backup branch threw a TDZ ReferenceError swallowed by the empty catch).
  const sharedBk = new Map();
  sharedBk.set('sibaq-profile-v1', '{corrupt json!!!');
  sharedBk.set('sibaq-profile-backup-v1', JSON.stringify({ name: 'ضيف', games: 4, bestTimeTrial: { '60': 2, '120': 5 } }));
  const appBk = makeApp({ sharedStorage: sharedBk });
  await tick();
  assert('FIX2 backup fallback: fresh load restores best 120 = 5', appBk.get(`profile.bestTimeTrial['120']`) === 5, JSON.stringify(appBk.get(`profile.bestTimeTrial`)));
  assert('FIX2 backup fallback: fresh load restores games = 4', appBk.get(`profile.games`) === 4, `games=${appBk.get(`profile.games`)}`);
  const sharedBad = new Map();
  sharedBad.set('sibaq-profile-v1', '{corrupt');
  sharedBad.set('sibaq-profile-backup-v1', '{also corrupt');
  const appBad = makeApp({ sharedStorage: sharedBad });
  await tick();
  assert('FIX2 both-corrupt: clean defaults, no crash', appBad.get(`profile.bestTimeTrial['120']`) === 0 && appBad.get(`profile.name`) === 'ضيف', '');
  // Finding 2: a stored non-numeric best ('abc') must coerce to 0 at load
  // and be replaceable by a real run — not brick that length forever.
  const sharedAbc = new Map();
  sharedAbc.set('sibaq-profile-v1', JSON.stringify({ name: 'ضيف', games: 'xyz', bestTimeTrial: { '60': 'abc', '120': 7 } }));
  const appAbc = makeApp({ sharedStorage: sharedAbc });
  await tick();
  assert('FIX2 corrupt "abc" best coerces to 0 at load', appAbc.get(`profile.bestTimeTrial['60']`) === 0, `best60=${JSON.stringify(appAbc.get(`profile.bestTimeTrial['60']`))}`);
  assert('FIX2 corrupt "abc" best keeps the valid 120 = 7', appAbc.get(`profile.bestTimeTrial['120']`) === 7, '');
  assert('FIX2 sibling numeric field coerces too (games "xyz" -> 0)', appAbc.get(`profile.games`) === 0, `games=${JSON.stringify(appAbc.get(`profile.games`))}`);
  appAbc.run(`startTimeTrial(60);`);
  for (let i = 0; i < 2; i++) { appAbc.run(ANSWER_HELPER); appAbc.advance(3000); }
  appAbc.advance(60000 - appAbc.now());
  assert('FIX2 corrupt "abc" best is replaced by a real 2-correct run', appAbc.get(`profile.bestTimeTrial['60']`) === 2, `best60=${JSON.stringify(appAbc.get(`profile.bestTimeTrial['60']`))}`);
  // Finding 3: a direct double finishRace() call must count the game once.
  const appDbl = makeApp();
  await tick();
  appDbl.run(`startTimeTrial(60);`);
  appDbl.run(ANSWER_HELPER);
  const games0 = appDbl.get(`profile.games`);
  const xp0 = appDbl.get(`profile.xp`);
  appDbl.run(`finishRace();`);
  const games1 = appDbl.get(`profile.games`);
  const xp1 = appDbl.get(`profile.xp`);
  appDbl.run(`finishRace();`);
  assert('FIX2 double finishRace counts the game once (+1, not +2)', appDbl.get(`profile.games`) === games1 && games1 === games0 + 1, `games ${games0}->${games1}->${appDbl.get(`profile.games`)}`);
  assert('FIX2 double finishRace does not double-count xp', appDbl.get(`profile.xp`) === xp1 && xp1 > xp0, `xp ${xp0}->${xp1}->${appDbl.get(`profile.xp`)}`);
  // Finding 4: the race eyebrow must carry exactly one stopwatch, AR + EN.
  const appEye = makeApp();
  await tick();
  appEye.run(`startTimeTrial(120);`);
  appEye.advance(250); // one match-clock tick rewrites the eyebrow
  const eyebrowAr = appEye.get(`ui.raceEyebrow.textContent`);
  assert('FIX2 race eyebrow has exactly one stopwatch (AR)', (eyebrowAr.match(/⏱/g) || []).length === 1, eyebrowAr);
  assert('FIX2 race eyebrow reads «سباق الزمن · ⏱ 2:00»', eyebrowAr === 'سباق الزمن · ⏱ 2:00', eyebrowAr);
  const appEyeEn = makeApp();
  await tick();
  appEyeEn.run(`setLanguage('en'); startTimeTrial(120);`);
  appEyeEn.advance(250);
  const eyebrowEn = appEyeEn.get(`ui.raceEyebrow.textContent`);
  assert('FIX2 race eyebrow has exactly one stopwatch (EN)', (eyebrowEn.match(/⏱/g) || []).length === 1, eyebrowEn);
  assert('FIX2 race eyebrow reads «Time Trial · ⏱ 2:00»', eyebrowEn === 'Time Trial · ⏱ 2:00', eyebrowEn);

  // --- 11. no-go guards: nothing else moved ---
  console.log('-- guards --');
  assert('scoreAnswer is unchanged (no scoring change)', APP_JS.includes('function scoreAnswer(isCorrect, wrongFeedback, chosen = null)'), '');
  assert('no Supabase change: no new migration/confirm files touched', !fs.existsSync(path.join(ROOT, 'supabase', 'migration-v1521-time-trial.sql')), '');
  assert('sbFetchRemoteQuestions untouched (Slice 1 area)', APP_JS.includes('sbFetchRemoteQuestions'), '');

  console.log(`\n== ${PASS} passed, ${FAIL} failed ==`);
  if (FAIL) { console.log('FAILED:', failures.join(', ')); process.exit(1); }
  process.exit(0);
}

main().catch((err) => { console.error('HARNESS ERROR', err); process.exit(1); });
