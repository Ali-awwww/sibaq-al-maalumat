// Static assertions for Sibaq v1.5.23 (Ramadan pack + UI-15 mode-status
// pills + version bump). Node only, no browser. Exits non-zero on any
// failure. TDD: written BEFORE the code; run green only after slices 1-2
// and the version bump land.
//
// Usage: node tools/test-1.5.23.mjs   (run from the repo root)
import { readFileSync, existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const failures = [];
let checks = 0;

function read(rel) {
  return readFileSync(join(ROOT, rel), 'utf8');
}

function check(name, cond, detail = '') {
  checks += 1;
  if (cond) {
    console.log(`  ok   ${name}`);
  } else {
    failures.push(name);
    console.log(`  FAIL ${name}${detail ? ` — ${detail}` : ''}`);
  }
}

function ruleBody(css, selector) {
  // Returns the declaration block of the rule whose selector is exactly the
  // given selector (e.g. '.mode-card' at styles.css:1002), not the first rule
  // whose selector list merely contains it ('.mode-card:active,' at :323
  // has no padding and would yield NaN). Falls back to the first match.
  const re = new RegExp(`([^{}]*${selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}[^{}]*)\\{([^}]*)\\}`, 'gs');
  let first = null;
  for (const m of css.matchAll(re)) {
    if (first === null) first = m[2];
    if (m[1].trim() === selector) return m[2];
  }
  return first;
}

function i18nValues(js, key) {
  const re = new RegExp(`${key}:\\s*'((?:[^'\\\\]|\\\\.)*)'`, 'g');
  return [...js.matchAll(re)].map((m) => m[1]);
}

// --- load files ------------------------------------------------------------
const html = read('index.html');
const js = read('app.js');
const css = read('styles.css');
const qjs = read('questions.js');
const upd = read('update-check.js');
const pkg = JSON.parse(read('package.json'));
const gradle = read('android/app/build.gradle');
const workflow = read('.github/workflows/release.yml');
const readme = read('README.md');
const notes = read('RELEASE_NOTES.md');
const sql = existsSync(join(ROOT, 'supabase/ramadan-pack.sql'))
  ? read('supabase/ramadan-pack.sql')
  : null;

// --- bank parsing ----------------------------------------------------------
const extraLines = qjs.split('\n').filter((l) => /^\s*\{"id":\d+,/.test(l));
const extra = extraLines.map((l) => JSON.parse(l.replace(/,\s*$/, '')));
const baseRegion = js.slice(js.indexOf('const BASE_QUESTIONS = ['), js.indexOf('for (const q of BASE_QUESTIONS)'));
const baseCount = (baseRegion.match(/\{\s*id:\s*\d+,/g) || []).length;
const baseTexts = [...baseRegion.matchAll(/question:\s*'((?:[^'\\]|\\.)*)'/g)].map((m) => m[1]);
const norm = (s) => String(s).trim().replace(/\s+/g, ' ');

// Expected Ramadan pack (locked design: id -> category / difficulty /
// correct position). Counts: الفقه 7 / القرآن 6 / الحديث 6 / السيرة 5 /
// التاريخ 3 / العقيدة 3; سهل 12 / متوسط 12 / صعب 6; correct 8/7/8/7.
const EXPECTED_PACK = {
  1021: ['الفقه', 'سهل', 0], 1022: ['الفقه', 'سهل', 1],
  1023: ['الفقه', 'متوسط', 2], 1024: ['الفقه', 'متوسط', 3],
  1025: ['الفقه', 'متوسط', 1], 1026: ['الفقه', 'سهل', 0],
  1027: ['الفقه', 'متوسط', 2], 1028: ['القرآن', 'سهل', 3],
  1029: ['القرآن', 'سهل', 0], 1030: ['القرآن', 'سهل', 2],
  1031: ['القرآن', 'متوسط', 1], 1032: ['القرآن', 'صعب', 3],
  1033: ['القرآن', 'صعب', 0], 1034: ['الحديث', 'سهل', 2],
  1035: ['الحديث', 'سهل', 1], 1036: ['الحديث', 'متوسط', 3],
  1037: ['الحديث', 'متوسط', 0], 1038: ['الحديث', 'متوسط', 2],
  1039: ['الحديث', 'سهل', 1], 1040: ['السيرة', 'سهل', 3],
  1041: ['السيرة', 'سهل', 0], 1042: ['السيرة', 'متوسط', 2],
  1043: ['السيرة', 'متوسط', 1], 1044: ['السيرة', 'صعب', 3],
  1045: ['التاريخ', 'متوسط', 0], 1046: ['التاريخ', 'صعب', 2],
  1047: ['التاريخ', 'صعب', 1], 1048: ['العقيدة', 'سهل', 3],
  1049: ['العقيدة', 'متوسط', 0], 1050: ['العقيدة', 'صعب', 2],
};
const pack = extra.filter((q) => q.id >= 1021 && q.id <= 1050);

console.log('Pack — Ramadan 30 (IDs 1021-1050)');
{
  check('bank has 35 base questions', baseCount === 35, `${baseCount}`);
  check('bank has 995 extra questions (965 + 30)', extra.length === 995, `${extra.length}`);
  check('bank total is 1030 (35 + 995)', baseCount + extra.length === 1030);
  check('exactly 30 questions with IDs 1021-1050', pack.length === 30, `${pack.length}`);
  check('pack IDs are exactly 1021..1050, no gaps', pack.map((q) => q.id).sort((a, b) => a - b).every((id, i) => id === 1021 + i));
  check('max extra ID is 1050', Math.max(...extra.map((q) => q.id)) === 1050);
  const ids = extra.map((q) => q.id);
  check('no duplicate IDs in the whole extra bank', new Set(ids).size === ids.length);
  const catCount = {};
  const diffCount = {};
  const posCount = { 0: 0, 1: 0, 2: 0, 3: 0 };
  for (const q of pack) {
    catCount[q.category] = (catCount[q.category] || 0) + 1;
    diffCount[q.difficulty] = (diffCount[q.difficulty] || 0) + 1;
    posCount[q.correct] = (posCount[q.correct] || 0) + 1;
  }
  check('categories الفقه 7 / القرآن 6 / الحديث 6 / السيرة 5 / التاريخ 3 / العقيدة 3',
    catCount['الفقه'] === 7 && catCount['القرآن'] === 6 && catCount['الحديث'] === 6 &&
    catCount['السيرة'] === 5 && catCount['التاريخ'] === 3 && catCount['العقيدة'] === 3,
    JSON.stringify(catCount));
  check('difficulties سهل 12 / متوسط 12 / صعب 6',
    diffCount['سهل'] === 12 && diffCount['متوسط'] === 12 && diffCount['صعب'] === 6,
    JSON.stringify(diffCount));
  check('correct positions spread 8/7/8/7 (no position < 7 or > 8)',
    [0, 1, 2, 3].every((p) => posCount[p] >= 7 && posCount[p] <= 8),
    JSON.stringify(posCount));
  const sourceOk = (s) =>
    /سورة [^،]+، الآية \d+/.test(s) || /سورة [^،]+، الآيات \d+-\d+/.test(s) ||
    /(صحيح البخاري|صحيح مسلم|سنن أبي داود|سنن الترمذي|سنن النسائي|سنن ابن ماجه|مسند أحمد)، حديث \d+/.test(s) ||
    /، الجزء \d+/.test(s) || /، أحداث سنة \d+هـ/.test(s) ||
    /، ترجمة /.test(s) || /، ص \d+/.test(s);
  for (const q of pack) {
    const [cat, diff, correct] = EXPECTED_PACK[q.id];
    check(`id ${q.id}: category ${cat} / difficulty ${diff} / correct ${correct}`,
      q.category === cat && q.difficulty === diff && q.correct === correct,
      `${q.category} / ${q.difficulty} / ${q.correct}`);
    check(`id ${q.id}: has all 8 fields`,
      ['id', 'category', 'difficulty', 'type', 'question', 'options', 'correct', 'source', 'explanation'].every((f) => f in q) || ['id', 'category', 'difficulty', 'type', 'question', 'options', 'correct', 'source'].every((f) => f in q) && 'explanation' in q);
    check(`id ${q.id}: type is mcq`, q.type === 'mcq', q.type);
    check(`id ${q.id}: 4 distinct options`, Array.isArray(q.options) && q.options.length === 4 && new Set(q.options.map(norm)).size === 4, JSON.stringify(q.options));
    check(`id ${q.id}: correct is 0-3`, Number.isInteger(q.correct) && q.correct >= 0 && q.correct <= 3);
    check(`id ${q.id}: question ends with ؟`, typeof q.question === 'string' && q.question.trim().endsWith('؟'), q.question);
    check(`id ${q.id}: source is specific (${q.source})`, typeof q.source === 'string' && sourceOk(q.source), q.source);
    check(`id ${q.id}: explanation present (1-2 true sentences)`, typeof q.explanation === 'string' && q.explanation.trim().length >= 20, (q.explanation || '').slice(0, 40));
  }
  // No duplicate question text: within the pack, vs old extra (<=1020), vs base.
  const oldTexts = new Set(extra.filter((q) => q.id <= 1020).map((q) => norm(q.question)));
  const baseNorm = new Set(baseTexts.map(norm));
  const packTexts = pack.map((q) => norm(q.question));
  check('no duplicate question text within the pack', new Set(packTexts).size === packTexts.length);
  for (const q of pack) {
    check(`id ${q.id}: text not already in the old extra bank`, !oldTexts.has(norm(q.question)));
    check(`id ${q.id}: text not already in the base bank`, !baseNorm.has(norm(q.question)));
  }
  // BASE_QUESTIONS frozen: ids 1-36 except 12 (35 questions), none >= 1021.
  const baseIds = [...baseRegion.matchAll(/\{\s*id:\s*(\d+),/g)].map((m) => Number(m[1]));
  check('base IDs are 1-36 except 12 (frozen, untouched)', baseIds.length === 35 && baseIds.every((id) => id >= 1 && id <= 36 && id !== 12));
}

console.log('Supabase — ramadan-pack.sql (prepared, NOT executed)');
{
  check('supabase/ramadan-pack.sql exists', sql !== null);
  if (sql) {
    const inserts = sql.split('\n').filter((l) => l.trim().startsWith('INSERT INTO'));
    check('SQL has exactly 30 INSERTs', inserts.length === 30, `${inserts.length}`);
    const sqlIds = inserts.map((l) => Number((l.match(/'(\d+)'/) || l.match(/\b(10\d\d)\b/) || [])[1] || 0));
    check('SQL covers IDs 1021-1050', inserts.length === 30 && sqlIds.sort((a, b) => a - b).every((id, i) => id === 1021 + i), JSON.stringify(sqlIds.slice(0, 5)));
    const diffs = { easy: 0, medium: 0, hard: 0 };
    for (const l of inserts) {
      if (l.includes("'easy'")) diffs.easy += 1;
      else if (l.includes("'medium'")) diffs.medium += 1;
      else if (l.includes("'hard'")) diffs.hard += 1;
    }
    check('SQL difficulties easy 12 / medium 12 / hard 6', diffs.easy === 12 && diffs.medium === 12 && diffs.hard === 6, JSON.stringify(diffs));
    check('SQL explanation column carries the source (المصدر: …)', inserts.every((l) => l.includes('(المصدر:')));
    check('SQL rows are active, not daily', inserts.every((l) => l.includes('true') && l.includes('false')));
    check('SQL has no DELETE / UPDATE / DROP', !/\b(DELETE|UPDATE|DROP|TRUNCATE)\b/.test(sql));
  }
}

console.log('UI-15 — every .mode-status pill is availability-only');
{
  const pills = [...html.matchAll(/<span class="mode-status([^"]*)"([^>]*)>([^<]*)<\/span>/g)];
  check('exactly 11 mode-status pills', pills.length === 11, `${pills.length}`);
  const forbidden = ['حياة', 'ثانية', 'مستوى', 'جولات', 'رمز', 'ساعة', 'محفوظ', 'فريق', 'مطابقة', 'دعوة'];
  let readyCount = 0;
  let needsCount = 0;
  for (const [, cls, attrs, text] of pills) {
    const key = (attrs.match(/data-i18n="([^"]+)"/) || [])[1];
    const isReady = key === 'modeReady';
    const isNeeds = key === 'modeNeedsInternet';
    check(`pill «${text}» uses modeReady or modeNeedsInternet`, isReady || isNeeds, key || '(no key)');
    check(`pill «${text}» hardcoded text is the AR value`, text === 'جاهز' || text === 'يحتاج إنترنت', JSON.stringify(text));
    if (isReady) {
      readyCount += 1;
      check('«جاهز» pill carries .ready', cls.includes('ready'), cls);
    }
    if (isNeeds) {
      needsCount += 1;
      check('«يحتاج إنترنت» pill is neutral (no .ready)', !cls.includes('ready'), cls);
    }
    for (const w of forbidden) {
      check(`pill «${text}» contains no «${w}»`, !text.includes(w));
    }
  }
  check('6 offline pills («جاهز»)', readyCount === 6, `${readyCount}`);
  check('5 online pills («يحتاج إنترنت»)', needsCount === 5, `${needsCount}`);
  // i18n values for the two pill keys.
  const [readyAr, readyEn] = i18nValues(js, 'modeReady');
  const [needsAr, needsEn] = i18nValues(js, 'modeNeedsInternet');
  check('modeReady AR is «جاهز»', readyAr === 'جاهز', JSON.stringify(readyAr));
  check('modeReady EN is «Ready»', readyEn === 'Ready', JSON.stringify(readyEn));
  check('modeNeedsInternet AR is «يحتاج إنترنت»', needsAr === 'يحتاج إنترنت', JSON.stringify(needsAr));
  check('modeNeedsInternet EN is «Needs internet»', needsEn === 'Needs internet', JSON.stringify(needsEn));
  // Retired status keys are gone from both dicts and from the HTML.
  for (const k of ['modeTimeTrialStatus', 'modeOnlineStatus', 'modeTourneyStatus', 'modeRoomStatus', 'modeTeacherStatus']) {
    check(`retired key ${k} absent from app.js`, !js.includes(`${k}:`));
    check(`retired key ${k} absent from index.html`, !html.includes(k));
  }
  // Displaced facts live in the card descriptions / footer / JS lines.
  check('survival rule stays in its description («خطأ واحد»)', html.includes('خطأ واحد ينهي الجولة'));
  check('time-trial 60/120 stays in the footer buttons', html.includes('data-seconds="60"') && html.includes('data-seconds="120"'));
  check('tournament «ثلاث جولات» stays in its description', html.includes('ثلاث جولات إقصائية'));
  check('online «منافس عشوائي» stays in its description', html.includes('ابحث عن منافس عشوائي'));
  check('room «رمز ورابط دعوة» stays in its description', html.includes('برمز ورابط دعوة'));
  check('async «48 ساعة» stays in its description', html.includes('خلال 48 ساعة'));
  check('teacher «5 أرقام» stays in its description', html.includes('برمز من 5 أرقام'));
  check('campaign static description keeps «50 مستوى»', html.includes('50 مستوى متدرجاً'));
  // Live progress moved into descriptions via the same JS (badge ids gone).
  for (const id of ['campaignHomeBadge', 'hifzHomeBadge', 'teamsHomeBadge']) {
    check(`badge id ${id} gone from index.html`, !html.includes(id));
    check(`badge id ${id} gone from app.js (no dead refs)`, !js.includes(id));
  }
  const campFn = js.split('function updateCampaignHomeUI()')[1].split('\n}\n')[0];
  check('updateCampaignHomeUI writes progress into campaignHomeDesc', campFn.includes("getElementById('campaignHomeDesc')") && campFn.includes('completedCount'));
  check('updateCampaignHomeUI keeps the 50-level fact in the line', campFn.includes('CAMPAIGN_TOTAL_LEVELS'));
  const hifzFn = js.split('function updatePhase5HomeUI()')[1].split('\n}\n')[0];
  check('updatePhase5HomeUI writes the count into hifzHomeDesc', hifzFn.includes("getElementById('hifzHomeDesc')") && hifzFn.includes('hifzCount'));
  const teamsFn = js.split('function updateTeamsHomeUI()')[1].split('\n}\n')[0];
  check('updateTeamsHomeUI writes the team into teamsHomeDesc', teamsFn.includes("getElementById('teamsHomeDesc')") && teamsFn.includes('teamState.name'));
  check('updateTeamsHomeUI keeps the no-team line in the description', teamsFn.includes('أنشئ فريقك بشعار خاص'));
  // hifz/teams descriptions are JS-owned now (like campaign): no data-i18n,
  // so the dict keys are retired with the status keys.
  check('hifzHomeDesc has no data-i18n (JS owns it)', !/id="hifzHomeDesc" data-i18n/.test(html));
  check('teamsHomeDesc has no data-i18n (JS owns it)', !/id="teamsHomeDesc" data-i18n/.test(html));
  check('retired key modeHifzDesc absent from app.js', !js.includes('modeHifzDesc:'));
  check('retired key modeTeamsDesc absent from app.js', !js.includes('modeTeamsDesc:'));
  // data-i18n 100%: every key used in index.html resolves in AR + EN.
  const usedKeys = [...new Set([...html.matchAll(/data-i18n="([^"]+)"/g)].map((m) => m[1]))];
  console.log(`  (info) ${usedKeys.length} data-i18n keys used in index.html`);
  for (const k of usedKeys) {
    const vals = i18nValues(js, k);
    check(`data-i18n key ${k} resolves in AR + EN`, vals.length === 2 && vals.every(Boolean), JSON.stringify(vals));
  }
  // data-action 100%: every action used in index.html has a handler branch.
  const usedActions = [...new Set([...html.matchAll(/data-action="([^"]+)"/g)].map((m) => m[1]))];
  console.log(`  (info) ${usedActions.length} data-action values used in index.html`);
  for (const a of usedActions) {
    // A handler counts as: an action branch, a literal mention, or the
    // element's id wired via closest('#id') / getElementById('id') — the
    // share-result button (index.html:689) is wired that way at app.js:8717.
    const tag = [...html.matchAll(new RegExp(`<[^>]*data-action="${a}"[^>]*>`, 'g'))].map((m) => m[0])[0] || '';
    const id = (tag.match(/id="([^"]+)"/) || [])[1];
    const wired = js.includes(`action === '${a}'`) || js.includes(`dataset.action === '${a}'`) || js.includes(`'${a}'`)
      || (id && (js.includes(`closest('#${id}')`) || js.includes(`getElementById('${id}')`)));
    check(`data-action ${a} has a handler in app.js`, wired, a);
  }
}

// --- measured geometry (real fonts, PIL + raqm) ----------------------------
// .mode-status 10.88px weight 700: text + 16px padding + 2px border.
// Wider of the covering stack fonts; method + raw numbers in BUILD §10.
const MEASURED = {
  pillReadyAr: 39.7, // «جاهز», Tajawal Bold 700
  pillReadyEn: 51.9, // «Ready», PJS 700
  pillNeedsAr: 76.6, // «يحتاج إنترنت», Tajawal Bold 700
  pillNeedsEn: 97.0, // «Needs internet», PJS 700
  // Titles: .mode-card h3, 15.68px weight 800 (AR = max Cairo/Tajawal 800;
  // EN = max PJS/Cairo 800). Survival/async EN show the same Arabic text
  // (no i18n key), so their EN width is the AR width, not a PJS tofu read.
  title: {
    training: [141.1, 169.9], survival: [80.9, 80.9], timetrial: [84.7, 72.2],
    campaign: [103.3, 118.8], online: [173.8, 143.5], tourney: [105.8, 154.3],
    hifz: [86.0, 104.0], room: [103.5, 106.4], async: [126.9, 126.9],
    teams: [124.3, 112.3], teacher: [89.8, 110.6],
  },
  // Descriptions: .mode-card p, 12.32px weight 400; greedy word-wrap at the
  // card content width. [lines@300, last-line px@300, lines@330, last@330].
  // JS-written lines use worst-case values (campaign 50/50, hifz 12/12,
  // teams: 20-char name, code ABC123, 10 members, 9999 points).
  desc: {
    training: { AR: [1, 216.2, 1, 216.2], EN: [2, 55.4, 2, 55.4] },
    survival: { AR: [2, 121.6, 2, 121.6], EN: [2, 229.9, 2, 174.0] },
    timetrial: { AR: [2, 82.4, 2, 33.7], EN: [2, 238.6, 2, 195.9] },
    campaign: { AR: [2, 136.0, 2, 136.0], EN: [2, 183.3, 2, 169.8] },
    online: { AR: [2, 55.3, 2, 55.3], EN: [2, 142.8, 2, 142.8] },
    tourney: { AR: [2, 68.2, 2, 33.1], EN: [2, 211.1, 2, 175.2] },
    hifz: { AR: [2, 102.3, 2, 62.2], EN: [3, 43.4, 2, 277.2] },
    room: { AR: [1, 295.1, 1, 295.1], EN: [2, 113.8, 2, 81.9] },
    async: { AR: [2, 113.6, 2, 83.9], EN: [2, 235.7, 2, 202.9] },
    teamsTeam: { AR: [2, 55.5, 2, 55.5], EN: [2, 207.6, 2, 207.6] },
    teamsNone: { AR: [2, 47.7, 2, 27.2], EN: [2, 213.3, 2, 152.7] },
    teacher: { AR: [2, 39.5, 1, 305.1], EN: [2, 121.3, 2, 73.9] },
  },
};
// Expected title/description strings (the geometry constants above belong
// to exactly these strings; a text change must fail here, not pass on
// stale constants).
const EXPECTED_TITLES = {
  training: ['تدريب ضد الكمبيوتر', 'Practice vs Computer', 'modeTrainingTitle'],
  survival: ['وضع البقاء', 'وضع البقاء', null],
  timetrial: ['سباق الزمن', 'Time Trial', 'modeTimeTrialTitle'],
  campaign: ['الحملة الفردية', 'Solo Campaign', 'modeCampaignTitle'],
  online: ['سباق سريع عبر الإنترنت', 'Quick Online Race', 'modeOnlineTitle'],
  tourney: ['بطولة الموسم', 'Season Tournament', 'modeTourneyTitle'],
  hifz: ['اختبر حفظك', 'Test Your Hifz', 'modeHifzTitle'],
  room: ['غرفة الأصدقاء', 'Friends Room', 'modeRoomTitle'],
  async: ['مباراة غير متزامنة', 'مباراة غير متزامنة', null],
  teams: ['الفرق والتحالفات', 'Teams & Clans', 'modeTeamsTitle'],
  teacher: ['وضع المعلم', 'Teacher Mode', 'modeTeacherTitle'],
};
const EXPECTED_DESCS = {
  training: ['سباق 10 أسئلة ضد سراج، كل سؤال 15 ثانية.', 'A 10-question race against Siraj, 15 seconds per question.', 'modeTrainingDesc'],
  survival: ['سلسلة بلا أخطاء ضد سراج — خطأ واحد ينهي الجولة، وأطول سلسلة تُحفظ في ملفك.', 'سلسلة بلا أخطاء ضد سراج — خطأ واحد ينهي الجولة، وأطول سلسلة تُحفظ في ملفك.', null],
  timetrial: ['كم إجابة صحيحة تستطيع قبل انتهاء الوقت؟ 15 ثانية لكل سؤال، بلا قدرات.', 'How many correct answers before the clock runs out? 15 seconds per question, no powers.', 'modeTimeTrialDesc'],
  online: ['ابحث عن منافس عشوائي والعب ضده لحظياً (يعمل عند ربط Supabase).', 'Find a random opponent and race live in real time (powered by Supabase).', 'modeOnlineDesc'],
  tourney: ['ثلاث جولات إقصائية ضد سراج وحافظ وقارئ — فُز بها كلها لتصبح البطل.', 'Three knockout rounds against Siraj, Hafiz, and Qari — win them all to become champion.', 'modeTourneyDesc'],
  room: ['أنشئ غرفة خاصة برمز ورابط دعوة، أو انضم إلى غرفة صديقك.', 'Create a private room with a code and invite link, or join a friend’s room.', 'modeRoomDesc'],
  async: ['تحدَّ صديقاً: كل منكما يلعب جولته على وقته خلال 48 ساعة — نفس الأسئلة للطرفين.', 'تحدَّ صديقاً: كل منكما يلعب جولته على وقته خلال 48 ساعة — نفس الأسئلة للطرفين.', null],
  teamsNone: ['أنشئ فريقك بشعار خاص أو انضم برمز، وخض معركة فريق ضد فريق.', 'Create a team with an avatar emblem or join by code, and play Team vs Team battles.', null],
  teacher: ['أنشئ جلسة حية برمز من 5 أرقام لطلابك وتابع إجاباتهم مباشرة.', 'Host a live 5-digit classroom session and track student answers live.', 'modeTeacherDesc'],
};

console.log('360/390px measurement — pills + titles + descriptions');
{
  // Geometry is derived from the CSS actually in the files, not constants:
  // content = viewport - shell margin - 2 * card padding; pill row =
  // icon + top gap + pill.
  const statusBody = ruleBody(css, '.mode-status');
  check('.mode-status rule exists', Boolean(statusBody));
  const statusPad = Number((statusBody.match(/padding:\s*\d+px (\d+)px/) || [])[1]);
  const statusBorder = Number((statusBody.match(/border:\s*(\d+)px/) || [])[1]);
  const statusSize = Number((statusBody.match(/font-size:\s*([\d.]+)rem/) || [])[1]);
  check('.mode-status font-size is 0.68rem', statusSize === 0.68, String(statusSize));
  check('.mode-status horizontal padding is 8px', statusPad === 8, String(statusPad));
  check('.mode-status border is 1px', statusBorder === 1, String(statusBorder));
  check('.mode-status is nowrap (one line per pill)', /white-space:\s*nowrap/.test(statusBody));
  const topBody = ruleBody(css, '.mode-top');
  const topGap = Number((topBody.match(/gap:\s*(\d+)px/) || [])[1]);
  check('.mode-top gap is 8px', topGap === 8, String(topGap));
  const iconBody = ruleBody(css, '.mode-icon');
  const iconW = Number((iconBody.match(/width:\s*(\d+)px/) || [])[1]);
  check('.mode-icon is 40px', iconW === 40, String(iconW));
  const cardBody = ruleBody(css, '.mode-card');
  const cardPad = Number((cardBody.match(/padding:\s*(\d+)px/) || [])[1]);
  check('.mode-card padding is 18px', cardPad === 18, String(cardPad));
  const m680 = css.split('@media (max-width: 680px)')[1] || '';
  const shellMargin = Number((m680.match(/\.app-shell\s*\{[^}]*width:\s*calc\(100% - (\d+)px\)/) || [])[1]);
  check('≤680px .app-shell width is calc(100% - 24px)', shellMargin === 24, String(shellMargin));
  for (const [vw, bar] of [[360, 336], [390, 366]]) {
    const content = bar - 2 * cardPad;
    check(`card content width at ${vw}px is ${content}px`, content === (vw === 360 ? 300 : 330));
    const avail = content - iconW - topGap;
    for (const [lang, pill, total] of [
      ['AR ready', 'جاهز', MEASURED.pillReadyAr], ['EN ready', 'Ready', MEASURED.pillReadyEn],
      ['AR needs', 'يحتاج إنترنت', MEASURED.pillNeedsAr], ['EN needs', 'Needs internet', MEASURED.pillNeedsEn],
    ]) {
      check(`pill «${pill}» ${lang} ${total}px fits the ${avail}px pill slot at ${vw}px`, total <= avail, `margin ${(avail - total).toFixed(1)}px`);
    }
    for (const [key, [ar, en]] of Object.entries(MEASURED.title)) {
      check(`title ${key} AR ${ar}px fits one line in ${content}px at ${vw}px`, ar < content, `margin ${(content - ar).toFixed(1)}px`);
      check(`title ${key} EN ${en}px fits one line in ${content}px at ${vw}px`, en < content, `margin ${(content - en).toFixed(1)}px`);
    }
    for (const [key, v] of Object.entries(MEASURED.desc)) {
      for (const [lang, vals] of [['AR', v.AR], ['EN', v.EN]]) {
        const [l300, last300, l330, last330] = vals;
        const [lines, last] = vw === 360 ? [l300, last300] : [l330, last330];
        check(`desc ${key} ${lang}: ${lines} line${lines === 1 ? '' : 's'} at ${vw}px (≤3)`, lines <= 3, `${lines} lines`);
        check(`desc ${key} ${lang}: last line ${last}px at ${vw}px (no clipped/empty line)`, last >= 25, `${last}px`);
      }
    }
    if (vw === 360) {
      const worstPill = MEASURED.pillNeedsEn;
      console.log(`  (info) worst pill «Needs internet» ${worstPill}px vs ${avail}px slot at ${vw}px — margin ${(avail - worstPill).toFixed(1)}px`);
      const worstTitle = Math.max(...Object.values(MEASURED.title).flat());
      console.log(`  (info) worst title ${worstTitle}px vs ${content}px at ${vw}px — margin ${(content - worstTitle).toFixed(1)}px`);
    }
  }
  // The measured strings must be the strings actually in the files.
  for (const [key, [ar, en, i18nKey]] of Object.entries(EXPECTED_TITLES)) {
    if (i18nKey) {
      const [arV, enV] = i18nValues(js, i18nKey);
      check(`title ${key} AR matches the measured string`, arV === ar, JSON.stringify(arV));
      check(`title ${key} EN matches the measured string`, enV === en, JSON.stringify(enV));
    } else {
      check(`title ${key} (plain) matches the measured string`, html.includes(`<h3>${ar}</h3>`));
    }
  }
  for (const [key, [ar, en, i18nKey]] of Object.entries(EXPECTED_DESCS)) {
    if (i18nKey) {
      const [arV, enV] = i18nValues(js, i18nKey);
      check(`desc ${key} AR matches the measured string`, arV === ar, JSON.stringify(arV));
      check(`desc ${key} EN matches the measured string`, enV === en, JSON.stringify(enV));
    } else {
      check(`desc ${key} (plain) matches the measured string`, html.includes(ar));
    }
  }
  // JS-written description lines use the measured worst-case templates.
  const campFn = js.split('function updateCampaignHomeUI()')[1].split('\n}\n')[0];
  check('campaign JS line keeps the measured template (أنجزت … المستوى المتاح الآن)',
    campFn.includes('أنجزت') && campFn.includes('المستوى المتاح الآن'));
  const hifzFn = js.split('function updatePhase5HomeUI()')[1].split('\n}\n')[0];
  check('hifz JS line keeps the measured template (محفوظ لديك … سورة)',
    hifzFn.includes('محفوظ لديك') && hifzFn.includes('سورة'));
  const teamsFn = js.split('function updateTeamsHomeUI()')[1].split('\n}\n')[0];
  check('teams JS line keeps the measured template (فريقك … الرمز … النقاط … الأعضاء)',
    teamsFn.includes('فريقك:') && teamsFn.includes('الرمز:') && teamsFn.includes('النقاط:') && teamsFn.includes('الأعضاء:'));
}

console.log('Version bump — v1.5.22 → v1.5.23, versionCode 31 → 32');
{
  check('package.json version is 1.5.23', pkg.version === '1.5.23', pkg.version);
  check("update-check.js CURRENT_VERSION is '1.5.23'", upd.includes("var CURRENT_VERSION = '1.5.23';"));
  check('index.html footer is v1.5.23', html.includes('سباق المعلومات · v1.5.23'));
  check('app.js footer string is v1.5.23 (AR+EN)', js.includes("tr('سباق المعلومات · v1.5.23', 'Knowledge Race · v1.5.23')"));
  check('profile sheet current-version line is v1.5.23', js.includes('<b>v1.5.23</b>'));
  check('profile sheet footer string is v1.5.23 (AR+EN)', js.includes("tr('الإصدار v1.5.23', 'Version v1.5.23')"));
  check('app.js bank comment is 1030 (35 + 995)', js.includes('1030 سؤال (35 أساسية + 995 إضافية في questions.js)'));
  check('build.gradle versionCode is 32', /versionCode 32/.test(gradle));
  check('build.gradle versionName is "1.5.23"', /versionName "1\.5\.23"/.test(gradle));
  check('workflow comment is v1.5.23', workflow.includes('# إصدار v1.5.23:'));
  check('workflow web-zip filename is v1.5.23', workflow.includes('sibaq-al-maalumat-web-v1.5.23.zip'));
  check('workflow APK filename is v1.5.23', workflow.includes('sibaq-al-maalumat-v1.5.23.apk'));
  check('workflow creates release v1.5.23', workflow.includes('gh release create v1.5.23'));
  check('workflow release title is v1.5.23', workflow.includes('--title "سباق المعلومات v1.5.23"'));
  check('README latest-version line is v1.5.23', readme.includes('[v1.5.23](https://github.com/Ali-awwww/sibaq-al-maalumat/releases/tag/v1.5.23)'));
  check('README install steps name v1.5.23 files', readme.includes('sibaq-al-maalumat-v1.5.23.apk') && readme.includes('sibaq-al-maalumat-web-v1.5.23.zip'));
  check('README bank line is 1030 (35 + 995)', readme.includes('1030 سؤال موثّق') && readme.includes('35 سؤالاً أساسياً + 995 سؤالاً موسعاً'));
  check('README English count stays 230 of 1030 (22%)', readme.includes('230 سؤالاً من أصل 1030 (22%)'));
  check('README has a «الجديد في v1.5.23» section', readme.includes('## الجديد في v1.5.23'));
  check('README v1.5.23 section sits above the v1.5.22 section', readme.indexOf('## الجديد في v1.5.23') < readme.indexOf('## الجديد في v1.5.22'));
  check('README v1.5.23 section mentions the Ramadan pack + pills', readme.includes('حزمة رمضان') || readme.includes('30 سؤال'));
  check('RELEASE_NOTES.md heading is «## ما الجديد»', notes.startsWith('## ما الجديد'));
  const bullets = notes.split('\n').filter((l) => l.startsWith('- '));
  check('RELEASE_NOTES.md has 3 user-facing bullets', bullets.length === 3, `${bullets.length} bullets`);
  check('release notes mention the Ramadan pack', notes.includes('حزمة رمضان') && notes.includes('30 سؤال'));
  check('release notes mention the pills meaning', notes.includes('جاهز') && notes.includes('يحتاج إنترنت'));
  check('release notes carry no internal details', !/WCAG|1\.5\.22|styles\.css|app\.js|flex-wrap|44px|4\.5:1|versionCode/.test(notes));
  const heredoc = workflow.split("cat > release-notes.txt <<'EOF'")[1].split('EOF')[0];
  check('workflow heredoc starts with «ما الجديد»', heredoc.trimStart().startsWith('ما الجديد'));
  for (const b of bullets) {
    check(`workflow heredoc contains release-notes bullet: ${b.slice(0, 28)}…`, workflow.includes(b));
  }
  // Workflow YAML: no tabs, 2-space indentation only, required keys.
  check('workflow YAML has no tabs', !/\t/.test(workflow));
  check('workflow YAML indentation is 2-space multiples',
    workflow.split('\n').every((l) => l.trim() === '' || l.startsWith('#') || /^ *(?! )/.test(l) || /^  +[^ ]/.test(l) && (l.match(/^ */)[0].length % 2 === 0)));
  check('workflow YAML has name/on/jobs/steps', workflow.includes('name: Release') && workflow.includes('on:') && workflow.includes('jobs:') && workflow.includes('steps:'));
}

console.log('No live 1.5.22 remains (history comments excepted)');
{
  const shipped = ['app.js', 'styles.css', 'features.css', 'index.html', 'update-check.js', 'package.json', 'android/app/build.gradle', '.github/workflows/release.yml', 'README.md', 'config.js', 'questions.js', 'RELEASE_NOTES.md'];
  for (const rel of shipped) {
    const text = read(rel);
    const bad = text.split('\n').filter((line) => line.includes('1.5.22') && !/^\s*(\/\/|\/\*|\*)/.test(line) && line.trim() !== '## الجديد في v1.5.22');
    check(`${rel}: no live 1.5.22 (${bad.length} bad line${bad.length === 1 ? '' : 's'})`, bad.length === 0, bad.slice(0, 2).join(' | '));
  }
  check('no versionCode 31 remains in build.gradle', !/versionCode 31/.test(gradle));
  const hist = [];
  for (const rel of ['app.js', 'styles.css']) {
    read(rel).split('\n').forEach((line, i) => {
      if (line.includes('1.5.22')) hist.push(`${rel}:${i + 1}`);
    });
  }
  console.log(`  (history comments kept: ${hist.join(', ')})`);
}

console.log(`\n${checks - failures.length}/${checks} checks passed.`);
if (failures.length) {
  console.log(`FAILURES (${failures.length}):`);
  for (const f of failures) console.log(`  - ${f}`);
  process.exit(1);
}
console.log('ALL CHECKS PASSED');
