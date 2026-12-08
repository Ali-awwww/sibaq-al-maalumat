// Static assertions for the Sibaq v1.5.22 first UI cycle (UI-01..UI-14 build list
// + version bump). Node only, no browser. Exits non-zero on any failure.
//
// Usage: node tools/test-ui-1522.mjs   (run from the repo root)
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

// --- helpers ---------------------------------------------------------------
function ruleBody(css, selector) {
  // Returns the declaration block of the FIRST rule whose selector list
  // contains the given selector text (exact match on the selector string).
  const re = new RegExp(`([^{}]*${selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}[^{}]*)\\{([^}]*)\\}`, 's');
  const m = css.match(re);
  return m ? m[2] : null;
}

function i18nValues(js, key) {
  // Both dictionaries list each key once, AR first, then EN.
  const re = new RegExp(`${key}:\\s*'((?:[^'\\\\]|\\\\.)*)'`, 'g');
  return [...js.matchAll(re)].map((m) => m[1]);
}

// WCAG relative luminance / contrast, with an opacity blend over a backdrop.
function hexRgb(hex) {
  return [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));
}
function blend(fg, bg, a) {
  const f = hexRgb(fg);
  const b = hexRgb(bg);
  return `#${f.map((v, i) => Math.round(a * v + (1 - a) * b[i]).toString(16).padStart(2, '0')).join('')}`;
}
function luminance(hex) {
  const [r, g, b] = hexRgb(hex).map((v) => {
    const c = v / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}
function contrast(h1, h2) {
  const [l1, l2] = [luminance(h1), luminance(h2)].sort((a, b) => b - a);
  return (l1 + 0.05) / (l2 + 0.05);
}
// Upper-bound Arabic/Latin advance: 0.62em per char (bold, generous).
function estTextWidthPx(text, fontPx) {
  return [...text].length * 0.62 * fontPx;
}

// --- measured geometry (fix round 1) --------------------------------------
// Real-font widths, PIL + raqm shaped-text measurement with the app's own
// webfonts (Cairo wght 900/800, Tajawal ExtraBold 800 / Bold 700,
// Plus Jakarta Sans wght 800 — instantiated from google/fonts variable
// fonts; method + raw numbers in BUILD §10). Sizes are int(round(px)).
// The stopwatch glyph U+23F1 has no glyph in Tajawal/Cairo, so browsers
// fall back to a system emoji font at ~1em: eyebrow/chip widths that
// contain ⏱ include an explicit 11.8px (≈1em at 11.84px) allowance.
// Where two stack fonts cover the same string, the WIDER one is used.
const MEASURED = {
  // UI-09 title, 16.96px, weight 900 (EN: max of Cairo 900 131.7 / PJS 800 142.0)
  titleAr: 131.0, // «السؤال 10 من 10», Cairo 900
  titleEn: 142.0, // «Question 10 of 10», Plus Jakarta Sans 800
  // UI-09 Time Trial title («السؤال N» only; ofWord/total are display:none
  // in .is-timetrial), 16.96px weight 900 (EN: max of Cairo 900 90.2 / PJS 800 99.1)
  ttTitleAr: 80.4, // «السؤال 10», Cairo 900
  ttTitleEn: 99.1, // «Question 10», Plus Jakarta Sans 800
  // UI-09 local eyebrow PILL (text + 22px padding + 2px border),
  // Tajawal 800, 11.84px — fix round 2 counts the 1px border each side
  // (BUILD §12), as QA round 2 required (O9).
  eyebrowLocalAr: 154.2, // «تدريب محلي · سباق جديد»
  eyebrowLocalEn: 157.1, // «Local Practice · New Race»
  // UI-06 follow-up (BUILD §11): Time Trial eyebrow PILL, mode name
  // alone — no clock suffix (the total-time chip shows the same time).
  // Text measured with the real fonts (PIL + raqm, see §11): AR
  // «سباق الزمن» Tajawal 800 63.5px (Cairo 800 63.0px); EN «Time Trial»
  // max(Tajawal 800 54.0, PJS 800 54.2)px. Pill = text + 22px padding
  // + 2px border (fix round 2, BUILD §12).
  eyebrowTTAr: 87.5, // «سباق الزمن»
  eyebrowTTEn: 78.2, // «Time Trial»
  // UI-09 quit button TEXT widths (Tajawal 800, 12.8px; wider of
  // Tajawal/Cairo), used to DERIVE the <=680px button total from the
  // CSS padding actually declared there (UI-09 block): total = text +
  // 2 * horizontal padding + 2px border. Fix round 2 (D3): padding is
  // 8px at <=680px, so the totals are 94.9 AR / 70.0 EN (base 14px
  // gives 106.9 / 82.0). Deriving it from the CSS means reverting the
  // padding reverts the geometry assertions too — the constants alone
  // cannot pass a reverted file.
  quitTextAr: 76.9, // «إنهاء السباق»
  quitTextEn: 52.0, // «End Race»
  // UI-09 chips TOTAL (padding 22 + border 2 + contents), Tajawal 800, 11.84px
  streakChip1: 52.8, // 1-digit streak «0» (race start / after a miss)
  streakChip10: 57.7, // streak «10» — the max streak in normal modes
  // (10 questions; daily 5). Fix round 2 (QA O9): the old «12» constant
  // understated this by 1.0px.
  streakChipWorst: 59.5, // streak «80» — the widest 2-digit streak chip
  // (Tajawal has no tnum, so digits keep proportional advances; «80» is
  // wider than «12» 56.7 / «99» 58.9). The TRUE worst case (QA O9).
  totalTimeChipStart: 64.9, // «⏱ 2:00» (120s is the longest Time Trial length; race-start value)
  totalTimeChipWorst: 65.8, // «⏱ 0:00» — the widest total-time chip value
  // (the chip widens as the clock runs down; «2:00» is NOT the widest). TRUE worst case (QA O9).
  // UI-03 brand name, Cairo 800, 15.2px (0.95rem at <=560px)
  brandNameAr: 115.7, // «سباق المعلومات»
  brandNameEn: 108.0, // «Knowledge Race»
  // UI-03 tagline, Tajawal Bold 11.2px as the upper bound for weight 600
  taglineAr: 117.7, // «المعرفة أسرع مما تتوقع»
  taglineEn: 164.2, // «Knowledge faster than you expect»
  // UI-03 lang-switch TOTAL: «AR» 12.7 + «EN» 14.0 (Tajawal 800, 11.2px)
  // + 16px padding each + 2px gap + 6px padding + 2px border
  langSwitch: 68.7,
  googleIcon: 40, // icon-only button at <=560px
  themeIcon: 38, // .icon-button
};

const html = read('index.html');
const js = read('app.js');
const css = read('styles.css');
const feat = read('features.css');
const upd = read('update-check.js');
const pkg = JSON.parse(read('package.json'));
const gradle = read('android/app/build.gradle');
const workflow = read('.github/workflows/release.yml');
const readme = read('README.md');
const notes = read('RELEASE_NOTES.md');

console.log('UI-01 — bottom-nav campaign label');
{
  const navSpan = html.match(/<span data-i18n="navCampaign">([^<]*)<\/span>/);
  check('nav item uses its own key navCampaign', Boolean(navSpan), 'span not found');
  check('nav label is exactly «الحملة»', navSpan && navSpan[1] === 'الحملة', navSpan && JSON.stringify(navSpan[1]));
  check('no nav <span> still uses modeCampaignTitle', !/<span data-i18n="modeCampaignTitle">/.test(html));
  const navBlock = html.split('data-nav="campaign"')[1] || '';
  check('campaign nav item does not use modeCampaignTitle', !navBlock.slice(0, 400).includes('modeCampaignTitle'));
  check('mode-card <h3> still uses modeCampaignTitle', html.includes('<h3 data-i18n="modeCampaignTitle">الحملة الفردية</h3>'));
  const [ar, en] = i18nValues(js, 'navCampaign');
  check('navCampaign AR is «الحملة»', ar === 'الحملة', JSON.stringify(ar));
  check('navCampaign EN is «Campaign»', en === 'Campaign', JSON.stringify(en));
  const [cardAr] = i18nValues(js, 'modeCampaignTitle');
  check('modeCampaignTitle AR untouched («الحملة الفردية»)', cardAr === 'الحملة الفردية', JSON.stringify(cardAr));
  // Nav item ~63px wide at 360px (344px dock - 16px padding - 62px main
  // - 12px main margins, / 4 items); label must fit one line in it.
  const w = estTextWidthPx('الحملة', 10.24); // 0.64rem
  check(`«الحملة» fits one line in a ~63px nav item (est. ${w.toFixed(0)}px)`, w < 63);
}

console.log('UI-02 — async mode-card footer wraps');
{
  const body = ruleBody(feat, '.mode-card-footer');
  check('.mode-card-footer exists in features.css', Boolean(body));
  check('.mode-card-footer has flex-wrap: wrap', Boolean(body) && /flex-wrap:\s*wrap/.test(body), body);
}

console.log('UI-03 — guest topbar collapses to one row at ≤560px');
{
  const btn = html.match(/<button type="button" class="google-button"[^>]*>([\s\S]*?)<\/button>/);
  check('google-button keeps data-action="google-signin"', html.includes('class="google-button" data-action="google-signin"'));
  check('google-button contains a «G» svg', Boolean(btn) && btn[1].includes('google-g-icon'));
  check('google-button label lives in .google-button-text', Boolean(btn) && btn[1].includes('class="google-button-text"'));
  check('google-button has an aria-label', /class="google-button" data-action="google-signin" aria-label="[^"]+"/.test(html));
  check('app.js writes the label into .google-button-text', js.includes("querySelector('.google-button-text')"));
  check('app.js keeps the aria-label in sync', js.includes("setAttribute('aria-label', googleLabel)"));
  check('app.js still sets both sign-in texts', js.includes("tr('تسجيل الدخول بـ Google', 'Sign in with Google')"));
  const m560 = feat.split('@media (max-width: 560px)')[1] || '';
  check('≤560px hides .google-button-text', /\.google-button \.google-button-text\s*\{\s*display:\s*none/.test(m560));
  check('≤560px shows the «G» icon', /\.google-button \.google-g-icon\s*\{\s*display:\s*block/.test(m560));
  check('≤560px icon button is a 40px target', /\.google-button\s*\{[^}]*min-width:\s*40px;[^}]*min-height:\s*40px/.test(m560));
  check('≤560px topbar does not wrap', /\.topbar\s*\{[^}]*flex-wrap:\s*nowrap/.test(m560));
  check('≤560px top-actions do not wrap', /\.top-actions\s*\{[^}]*flex-wrap:\s*nowrap/.test(m560));
  check('≤560px topbar gap tightens to 6px', /\.topbar\s*\{[^}]*gap:\s*6px/.test(m560));
  check('≤560px top-actions gap tightens to 4px', /\.top-actions\s*\{[^}]*gap:\s*4px/.test(m560));
  check('≤560px brand-mark shrinks to 32px', /\.brand-mark\s*\{[^}]*width:\s*32px/.test(m560));
  check('≤560px hides the decorative brand tagline', /\.brand-copy small\s*\{\s*display:\s*none/.test(m560));
  check('≤560px lang-btn padding stays 4px 8px', /\.lang-btn\s*\{[^}]*padding:\s*4px 8px/.test(m560));
  check('≤560px brand gap stays 8px', /\.brand\s*\{[^}]*gap:\s*8px/.test(m560));
  // Measured outcome (fix round 1): the guest topbar must fit in BOTH
  // languages at 360px (bar 336px) and 390px (bar 366px) with >=10px
  // margin. Row = brand + topbar gap + lang-switch + 2x top-actions gap
  // + Google icon + theme icon. Brand = mark + 8px gap + name (tagline
  // hidden) — or max(name, tagline) if the tagline ever comes back.
  const m560Mark = Number((m560.match(/\.brand-mark\s*\{[^}]*width:\s*(\d+)px/) || [])[1]);
  const m560TopGap = Number((m560.match(/\.topbar\s*\{[^}]*gap:\s*(\d+)px/) || [])[1]);
  const m560ActGap = Number((m560.match(/\.top-actions\s*\{[^}]*gap:\s*(\d+)px/) || [])[1]);
  const taglineHidden = /\.brand-copy small\s*\{\s*display:\s*none/.test(m560);
  for (const [lang, name, tag] of [['AR', MEASURED.brandNameAr, MEASURED.taglineAr], ['EN', MEASURED.brandNameEn, MEASURED.taglineEn]]) {
    const brand = m560Mark + 8 + (taglineHidden ? name : Math.max(name, tag));
    const total = brand + m560TopGap + MEASURED.langSwitch + 2 * m560ActGap + MEASURED.googleIcon + MEASURED.themeIcon;
    check(`topbar ${lang} total ${total.toFixed(1)}px fits a 336px bar at 360px with >=10px margin`, total + 10 <= 336, `margin ${(336 - total).toFixed(1)}px`);
    check(`topbar ${lang} total ${total.toFixed(1)}px fits a 366px bar at 390px with >=10px margin`, total + 10 <= 366, `margin ${(366 - total).toFixed(1)}px`);
  }
}

console.log('UI-04 — update card above the nav + dismiss ×');
{
  const cardRule = ruleBody(html, '.update-card');
  check('.update-card exists (inline <style>)', Boolean(cardRule));
  check('.update-card bottom is 84px', Boolean(cardRule) && /bottom:\s*84px/.test(cardRule), cardRule);
  check('update card has a .update-card-close rule', html.includes('.update-card-close {'));
  check('showUpdateCard creates the dismiss button', upd.includes("closeBtn.className = 'update-card-close'"));
  check('dismiss hides the card without a flag', upd.includes("closeBtn.addEventListener('click', function () { card.hidden = true; })"));
  check('dismiss button has an accessible label', upd.includes("closeBtn.setAttribute('aria-label'"));
  check('«لا تذكرني اليوم» behaviour untouched', upd.includes("safeSet(KEY_DISMISSED, todayString() + '|' + info.version)"));
}

console.log('UI-06 — Time Trial total-time chip + language-switch eyebrow');
{
  check('#totalTimeChip exists inside .race-chips', html.includes('id="totalTimeChip"') && html.indexOf('id="totalTimeChip"') > html.indexOf('class="race-chips"'));
  check('#totalTimeValue exists', html.includes('id="totalTimeValue"'));
  check('updateMatchClock writes the chip from the same remainSec', js.includes('if (ui.totalTimeValue) ui.totalTimeValue.textContent = formatClock(remainSec);'));
  // UI-06 follow-up (BUILD §11): the clock suffix lives ONLY on the
  // non-Time-Trial branch — in Time Trial the eyebrow is the bare base,
  // because the total-time chip already shows the same remaining time.
  // Restoring the suffix (one-line write, no mode branch) fails both.
  check('updateMatchClock writes the bare base in Time Trial (no clock suffix)', /ui\.raceEyebrow\.textContent = state\.mode === 'timetrial'\s*\n\s*\? onlineEyebrowBase/.test(js));
  check('updateMatchClock keeps the clock suffix for other modes', js.includes("`${onlineEyebrowBase} · ⏱ ${formatClock(remainSec)}`"));
  // Exactly one ⏱ in updateMatchClock — the non-Time-Trial branch.
  // A restored suffix (or a second TT write) would make it two.
  const clockFn = js.split('function updateMatchClock()')[1].split('\n}\n')[0];
  check('updateMatchClock contains ⏱ exactly once (non-Time-Trial branch only)', (clockFn.match(/⏱/g) || []).length === 1, `found ${(clockFn.match(/⏱/g) || []).length}`);
  check('ui object references #totalTimeValue', js.includes("totalTimeValue: document.querySelector('#totalTimeValue')"));
  check('refreshRaceLanguage has a timetrial branch', js.includes("} else if (state.mode === 'timetrial') {"));
  check('timetrial branch re-derives the eyebrow base in the new language', js.includes("onlineEyebrowBase = tr('سباق الزمن', 'Time Trial');"));
  check('timetrial branch restores the eyebrow via updateMatchClock()', /state\.mode === 'timetrial'\) \{[\s\S]{0,600}?updateMatchClock\(\);/.test(js));
  check('timetrial branch keeps the «سباق الزمن» opponent name', /state\.mode === 'timetrial'\) \{[\s\S]{0,800}?ui\.opponentName\) ui\.opponentName\.textContent = tr\('سباق الزمن', 'Time Trial'\)/.test(js));
  check('.total-time-chip is hidden by default', /\.total-time-chip\s*\{\s*display:\s*none/.test(css));
  check('.total-time-chip shows only under .is-timetrial', /\.race-screen\.is-timetrial \.total-time-chip\s*\{\s*display:\s*inline-flex/.test(css));
  check('chip shares the streak/question chip styling', /\.streak-chip,\s*\n\.question-chip,\s*\n\.total-time-chip \{/.test(css));
  check('old else-branch no longer swallows timetrial', !/else \{\s*\n\s*if \(ui\.opponentName\) ui\.opponentName\.textContent = displayOpponent\(state\.opponentName\);\s*\n\s*if \(ui\.raceEyebrow\) \{\s*\n\s*ui\.raceEyebrow\.textContent = state\.mode === 'tournament'/.test(js) || js.includes("} else if (state.mode === 'timetrial') {"));
}

console.log('UI-08 — expired-badge contrast ≥ 4.5:1 (dark card, after blending)');
{
  const m = css.match(/\.async-badge-expired\s*\{([^}]*)\}/);
  check('.async-badge-expired rule exists', Boolean(m));
  const body = m ? m[1] : '';
  check('badge text is #e4e4e7', /color:\s*#e4e4e7/.test(body), body);
  check('badge background stays #52525b', /background:\s*#52525b/.test(body), body);
  check('badge opacity stays 0.75', /opacity:\s*0\.75/.test(body), body);
  // Full-blend model: the whole badge (bg + text) sits at 0.75 opacity
  // over what is behind it — the dark card (#0b231b, --card-solid) and
  // the match row (rgba(255,255,255,0.03) over the same card).
  const rowBg = blend('#ffffff', '#0b231b', 0.03);
  for (const [where, bg] of [['card #0b231b', '#0b231b'], [`row ${rowBg}`, rowBg]]) {
    const r = contrast(blend('#e4e4e7', bg, 0.75), blend('#52525b', bg, 0.75));
    check(`effective contrast over ${where} is ≥ 4.5:1 (${r.toFixed(2)}:1)`, r >= 4.5);
  }
}

console.log('UI-09 — race title start-aligned at ≤680px, one line (fix round 1)');
{
  const m680 = css.split('@media (max-width: 680px)')[1] || '';
  check('≤680px topline is back to `auto 1fr auto` (centring withdrawn)', /\.race-topline\s*\{[^}]*grid-template-columns:\s*auto 1fr auto/.test(m680));
  check('no minmax(105px, max-content) side columns remain', !/minmax\(105px,\s*max-content\)/.test(css));
  check('≤680px heading is start-aligned', /\.race-heading\s*\{[^}]*text-align:\s*start/.test(m680));
  check('base (desktop) topline stays `1fr auto 1fr`', /\.race-topline\s*\{[^}]*grid-template-columns:\s*1fr auto 1fr/.test(css));
  check('base heading stays centred (desktop)', /\.race-heading\s*\{[^}]*text-align:\s*center/.test(css));
  // Fix round 2 (D3, spec exception, coordinator-granted): ONLY the
  // quit button's HORIZONTAL padding changes, at <=680px only, 14px ->
  // 8px. Vertical padding, height, text, handler and the desktop rule
  // are untouched. features.css loads after styles.css, so the <=680px
  // rule there wins over the base rule at equal specificity.
  const m680feat = feat.split('@media (max-width: 680px)')[1] || '';
  check('≤680px quit button padding is 9px 8px (D3 fix)', /\.quit-button\s*\{\s*padding:\s*9px 8px;/.test(m680feat), m680feat.slice(0, 120));
  check('base quit button rule still has 9px 14px padding', /\.quit-button\s*\{\s*padding:\s*9px 14px;/.test(feat));
  check('≤680px quit rule changes padding only (no width/font-size)', /\.quit-button\s*\{\s*padding:\s*9px 8px;/.test(m680feat) && !/\.quit-button\s*\{[^}]*width:/.test(m680feat) && !/\.quit-button\s*\{[^}]*font-size:/.test(m680feat));
  check('base quit button font-size stays 0.8rem', /\.quit-button\s*\{[^}]*font-size:\s*0\.8rem/.test(feat));
  // Measured outcome (fix round 1, corrected in fix round 2): the title
  // must fit its middle column on ONE line in both languages at 360px
  // (bar 336px) and 390px (bar 366px). The middle column is derived
  // from the grid actually declared at <=680px: `auto` sides take their
  // measured max-content (quit button / chips), a `minmax(105px, …)`
  // side would clamp to >=105px — so reverting the fix shrinks the
  // middle to 110px and this assertion fails, as it must. Two topline
  // gaps (8px each). Fix round 2 (QA O9): normal modes use streak «10»
  // (57.7, the true max in a 10-question race), Time Trial uses the
  // TRUE worst case (streak «80» 59.5 + chip «0:00» 65.8), and all
  // eyebrow pills count the 1px border each side.
  const grid = (m680.match(/\.race-topline\s*\{[^}]*grid-template-columns:\s*([^;]+);/) || [])[1] || '';
  const side = (measured) => (/minmax\(105px/.test(grid) ? Math.max(105, measured) : measured);
  // The quit button total is DERIVED from the <=680px padding actually
  // declared in features.css (8px after the D3 fix; 14px in the base):
  // total = text + 2 * padding + 2px border. A reverted padding
  // therefore shrinks every middle column below by 12px and the fit
  // assertions fail — the geometry is not asserted from a constant.
  const hpad680 = Number((m680feat.match(/\.quit-button\s*\{\s*padding:\s*9px (\d+)px/) || [])[1] ?? 14);
  const quitAt680 = {
    AR: MEASURED.quitTextAr + 2 * hpad680 + 2,
    EN: MEASURED.quitTextEn + 2 * hpad680 + 2,
  };
  console.log(`  (info) quit button at <=680px: padding ${hpad680}px -> total AR ${quitAt680.AR.toFixed(1)}px / EN ${quitAt680.EN.toFixed(1)}px`);
  const chipsNormal = MEASURED.streakChip10;
  const chipsTT = MEASURED.streakChipWorst + 8 + MEASURED.totalTimeChipWorst;
  for (const [vw, bar] of [[360, 336], [390, 366]]) {
    for (const [lang, quit, title, eyebrow] of [
      ['AR', quitAt680.AR, MEASURED.titleAr, MEASURED.eyebrowLocalAr],
      ['EN', quitAt680.EN, MEASURED.titleEn, MEASURED.eyebrowLocalEn],
    ]) {
      const middle = bar - side(quit) - side(chipsNormal) - 16;
      check(`title ${lang} ${title}px fits the ${middle.toFixed(1)}px middle column at ${vw}px`, title < middle, `spare ${(middle - title).toFixed(1)}px`);
      check(`local eyebrow ${lang} pill ${eyebrow}px fits the ${middle.toFixed(1)}px middle column at ${vw}px`, eyebrow < middle, `spare ${(middle - eyebrow).toFixed(1)}px`);
    }
    // Time Trial: the short title («السؤال N») must also fit the smaller
    // middle (the UI-06 total-time chip joins the streak chip).
    for (const [lang, quit, title] of [['AR', quitAt680.AR, MEASURED.ttTitleAr], ['EN', quitAt680.EN, MEASURED.ttTitleEn]]) {
      const middleTT = bar - side(quit) - side(chipsTT) - 16;
      check(`Time Trial title ${lang} ${title}px fits the ${middleTT.toFixed(1)}px middle column at ${vw}px`, title < middleTT, `spare ${(middleTT - title).toFixed(1)}px`);
    }
  }
  // UI-06 follow-up (BUILD §11, fixed in fix round 2 — D3): the Time
  // Trial eyebrow is the mode name alone now («سباق الزمن» / «Time
  // Trial», no clock suffix — the total-time chip shows the same time).
  // Its pill must FIT the Time Trial middle column in the TRUE worst
  // case (QA O9): streak chip «80» 59.5px + chip value «0:00» 65.8px,
  // border counted — not the old «12»/«2:00» case, and NOT a ≤2.0px-over
  // bound. The old bound is gone: a ~1–2px squeeze is not a fix, and
  // the quit-padding change must reach a real fit (+4.3px at 360px AR).
  // The race-start fit (1-digit streak «0» + chip «2:00») is asserted
  // separately. Restoring the clock suffix (old pills 130.7 / 121.2
  // with border) fails every assertion below — see the revert probe in
  // BUILD §12. The pill used here is derived from the code, not just
  // the constants: it is the name-alone pill ONLY while updateMatchClock
  // writes the bare base in Time Trial.
  const ttBare = /ui\.raceEyebrow\.textContent = state\.mode === 'timetrial'\s*\n\s*\? onlineEyebrowBase/.test(js);
  for (const [vw, bar] of [[360, 336], [390, 366]]) {
    for (const [lang, quit, pill] of [['AR', quitAt680.AR, ttBare ? MEASURED.eyebrowTTAr : 130.7], ['EN', quitAt680.EN, ttBare ? MEASURED.eyebrowTTEn : 121.2]]) {
      const middleTT = bar - side(quit) - side(chipsTT) - 16;
      const middleTT1 = bar - side(quit) - side(MEASURED.streakChip1 + 8 + MEASURED.totalTimeChipStart) - 16;
      check(`Time Trial eyebrow ${lang} pill ${pill}px FITS the ${middleTT.toFixed(1)}px middle column at ${vw}px (true worst case: streak «80» + chip «0:00», border counted)`, pill < middleTT, `spare ${(middleTT - pill).toFixed(1)}px`);
      if (vw === 360 && lang === 'AR') {
        check(`Time Trial eyebrow AR pill ${pill}px fits the ${middleTT1.toFixed(1)}px middle at 360px (race start: 1-digit streak + chip «2:00»)`, pill < middleTT1, `spare ${(middleTT1 - pill).toFixed(1)}px`);
      }
      console.log(`  (info) Time Trial eyebrow ${lang} pill ${pill}px vs ${middleTT.toFixed(1)}px worst-case middle at ${vw}px — ${pill < middleTT ? `fits (+${(middleTT - pill).toFixed(1)}px)` : `SHORT ${(pill - middleTT).toFixed(1)}px`}`);
    }
  }
}

console.log('UI-10 — modal close button is 44×44px');
{
  const body = ruleBody(css, '.modal-close');
  check('.modal-close exists', Boolean(body));
  check('.modal-close width is 44px', Boolean(body) && /width:\s*44px/.test(body), body);
  check('.modal-close height is 44px', Boolean(body) && /height:\s*44px/.test(body), body);
  check('glyph size unchanged (font-size 1.3rem)', Boolean(body) && /font-size:\s*1\.3rem/.test(body), body);
}

console.log('UI-13 — booster labels by effect + freeze disabled with no opponent');
{
  const [freezeAr, freezeEn] = i18nValues(js, 'boosterFreeze');
  const [doubleAr, doubleEn] = i18nValues(js, 'boosterDouble');
  const [skipAr, skipEn] = i18nValues(js, 'boosterSkip');
  check('boosterFreeze AR is «جمّد الخصم»', freezeAr === 'جمّد الخصم', JSON.stringify(freezeAr));
  check('boosterFreeze EN is «Freeze Opponent»', freezeEn === 'Freeze Opponent', JSON.stringify(freezeEn));
  check('boosterDouble AR is «ضاعف التالية»', doubleAr === 'ضاعف التالية', JSON.stringify(doubleAr));
  check('boosterDouble EN is «Double Next»', doubleEn === 'Double Next', JSON.stringify(doubleEn));
  check('boosterSkip stays «تخطّ» / «Skip»', skipAr === 'تخطّ' && skipEn === 'Skip', `${skipAr} / ${skipEn}`);
  check('markup still uses data-i18n boosterFreeze/boosterDouble', html.includes('data-i18n="boosterFreeze"') && html.includes('data-i18n="boosterDouble"'));
  check('updatePowers knows the no-opponent modes', /freezeNoOpponent[\s\S]{0,200}?state\.mode === 'daily'[\s\S]{0,80}?state\.mode === 'campaign'[\s\S]{0,80}?state\.mode === 'online'/.test(js));
  check('updatePowers disables the freeze button (attribute)', js.includes('btn.disabled = freezeNoOpponent;'));
  check('updatePowers adds the visible .disabled class for it', js.includes("btn.classList.toggle('disabled', left <= 0 || freezeNoOpponent);"));
  check('once-per-race rule untouched (powers still decrement)', js.includes('state.powers.freeze -= 1;'));
  check('5-second freeze untouched', js.includes('state.frozenUntil = Date.now() + 5000;'));
  check('.booster-list still wraps (buttons wrap as units)', /\.booster-list\s*\{[^}]*flex-wrap:\s*wrap/.test(css));
  const wFreeze = estTextWidthPx('جمّد الخصم', 12.48); // 0.78rem
  const wDouble = estTextWidthPx('ضاعف التالية', 12.48);
  check(`«جمّد الخصم» fits one line inside its button (label est. ${wFreeze.toFixed(0)}px)`, wFreeze < 110);
  check(`«ضاعف التالية» fits one line inside its button (label est. ${wDouble.toFixed(0)}px)`, wDouble < 110);
}

console.log('UI-14 — Discover heading, one word per language');
{
  const [discAr, discEn] = i18nValues(js, 'discoverTitle');
  check('discoverTitle AR is exactly «اكتشف»', discAr === 'اكتشف', JSON.stringify(discAr));
  check('discoverTitle EN stays «Discover»', discEn === 'Discover', JSON.stringify(discEn));
  const h2 = html.match(/<h2 id="discoverTitle"[^>]*>([^<]*)<\/h2>/);
  check('hardcoded <h2> is exactly «اكتشف»', Boolean(h2) && h2[1] === 'اكتشف', h2 && JSON.stringify(h2[1]));
}

console.log('Version bump — v1.5.21 → v1.5.22, versionCode 30 → 31');
{
  check('package.json version is 1.5.22', pkg.version === '1.5.22', pkg.version);
  check("update-check.js CURRENT_VERSION is '1.5.22'", upd.includes("var CURRENT_VERSION = '1.5.22';"));
  check('index.html footer is v1.5.22', html.includes('سباق المعلومات · v1.5.22'));
  check('app.js footer string is v1.5.22 (AR+EN)', js.includes("tr('سباق المعلومات · v1.5.22', 'Knowledge Race · v1.5.22')"));
  check('profile sheet current-version line is v1.5.22', js.includes('<b>v1.5.22</b>'));
  check('profile sheet footer string is v1.5.22 (AR+EN)', js.includes("tr('الإصدار v1.5.22', 'Version v1.5.22')"));
  check('build.gradle versionCode is 31', /versionCode 31/.test(gradle));
  check('build.gradle versionName is "1.5.22"', /versionName "1\.5\.22"/.test(gradle));
  check('workflow comment is v1.5.22', workflow.includes('# إصدار v1.5.22:'));
  check('workflow web-zip filename is v1.5.22', workflow.includes('sibaq-al-maalumat-web-v1.5.22.zip'));
  check('workflow APK filename is v1.5.22', workflow.includes('sibaq-al-maalumat-v1.5.22.apk'));
  check('workflow creates release v1.5.22', workflow.includes('gh release create v1.5.22'));
  check('workflow release title is v1.5.22', workflow.includes('--title "سباق المعلومات v1.5.22"'));
  check('workflow heredoc carries the new notes', workflow.includes('ما الجديد') && workflow.includes('جمّد الخصم') && workflow.includes('اكتشف'));
  check('README latest-version line is v1.5.22', readme.includes('[v1.5.22](https://github.com/Ali-awwww/sibaq-al-maalumat/releases/tag/v1.5.22)'));
  check('README install steps name v1.5.22 files', readme.includes('sibaq-al-maalumat-v1.5.22.apk') && readme.includes('sibaq-al-maalumat-web-v1.5.22.zip'));
  check('README has a «الجديد في v1.5.22» section', readme.includes('## الجديد في v1.5.22'));
  check('README v1.5.22 section sits above the v1.5.21 section', readme.indexOf('## الجديد في v1.5.22') < readme.indexOf('## الجديد في v1.5.21'));
  check('RELEASE_NOTES.md heading is «## ما الجديد»', notes.startsWith('## ما الجديد'));
  const bullets = notes.split('\n').filter((l) => l.startsWith('- '));
  check('RELEASE_NOTES.md has 10 user-facing bullets', bullets.length === 10, `${bullets.length} bullets`);
  check('release notes carry no internal details', !/WCAG|1\.5\.21|styles\.css|app\.js|flex-wrap|44px|4\.5:1/.test(notes));
  for (const b of bullets) {
    check(`workflow heredoc contains release-notes bullet: ${b.slice(0, 28)}…`, workflow.includes(b));
  }
}

console.log('No live 1.5.21 remains (history comments excepted)');
{
  const shipped = ['app.js', 'styles.css', 'features.css', 'index.html', 'update-check.js', 'package.json', 'android/app/build.gradle', '.github/workflows/release.yml', 'README.md', 'config.js', 'questions.js', 'RELEASE_NOTES.md'];
  for (const rel of shipped) {
    const text = read(rel);
    // History is allowed: `//` / `/*` comment lines, and the kept
    // «الجديد في v1.5.21» history section heading in README.md.
    const bad = text.split('\n').filter((line) => line.includes('1.5.21') && !/^\s*(\/\/|\/\*|\*)/.test(line) && line.trim() !== '## الجديد في v1.5.21');
    check(`${rel}: no live 1.5.21 (${bad.length} bad line${bad.length === 1 ? '' : 's'})`, bad.length === 0, bad.slice(0, 2).join(' | '));
  }
  check('no versionCode 30 remains in build.gradle', !/versionCode 30/.test(gradle));
  // History comments are allowed: list them so the run shows they were seen.
  const hist = [];
  for (const rel of ['app.js', 'styles.css']) {
    read(rel).split('\n').forEach((line, i) => {
      if (line.includes('1.5.21')) hist.push(`${rel}:${i + 1}`);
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
