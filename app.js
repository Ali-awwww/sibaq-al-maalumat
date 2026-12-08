// سباق المعلومات — منطق اللعبة (الإصدار 1.0)
// بنك الأسئلة: 36 سؤالاً أساسياً في هذا الملف + 64 سؤالاً في questions.js = 100 سؤال موثّق بمصدره.
// يُحمَّل questions.js وconfig.js قبل هذا الملف (سكربتات عادية) ويقرأهما عبر window.
const EXTRA_QUESTIONS = window.EXTRA_QUESTIONS || [];
const SIBAQ_CONFIG = window.SIBAQ_CONFIG || {};
const SUPABASE_CONFIGURED = Boolean(SIBAQ_CONFIG.SUPABASE_URL && SIBAQ_CONFIG.SUPABASE_ANON_KEY);
const GOOGLE_CONFIGURED = Boolean(SIBAQ_CONFIG.GOOGLE_CLIENT_ID);
// Migrate legacy ilmrace storage keys to the new sibaq keys on first run, so existing players keep their profile and settings.
function migrateLegacyKey(s, k, o) { try { if (s.getItem(k) === null) { const v = s.getItem(o); if (v !== null) s.setItem(k, v); } } catch (e) {} }
migrateLegacyKey(localStorage, 'sibaq-profile-v1', 'ilmrace-profile-v1');
migrateLegacyKey(localStorage, 'sibaq-theme', 'ilmrace-theme');
migrateLegacyKey(sessionStorage, 'sibaq-pending-action', 'ilmrace-pending-action');

// ── ربط Supabase الحقيقي ──────────────────────────────────────────────
// مشروع Supabase «sibaq-al-maalumat» (eu-west-1) — الرابط والمفتاح العام
// في config.js. كل عمليات الشبكة هنا «أفضل جهد»: عند أي فشل تعود اللعبة
// إلى الوضع المحلي دون كسر اللعب. يُحمَّل عميل Supabase JS ديناميكياً
// من CDN حتى لا يتوقف تحميل اللعبة إن تعذّر الوصول إلى الشبكة.
const SUPABASE_JS_URL = 'https://cdn.jsdelivr.net/npm/@supabase/supabase-js@2/+esm';
let supabaseClient = null;
let supabaseUser = null;
let supabaseClientPromise = null;
let authListenerRegistered = false;
let onlineMatch = null;
let onlineEyebrowBase = '';
let pendingRoomSettings = { count: 10, seconds: 15, totalSeconds: null };
let remoteQuestionsMerged = false;

const CACHED_QUESTIONS_KEY = 'sibaq-cached-questions-v1';
const GUEST_LINK_KEY = 'sibaq-guest-link-v1';
const LANG_KEY = 'sibaq-lang-v1';

function loadLang() {
  try {
    return localStorage.getItem(LANG_KEY) === 'en' ? 'en' : 'ar';
  } catch (error) {
    return 'ar';
  }
}

let currentLang = loadLang();
function isEn() { return currentLang === 'en'; }
function tr(ar, en) { return isEn() ? en : ar; }
function escapeHtml(value) {
  return String(value == null ? '' : value)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function isExcludedPlayerName(name) {
  if (!name) return false;
  const str = String(name).trim();
  const clean = str.replace(/[\s\u200B-\u200D\uFEFF_\-ـ]+/g, '').toLowerCase();
  if (clean === 'مؤيدعبدو' || clean === 'مؤيدعبد' || clean === 'muayyadabdo' || clean === 'moayedabdo') return true;
  if (str.includes('مؤيد') && str.includes('عبدو')) return true;
  if (/mo[ay]+ed/i.test(str) && /abdo/i.test(str)) return true;
  return false;
}

function purgeExcludedUserData() {
  try {
    if (typeof localStorage === 'undefined') return;
    for (let i = 0; i < localStorage.length; i++) {
      const key = localStorage.key(i);
      if (!key) continue;
      if (key.startsWith('sibaq-') || key.startsWith('ilmrace-')) {
        const raw = localStorage.getItem(key);
        if (raw && (raw.includes('مؤيد') && raw.includes('عبدو'))) {
          try {
            const parsed = JSON.parse(raw);
            if (parsed && typeof parsed === 'object') {
              if (isExcludedPlayerName(parsed.name) || isExcludedPlayerName(parsed.displayName)) {
                parsed.name = 'ضيف';
                if (parsed.google) parsed.google = null;
                localStorage.setItem(key, JSON.stringify(parsed));
              } else if (Array.isArray(parsed)) {
                const filtered = parsed.filter((item) => {
                  const n = item && (item.name || item.display_name || item.playerName || item.username);
                  return !isExcludedPlayerName(n);
                });
                localStorage.setItem(key, JSON.stringify(filtered));
              }
            }
          } catch (e) { /* ignore parse error */ }
        }
      }
    }
    if (typeof profile !== 'undefined' && profile && isExcludedPlayerName(profile.name)) {
      profile.name = 'ضيف';
      if (profile.google) profile.google = null;
      if (typeof saveProfile === 'function') saveProfile();
    }
  } catch (err) {
    console.warn('purgeExcludedUserData error:', err);
  }
}

function isNativeCapacitorApp() {
  if (typeof window === 'undefined') return false;
  if (window.Capacitor && typeof window.Capacitor.isNativePlatform === 'function' && window.Capacitor.isNativePlatform()) {
    return true;
  }
  return Boolean(
    window.location &&
    (window.location.protocol === 'capacitor:' || (window.location.hostname === 'localhost' && !window.location.port))
  );
}

function getSupabaseRedirectUrl() {
  if (isNativeCapacitorApp()) {
    return 'sibaqalmaalumat://auth/callback';
  }
  return `${location.origin}${location.pathname}`;
}

async function handleIncomingAuthTokens(rawUrl) {
  if (!rawUrl) return;
  try {
    const client = await getSupabaseClient();
    if (!client || !client.auth) return;
    let hash = '';
    let search = '';
    if (rawUrl.includes('#')) hash = rawUrl.split('#')[1];
    if (rawUrl.includes('?')) search = rawUrl.split('?')[1].split('#')[0];
    if (hash && (hash.includes('access_token=') || hash.includes('refresh_token='))) {
      const params = new URLSearchParams(hash);
      const access_token = params.get('access_token');
      const refresh_token = params.get('refresh_token');
      if (access_token && refresh_token && typeof client.auth.setSession === 'function') {
        await client.auth.setSession({ access_token, refresh_token });
      }
    }
    if (search && search.includes('code=') && typeof client.auth.exchangeCodeForSession === 'function') {
      const searchParams = new URLSearchParams(search);
      const code = searchParams.get('code');
      if (code) {
        await client.auth.exchangeCodeForSession(code);
      }
    }
    await refreshSupabaseSession();
  } catch (err) {
    console.warn('تعذّر معالجة جلسة الدخول من الرابط', err);
  }
}

if (typeof window !== 'undefined' && window.Capacitor && window.Capacitor.Plugins && window.Capacitor.Plugins.App) {
  try {
    window.Capacitor.Plugins.App.addListener('appUrlOpen', (event) => {
      if (event && event.url) { handleIncomingAuthTokens(event.url); handleIncomingRoomLink(event.url); }
    });
  } catch (e) { /* ignore */ }
}

function isAppOnline() {
  return typeof navigator === 'undefined' ? true : navigator.onLine !== false;
}

function showOfflineRequiredMessage() {
  openModal(
    tr('📡 وضع غير متاح دون اتصال', '📡 Offline Unavailable'),
    tr('<p>هذا الوضع يحتاج اتصالاً بالإنترنت.</p>', '<p>This mode requires an internet connection.</p>'),
    'info',
  );
}

function isLinkedGoogleAccount() {
  return Boolean((supabaseUser && !supabaseUser.is_anonymous) || (profile && profile.google && profile.google.email));
}

function updateConnectionStatus() {
  if (ui.homeEyebrow) {
    ui.homeEyebrow.innerHTML = isAppOnline()
      ? tr('<span class="live-dot"></span>الموسم الأول · متصل وجاهز', '<span class="live-dot"></span>Season 1 · Online & Ready')
      : tr('<span class="live-dot"></span>وضع عدم الاتصال · التدريب والتحدي اليومي جاهزان', '<span class="live-dot"></span>Offline Mode · Practice & Daily Ready');
  }
}

function getSupabaseClient() {
  if (supabaseClient) return Promise.resolve(supabaseClient);
  if (!SUPABASE_CONFIGURED || !isAppOnline()) return Promise.resolve(null);
  if (!supabaseClientPromise) {
    supabaseClientPromise = import(SUPABASE_JS_URL)
      .then((mod) => {
        const storageEngine = typeof window !== 'undefined' && window.localStorage ? window.localStorage : undefined;
        supabaseClient = mod.createClient(SIBAQ_CONFIG.SUPABASE_URL, SIBAQ_CONFIG.SUPABASE_ANON_KEY, {
          auth: {
            persistSession: true,
            autoRefreshToken: true,
            detectSessionInUrl: true,
            storage: storageEngine,
          },
        });
        return supabaseClient;
      })
      .catch((error) => {
        console.warn('تعذّر تحميل مكتبة Supabase', error);
        supabaseClientPromise = null;
        return null;
      });
  }
  return supabaseClientPromise;
}

async function refreshSupabaseSession() {
  const client = await getSupabaseClient();
  if (!client) return null;
  try {
    const { data, error } = await client.auth.getSession();
    if (!error && data && data.session && data.session.user) {
      supabaseUser = data.session.user;
    } else if (typeof client.auth.refreshSession === 'function') {
      try {
        const refreshed = await client.auth.refreshSession();
        if (refreshed && refreshed.data && refreshed.data.session) {
          supabaseUser = refreshed.data.session.user;
        }
      } catch (err) { /* ignore */ }
    }
    if (supabaseUser && !supabaseUser.is_anonymous) {
      await upsertSupabaseProfile();
      resumePendingSupabaseAction();
    }
    if (!authListenerRegistered) {
      authListenerRegistered = true;
      client.auth.onAuthStateChange(async (_event, session) => {
        if (session && session.user) {
          if (supabaseUser && !supabaseUser.is_anonymous && session.user.is_anonymous) {
            return;
          }
          supabaseUser = session.user;
          if (!supabaseUser.is_anonymous) {
            await upsertSupabaseProfile();
            resumePendingSupabaseAction();
          }
        } else if (_event === 'SIGNED_OUT') {
          supabaseUser = null;
        }
      });
    }
  } catch (error) { console.warn('تعذّر استعادة جلسة Supabase', error); }
  return supabaseUser;
}

async function resumePendingSupabaseAction() {
  // الفرض بتكاسل للمهلة + شارة «دورك» عند كل استعادة جلسة (v1.5.12) — قبل
  // إرجاع الإجراء المعلق، لأنها تعمل حتى بلا إجراء معلق.
  if (supabaseUser && !supabaseUser.is_anonymous) {
    sbExpireStaleAsyncMatches(null);
    refreshAsyncTurnBadge(true);
  }
  let pending = null;
  try { pending = sessionStorage.getItem('sibaq-pending-action'); sessionStorage.removeItem('sibaq-pending-action'); } catch (error) { /* no storage */ }
  if (!pending || !supabaseUser || supabaseUser.is_anonymous) return;
  if (pending === 'random') openOnlineQuick();
  else if (pending === 'room') openRoom();
  else if (pending === 'async') openAsync();
  else if (pending === 'async-list') openAsyncMatches();
  else if (pending === 'link-gmail') showToast(tr('تم ربط حساب Gmail وحفظ تقدّمك بنجاح ✓', 'Gmail account linked & progress saved ✓'));
  else if (pending.startsWith('join:')) joinRoomByCode(pending.slice(5));
}

async function upsertSupabaseProfile() {
  if (!supabaseClient || !supabaseUser || supabaseUser.is_anonymous) return;
  try {
    const meta = supabaseUser.user_metadata || {};
    const name = meta.full_name || meta.name || (profile.name && profile.name !== 'ضيف' ? profile.name : 'لاعب');
    const username = (supabaseUser.email || supabaseUser.id).split('@')[0].toLowerCase().replace(/[^a-z0-9_]/g, '_').slice(0, 30) || `player_${supabaseUser.id.slice(0, 8)}`;

    let guestSnapshot = null;
    try {
      const rawGuest = localStorage.getItem(GUEST_LINK_KEY);
      if (rawGuest) {
        guestSnapshot = JSON.parse(rawGuest);
        localStorage.removeItem(GUEST_LINK_KEY);
      }
    } catch (error) { /* ignore */ }

    let remote = null;
    try {
      const { data } = await supabaseClient.from('profiles').select('total_score,games_played,games_won,best_streak').eq('id', supabaseUser.id).maybeSingle();
      remote = data || null;
    } catch (error) { /* ignore */ }

    if (guestSnapshot) {
      profile.xp = (remote ? (remote.total_score || 0) : 0) + (guestSnapshot.xp || 0);
      profile.games = (remote ? (remote.games_played || 0) : 0) + (guestSnapshot.games || 0);
      profile.wins = (remote ? (remote.games_won || 0) : 0) + (guestSnapshot.wins || 0);
      profile.totalAnswered = Math.max(profile.totalAnswered || 0, guestSnapshot.totalAnswered || 0);
      profile.totalCorrect = Math.max(profile.totalCorrect || 0, guestSnapshot.totalCorrect || 0);
      profile.bestStreak = Math.max(remote ? (remote.best_streak || 0) : 0, guestSnapshot.bestStreak || 0, profile.bestStreak || 0);
      if (Array.isArray(guestSnapshot.achievements)) {
        const mergedAch = new Set([...(profile.achievements || []), ...guestSnapshot.achievements]);
        profile.achievements = [...mergedAch];
      }
      if (guestSnapshot.campaign) campaignState = mergeCampaignData(campaignState, guestSnapshot.campaign);
      if (guestSnapshot.league) leagueState = mergeLeagueData(leagueState, guestSnapshot.league);
    } else if (remote) {
      profile.xp = Math.max(profile.xp || 0, remote.total_score || 0);
      profile.games = Math.max(profile.games || 0, remote.games_played || 0);
      profile.wins = Math.max(profile.wins || 0, remote.games_won || 0);
      profile.bestStreak = Math.max(profile.bestStreak || 0, remote.best_streak || 0);
    }

    if (meta.sibaq_campaign) campaignState = mergeCampaignData(campaignState, meta.sibaq_campaign);
    if (meta.sibaq_league) leagueState = mergeLeagueData(leagueState, meta.sibaq_league);
    saveCampaign();
    saveLeague();

    profile.isGuest = false;
    profile.google = { email: supabaseUser.email || '', name };
    if (name) profile.name = name;

    await supabaseClient.from('profiles').upsert({
      id: supabaseUser.id,
      username,
      display_name: profile.name,
      avatar_url: meta.avatar_url || meta.picture || null,
      total_score: profile.xp,
      games_played: profile.games,
      games_won: profile.wins,
      best_streak: profile.bestStreak,
    }, { onConflict: 'id' });

    syncProgressToSupabaseMetadata();
    saveProfile();
    updateHomeStats();
    if (state.screen === 'campaign') renderCampaignScreen();
  } catch (error) { console.warn('تعذّر حفظ الملف في Supabase', error); }
}

async function trySupabaseAnonymousSignIn() {
  if (!SUPABASE_CONFIGURED || !isAppOnline() || (supabaseUser && !supabaseUser.is_anonymous)) return false;
  try {
    const client = await getSupabaseClient();
    if (!client || !client.auth || typeof client.auth.signInAnonymously !== 'function') return false;
    const { data, error } = await client.auth.signInAnonymously();
    if (!error && data && data.user) {
      if (!supabaseUser || supabaseUser.is_anonymous) {
        supabaseUser = data.user;
      }
      return true;
    }
  } catch (error) {
    /* Supabase قد يعطّل الدخول المجهول — نستخدم ملف الضيف المحلي بصمت */
  }
  return false;
}

async function openOAuthUrl(url) {
  if (!url) return false;
  const capBrowser = typeof window !== 'undefined' && window.Capacitor && window.Capacitor.Plugins && window.Capacitor.Plugins.Browser;
  if (isNativeCapacitorApp() && capBrowser && typeof capBrowser.open === 'function') {
    await capBrowser.open({ url });
    return true;
  }
  window.location.assign(url);
  return true;
}

async function signInWithGoogleSupabase() {
  if (!isAppOnline()) return { ok: false, reason: tr('هذا الوضع يحتاج اتصالاً بالإنترنت', 'This mode requires an internet connection') };
  const client = await getSupabaseClient();
  if (!client) return { ok: false, reason: tr('مكتبة Supabase غير متاحة', 'Supabase library unavailable') };
  const redirectTo = getSupabaseRedirectUrl();
  const { data, error } = await client.auth.signInWithOAuth({
    provider: 'google',
    options: {
      redirectTo,
      skipBrowserRedirect: true,
      queryParams: { access_type: 'offline', prompt: 'consent' },
    },
  });
  if (error) return { ok: false, reason: friendlyDbError(error, 'sign-in') };
  if (data && data.url) {
    await openOAuthUrl(data.url);
    return { ok: true };
  }
  return { ok: false, reason: tr('تعذّر إنشاء رابط تسجيل الدخول', 'Could not build OAuth URL') };
}

async function ensureSupabaseSignedIn(pendingAction) {
  if (!isAppOnline()) {
    showOfflineRequiredMessage();
    return false;
  }
  const client = await getSupabaseClient();
  if (!client) {
    showOfflineRequiredMessage();
    return false;
  }
  if (!supabaseUser) await refreshSupabaseSession();
  if (supabaseUser && !supabaseUser.is_anonymous) return true;
  const go = await openConfirm(
    tr('🔐 الدخول بـ Google مطلوب', '🔐 Google Sign-In Required'),
    tr('<p>أوضاع الإنترنت (المطابقة والغرف) تتطلب تسجيل الدخول بـ Google (Gmail فقط) عبر Supabase.</p>', '<p>Online modes (Random Match and Friends Rooms) require Google Sign-In (Gmail only) via Supabase.</p>'),
    tr('تسجيل الدخول بـ Google', 'Sign in with Google'),
    tr('لاحقاً', 'Later'),
  );
  if (go !== true) return false;
  try { if (pendingAction) sessionStorage.setItem('sibaq-pending-action', pendingAction); } catch (error) { /* no storage */ }
  await signInWithGoogleSupabase();
  return false;
}

// 441 (v1.5.19): session cache for display names — every display used to
// re-read profiles (my-matches rows, waiting screen, final screen, rematch,
// matchmaking). One entry per id, 5-minute TTL; cleared when the player
// changes their own name (edit-name action below).
const DISPLAY_NAME_CACHE_TTL_MS = 5 * 60 * 1000;
const displayNameCache = new Map();
function clearDisplayNameCache(userId) {
  if (userId) displayNameCache.delete(userId);
  else displayNameCache.clear();
}
async function sbDisplayName(userId) {
  if (!userId || !supabaseClient) return tr('خصم متصل', 'Online Opponent');
  const cached = displayNameCache.get(userId);
  if (cached && Date.now() - cached.at < DISPLAY_NAME_CACHE_TTL_MS) return cached.name;
  try {
    const { data } = await supabaseClient.from('profiles').select('display_name,username').eq('id', userId).maybeSingle();
    const name = (data && (data.display_name || data.username)) || tr('خصم متصل', 'Online Opponent');
    const clean = isExcludedPlayerName(name) ? tr('خصم متصل', 'Online Opponent') : name;
    displayNameCache.set(userId, { name: clean, at: Date.now() });
    return clean;
  } catch (error) { return tr('خصم متصل', 'Online Opponent'); }
}

function roomSeed(code) {
  return [...code].reduce((sum, ch) => (sum * 31 + ch.charCodeAt(0)) >>> 0, 7);
}

// إعدادات غرفة السباق — يحددها منشئ الغرفة: عدد الأسئلة، وقت كل سؤال (قيمة واحدة عامة لكل الأسئلة)، وقت المباراة كلها
// بنك الأسئلة الكامل = 1000 سؤال (35 أساسية + 965 إضافية في questions.js)؛ آخر خيار هو البنك كله.
// أي عدد صحيح بين 1 والبنك الكامل مقبول عند قراءة غرفة مخزّنة (لا يُرفض عدد غير موجود في القائمة).
const ROOM_QUESTION_COUNT_STEPS = [5, 10, 15, 20, 30, 50, 100, 200, 500];
const ROOM_QUESTION_COUNT_LARGE = 100;
function roomQuestionCountOptions() {
  const options = ROOM_QUESTION_COUNT_STEPS.filter((n) => n < QUESTION_BANK.length);
  if (!options.includes(QUESTION_BANK.length)) options.push(QUESTION_BANK.length);
  return options;
}
const ROOM_QUESTION_SECONDS = [10, 15, 20, 30];
const ROOM_MATCH_SECONDS = [60, 120, 180, 300];
const DEFAULT_ROOM_SETTINGS = { count: 10, seconds: 15, totalSeconds: null, maxPlayers: 2 };
function roomRaceSettings(room) {
  const rawCount = room ? Number(room.question_count) : NaN;
  const rawSeconds = room ? Number(room.question_seconds) : NaN;
  const rawTotal = room ? Number(room.match_seconds) : NaN;
  // 216 (v1.5.14 fix round): the match language, stored in the room at
  // creation (rooms.question_lang). Pre-1.5.14 rooms have no such column,
  // so they default to 'ar' — the full bank, unchanged behaviour.
  const rawLang = room ? room.question_lang : undefined;
  // 438 (v1.5.19): the player cap of a group challenge (rooms.max_players).
  const rawMax = room ? Number(room.max_players) : NaN;
  return {
    count: Number.isInteger(rawCount) && rawCount >= 1 && rawCount <= QUESTION_BANK.length ? rawCount : 10,
    seconds: ROOM_QUESTION_SECONDS.includes(rawSeconds) ? rawSeconds : 15,
    totalSeconds: ROOM_MATCH_SECONDS.includes(rawTotal) ? rawTotal : null,
    lang: rawLang === 'en' ? 'en' : 'ar',
    maxPlayers: Number.isInteger(rawMax) && rawMax >= 2 && rawMax <= 8 ? rawMax : 2,
  };
}
// 363 (v1.5.18): live rooms finally have a lifetime. A random room is
// only matchable while fresh (~90s); a 'waiting' room older than 10
// minutes is stale (its host is gone — app killed mid-wait) and must be
// refused, never matched. Live matches abandoned by both sides expire
// after 30 minutes (sbExpireStaleLiveMatches, same lazy pattern as the
// async expiry). All three windows are client-enforced; the atomic
// claim in sbCreateMatch is the backstop for races.
const LIVE_ROOM_FRESH_MS = 90 * 1000;
const LIVE_ROOM_MAX_AGE_MS = 10 * 60 * 1000;
// F1 (v1.5.19): the 30-minute bound is enforced SERVER-side now by the
// expire_stale_live_matches RPC (migration-v1519-rooms-claim-close.sql);
// this constant is the documented client-side value of the same bound.
const LIVE_MATCH_STALE_MS = 30 * 60 * 1000;
function isLiveRoomFresh(room, nowMs = Date.now()) {
  if (!room || !room.created_at) return false;
  const t = new Date(room.created_at).getTime();
  if (Number.isNaN(t)) return false;
  return nowMs - t <= LIVE_ROOM_FRESH_MS;
}
function isLiveRoomStale(room, nowMs = Date.now()) {
  if (!room || !room.created_at) return false;
  const t = new Date(room.created_at).getTime();
  if (Number.isNaN(t)) return false;
  return nowMs - t > LIVE_ROOM_MAX_AGE_MS;
}

// N6 (v1.5.17): Arabic count agreement — 1 and 11+ take the singular
// («11 دقيقة», not «11 دقائق»), 2 takes the dual («دقيقتان»), 3–10 the
// plural («دقائق»). English needs no such rule (the tr() second branch).
function arabicCountUnit(n, singular, dual, plural) {
  if (n === 1 || n >= 11) return singular;
  if (n === 2) return dual;
  return plural;
}
function formatTotalSecondsLabel(totalSeconds) {
  if (!totalSeconds) return tr('بلا حد', 'No limit');
  const mins = Math.round(totalSeconds / 60);
  return tr(`${mins} ${arabicCountUnit(mins, 'دقيقة', 'دقيقتان', 'دقائق')}`, `${mins} min`);
}
function formatClock(totalSeconds) {
  const s = Math.max(0, Math.ceil(totalSeconds));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}
function roomSettingsLine(settings) {
  const base = tr(`${settings.count} أسئلة · ${settings.seconds} ث/سؤال`, `${settings.count} questions · ${settings.seconds}s/question`);
  if (!settings.totalSeconds) return base;
  return `${base} · ⏱ ${tr('إجمالي', 'total')} ${formatTotalSecondsLabel(settings.totalSeconds)}`;
}

// Invite links shared to friends (WhatsApp etc.): WhatsApp only makes
// http/https links tappable — a raw sibaqalmaalumat:// deep link shows as
// plain text and cannot be tapped. The native app therefore shares the
// showcase redirect page, which immediately tries to open the app via the
// deep link and offers the APK download when the app is not installed.
// The deep link itself (incoming) is unchanged: appUrlOpen still joins.
const SHOWCASE_INVITE_URL = 'https://apps-showcase.pages.dev/sibaq/';
function buildRoomInviteLink(code) {
  if (isNativeCapacitorApp()) return `${SHOWCASE_INVITE_URL}?room=${code}`;
  return `${location.origin}${location.pathname}?room=${code}`;
}

function roomSettingsPickerHtml(options = {}) {
  const chip = (action, value, label, selected, extraCls = '') => `<button type="button" class="ghost-button room-opt${extraCls}${selected ? ' selected' : ''}" data-action="${action}" data-value="${value}">${label}</button>`;
  const countRow = roomQuestionCountOptions().map((n) => chip('room-set-count', n, n === QUESTION_BANK.length ? tr(`الكل (${n})`, `All (${n})`) : n, pendingRoomSettings.count === n, n === QUESTION_BANK.length ? ' room-opt-all' : '')).join('');
  const secRow = ROOM_QUESTION_SECONDS.map((n) => chip('room-set-seconds', n, tr(`${n} ث`, `${n}s`), pendingRoomSettings.seconds === n)).join('');
  const totalRow = chip('room-set-total', 'none', tr('بلا حد', 'No limit'), pendingRoomSettings.totalSeconds === null)
    + ROOM_MATCH_SECONDS.map((n) => chip('room-set-total', n, formatTotalSecondsLabel(n), pendingRoomSettings.totalSeconds === n)).join('');
  // الوضع غير المتزامن (v1.5.12): لا خيار «وقت المباراة كلها» — بلا معنى حين
  // يلعب كل طرف على وقته؛ يُخفى الصف ويُحفظ match_seconds = NULL دائماً.
  const totalRowHtml = options.hideTotal ? '' : `<div class="room-settings-row"><span class="room-settings-label">${tr('وقت المباراة كلها:', 'Total match time:')}</span><div class="room-opt-group">${totalRow}</div></div>`;
  const hint = options.hideTotal
    ? tr(`⏳ المهلة: 48 ساعة من الآن — يلعب كل لاعب جولته على وقته. بنك الأسئلة فيه ${QUESTION_BANK.length} سؤالاً — اختر «الكل» لتلعبها كلها.`, `⏳ Deadline: 48 hours from now — each of you plays your round on your own time. The question bank has ${QUESTION_BANK.length} questions — pick “All” to play them all.`)
    : tr(`بنك الأسئلة فيه ${QUESTION_BANK.length} سؤالاً — اختر «الكل» لتلعبها كلها. عند اختيار 100 سؤال فأكثر يعود وقت المباراة الكلي إلى «بلا حد» (ويمكنك تغييره بعدها إن أردت).`, `The question bank has ${QUESTION_BANK.length} questions — pick “All” to play them all. Picking 100+ questions resets the total match time to “No limit” (you can still change it afterwards if you want).`);
  // 438 (v1.5.19): group challenges — a players row, async only. 2 is a
  // duel; 4/6/8 make a group room (max_players > 2).
  const playersRowHtml = options.showPlayers
    ? `<div class="room-settings-row"><span class="room-settings-label">${tr('عدد اللاعبين:', 'Players:')}</span><div class="room-opt-group">${[2, 4, 6, 8].map((n) => chip('room-set-players', n, n === 2 ? tr('ثنائي', 'Duel (2)') : String(n), (pendingRoomSettings.maxPlayers || 2) === n)).join('')}</div></div>`
    : '';
  return `<div class="room-settings">
    <div class="room-settings-row"><span class="room-settings-label">${tr('عدد الأسئلة:', 'Questions:')}</span><div class="room-count-box" role="group" aria-label="${tr('عدد الأسئلة', 'Question count')}">${countRow}</div></div>
    <div class="room-settings-row"><span class="room-settings-label">${tr('وقت كل سؤال:', 'Time per question:')}</span><div class="room-opt-group">${secRow}</div></div>
    ${totalRowHtml}
    ${playersRowHtml}
    <p class="room-settings-hint">${hint}</p>
  </div>`;
}

function refreshRoomSettingsChips() {
  if (!ui.modal) return;
  const mark = (action, value) => {
    ui.modal.querySelectorAll(`[data-action="${action}"]`).forEach((el) => {
      el.classList.toggle('selected', String(el.dataset.value) === String(value));
    });
  };
  mark('room-set-count', pendingRoomSettings.count);
  mark('room-set-seconds', pendingRoomSettings.seconds);
  mark('room-set-total', pendingRoomSettings.totalSeconds === null ? 'none' : pendingRoomSettings.totalSeconds);
  mark('room-set-players', pendingRoomSettings.maxPlayers || 2);
}

function extractRoomCodeFromUrl(rawUrl) {
  if (!rawUrl || typeof rawUrl !== 'string') return null;
  try {
    const qIndex = rawUrl.indexOf('?');
    if (qIndex === -1) return null;
    let query = rawUrl.slice(qIndex + 1);
    const hashIndex = query.indexOf('#');
    if (hashIndex !== -1) query = query.slice(0, hashIndex);
    const params = new URLSearchParams(query);
    const code = (params.get('room') || params.get('code') || '').trim().toUpperCase();
    return /^[A-Z0-9]{6}$/.test(code) ? code : null;
  } catch (e) { return null; }
}

async function handleIncomingRoomLink(rawUrl) {
  const code = extractRoomCodeFromUrl(rawUrl);
  if (!code) return false;
  await joinRoomByCode(code);
  return true;
}

function seededPick(seed, count, source) {
  const rand = mulberry32(seed);
  const pool = [...(source || QUESTION_BANK)];
  const picked = [];
  while (picked.length < count && pool.length) picked.push(pool.splice(Math.floor(rand() * pool.length), 1)[0]);
  return picked;
}

// 220 (v1.5.16): a room-code collision is a Postgres unique violation
// (23505 / «duplicate key»). The caller retries with a fresh code
// instead of surfacing the raw DB error.
function isRoomCodeUniqueViolation(error) {
  if (!error) return false;
  if (error.code === '23505') return true;
  return /duplicate key|unique constraint|violates unique/i.test(error.message || '');
}

// 237 (v1.5.17): one friendly-DB-error translator for the room/match
// paths — raw Postgres/RLS text never reaches the player. The raw error
// is still console.warn-ed for diagnosis; the return value is always a
// friendly Arabic/English string for the given context.
function friendlyDbError(error, context) {
  const raw = (error && error.message) || '';
  console.warn(`خطأ قاعدة بيانات (${context})`, error);
  if (!error) return tr('حدث خطأ غير متوقع — حاول مجدداً', 'An unexpected error occurred — please try again');
  if (error.code === '23505' || /duplicate key|unique constraint|violates unique/i.test(raw)) {
    if (context === 'submit-result') return tr('أُرسلت جولتك بالفعل', 'Your round was already submitted');
    return tr('هذا العنصر موجود بالفعل — حدّث الصفحة وحاول مجدداً', 'This already exists — refresh and try again');
  }
  if (error.code === '42501' || /row-level security|permission denied|not authorized/i.test(raw)) {
    return tr('ليس لديك صلاحية لهذا الإجراء — سجّل الدخول مجدداً وحاول', 'You do not have permission for this — sign in again and try');
  }
  if (error.code === '42703' || /column .* does not exist|could not find the .* column/i.test(raw)) {
    return tr('قاعدة البيانات تحتاج تحديثاً — أخبر المطوّر وحاول لاحقاً', 'The database needs an update — please tell the developer and try later');
  }
  if (/failed to fetch|networkerror|network request failed|load failed/i.test(raw)) {
    return tr('تعذّر الاتصال — تحقق من الإنترنت وحاول مجدداً', 'Could not connect — check your internet and try again');
  }
  // N2 (v1.5.18, independent reviewer) + F2 (v1.5.19): the server
  // trigger messages used to reach the player as raw technical English
  // (with their own UUID). Translate them like every other DB error above.
  if (/room create:/i.test(raw)) {
    // F2: the v1.5.19 guard reports the REAL remaining seconds
    // (retry_after_seconds=N) — use it first; the per-device
    // localStorage throttle second; the static 2-minute text last
    // (server rejections from another device / cleared storage).
    const serverSeconds = (/retry_after_seconds=(\d+)/i.exec(raw) || [])[1];
    if (serverSeconds) return roomCreateThrottleMessage(Number(serverSeconds) * 1000);
    const remainingMs = roomCreateThrottleRemainingMs();
    if (remainingMs > 0) return roomCreateThrottleMessage(remainingMs);
    return tr('يمكنك إنشاء غرفة جديدة بعد دقيقتين من آخر غرفة — غرفة واحدة كل دقيقتين', 'You can create a new room 2 minutes after your last one — one room every 2 minutes');
  }
  if (/result duration:/i.test(raw)) {
    return tr('مدة الجولة أطول من المسموح في هذه المباراة — لم تُحفظ النتيجة', 'This round lasted longer than the match allows — the score was not saved');
  }
  if (/apply_match_elo:/i.test(raw)) {
    return tr('تعذّر تحديث تقييم Elo الآن — ستُعاد المحاولة في المباراة التالية', 'Could not update the Elo rating right now — it will be retried after the next match');
  }
  return raw;
}

// 246 (v1.5.17, Ali's order): one room per creator per 2 minutes —
// client throttle (localStorage, per device) + a server trigger guard
// (migration-v1517-room-create-throttle.sql) so a forged client cannot
// dodge it. The server is the backstop; the client message is the UX.
const ROOM_CREATE_THROTTLE_MS = 2 * 60 * 1000;
const ROOM_CREATE_LAST_KEY = 'sibaq-room-last-created';
function roomCreateThrottleRemainingMs(nowMs = Date.now()) {
  try {
    const last = Number(localStorage.getItem(ROOM_CREATE_LAST_KEY));
    if (!Number.isFinite(last) || last <= 0) return 0;
    return Math.max(0, ROOM_CREATE_THROTTLE_MS - (nowMs - last));
  } catch (error) { return 0; }
}
function roomCreateThrottleMessage(remainingMs) {
  const s = Math.max(1, Math.ceil(remainingMs / 1000));
  return tr(`يمكنك إنشاء غرفة جديدة بعد ${s} ${arabicCountUnit(s, 'ثانية', 'ثانيتان', 'ثوانٍ')} — غرفة واحدة كل دقيقتين`, `You can create a new room in ${s}s — one room every 2 minutes`);
}
function roomCreateThrottleRecord(nowMs = Date.now()) {
  try { localStorage.setItem(ROOM_CREATE_LAST_KEY, String(nowMs)); } catch (error) { /* storage unavailable — server guard still applies */ }
}

async function sbCreateRoom(mode, settings, langOverride) {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { ok: false, reason: tr('سجّل الدخول بـ Google أولاً', 'Sign in with Google first') };
  // 246 (v1.5.17): client throttle — one room per 2 minutes.
  const throttleMs = roomCreateThrottleRemainingMs();
  if (throttleMs > 0) return { ok: false, reason: roomCreateThrottleMessage(throttleMs), throttled: true, retryAfterMs: throttleMs };
  // 438 (v1.5.19): a group challenge carries its player cap in the
  // room (max_players 2–8, validated by roomRaceSettings; live rooms
  // and duels stay at 2).
  const clean = settings ? roomRaceSettings({ question_count: settings.count, question_seconds: settings.seconds, match_seconds: settings.totalSeconds, max_players: settings.maxPlayers }) : { count: 10, seconds: 15, totalSeconds: null, maxPlayers: 2 };
  // 209 (v1.5.15): a rematch may pin the old match's language
  // (langOverride 'en'/'ar'); otherwise the creator's UI language,
  // exactly as before.
  const lang = (langOverride === 'en' || langOverride === 'ar') ? langOverride : (isEn() ? 'en' : 'ar');
  // 220 (v1.5.16): retry with a fresh 6-char code on unique-violation —
  // a collision gets another code, not a raw DB error. Any other failure
  // is reported at once (a retry cannot fix a missing column).
  let lastError = null;
  for (let attempt = 0; attempt < 3; attempt++) {
    const code = genRoomCode();
    const row = { code, host_id: supabaseUser.id, status: 'waiting', mode, max_players: clean.maxPlayers, question_count: clean.count, question_seconds: clean.seconds, match_seconds: clean.totalSeconds, question_lang: lang };
    const { data, error } = await client.from('rooms').insert(row).select().single();
    if (!error) { roomCreateThrottleRecord(); return { ok: true, room: data }; }
    lastError = error;
    if (!isRoomCodeUniqueViolation(error)) break;
  }
  // Set on every failed attempt above — the loop only exits via
  // return-on-success or with an error, so `error` is never null here.
  const error = lastError;
  // NEVER silently create a default room when the settings insert fails:
  // a room with defaults looks exactly like "the settings don't apply"
  // (the old silent-default bug). Surface the failure so the host retries instead of
  // playing a 10-question race they did not ask for. A missing-column
  // error means the room-settings migration was not applied to the project yet.
  console.warn('تعذّر إنشاء الغرفة بإعداداتها — لم تُنشأ أي غرفة', error);
  if (/question_count|question_seconds|match_seconds|question_lang/.test(error.message || '')) {
    return { ok: false, reason: tr('تعذّر حفظ إعدادات الغرفة — أعمدة الإعدادات غير موجودة في قاعدة البيانات بعد. حدّث قاعدة البيانات ثم أعد المحاولة.', 'Could not save the room settings — the settings columns are not in the database yet. Update the database and try again.') };
  }
  if (isRoomCodeUniqueViolation(error)) {
    return { ok: false, reason: tr('تعذّر إنشاء غرفة جديدة — جرّب مجدداً بعد لحظات', 'Could not create a new room — please try again in a moment') };
  }
  return { ok: false, reason: friendlyDbError(error, 'create-room') };
}

// 246 + 236 (v1.5.17): close a room the creator owns — status
// 'finished' (+finished_at) closes the invite path at once. The host
// calls this when leaving a live wait, on wait timeout, and when match
// creation fails after the room was created, so no orphan 'waiting'
// room stays behind. A failed close is warned, never silent.
async function sbCloseRoom(room) {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser || !room || !room.id) return { ok: false, reason: tr('لا توجد غرفة لإغلاقها', 'No room to close') };
  const { data, error } = await client.from('rooms').update({ status: 'finished', finished_at: new Date().toISOString() }).eq('id', room.id).eq('host_id', supabaseUser.id).select().maybeSingle();
  if (error) { console.warn('تعذّر إغلاق الغرفة', error); return { ok: false, reason: friendlyDbError(error, 'close-room') }; }
  if (!data) return { ok: false, reason: tr('تعذّر إغلاق الغرفة — ربما أُغلقت بالفعل', 'Could not close the room — it may already be closed') };
  return { ok: true, room: data };
}

async function sbJoinRoom(code) {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { ok: false, reason: tr('سجّل الدخول بـ Google أولاً', 'Sign in with Google first') };
  const { data, error } = await client.from('rooms').select('*').eq('code', code).eq('status', 'waiting').maybeSingle();
  if (error) return { ok: false, reason: friendlyDbError(error, 'join-room') };
  if (!data) return { ok: false, reason: tr('لم نعثر على غرفة بهذا الرمز أو أنها بدأت بالفعل', 'Room not found with that code or it has already started') };
  // 363 (v1.5.18): a 'waiting' room older than 10 minutes is a ghost —
  // refuse it with a friendly message instead of a race against nobody.
  // Async challenges live 48h by design, so they are exempt.
  if (data.mode !== 'async' && isLiveRoomStale(data)) return { ok: false, reason: tr('انتهت صلاحية هذه الغرفة (مضى عليها أكثر من 10 دقائق) — اطلب رمزاً جديداً من صديقك', 'This room has expired (older than 10 minutes) — ask your friend for a new code') };
  return { ok: true, room: data };
}

async function sbFindRandomRoom(excludeIds = []) {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { ok: false, reason: tr('سجّل الدخول بـ Google أولاً', 'Sign in with Google first') };
  // 363 (v1.5.18): only rooms created within ~90s — an older 'waiting'
  // room is a ghost whose host is gone; matching it used to start a race
  // against nobody (a free win against 0).
  const freshSince = new Date(Date.now() - LIVE_ROOM_FRESH_MS).toISOString();
  let query = client.from('rooms').select('*').eq('mode', 'random').eq('status', 'waiting').neq('host_id', supabaseUser.id).gte('created_at', freshSince).order('created_at', { ascending: true });
  // 439 (v1.5.19): matchmaking retries re-found the SAME room after a
  // transient claim failure (oldest-first pick, no exclusion). Exclude
  // rooms whose claim already failed once this round.
  const tried = (excludeIds || []).filter((id) => typeof id === 'string' && id);
  if (tried.length) query = query.not('id', 'in', `(${tried.join(',')})`);
  const { data, error } = await query.limit(1).maybeSingle();
  if (error) return { ok: false, reason: friendlyDbError(error, 'find-room') };
  return { ok: true, room: data || null };
}

async function sbCreateMatch(room, opponentId, matchType) {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { ok: false, reason: tr('سجّل الدخول بـ Google أولاً', 'Sign in with Google first') };
  if (!room || !room.id) return { ok: false, reason: tr('الغرفة غير موجودة — أعد إنشاءها وحاول مجدداً', 'Room not found — please create a new one and try again') };
  // 363 (v1.5.18): freshness guard — refuse a stale 'waiting' room
  // (host gone >10 min) instead of starting a race against nobody. A
  // failed re-read falls through to the atomic claim below, which is the
  // backstop (a closed room is never 'waiting').
  try {
    const { data: roomRow } = await client.from('rooms').select('status,created_at,host_id,mode').eq('id', room.id).maybeSingle();
    if (roomRow) {
      if (roomRow.status !== 'waiting') return { ok: false, reason: tr('هذه الغرفة بدأت بالفعل أو أُغلقت — أنشئ غرفة جديدة', 'This room already started or was closed — please create a new one') };
      if (isLiveRoomStale(roomRow)) return { ok: false, reason: tr('انتهت صلاحية هذه الغرفة (مضى عليها أكثر من 10 دقائق) — أنشئ غرفة جديدة', 'This room has expired (older than 10 minutes) — please create a new one') };
      room = { ...room, ...roomRow };
    }
  } catch (error) { /* fall through — the claim below decides */ }
  // 364 (v1.5.18): atomic claim — flip the room waiting→playing only
  // while it is still 'waiting'. Two seekers racing the same room: only
  // the first claim returns a row; the loser gets no row and must look
  // for the next room instead of starting an orphan race.
  // F1 (v1.5.19, 431): the claim also records claimed_by — the only
  // proof of who claimed the room — so the claimer can close a
  // matchless ghost room afterwards (rooms_update_close policy).
  const { data: claimed, error: claimError } = await client.from('rooms').update({ status: 'playing', started_at: new Date().toISOString(), claimed_by: supabaseUser.id }).eq('id', room.id).eq('status', 'waiting').select().maybeSingle();
  if (claimError) return { ok: false, reason: friendlyDbError(claimError, 'create-match') };
  if (!claimed) return { ok: false, reason: tr('انضم لاعب آخر إلى هذه الغرفة للتو — نبحث عن غرفة أخرى', 'Another player just joined this room — looking for another one') };
  const isHost = room.host_id === supabaseUser.id;
  const row = { room_id: room.id, player1_id: isHost ? supabaseUser.id : room.host_id, player2_id: isHost ? opponentId : supabaseUser.id, status: 'playing', match_type: matchType || room.mode || 'random', current_question_index: 0, player1_score: 0, player2_score: 0 };
  const { data, error } = await client.from('matches').insert(row).select().single();
  if (error) {
    // The room is claimed (playing) but the match failed — close the
    // room so it does not stay a ghost 'playing' room. 431 (v1.5.19):
    // the rooms_update_close policy now lets the claimer close it
    // (claimed_by); a refusal is warned, never swallowed — supabase-js
    // returns { data, error } instead of throwing on RLS denial, so
    // the old bare try/catch hid it entirely.
    try {
      const { error: closeError } = await client.from('rooms').update({ status: 'finished', finished_at: new Date().toISOString() }).eq('id', room.id);
      if (closeError) console.warn('تعذّر إغلاق الغرفة بعد فشل إدراج المباراة — بقيت playing بلا مباراة', closeError);
    } catch (closeError) { console.warn('تعذّر إغلاق الغرفة بعد فشل إدراج المباراة — بقيت playing بلا مباراة', closeError); }
    return { ok: false, reason: friendlyDbError(error, 'create-match') };
  }
  return { ok: true, match: data };
}

// 363 (v1.5.18) + 433/N18 (v1.5.19): lazy expiry for abandoned LIVE
// matches — the live twin of sbExpireStaleAsyncMatches. A match both
// sides walked away from (both apps killed mid-race) used to stay
// 'playing' forever. Called best-effort before matchmaking / joining;
// never throws.
// 433/N18: the expiry runs SERVER-side now (expire_stale_live_matches
// RPC, SECURITY DEFINER — migration-v1519-rooms-claim-close.sql),
// not as a client SELECT+UPDATE loop. Two reasons: (1) no client-side
// policy can expire strangers' matches if the live matches SELECT is
// participant-only — the sweep would not even see them (433); (2) the
// client no longer updates strangers' matches at all (N18). The RPC
// expires stale random/friend matches (>30 min, LIVE_MATCH_STALE_MS),
// closes their rooms, and returns how many it expired.
async function sbExpireStaleLiveMatches() {
  try {
    const client = await getSupabaseClient();
    if (!client || !supabaseUser) return { expired: 0 };
    const { data, error } = await client.rpc('expire_stale_live_matches');
    if (error) { console.warn('تعذّر إنهاء المباريات الحية المهجورة', error); return { expired: 0 }; }
    return { expired: typeof data === 'number' ? data : 0 };
  } catch (error) { console.warn('تعذّر إنهاء المباريات الحية المهجورة', error); return { expired: 0 }; }
}

async function waitForOpponent(room, seconds, token) {
  const client = await getSupabaseClient();
  if (!client) return { ok: false, reason: tr('مكتبة Supabase غير متاحة', 'Supabase library unavailable') };
  const deadline = Date.now() + seconds * 1000;
  // 396 (v1.5.19): one poll step — the error used to be swallowed (only
  // `data` was destructured) so a dead network looked like "no opponent
  // yet" for the whole wait. An error fails honestly at once.
  const pollOnce = async () => {
    const { data, error } = await client.from('matches').select('*').eq('room_id', room.id).eq('status', 'playing').maybeSingle();
    if (error) return { ok: false, reason: friendlyDbError(error, 'wait-opponent') };
    if (data) return { ok: true, match: data };
    return null;
  };
  while (Date.now() < deadline) {
    // 247 (v1.5.17): a cancelled wait (mini-window ✕) stops polling.
    if (token && token.cancelled) return { ok: false, reason: 'cancelled' };
    const found = await pollOnce();
    if (found) return found;
    await new Promise((resolve) => setTimeout(resolve, 2000));
  }
  // 396 (v1.5.19): the loop used to exit with no final check — a match
  // that landed during the last 2s sleep was missed and the room was
  // closed. One last poll before giving up.
  if (token && token.cancelled) return { ok: false, reason: 'cancelled' };
  const last = await pollOnce();
  if (last) return last;
  return { ok: false, reason: tr('لم ينضم خصم بعد', 'No opponent joined yet') };
}

async function sbPushScore() {
  if (!supabaseClient || !onlineMatch || !supabaseUser) return;
  const isPlayer1 = onlineMatch.match.player1_id === supabaseUser.id;
  const column = isPlayer1 ? 'player1_score' : 'player2_score';
  // N1 (v1.5.13): the live race syncs ONLY through this matches UPDATE
  // (score + current_question_index). The old results upsert is gone: no
  // UPDATE policy exists on results (confirmed live), so its UPDATE was
  // silently denied and the opponent's progress bar froze after the first
  // push — while the score kept moving via matches. The finish-time
  // results row for a live race is written nowhere else and read nowhere
  // (recordOnlineResult touches matches/rooms/profiles only), so nothing
  // is lost by dropping the upsert; progress is now derived from this
  // same matches UPDATE in sbSubscribeToMatch below.
  // 399 (v1.5.19): per-player progress columns — the shared
  // current_question_index is still written (legacy fallback for old
  // clients), but the opponent's bar now reads THIS player's own column.
  const indexColumn = isPlayer1 ? 'player1_question_index' : 'player2_question_index';
  try { await supabaseClient.from('matches').update({ [column]: state.playerScore, [indexColumn]: state.index, current_question_index: state.index }).eq('id', onlineMatch.match.id); } catch (error) { /* best-effort — the next push retries */ }
}

function pushOnlineScore() {
  if (state.mode === 'online') sbPushScore();
}

function sbSubscribeToMatch() {
  if (!supabaseClient || !onlineMatch) return () => {};
  const matchId = onlineMatch.match.id;
  const channel = supabaseClient.channel(`match-${matchId}`)
    .on('postgres_changes', { event: 'UPDATE', schema: 'public', table: 'matches', filter: `id=eq.${matchId}` }, (payload) => {
      const row = payload.new || {};
      if (!supabaseUser) return;
      const iAmP1 = onlineMatch.match.player1_id === supabaseUser.id;
      const oppScore = iAmP1 ? row.player2_score : row.player1_score;
      if (typeof oppScore === 'number') { state.opponentScore = oppScore; updateScoreboard(); }
      // 399 (v1.5.19): the opponent's bar now reads the OPPONENT's own
      // progress column — the shared current_question_index used to be
      // overwritten by my own push ("last writer wins"), so the bar
      // briefly showed MY progress. Fallback: a row written by an old
      // client has 0 in the per-player column and the opponent's index
      // in the shared one — use the shared value only when it is not my
      // own last write (state.index), i.e. it must be the opponent's.
      // (N1 v1.5.13: the bar tracks questions passed, not correct
      // answers — closer to what a progress runner means.)
      const oppIndexColumn = iAmP1 ? 'player2_question_index' : 'player1_question_index';
      const oppIndex = row[oppIndexColumn];
      const legacyIndex = row.current_question_index;
      let progressIndex = null;
      if (typeof oppIndex === 'number' && oppIndex > 0) progressIndex = oppIndex;
      else if (typeof legacyIndex === 'number' && legacyIndex !== state.index) progressIndex = legacyIndex;
      else if (typeof oppIndex === 'number') progressIndex = oppIndex;
      if (progressIndex !== null) {
        state.opponentProgress = Math.min(10, ((progressIndex + 1) / (state.raceTotal || 10)) * 10);
        updateScoreboard();
      }
    })
    .subscribe();
  onlineMatch.channel = channel;
  return () => { try { supabaseClient.removeChannel(channel); } catch (error) { /* ignore */ } };
}

async function startOnlineRace(room, match, opponentName, isHost) {
  onlineMatch = { room, match, isHost, opponentId: isHost ? match.player2_id : match.player1_id, opponentName, channel: null };
  sbSubscribeToMatch();
  const settings = roomRaceSettings(room);
  const questions = seededPick(roomSeed(room.code), settings.count);
  startRace(opponentName, 'online', questions, null, settings.seconds, settings.totalSeconds);
  onlineEyebrowBase = tr(`سباق مباشر عبر الإنترنت · ${roomSettingsLine(settings)}`, `Live Online Race · ${roomSettingsLine(settings)}`);
  if (ui.raceEyebrow) ui.raceEyebrow.textContent = onlineEyebrowBase;
  startMatchClock();
  showToast(tr(`🌐 سباق مباشر — ${roomSettingsLine(settings)} · تقدّم خصمك يظهر لحظياً عبر Supabase Realtime`, `🌐 Live Race — ${roomSettingsLine(settings)} · Opponent progress updates live via Supabase Realtime`));
}


// ===== المباريات غير المتزامنة (v1.5.12 — البند 58) =====
// نموذج QuizDuel (التصميم §0): نفس المجموعة المزروعة للطرفين، كل طرف يلعب
// جولته كاملة على وقته، مهلة 48 ساعة تُفرض بتكاسل من العميل (لا خادم ولا cron).
// لا إشعارات دفع، لا قوى، لا جولات فاصلة، لا انسحاب — كلها خارج الشريحة (§7.2).
//
// ملاحظتان عن التنفيذ تختلفان عن نص التصميم حرفياً (موثقتان في التقرير):
//  1) سياسة قراءة results تسمح أيضاً لمن أرسل جولته بقراءة صف خصمه، وإلا
//     استحال حسم النتيجة (الحسم يحتاج صفي النتيجتين قبل كتابة finished).
//  2) matches.current_question_index يُعاد توظيفه في الوضع غير المتزامن فقط
//     كعدّاد للجولات المرسلة (0/1/2)، ليعرف المنضم هل لعب المنشئ دون قراءة
//     نتيجته، وليعرف الفرض بتكاسل هل لعب أحد أصلاً دون قراءة صفوف محجوبة.
let asyncMatch = null;
let asyncModalContext = null;

// 400 (v1.5.19): live updates for the full «waiting for opponent» screen —
// see openAsyncWaitingScreen. One channel at a time; it stops itself when
// the waiting screen is no longer the open modal.
let asyncWaitChannel = null;
function stopAsyncWaitChannel() {
  if (!asyncWaitChannel) return;
  try { if (supabaseClient) supabaseClient.removeChannel(asyncWaitChannel); } catch (error) { /* ignore */ }
  asyncWaitChannel = null;
}
let asyncBadgeLastCheck = 0;
const ASYNC_MATCH_EXPIRY_HOURS = 48;
const ASYNC_MATCH_EXPIRY_MS = ASYNC_MATCH_EXPIRY_HOURS * 60 * 60 * 1000;
const ASYNC_COUNTED_KEY_PREFIX = 'sibaq-async-counted-';

// --- دوال نقية (بلا Supabase وبلا DOM — تُختبَر مباشرة في verify-async) ---
function asyncPointsForAnswer(isCorrect, elapsedSeconds, questionSeconds) {
  if (!isCorrect) return 0;
  return elapsedSeconds <= (questionSeconds || 15) / 2 ? 10 : 5;
}

function asyncDecideWinner(myResult, oppResult) {
  const myScore = myResult ? Number(myResult.score) || 0 : 0;
  const oppScore = oppResult ? Number(oppResult.score) || 0 : 0;
  const myDuration = myResult ? Number(myResult.duration_seconds) || 0 : 0;
  const oppDuration = oppResult ? Number(oppResult.duration_seconds) || 0 : 0;
  if (myScore !== oppScore) return { winner: myScore > oppScore ? 'me' : 'opponent', myScore, oppScore, myDuration, oppDuration };
  if (myDuration !== oppDuration) return { winner: myDuration < oppDuration ? 'me' : 'opponent', myScore, oppScore, myDuration, oppDuration };
  return { winner: 'tie', myScore, oppScore, myDuration, oppDuration };
}

function asyncMatchStatusForMe(match, myResult, oppResult, meId) {
  if (!match) return 'unknown';
  // 211 (v1.5.15): a cancelled challenge is cancelled, not created —
  // checked FIRST, before the !player2_id branch below.
  if (match.status === 'cancelled') return 'cancelled';
  if (match.status === 'finished') return 'finished';
  if (match.expires_at && Date.now() >= new Date(match.expires_at).getTime()) return 'expired';
  if (match.status === 'expired') return 'expired';
  // 207 (v1.5.15): the host who already played is not "created" —
  // myResult is checked BEFORE the empty-seat branch.
  if (myResult && !match.player2_id) return 'played-awaiting-join';
  if (!match.player2_id) return 'created';
  if (myResult) return 'awaiting-opponent';
  return 'awaiting-you';
}

// 206 (v1.5.14): pure deadline test — the same `>=` rule as
// asyncMatchStatusForMe above. Boundary (1ms fix, v1.5.15): expires_at
// exactly now IS expired, matching the DB policy (`expires_at > now()`
// refuses at equality) and sbExpireStaleAsyncMatches (`<= now` expires);
// a missing/unparsable expires_at means "no deadline" and cannot be
// enforced from the client (the DB policy is the backstop).
function isAsyncMatchExpired(match, nowMs = Date.now()) {
  if (!match || !match.expires_at) return false;
  const t = new Date(match.expires_at).getTime();
  if (Number.isNaN(t)) return false;
  return nowMs >= t;
}

function asyncExpiredMessage() {
  return tr('انتهت مهلة هذه المباراة — لم يعد بالإمكان لعبها', 'This match has expired — it can no longer be played');
}

// 206 fix round (v1.5.14): a finished match is not an expired one — the
// guard routes both to the match screen, but the toast must say so.
function asyncFinishedMessage() {
  return tr('انتهت هذه المباراة بالفعل — لا يمكن لعب جولة فيها', 'This match has already finished — no more rounds can be played');
}

// 211 (v1.5.15): one honest message per non-playing status for the
// start-race guard (finished / cancelled / expired).
function asyncNotPlayingMessage(status) {
  if (status === 'finished') return asyncFinishedMessage();
  if (status === 'cancelled') return tr('أُلغي هذا التحدي من قبل منشئه', 'This challenge was cancelled by its creator');
  return asyncExpiredMessage();
}

// 216 (v1.5.14 fix round): the async question pool is per MATCH language,
// stored in the room at creation (rooms.question_lang) — never the local UI
// language. The set is shared by both players through the room seed, so the
// pool must be identical for both: a per-player local-language filter would
// make the two players play different sets and the question-by-question
// comparison would map answers onto the wrong questions.
// EN match → the 230 questions carrying an English translation (35 base +
// 195 extra; BASE_QUESTIONS has 35 questions — id 12 does not exist in
// the bank at all — and EN_EXTRA has 195 entries. 239 (v1.5.17) added 60
// (20 hard + 40 medium); the backlog's priority ids 12 and 230 are not
// real questions, so the batch translates real untranslated ones instead.
// AR match, and any pre-1.5.14 room (no question_lang) → the full
// 1000-question bank, unchanged behaviour.
function asyncQuestionPool(lang) {
  if (lang === 'en') return QUESTION_BANK.filter((q) => Boolean(q && q.en && q.en.question));
  return QUESTION_BANK;
}

// 217 (v1.5.15): prefer the stored question ids when they validate —
// present, length between 1 and the settings count, and every id
// existing in the bank; otherwise fall back to the seeded derivation.
// All-or-nothing: a partial set would shift the positional answer
// indexes (buildAsyncAnswers stores q: i).
// Note on the length rule: "1..count", not "== count" — an EN shortfall
// legitimately stores fewer than count (the pool was smaller at
// creation), and pool growth after creation must not invalidate the
// true played set. The write path is a single atomic seededPick +
// single UPDATE, so a stored set in this range with all ids in the bank
// IS the played set; anything else (too long, unknown id) falls back.
function asyncMatchQuestions(room, match) {
  const settings = roomRaceSettings(room);
  const pool = asyncQuestionPool(settings.lang);
  const derived = seededPick(roomSeed(room.code), settings.count, pool);
  const stored = match && Array.isArray(match.question_ids) ? match.question_ids : null;
  if (!stored || !stored.length) return derived;
  if (stored.length > settings.count) return derived;
  const byId = new Map(QUESTION_BANK.map((q) => [q.id, q]));
  const questions = [];
  for (const id of stored) {
    const q = byId.get(Number(id));
    if (!q) return derived;
    questions.push(q);
  }
  return questions;
}

function formatAsyncCountdown(expiresAt, nowMs = Date.now()) {
  if (!expiresAt) return tr('بلا مهلة', 'No deadline');
  const remainMs = new Date(expiresAt).getTime() - nowMs;
  // QA-4 (v1.5.15): a garbage input parses to NaN — never render a number
  // from it ("NaN دقائق"). Garbage means "deadline unknown", and the only
  // honest client display for that is «بلا مهلة»; the DB stays the backstop.
  if (Number.isNaN(remainMs)) return tr('بلا مهلة', 'No deadline');
  if (remainMs <= 0) return tr('انتهت المهلة', 'Deadline passed');
  // 213 (v1.5.15): under a minute, show seconds — "0 دقائق" was a lie.
  // N3 (v1.5.16): floor, not ceil — ceil(59.999s) displayed «60 ثوانٍ»
  // under a minute. Floor can only reach 59 here (remainMs < 60000),
  // and max(1, …) keeps a sub-second remainder honest («1 ثانية»).
  if (remainMs < 60000) {
    const s = Math.max(1, Math.floor(remainMs / 1000));
    return tr(`${s} ${arabicCountUnit(s, 'ثانية', 'ثانيتان', 'ثوانٍ')}`, `${s}s`);
  }
  const totalMinutes = Math.floor(remainMs / 60000);
  const days = Math.floor(totalMinutes / 1440);
  const hours = Math.floor((totalMinutes % 1440) / 60);
  const minutes = totalMinutes % 60;
  // 410 (v1.5.19): zero units are hidden — «1 يوم و0 ساعات» and
  // «1 ساعة و0 دقائق» used to render.
  if (days > 0) {
    if (hours > 0) return tr(`${days} ${arabicCountUnit(days, 'يوم', 'يومان', 'أيام')} و${hours} ${arabicCountUnit(hours, 'ساعة', 'ساعتان', 'ساعات')}`, `${days}d ${hours}h`);
    return tr(`${days} ${arabicCountUnit(days, 'يوم', 'يومان', 'أيام')}`, `${days}d`);
  }
  if (hours > 0) {
    if (minutes > 0) return tr(`${hours} ${arabicCountUnit(hours, 'ساعة', 'ساعتان', 'ساعات')} و${minutes} ${arabicCountUnit(minutes, 'دقيقة', 'دقيقتان', 'دقائق')}`, `${hours}h ${minutes}m`);
    return tr(`${hours} ${arabicCountUnit(hours, 'ساعة', 'ساعتان', 'ساعات')}`, `${hours}h`);
  }
  return tr(`${minutes} ${arabicCountUnit(minutes, 'دقيقة', 'دقيقتان', 'دقائق')}`, `${minutes}m`);
}

// يكمل إجابات الأسئلة التي لم تُجب (خروج مبكر) بإدخالات خاطئة بلا اختيار،
// حتى تبقى مصفوفة answers بنفس ترتيب أسئلة المباراة (§4.2ب).
function buildAsyncAnswers(questions, answers) {
  const total = questions ? questions.length : 0;
  const out = [];
  for (let i = 0; i < total; i++) {
    const found = (answers || []).find((a) => a && a.q === i);
    out.push(found
      ? { q: i, chosen: found.chosen === undefined ? null : found.chosen, correct: Boolean(found.correct), seconds: Number(found.seconds) || 0 }
      : { q: i, chosen: null, correct: false, seconds: 0 });
  }
  return out;
}

// --- Supabase: إنشاء وانضمام ---
// 438 (v1.5.19): a scoped ASYNC group challenge — one code, one seeded
// question set, each player plays solo on their own time, ranking from the
// results rows. No schema change: a group room is an async room with
// max_players > 2; each player has their OWN match row in that room
// (player1 = self, player2 = null) instead of sharing one 2-player row.
// No live N-way sync, no multi-player Elo — the winner is the highest
// score when the 48h deadline ends. The full live group race stays
// DEFERRED: the engine is 2-player end-to-end (matches has only
// player1/player2, one opponent lane, single winner_id, 2-player Elo).
function isGroupAsyncRoom(room) {
  return Boolean(room && room.mode === 'async' && Number(room.max_players) > 2);
}

async function sbCreateAsyncMatch(room, forcedIds) {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { ok: false, reason: tr('سجّل الدخول بـ Google أولاً', 'Sign in with Google first') };
  // المهلة من وقت إنشاء الغرفة على الخادم (room.created_at)، لا من ساعة الجهاز (§5.2).
  const baseMs = room && room.created_at ? new Date(room.created_at).getTime() : Date.now();
  const expiresAt = new Date(baseMs + ASYNC_MATCH_EXPIRY_MS).toISOString();
  const row = { room_id: room.id, player1_id: supabaseUser.id, player2_id: null, status: 'playing', match_type: 'async', current_question_index: 0, player1_score: 0, player2_score: 0, expires_at: expiresAt };
  const { data, error } = await client.from('matches').insert(row).select().single();
  if (error) return { ok: false, reason: friendlyDbError(error, 'create-match') };
  // 217 (v1.5.15): store the picked question ids best-effort AFTER the
  // insert — never inside it (the live INSERT policy's allowed columns
  // are undocumented; a rejected column would fail the whole creation).
  // Readers validate and fall back to seeded derivation, so a failed
  // write only loses the hardening, never the match.
  try {
    const settings = roomRaceSettings(room);
    // 244 (v1.5.17): forced ids (rematch on missed questions) replace
    // the seeded pick — validated by the same readers (asyncMatchQuestions).
    const ids = (forcedIds && forcedIds.length)
      ? forcedIds.map((id) => Number(id)).filter((id) => Number.isInteger(id))
      : seededPick(roomSeed(room.code), settings.count, asyncQuestionPool(settings.lang)).map((q) => q.id);
    if (ids.length) {
      // D1 fix round (v1.5.16): supabase-js resolves an RLS refusal as
      // { data, error } — it does NOT throw, so the catch below never
      // fires on a real refusal. Check the error field explicitly.
      const { error: updateError } = await client.from('matches').update({ question_ids: ids }).eq('id', data.id);
      if (updateError) console.warn('تعذّر حفظ question_ids للمباراة — تُشتق الأسئلة من البذرة', updateError);
    }
  } catch (error) { console.warn('تعذّر حفظ question_ids للمباراة — تُشتق الأسئلة من البذرة', error); }
  return { ok: true, match: data };
}

async function sbFetchAsyncMatchByRoom(roomId) {
  const client = await getSupabaseClient();
  if (!client) return { ok: false, reason: tr('مكتبة Supabase غير متاحة', 'Supabase library unavailable') };
  const { data, error } = await client.from('matches').select('*').eq('room_id', roomId).eq('match_type', 'async').order('created_at', { ascending: false }).limit(1).maybeSingle();
  if (error) return { ok: false, reason: friendlyDbError(error, 'join-match') };
  return { ok: true, match: data || null };
}

// يقرأ صف نتيجة لاعب واحد فقط. لا يُستدعى أبداً لصف الخصم قبل أن يرسل
// القارئ جولته هو (§6.3) — والاستدعاءات أدناه تحترم ذلك.
async function sbFetchAsyncResult(matchId, playerId) {
  const client = await getSupabaseClient();
  if (!client) return { ok: false, reason: tr('مكتبة Supabase غير متاحة', 'Supabase library unavailable') };
  const { data, error } = await client.from('results').select('*').eq('match_id', matchId).eq('player_id', playerId).maybeSingle();
  if (error) return { ok: false, reason: friendlyDbError(error, 'fetch-result') };
  return { ok: true, result: data || null };
}

async function sbJoinAsyncMatch(room) {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { ok: false, reason: tr('سجّل الدخول بـ Google أولاً', 'Sign in with Google first') };
  // 438 (v1.5.19): a group room has no player-2 seat to claim — each
  // player joins with their own match row (sbJoinAsyncGroupMatch).
  if (isGroupAsyncRoom(room)) return { ok: false, reason: tr('هذا تحدٍّ جماعي — انضم من لوحة التحدي الجماعي', 'This is a group challenge — join from the group board') };
  const found = await sbFetchAsyncMatchByRoom(room.id);
  if (!found.ok) return found;
  const match = found.match;
  if (!match) return { ok: false, reason: tr('لم نعثر على مباراة غير متزامنة في هذه الغرفة', 'No async match found in this room') };
  // 236 (v1.5.17): check the ROOM state early — a match whose room was
  // closed (cancelled/timeout) must refuse the join before the seat
  // claim, not after. A failed re-read falls through to the match
  // checks below (the match status is the backstop).
  try {
    const { data: roomRow } = await client.from('rooms').select('status').eq('id', room.id).maybeSingle();
    if (roomRow && roomRow.status && roomRow.status !== 'waiting' && roomRow.status !== 'playing') return { ok: false, reason: tr('أُغلقت هذه الغرفة — لم يعد بالإمكان الانضمام إليها', 'This room is closed — it can no longer be joined') };
  } catch (error) { /* fall through — match checks decide */ }
  // 211 (v1.5.15): explicit cancelled refusal — the trigger would refuse
  // anyway (status ≠ 'playing'), but a raw trigger error is not UX.
  if (match.status === 'cancelled') return { ok: false, reason: tr('أُلغي هذا التحدي من قبل منشئه', 'This challenge was cancelled by its creator') };
  // 206 (v1.5.14): deadline guard — never claim a seat on an expired or
  // finished match. Reuses the :691 helper via isAsyncMatchExpired.
  if (isAsyncMatchExpired(match) || match.status === 'expired') return { ok: false, reason: asyncExpiredMessage() };
  if (match.status === 'finished') return { ok: false, reason: tr('هذه المباراة منتهية بالفعل', 'This match has already finished') };
  if (match.player1_id === supabaseUser.id) return { ok: true, match, alreadyHost: true };
  if (match.player2_id && match.player2_id !== supabaseUser.id) return { ok: false, reason: tr('هذه المباراة مكتملة بلاعبَين بالفعل', 'This match already has two players') };
  if (!match.player2_id) {
    const { data, error } = await client.from('matches').update({ player2_id: supabaseUser.id }).eq('id', match.id).is('player2_id', null).select().single();
    if (error) {
      // سباق انضمام: قد يكون لاعب آخر انضم للتو — أعد القراءة قبل إعلان الفشل.
      const retry = await sbFetchAsyncMatchByRoom(room.id);
      if (retry.ok && retry.match && retry.match.player2_id === supabaseUser.id) return { ok: true, match: retry.match };
      return { ok: false, reason: friendlyDbError(error, 'join-match') };
    }
    // F1 (v1.5.19, 431): record the claimer here too — the async-join
    // flip is the same waiting→playing claim, and its caller is the
    // one who must be able to close the room if the match never lands.
    try { await client.from('rooms').update({ status: 'playing', started_at: new Date().toISOString(), claimed_by: supabaseUser.id }).eq('id', room.id); } catch (error) { /* best-effort */ }
    return { ok: true, match: data || match };
  }
  return { ok: true, match };
}

// 211 (v1.5.15): cancel by FLAG, never delete — the creator flags their
// own still-empty challenge `status='cancelled'` and closes the room
// (rooms.status 'finished' already exists and closes the invite path).
// No DELETE policies exist on matches/rooms, and a played round may
// already reference the match (results FK), so deleting would orphan or
// fail — the flag avoids all of it and is reversible.
// LIVE-POLICY CAVEAT: the repo does not contain the live matches UPDATE
// policy text, so it is UNVERIFIED whether the creator may write
// status='cancelled'. This function reports the real outcome honestly:
// a denied UPDATE returns { ok:false, reason: <real error> } and the UI
// shows it instead of pretending success. Parent pre-publish check:
// run confirm-v1515-cancel.sql live first; if the policy blocks it, the
// fix needs an extra UPDATE policy or RPC (parent decides).
async function sbCancelAsyncMatch(match, room) {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { ok: false, reason: tr('سجّل الدخول بـ Google أولاً', 'Sign in with Google first') };
  if (!match || !match.id) return { ok: false, reason: tr('لا توجد مباراة لإلغائها', 'No match to cancel') };
  // Gate on the client too (the DB re-checks the same conditions):
  // only the creator, only while the seat is empty, only while playing.
  if (match.player1_id !== supabaseUser.id) return { ok: false, reason: tr('الإلغاء للمنشئ فقط', 'Only the creator can cancel') };
  if (match.player2_id) return { ok: false, reason: tr('انضم لاعب بالفعل — لا يمكن إلغاء التحدي', 'A player already joined — the challenge can no longer be cancelled') };
  if (match.status !== 'playing') return { ok: false, reason: tr('هذه المباراة ليست قيد اللعب', 'This match is not in play') };
  const { data, error } = await client.from('matches').update({ status: 'cancelled' }).eq('id', match.id).eq('player1_id', supabaseUser.id).is('player2_id', null).eq('status', 'playing').select().maybeSingle();
  if (error) return { ok: false, reason: friendlyDbError(error, 'cancel-match') };
  if (!data) return { ok: false, reason: tr('تعذّر الإلغاء — ربما انضم لاعب أو انتهت المباراة للتو، أعد تحميل القائمة وحاول مجدداً', 'Could not cancel — a player may just have joined or the match may have ended; reload the list and try again') };
  // 236 (v1.5.17): a failed room close is warned, never swallowed —
  // the match flag above is the cancellation, but a room left 'waiting'
  // keeps the invite link looking open.
  try {
    const { error: roomError } = await client.from('rooms').update({ status: 'finished' }).eq('id', room ? room.id : match.room_id);
    if (roomError) console.warn('تعذّر إغلاق الغرفة عند إلغاء التحدي — يبقى رابط الدعوة مفتوحاً ظاهرياً', roomError);
  } catch (error) { console.warn('تعذّر إغلاق الغرفة عند إلغاء التحدي — يبقى رابط الدعوة مفتوحاً ظاهرياً', error); }
  return { ok: true, match: data };
}

// --- Supabase: إرسال الجولة والحسم ---
// 242 (v1.5.17): Elo-style skill rating — every account starts at 1200
// (profiles.rating, migration-v1517-async-elo.sql) and moves K=32 per
// decided match, server-side via apply_match_elo (SECURITY DEFINER,
// once per match — the elo_applied guard table dedupes). The client
// only ever calls it best-effort at finish time; it never writes
// rating directly.
async function sbApplyMatchElo(match, winnerId) {
  if (!match || !match.id || !supabaseClient || !supabaseUser) return false;
  try {
    const { data, error } = await supabaseClient.rpc('apply_match_elo', { p_match_id: match.id, p_winner_id: winnerId || null });
    if (error) { console.warn('تعذّر تحديث تقييم Elo', error); enqueueEloRetry(match.id, winnerId); return false; }
    // 401 (v1.5.19): the RPC returning false (not applied) used to lose
    // Elo for this match silently. Queue a retry instead — the RPC
    // dedupes via elo_applied, so a retry can never double-apply (if it
    // was already applied elsewhere, the retries are harmless no-ops and
    // the entry drops after 5 tries).
    if (data === true) return true;
    enqueueEloRetry(match.id, winnerId);
    return false;
  } catch (error) { console.warn('تعذّر تحديث تقييم Elo', error); enqueueEloRetry(match.id, winnerId); return false; }
}

// 401 (v1.5.19): Elo retry queue — sbApplyMatchElo used to be a single RPC
// call, fire-and-forget at all three call sites: one transient failure
// froze Elo for that match forever. A failed call now queues {matchId,
// winnerId} (one entry per match — the latest winner wins) and the queue
// flushes on the same triggers as the profile-totals queue (reconnect,
// foreground return, match count, live finish). Entries older than 7 days
// or retried 5 times are dropped with a warning.
const ELO_RETRY_QUEUE_KEY = 'sibaq-elo-retry-queue-v1';
const ELO_RETRY_MAX_TRIES = 5;
const ELO_RETRY_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000;
const ELO_RETRY_BASE_DELAY_MS = 5000;
function loadEloRetryQueue() {
  try {
    const saved = JSON.parse(localStorage.getItem(ELO_RETRY_QUEUE_KEY) || '[]');
    if (Array.isArray(saved)) return saved.filter((e) => e && typeof e.matchId === 'string');
  } catch (error) { /* ignore */ }
  return [];
}
function saveEloRetryQueue(queue) {
  try {
    if (!queue || !queue.length) localStorage.removeItem(ELO_RETRY_QUEUE_KEY);
    else localStorage.setItem(ELO_RETRY_QUEUE_KEY, JSON.stringify(queue));
  } catch (error) { /* storage unavailable — the retry just stays in memory for this session */ }
}
function enqueueEloRetry(matchId, winnerId) {
  if (!matchId) return;
  const queue = loadEloRetryQueue().filter((e) => e.matchId !== matchId);
  queue.push({ matchId, winnerId: winnerId || null, tries: 0, at: Date.now(), nextAt: Date.now() + ELO_RETRY_BASE_DELAY_MS });
  saveEloRetryQueue(queue);
}
async function flushEloRetryQueue() {
  if (!isAppOnline() || !supabaseClient || !supabaseUser) return false;
  const now = Date.now();
  const queue = loadEloRetryQueue();
  if (!queue.length) return true;
  const kept = [];
  let changed = false;
  for (const entry of queue) {
    if (entry.tries >= ELO_RETRY_MAX_TRIES || now - (entry.at || now) > ELO_RETRY_MAX_AGE_MS) {
      console.warn('أُسقطت إعادة محاولة Elo لمباراة بعد استنفاد المحاولات', entry.matchId);
      changed = true;
      continue;
    }
    if ((entry.nextAt || 0) > now) { kept.push(entry); continue; }
    let applied = false;
    try {
      const { data, error } = await supabaseClient.rpc('apply_match_elo', { p_match_id: entry.matchId, p_winner_id: entry.winnerId || null });
      applied = !error && data === true;
    } catch (error) { applied = false; }
    if (applied) { changed = true; continue; }
    entry.tries += 1;
    entry.nextAt = now + ELO_RETRY_BASE_DELAY_MS * Math.pow(2, entry.tries);
    kept.push(entry);
    changed = true;
  }
  if (changed) saveEloRetryQueue(kept);
  return kept.length === 0;
}
async function sbFetchMyRating() {
  if (!supabaseClient || !supabaseUser) return null;
  try {
    const { data, error } = await supabaseClient.from('profiles').select('rating').eq('id', supabaseUser.id).maybeSingle();
    if (error || !data || typeof data.rating !== 'number') return null;
    return data.rating;
  } catch (error) { return null; }
}

// 365 (v1.5.18): retry queue for the profiles totals push. The
// mark_async_counted guard is consumed once, but the totals UPDATE used
// to fire once, fire-and-forget, and die silently offline — losing the
// server totals forever while the local profile stayed correct. The
// queue holds ONE latest snapshot (absolute totals, never increments —
// so a retried push can never double-count) and flushes on reconnect,
// on foreground return, and on opening «مبارياتي».
const PROFILE_PUSH_QUEUE_KEY = 'sibaq-profile-push-queue-v1';
function loadProfilePushQueue() {
  try {
    const saved = JSON.parse(localStorage.getItem(PROFILE_PUSH_QUEUE_KEY) || 'null');
    if (saved && saved.totals && typeof saved.totals === 'object') return saved;
  } catch (error) { /* ignore */ }
  return null;
}
function saveProfilePushQueue(entry) {
  try {
    if (!entry) localStorage.removeItem(PROFILE_PUSH_QUEUE_KEY);
    else localStorage.setItem(PROFILE_PUSH_QUEUE_KEY, JSON.stringify(entry));
  } catch (error) { /* storage unavailable — the push just stays local */ }
}
function enqueueProfileTotalsPush() {
  if (!supabaseUser || !profile) return;
  saveProfilePushQueue({
    totals: { total_score: profile.xp, games_played: profile.games, games_won: profile.wins, best_streak: profile.bestStreak },
    at: Date.now(),
  });
}
async function flushProfileTotalsQueue() {
  const entry = loadProfilePushQueue();
  if (!entry) return true;
  if (!isAppOnline() || !supabaseClient || !supabaseUser) return false;
  try {
    const { error } = await supabaseClient.from('profiles').update(entry.totals).eq('id', supabaseUser.id);
    if (error) return false;
    saveProfilePushQueue(null);
    return true;
  } catch (error) { return false; }
}

// N5 (v1.5.13): the double-count guard is server-side now. Before counting
// anything, mark_async_counted() (SECURITY DEFINER) atomically appends this
// match id to profiles.async_counted_match_ids and returns true ONLY the
// first time for this account — so a reinstall or a second device on the
// same account can never recount XP/wins/games on re-viewing a finished
// match. localStorage is kept only as a fast-path SKIP: a key is written
// solely after the RPC returned true (or by v1.5.12, which also means the
// match was already counted), so a present key can only skip a count that
// already happened — it can never cause a double count on its own.
// If the RPC call itself fails (offline, or the v1.5.13 migration not
// applied yet), do NOT count: a missed count is deferred, not lost — the
// next online view of the match calls the RPC again and counts then —
// while an inflated leaderboard total would be corruption.
async function maybeCountAsyncMatchLocally(match, myResult, oppResult, forcedWin = false) {
  if (!match || !myResult || !supabaseUser) return false;
  const key = ASYNC_COUNTED_KEY_PREFIX + match.id;
  try { if (localStorage.getItem(key)) return false; } catch (error) { /* no storage — fall through to the RPC gate */ }
  if (!supabaseClient) return false;
  try {
    const { data, error } = await supabaseClient.rpc('mark_async_counted', { p_match_id: match.id });
    if (error || data !== true) return false;
  } catch (error) { return false; }
  const decision = forcedWin ? { winner: 'me' } : asyncDecideWinner(myResult, oppResult);
  const won = decision.winner === 'me';
  // 240 (v1.5.17): record the round in the best-of-three series.
  recordAsyncSeriesResult(match, won, decision.winner === 'tie');
  // 242 (v1.5.17): Elo moves once per match, on the same first-count
  // gate — the RPC itself dedupes via elo_applied, so a second device
  // viewing the same finish cannot double-apply.
  const eloOtherId = match.player1_id === supabaseUser.id ? match.player2_id : match.player1_id;
  const eloWinnerId = decision.winner === 'tie' ? null : (decision.winner === 'me' ? supabaseUser.id : eloOtherId);
  if (eloOtherId) sbApplyMatchElo(match, eloWinnerId);
  const total = (Number(myResult.correct_answers) || 0) + (Number(myResult.wrong_answers) || 0);
  profile.games += 1;
  profile.wins += won ? 1 : 0;
  profile.totalAnswered += total;
  profile.totalCorrect += Number(myResult.correct_answers) || 0;
  profile.bestStreak = Math.max(profile.bestStreak, Number(myResult.best_streak) || 0);
  profile.xp += (Number(myResult.score) || 0) + (won ? 15 : 5);
  // 221 (v1.5.14): league points ride the SAME mark_async_counted gate —
  // this code runs only when the RPC returned true (first count for this
  // account), so re-viewing a finished match can never re-award.
  // awardLeaguePoints reads state.mode/correct/raceTotal for the win bonus,
  // so lend it this round's numbers, then restore the caller's state.
  {
    const prevMode = state.mode;
    const prevCorrect = state.correct;
    const prevRaceTotal = state.raceTotal;
    state.mode = 'async';
    state.correct = Number(myResult.correct_answers) || 0;
    state.raceTotal = total;
    try { awardLeaguePoints({ won, tie: decision.winner === 'tie' }); } finally { state.mode = prevMode; state.correct = prevCorrect; state.raceTotal = prevRaceTotal; }
  }
  saveProfile();
  recordDailyActivity({ raceCompleted: true, correctAdded: Number(myResult.correct_answers) || 0 });
  // 367 (v1.5.18): remember who this async match was against, so the
  // friends list can offer a one-tap rematch later.
  const asyncOppName = eloOtherId ? await sbDisplayName(eloOtherId) : null;
  saveRaceHistory({ date: new Date().toISOString(), mode: 'async', score: Number(myResult.score) || 0, correct: Number(myResult.correct_answers) || 0, total, won, opponentName: asyncOppName || undefined });
  try { localStorage.setItem(key, '1'); } catch (error) { /* no storage */ }
  // 365 (v1.5.18): queue the totals push and flush it — a failed push
  // retries on reconnect / next open instead of dying with the guard
  // already consumed.
  enqueueProfileTotalsPush();
  flushProfileTotalsQueue();
  flushEloRetryQueue();
  updateHomeStats();
  return true;
}

async function sbFinalizeAsyncMatchIfComplete(match, myResult, room) {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { finalized: null, oppResult: null };
  // 438 (v1.5.19): a group match has no single opponent to finalise
  // against — its winner is the top scorer when the deadline ends.
  if (room && isGroupAsyncRoom(room)) return { finalized: null, oppResult: null };
  const isPlayer1 = match.player1_id === supabaseUser.id;
  const otherId = isPlayer1 ? match.player2_id : match.player1_id;
  if (!otherId || !myResult) return { finalized: null, oppResult: null };
  const opp = await sbFetchAsyncResult(match.id, otherId);
  const oppResult = opp.ok ? opp.result : null;
  if (!oppResult) return { finalized: null, oppResult: null };
  const decision = asyncDecideWinner(myResult, oppResult);
  const winnerId = decision.winner === 'tie' ? null : (decision.winner === 'me' ? supabaseUser.id : otherId);
  const { data, error } = await client.from('matches').update({ status: 'finished', winner_id: winnerId }).eq('id', match.id).eq('status', 'playing').select().single();
  let fin = null;
  if (!error && data) fin = data;
  else {
    const { data: reread } = await client.from('matches').select('*').eq('id', match.id).maybeSingle();
    if (reread && reread.status === 'finished') fin = reread;
  }
  if (fin) {
    // 429 (v1.5.19): the rooms_update_close policy now lets a match
    // participant close the room (not only the host). A refusal is
    // warned, never swallowed — supabase-js returns { data, error }
    // instead of throwing on RLS denial.
    try {
      const { error: closeError } = await client.from('rooms').update({ status: 'finished', finished_at: new Date().toISOString() }).eq('id', match.room_id);
      if (closeError) console.warn('تعذّر إغلاق الغرفة بعد حسم المباراة غير المتزامنة — بقيت playing', closeError);
    } catch (error) { console.warn('تعذّر إغلاق الغرفة بعد حسم المباراة غير المتزامنة — بقيت playing', error); }
    await maybeCountAsyncMatchLocally(fin, myResult, oppResult);
  }
  return { finalized: fin, oppResult };
}

async function sbSubmitAsyncResult() {
  if (!supabaseClient || !asyncMatch || !supabaseUser) return { ok: false, reason: tr('لا توجد مباراة غير متزامنة نشطة', 'No active async match') };
  const match = asyncMatch.match;
  const client = supabaseClient;
  // 206 (v1.5.14): deadline guard on the in-memory match — a round that
  // runs past the deadline must not submit at all.
  if (isAsyncMatchExpired(match)) return { ok: false, reason: 'expired' };
  // جولة واحدة فقط لكل لاعب — فحص العميل أولاً، والقيد الفريد في قاعدة
  // البيانات هو الضمان النهائي (§4.2ج).
  const mine = await sbFetchAsyncResult(match.id, supabaseUser.id);
  if (mine.ok && mine.result) return { ok: false, reason: 'already-submitted', already: true, myResult: mine.result };
  if (mine.ok === false) return { ok: false, reason: mine.reason };
  // N3 (v1.5.13): re-read the match status before inserting. A round
  // started before the deadline can finish after the other device wrote
  // the forfeit — the DB policy now also rejects inserts unless
  // status='playing', but a clear 'expired' outcome (routed to the
  // expired screen by finishAsyncRace) beats a raw RLS error. If this
  // re-read itself fails, proceed and let RLS decide.
  const statusRow = await client.from('matches').select('status,expires_at').eq('id', match.id).maybeSingle();
  if (statusRow.data && statusRow.data.status !== 'playing') return { ok: false, reason: statusRow.data.status === 'cancelled' ? 'cancelled' : 'expired' };
  // 206 (v1.5.14): the status re-read above also carries the deadline —
  // refuse a late submit even while status is still 'playing'.
  if (statusRow.data && isAsyncMatchExpired(statusRow.data)) return { ok: false, reason: 'expired' };
  const answers = buildAsyncAnswers(state.questions, state.answers);
  // 235 (v1.5.17): clamp every question time at question_seconds and
  // the total at count × question_seconds before sending — a forged
  // duration_seconds: 1 used to win every tie. The server trigger
  // (migration-v1517-async-duration-guard.sql) enforces the same cap.
  const raceSettings = roomRaceSettings(asyncMatch.room);
  const durationCap = raceSettings.count * raceSettings.seconds;
  const duration = Math.min(durationCap, Math.round(state.times.reduce((sum, t) => sum + Math.min(Math.max(0, t), raceSettings.seconds), 0)));
  const row = { match_id: match.id, player_id: supabaseUser.id, score: state.playerScore, correct_answers: state.correct, wrong_answers: Math.max(0, state.raceTotal - state.correct), best_streak: state.streak, duration_seconds: duration, answers };
  // submitted_at لا يُرسل عمداً: الترحيل يعطيه DEFAULT now() فيُختم بوقت الخادم (§4.4).
  const { data: inserted, error } = await client.from('results').insert(row).select().single();
  if (error) {
    if (error.code === '23505' || /duplicate key|unique/i.test(error.message || '')) return { ok: false, reason: 'already-submitted', already: true };
    return { ok: false, reason: friendlyDbError(error, 'submit-result') };
  }
  const myResult = inserted || { ...row, submitted_at: null };
  // 214 (v1.5.15): مرآة النتيجة في عمود اللاعب + عدّاد الجولات المرسلة
  // (current_question_index) — بزيادة ذرية واحدة عبر RPC بدل
  // قراءة-ثم-كتابة (إرسالان متزامنان كانا يقرآن 0 ويكتبان 1). best-effort
  // كما قبل: فشل RPC لا يُفشل الإرسال نفسه لأن صف results هو الحقيقة.
  const isPlayer1 = match.player1_id === supabaseUser.id;
  const scoreColumn = isPlayer1 ? 'player1_score' : 'player2_score';
  try {
    await client.rpc('bump_async_submitted', { p_match_id: match.id, p_score_col: scoreColumn, p_score: state.playerScore });
  } catch (error) { /* best-effort — the results row above is the truth; the counter is a mirror only */ }
  const fin = await sbFinalizeAsyncMatchIfComplete(match, myResult, asyncMatch.room);
  const bothPlayed = Boolean(fin.oppResult);
  return { ok: true, myResult, oppResult: fin.oppResult, bothPlayed, finalized: fin.finalized, match: fin.finalized || match };
}

// --- Supabase: القائمة والشارة والفرض بتكاسل ---
async function sbFetchMyAsyncMatches(page = {}) {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { ok: false, reason: tr('سجّل الدخول بـ Google أولاً', 'Sign in with Google first') };
  // 398 (v1.5.19): «مبارياتي» fetched only the first 20 matches, with no
  // way to reach older ones. Pages of 20 via .range(); hasMore is true
  // when a full page came back (the next fetch proves whether more exist).
  const offset = Number.isInteger(page.offset) && page.offset >= 0 ? page.offset : 0;
  const limit = Number.isInteger(page.limit) && page.limit >= 1 && page.limit <= 100 ? page.limit : 20;
  const { data: matches, error } = await client.from('matches').select('*').eq('match_type', 'async').or(`player1_id.eq.${supabaseUser.id},player2_id.eq.${supabaseUser.id}`).order('created_at', { ascending: false }).range(offset, offset + limit - 1);
  if (error) return { ok: false, reason: friendlyDbError(error, 'fetch-matches') };
  const list = matches || [];
  if (!list.length) return { ok: true, matches: [] };
  const roomIds = [...new Set(list.map((m) => m.room_id))];
  // 362 (v1.5.18): a failed rooms fetch used to be swallowed — every
  // match came back room: null and «العب جولتك» died with a silent
  // TypeError. Fail honestly instead so the caller can show the error.
  const { data: rooms, error: roomsError } = await client.from('rooms').select('*').in('id', roomIds);
  if (roomsError) return { ok: false, reason: friendlyDbError(roomsError, 'fetch-rooms') };
  const roomById = {};
  (rooms || []).forEach((r) => { roomById[r.id] = r; });
  const matchIds = list.map((m) => m.id);
  const { data: myResults, error: myResultsError } = await client.from('results').select('*').in('match_id', matchIds).eq('player_id', supabaseUser.id);
  if (myResultsError) return { ok: false, reason: friendlyDbError(myResultsError, 'fetch-results') };
  const myResultByMatch = {};
  (myResults || []).forEach((r) => { myResultByMatch[r.match_id] = r; });
  return { ok: true, matches: list.map((m) => ({ match: m, room: roomById[m.room_id] || null, myResult: myResultByMatch[m.id] || null })), hasMore: list.length === limit };
}

// 206 (v1.5.14): lazy expiry used to update `matches` only, leaving the
// room `waiting` forever. Every expiry path below also closes the room.
// (The both-played path goes through sbFinalizeAsyncMatchIfComplete, which
// already closes the room — so it is not repeated there.)
async function sbMarkAsyncRoomFinished(client, roomId) {
  if (!client || !roomId) return;
  // 429 (v1.5.19): a refusal is warned, never swallowed — supabase-js
  // returns { data, error } instead of throwing on RLS denial, so the
  // old bare try/catch hid it entirely. (0 rows with no error means
  // the room was already closed — benign, stays silent.)
  try {
    const { error } = await client.from('rooms').update({ status: 'finished', finished_at: new Date().toISOString() }).eq('id', roomId);
    if (error) console.warn('تعذّر إغلاق الغرفة بعد انتهاء المباراة — بقيت playing', error);
  } catch (error) { console.warn('تعذّر إغلاق الغرفة بعد انتهاء المباراة — بقيت playing', error); }
}

async function sbExpireStaleAsyncMatches(entries) {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { expired: 0 };
  let list = entries;
  if (!list) {
    const res = await sbFetchMyAsyncMatches();
    if (!res.ok) return { expired: 0 };
    list = res.matches;
  }
  let expired = 0;
  const now = Date.now();
  for (const entry of list || []) {
    const match = entry.match;
    if (!match || match.status !== 'playing' || !match.expires_at) continue;
    if (new Date(match.expires_at).getTime() > now) continue;
    // 438 (v1.5.19): a group match must never hit the 2-player forfeit
    // branches below — player2 is always null, so «I played and the
    // opponent did not» would write a false forfeit win for me. At the
    // deadline the match expires with the top scorer as winner (or null
    // when nobody played), and the room closes.
    if (entry.room && isGroupAsyncRoom(entry.room)) {
      const board = await sbFetchAsyncGroupBoard(entry.room);
      const top = board.ok ? board.entries.find((e) => e.played) : null;
      const { data } = await client.from('matches').update({ status: 'expired', winner_id: top ? top.playerId : null }).eq('id', match.id).eq('status', 'playing').select().single();
      if (data) { expired += 1; entry.match = data; await sbMarkAsyncRoomFinished(client, match.room_id); }
      continue;
    }
    const mine = entry.myResult;
    const otherId = match.player1_id === supabaseUser.id ? match.player2_id : match.player1_id;
    // 359 (v1.5.18): «failed fetch» is NOT «opponent did not play». A
    // failed opponent-result fetch used to leave oppResult null, and
    // the branch below then wrote a PERMANENT false forfeit win for a
    // round the opponent really played. Skip this match in this pass
    // with no finalisation — the next open retries.
    let oppResult = null;
    let oppFetchFailed = false;
    if (otherId) {
      const o = await sbFetchAsyncResult(match.id, otherId);
      if (o.ok) oppResult = o.result;
      else oppFetchFailed = true;
    }
    if (oppFetchFailed) continue;
    // الطرفان لعبا ولم تُحسم النتيجة: حسمها كمنتهية لا كمنتهية الصلاحية (§5.1).
    if (mine && oppResult) {
      const fin = await sbFinalizeAsyncMatchIfComplete(match, mine, entry.room);
      if (fin.finalized) { expired += 1; entry.match = fin.finalized; }
      continue;
    }
    // لعبتُ وحدي، والجلب نجح فالخصم فعلاً لم يلعب: فوز بالانسحاب لي.
    if (mine && !oppResult) {
      const { data } = await client.from('matches').update({ status: 'expired', winner_id: supabaseUser.id }).eq('id', match.id).eq('status', 'playing').select().single();
      if (data) { expired += 1; entry.match = data; await sbMarkAsyncRoomFinished(client, match.room_id); await maybeCountAsyncMatchLocally(data, mine, null, true); }
      continue;
    }
    // لم ألعب: «هل لعب الخصم» يُشتق من صف results نفسه (أُعيد جلبه
    // أعلاه ونجح)، لا من عدّاد current_question_index المرآوي —
    // فشل RPC العدّاد في sbSubmitAsyncResult كان يضيّع فوزاً مستحقاً
    // بانتهاء صامت بلا فائز. إن لعب الخصم فاز بالانسحاب (يُحصى فوزه
    // على جهازه عند عرض شاشة الانتهاء)؛ وإلا بقيت المباراة «playing»
    // في قاعدة البيانات للأبد إن لم يفتح التطبيق أبداً.
    if (oppResult && otherId) {
      const { data } = await client.from('matches').update({ status: 'expired', winner_id: otherId }).eq('id', match.id).eq('status', 'playing').select().single();
      if (data) { expired += 1; entry.match = data; await sbMarkAsyncRoomFinished(client, match.room_id); }
      continue;
    }
    // لا نتيجة لأي طرف (أو بلا خصم أصلاً): لم يلعب أحد فتنتهي بصمت بلا فائز.
    const { data } = await client.from('matches').update({ status: 'expired', winner_id: null }).eq('id', match.id).eq('status', 'playing').select().single();
    if (data) { expired += 1; entry.match = data; await sbMarkAsyncRoomFinished(client, match.room_id); }
  }
  // 233 (v1.5.17): the patched entries ride back to the caller, so
  // openAsyncMatches renders the fresh rows without re-fetching.
  return { expired, entries: list };
}

// O1 (v1.5.17, QA note): the 218 poll used to run for the whole app
// lifetime, waking every 60s even off the home screen (its guard made
// each wake a no-op, but the timer itself never stopped). The timer now
// lives only while the home screen is shown: showScreen() starts it on
// entering home and stops it on leaving. Safe because showScreen('home')
// refreshes the badge directly, and refreshAsyncTurnBadge still
// throttles to one DB fetch per 60s.
let asyncBadgePollId = null;
function startAsyncBadgePoll() {
  if (asyncBadgePollId !== null) return;
  asyncBadgePollId = window.setInterval(() => {
    if (!document.hidden && state.screen === 'home') refreshAsyncTurnBadge();
  }, 60000);
}
function stopAsyncBadgePoll() {
  if (asyncBadgePollId === null) return;
  window.clearInterval(asyncBadgePollId);
  asyncBadgePollId = null;
}

async function refreshAsyncTurnBadge(force = false) {
  const dot = document.getElementById('asyncTurnDot');
  if (!dot) return;
  if (!SUPABASE_CONFIGURED || !isAppOnline() || !supabaseUser || supabaseUser.is_anonymous) { dot.hidden = true; return; }
  const now = Date.now();
  if (!force && now - asyncBadgeLastCheck < 60000) return;
  asyncBadgeLastCheck = now;
  try {
    const res = await sbFetchMyAsyncMatches();
    if (!res.ok) { dot.hidden = true; return; }
    const yourTurn = res.matches.some((e) => asyncMatchStatusForMe(e.match, e.myResult, null, supabaseUser.id) === 'awaiting-you');
    dot.hidden = !yourTurn;
  } catch (error) { dot.hidden = true; }
}

// --- بدء الجولة وإنهاؤها ---
// 208 (v1.5.14): «جاهز؟» ready screen. The race timer must never start
// the moment a match opens — the player confirms, watches 3-2-1, and only
// then does startRace run. Cancel returns to the match screen; closing the
// modal any other way cancels too (the tick checks ui.modal.hidden).
let asyncReadyResolve = null;
let asyncReadyTimer = null;

function finishAsyncReady(value) {
  if (asyncReadyTimer) { window.clearInterval(asyncReadyTimer); asyncReadyTimer = null; }
  const resolve = asyncReadyResolve;
  asyncReadyResolve = null;
  if (!ui.modal.hidden && document.getElementById('asyncReadyCount')) closeModal();
  if (resolve) resolve(value);
}

function showAsyncReadyScreen({ match, room, opponentName, settings, questionCount, enShortfall }) {
  return new Promise((resolve) => {
    if (asyncReadyResolve) { const prev = asyncReadyResolve; asyncReadyResolve = null; prev(false); }
    asyncReadyResolve = resolve;
    let left = 3;
    const shortfallHtml = enShortfall
      ? `<p class="async-ready-note">⚠️ ${tr(`عدد الأسئلة المتاحة لهذه المباراة ${enShortfall.have} من ${enShortfall.wanted} — ستلعب ${enShortfall.have} أسئلة فقط (أسئلة بلا ترجمة إنجليزية بعد لا تدخل المباراة).`, `Only ${enShortfall.have} of ${enShortfall.wanted} questions are available for this match — you'll play ${enShortfall.have} (questions without an English translation yet are left out).`)}</p>`
      : '';
    openModal(
      tr('🏁 جاهز؟', '🏁 Ready?'),
      `<div class="async-ready">
        <p>${tr('مباراتك ضد', 'Your match vs')} <b>${escapeHtml(opponentName)}</b></p>
        <p>${roomSettingsLine(settings)} · ${questionCount} ${tr('أسئلة', 'questions')}</p>
        <p class="async-countdown">⏰ ${tr('تنتهي المهلة بعد:', 'Deadline in:')} <b>${escapeHtml(formatAsyncCountdown(match.expires_at))}</b></p>
        ${shortfallHtml}
        <p class="async-ready-count" id="asyncReadyCount">3</p>
        <p>${tr('يبدأ السباق عند انتهاء العدّ التنازلي — ركّز!', 'The race starts when the countdown ends — focus!')}</p>
        <button type="button" class="primary-button" data-action="async-ready-now">▶ ${tr('ابدأ الآن', 'Start Now')}</button>
        <button type="button" class="ghost-button" data-action="async-ready-cancel">${tr('إلغاء', 'Cancel')}</button>
      </div>`,
      'info',
    );
    ui.modalPrimary.textContent = tr('إلغاء', 'Cancel');
    ui.modalPrimary.dataset.action = 'async-ready-cancel';
    const tick = () => {
      // Fix round (v1.5.14): cancel if the ready content itself is gone —
      // another modal may have replaced it while this modal stayed open.
      // The tick must never resolve true and close the top modal then.
      if (ui.modal.hidden || !asyncReadyResolve || !document.getElementById('asyncReadyCount')) { finishAsyncReady(false); return; }
      left -= 1;
      if (left <= 0) { finishAsyncReady(true); return; }
      const el = document.getElementById('asyncReadyCount');
      if (el) el.textContent = String(left);
    };
    asyncReadyTimer = window.setInterval(tick, 1000);
  });
}

async function startAsyncRace(room, match, opponentName, isHost) {
  // 362 (v1.5.18): defensive room re-fetch — a null room (rooms fetch
  // failed upstream) used to reach asyncMatchQuestions → roomSeed(null)
  // → a silent TypeError with no race and no message. Re-fetch here on
  // the openAsyncMatchScreen pattern; give up honestly if it still fails.
  if (!room) {
    try {
      const roomClient = await getSupabaseClient();
      if (roomClient) {
        const { data: roomRow } = await roomClient.from('rooms').select('*').eq('id', match.room_id).maybeSingle();
        if (roomRow) room = roomRow;
      }
    } catch (error) { /* fall through — the null guard below decides */ }
    if (!room) {
      showToast(tr('تعذّر تحميل الغرفة — تحقق من الاتصال وحاول مجدداً', 'Could not load the room — check your connection and try again'));
      openAsyncMatchScreen(match, null);
      return;
    }
  }
  // 206 (v1.5.14): deadline guard — re-read status+deadline first: the
  // match object passed in may be stale (from a list), and a round must
  // never start on an expired match. A failed re-read falls back to the
  // passed-in match; the submit-time guard + DB policy are the backstops.
  try {
    const guardClient = await getSupabaseClient();
    if (guardClient) {
      const { data: fresh } = await guardClient.from('matches').select('status,expires_at').eq('id', match.id).maybeSingle();
      const row = fresh || match;
      if (row.status !== 'playing' || isAsyncMatchExpired(row)) {
        showToast(asyncNotPlayingMessage(row.status));
        openAsyncMatchScreen(fresh ? { ...match, status: fresh.status, expires_at: fresh.expires_at } : match, room);
        return;
      }
    } else if (match.status !== 'playing' || isAsyncMatchExpired(match)) {
      showToast(asyncNotPlayingMessage(match.status));
      openAsyncMatchScreen(match, room);
      return;
    }
  } catch (error) { /* guard re-read failed — proceed, submit-time checks decide */ }
  // 217 (v1.5.15): best-effort re-read of the stored question ids (the
  // match object in hand may predate the post-insert write — e.g. the
  // creator's immediate flow). Kept SEPARATE from the 206 guard above so
  // a missing column (migration not applied yet) can never break the
  // deadline/status guard; skipped when the match already carries ids.
  let matchRow = match;
  if (!Array.isArray(match.question_ids)) {
    try {
      const idClient = await getSupabaseClient();
      if (idClient) {
        const { data: idRow } = await idClient.from('matches').select('question_ids').eq('id', match.id).maybeSingle();
        if (idRow && Array.isArray(idRow.question_ids)) matchRow = { ...match, question_ids: idRow.question_ids };
      }
    } catch (error) { /* best-effort — derivation fallback below */ }
  }
  // حارس جولة واحدة: إن أرسلت جولتك من قبل فلا تبدأ من جديد (§6.3).
  const existing = await sbFetchAsyncResult(match.id, supabaseUser.id);
  if (existing.ok && existing.result) {
    showToast(tr('أرسلت جولتك في هذه المباراة بالفعل', 'You already submitted your round in this match'));
    openAsyncMatchScreen(match, room);
    return;
  }
  asyncMatch = { room, match, isHost, opponentId: isHost ? match.player2_id : match.player1_id, opponentName, channel: null };
  const settings = roomRaceSettings(room);
  // 216 (v1.5.14 fix round): the pool comes from the MATCH language
  // (roomRaceSettings → rooms.question_lang), so both players draw the
  // identical set from the shared seed. EN match → en-carrying only;
  // AR match (or a pre-1.5.14 room) → the full bank.
  // 217 (v1.5.15): prefer the stored question ids (validated, with
  // fallback to this same derivation) — the bank may have changed since
  // creation, and the comparison/answers are positional.
  const questions = asyncMatchQuestions(room, matchRow);
  onlineEyebrowBase = tr(`⏳ مباراة غير متزامنة · ${roomSettingsLine(settings)}`, `⏳ Async Match · ${roomSettingsLine(settings)}`);
  // 208 (v1.5.14): ready screen — the first-question timer starts only
  // after the player confirms and the 3-2-1 countdown runs out.
  const enShortfall = questions.length < settings.count
    ? { wanted: settings.count, have: questions.length }
    : null;
  const ready = await showAsyncReadyScreen({ match, room, opponentName, settings, questionCount: questions.length, enShortfall });
  if (!ready) { asyncMatch = null; openAsyncMatchScreen(match, room); return; }
  startRace(opponentName, 'async', questions, null, settings.seconds, null);
  showToast(tr(`⏳ مباراة غير متزامنة — ${roomSettingsLine(settings)} · أجب في النصف الأول من وقت السؤال لتحصل على 10 نقاط`, `⏳ Async Match — ${roomSettingsLine(settings)} · Answer in the first half to earn 10 pts`));
}

async function finishAsyncRace() {
  if (!asyncMatch) { showScreen('home'); return; }
  const room = asyncMatch.room;
  const res = await sbSubmitAsyncResult();
  const match = (res && res.match) || asyncMatch.match;
  asyncMatch = null;
  if (!res || !res.ok) {
    if (res && res.already) { openAsyncMatchScreen(match, room); return; }
    // N3 (v1.5.13): submitted after the forfeit was written — show the
    // expired screen (openAsyncMatchScreen routes by expires_at/status),
    // not a raw error modal. A cancelled match routes the same way
    // (211, v1.5.15: the router shows the cancelled toast).
    if (res && (res.reason === 'expired' || res.reason === 'cancelled')) { openAsyncMatchScreen(match, room); return; }
    openModal(
      tr('⏳ تعذّر إرسال الجولة', '⏳ Could Not Submit Round'),
      `<p>${escapeHtml(res && res.reason ? String(res.reason) : tr('حاول مجدداً', 'Try again'))}</p><p>${tr('لم تُحفظ نتيجتك — أعد فتح المباراة من «مبارياتي» وحاول مجدداً.', 'Your score was not saved — reopen the match from “My Matches” and try again.')}</p>`,
      'info',
    );
    return;
  }
  // 438 (v1.5.19): a group match has no single opponent to wait for —
  // the group screen (with the board) is the landing, not the 2-player
  // waiting screen. bothPlayed is always false for groups (the 2-player
  // finaliser skips them), so route on the room, not the flag.
  if (res.bothPlayed || isGroupAsyncRoom(room)) openAsyncMatchScreen(match, room);
  else openAsyncWaitingScreen(match, room, res.myResult);
  refreshAsyncTurnBadge(true);
}

async function quitAsyncRace() {
  // 360 (v1.5.18) + F3 (v1.5.19): save the remaining time BEFORE
  // clearing the timer — cancelling the dialog resumes from it instead
  // of resetting startedAt. F3: read it LIVE from startedAt
  // (timerRemainingSeconds), not from the 50ms-tick state.remaining,
  // so each cancel/resume gains no tick.
  const remainingBefore = timerRemainingSeconds();
  clearInterval(state.timerId);
  state.timerId = null;
  clearTimeout(state.nextTimer);
  state.nextTimer = null;
  const wasLocked = state.locked;
  const go = await openConfirm(
    tr('⚠️ إنهاء الجولة', '⚠️ End Round'),
    tr('<p>إنهاء الجولة الآن يُرسل نتيجتك الحالية (الأسئلة المتبقية تُحسب خاطئة) ولا يمكن إعادتها — متابعة؟</p>', '<p>Ending the round now submits your current score (remaining questions count as wrong) and cannot be undone — continue?</p>'),
    tr('إنهاء وإرسال', 'End & Submit'),
    tr('أكمل اللعب', 'Keep Playing'),
  );
  if (go !== true) {
    if (wasLocked) state.nextTimer = window.setTimeout(() => advanceQuestion(), 3000);
    else startTimer(Math.max(0, remainingBefore));
    return;
  }
  finishRace();
}

// ============ 247 (v1.5.17, Ali's order): the floating mini wait window ============
// When the host navigates away from a waiting screen, the wait becomes a
// small floating window (PiP) — room code + live wait counter + cancel —
// visible above every screen until the opponent joins (auto-expand) or
// the host cancels (which cancels the room/challenge). One window only.
let liveWait = null; // { room, token, phase: 'waiting'|'joined'|'done', joinTimer }
let waitMiniState = null; // { kind: 'live'|'async', room, match, myResult, startedAt, counterTimer, pollTimer }

function liveWaitModalHtml(room) {
  return `<div class="modal-loading" id="liveWaitingModal"><span class="modal-spinner" aria-hidden="true"></span><p>${tr(`الغرفة <b>${room.code}</b> جاهزة — ${roomSettingsLine(roomRaceSettings(room))}. بانتظار انضمام صديقك (حتى دقيقتين)…`, `Room <b>${room.code}</b> is ready — ${roomSettingsLine(roomRaceSettings(room))}. Waiting for your friend to join (up to 2 min)…`)}</p></div>`;
}

async function startLiveWait(room) {
  // N11 (v1.5.18, team reviewer): a replaced live wait closes its old
  // room — the old loop used to return on token mismatch without closing
  // anything, leaving the old room 'waiting' behind.
  if (liveWait && liveWait.room && (!room || liveWait.room.id !== room.id)) {
    const prev = liveWait;
    prev.token.cancelled = true;
    if (prev.joinTimer) window.clearTimeout(prev.joinTimer);
    sbCloseRoom(prev.room);
  }
  const token = { cancelled: false };
  // 404 (v1.5.19): the wait start — the mini counter counts from here.
  liveWait = { room, token, phase: 'waiting', joinTimer: null, startedAt: Date.now() };
  openModal(tr('🚪 بانتظار صديقك…', '🚪 Waiting for Friend…'), liveWaitModalHtml(room), 'info');
  const waited = await waitForOpponent(room, 120, token);
  if (!liveWait || liveWait.token !== token) return; // superseded / cancelled
  if (token.cancelled) return;
  if (!waited.ok || !waited.match) {
    // 246: the 2-minute wait expired with no opponent — close the room
    // at once instead of leaving an orphan 'waiting' room behind.
    liveWait.phase = 'done';
    // 408 (v1.5.19): the timeout used to close ANY open modal
    // (closeModal() unconditionally) — it could kill a modal the player
    // opened meanwhile. Close only the wait modal (liveWaitingModal is
    // the wait modal's own body — any other openModal destroys it), and
    // hide the mini only if it is this live wait's mini.
    if (waitMiniState && waitMiniState.kind === 'live') hideWaitMini();
    if (document.getElementById('liveWaitingModal')) closeModal();
    await sbCloseRoom(room);
    showToast(tr('لم ينضم أحد إلى الغرفة خلال دقيقتين — أُغلقت الغرفة', 'No one joined the room within 2 minutes — the room was closed'));
    liveWait = null;
    return;
  }
  liveWait.phase = 'joined';
  hideWaitMini();
  const oppName = await sbDisplayName(waited.match.player2_id);
  // 247: expand back to the full waiting screen first, then start.
  openModal(tr('🚪 بانتظار صديقك…', '🚪 Waiting for Friend…'), `<div class="modal-loading"><span class="modal-spinner" aria-hidden="true"></span><p>🎉 ${tr('انضم صديقك! تبدأ المباراة…', 'Your friend joined! The race is starting…')}</p></div>`, 'info');
  liveWait.joinTimer = window.setTimeout(() => {
    const w = liveWait; liveWait = null;
    if (!w) return;
    // N13 (v1.5.18, team reviewer): the 1.2s join window honours a
    // cancel — closing the «انضم صديقك!» modal must stop the race.
    if (w.token.cancelled) return;
    closeModal();
    startOnlineRace(w.room, waited.match, oppName, true);
  }, 1200);
}

function cancelLiveWait() {
  if (!liveWait) return;
  const w = liveWait; liveWait = null;
  w.token.cancelled = true;
  if (w.joinTimer) window.clearTimeout(w.joinTimer);
  hideWaitMini();
  closeModal();
  // 409 (v1.5.19): the toast used to claim success on promise resolve,
  // not on actual close success — sbCloseRoom returns { ok:false } on
  // failure without throwing. Toast honestly.
  sbCloseRoom(w.room).then((res) => {
    if (res && res.ok) showToast(tr('أُلغيت الغرفة', 'Room cancelled'));
    else showToast(tr('تعذّر إلغاء الغرفة — قد تكون مغلقة بالفعل', 'Could not cancel the room — it may already be closed'));
  }, () => { showToast(tr('تعذّر إلغاء الغرفة — تحقق من الاتصال', 'Could not cancel the room — check your connection')); });
}

function waitMiniElapsedSeconds() {
  if (!waitMiniState) return 0;
  return Math.max(0, Math.floor((Date.now() - waitMiniState.startedAt) / 1000));
}
function updateWaitMiniCounter() {
  const el = document.getElementById('waitMiniCounter');
  if (el) el.textContent = formatClock(waitMiniElapsedSeconds());
}
function showWaitMini(kind, room, match, myResult) {
  hideWaitMini();
  const el = document.getElementById('waitMini');
  if (!el) return;
  const codeEl = document.getElementById('waitMiniCode');
  if (codeEl) codeEl.textContent = room && room.code ? room.code : '—';
  // 404 (v1.5.19): the mini counter used to restart from zero on every
  // minimize (startedAt was set at minimize time). Count continuously
  // from the wait start instead — the live wait's start for a live wait,
  // the challenge creation for an async wait.
  let waitStartedAt = Date.now();
  if (kind === 'live' && liveWait && liveWait.startedAt) waitStartedAt = liveWait.startedAt;
  else if (kind === 'async' && match && match.created_at) {
    const t = new Date(match.created_at).getTime();
    if (!Number.isNaN(t)) waitStartedAt = t;
  }
  waitMiniState = { kind, room, match, myResult: myResult || null, startedAt: waitStartedAt, counterTimer: null, pollTimer: null };
  el.hidden = false;
  updateWaitMiniCounter();
  waitMiniState.counterTimer = window.setInterval(updateWaitMiniCounter, 1000);
  if (kind === 'async') {
    // Poll for the opponent's join while minimised (one small read per
    // 15s). Expands on join; stops on cancel/expire/finish.
    waitMiniState.pollTimer = window.setInterval(() => { pollAsyncWaitMini(); }, 15000);
  }
}
function hideWaitMini() {
  if (waitMiniState) {
    if (waitMiniState.counterTimer) window.clearInterval(waitMiniState.counterTimer);
    if (waitMiniState.pollTimer) window.clearInterval(waitMiniState.pollTimer);
  }
  waitMiniState = null;
  const el = document.getElementById('waitMini');
  if (el) el.hidden = true;
}
async function pollAsyncWaitMini() {
  const st = waitMiniState;
  if (!st || st.kind !== 'async' || !st.room) return;
  try {
    const found = await sbFetchAsyncMatchByRoom(st.room.id);
    if (!found.ok || !found.match) return;
    const m = found.match;
    if (m.player2_id) {
      // F1 (v1.5.18, independent N1): route through openAsyncMatchScreen,
      // never straight to the waiting screen — the opponent may already
      // have PLAYED their round, and the waiting screen would show
      // «بانتظار الخصم» + a Remind button for them. The router checks the
      // opponent's result and opens the final screen instead.
      const match = m; const room = st.room;
      hideWaitMini();
      openAsyncMatchScreen(match, room);
      return;
    }
    if (m.status === 'cancelled' || m.status === 'finished' || isAsyncMatchExpired(m)) hideWaitMini();
  } catch (error) { /* next poll retries */ }
}
// Closing a waiting screen minimises it instead of dropping the wait —
// wired into the close-modal action, the backdrop click and Escape.
// Programmatic closeModal() calls are untouched.
function closeModalOrMinimizeWait() {
  if (confirmResolver) { closeModal(); return; }
  // N13 (v1.5.18): closing during the 'joined' 1.2s window cancels the
  // wait (and its room) instead of letting the race start anyway.
  if (liveWait && liveWait.phase === 'joined') { cancelLiveWait(); return; }
  if (liveWait && liveWait.phase === 'waiting' && document.getElementById('liveWaitingModal')) {
    closeModal();
    showWaitMini('live', liveWait.room, null, null);
    return;
  }
  const noOpp = document.getElementById('asyncWaitingNoOpp');
  if (noOpp && asyncModalContext && asyncModalContext.match && !asyncModalContext.match.player2_id) {
    const ctx = asyncModalContext;
    closeModal();
    showWaitMini('async', ctx.room, ctx.match, ctx.myResult);
    return;
  }
  closeModal();
}

// --- شاشات الانتظار والنتيجة النهائية والمقارنة ---
function asyncRemindText(match, room, oppName) {
  const link = room ? buildRoomInviteLink(room.code) : '';
  const deadline = match && match.expires_at
    ? new Date(match.expires_at).toLocaleString(isEn() ? 'en' : 'ar', { dateStyle: 'medium', timeStyle: 'short' })
    : tr('بعد يومين', 'in two days');
  return tr(
    `أرسلت لك تحدياً في سباق المعلومات، دورك تلعب جولتك قبل ${deadline} — الرابط: ${link}`,
    `I sent you a Knowledge Race challenge — your turn to play your round before ${deadline} — Link: ${link}`,
  );
}

async function openAsyncWaitingScreen(match, room, myResult) {
  const oppId = match.player1_id === supabaseUser.id ? match.player2_id : match.player1_id;
  const oppName = oppId ? await sbDisplayName(oppId) : tr('لم ينضم أحد بعد', 'No one joined yet');
  const settings = room ? roomRaceSettings(room) : { count: 10, seconds: 15, totalSeconds: null };
  const total = settings.count;
  const myScore = myResult ? Number(myResult.score) || 0 : state.playerScore;
  const myCorrect = myResult ? Number(myResult.correct_answers) || 0 : state.correct;
  asyncModalContext = { match, room, myResult, oppResult: null, oppName };
  const remainMs = match.expires_at ? new Date(match.expires_at).getTime() - Date.now() : 0;
  const soon = remainMs > 0 && remainMs < 24 * 60 * 60 * 1000;
  const remindAgo = oppId ? asyncRemindAgoText(match.id) : null;
  const waitingIdAttr = oppId ? '' : ' id="asyncWaitingNoOpp"';
  const presenceDot = oppId ? ` <span class="async-presence" data-presence-for="${oppId}" hidden>🟢 ${tr('متصل', 'Online')}</span>` : '';
  const actionBtn = oppId
    ? `<button type="button" class="primary-button" data-action="async-remind">🔔 ${tr('ذكّر', 'Remind')} ${escapeHtml(oppName)}</button>${remindAgo ? `<p class="async-remind-note">🔔 ${escapeHtml(remindAgo)}</p>` : ''}`
    : `<p>${tr('شارك رابط الدعوة مع صديقك لينضم ويلعب جولته.', 'Share the invite link with your friend so they can join and play.')}</p><button type="button" class="primary-button" data-action="async-copy-link">📋 ${tr('نسخ رابط الدعوة', 'Copy Invite Link')}</button><button type="button" class="ghost-button" data-action="async-cancel-match" data-from="waiting">🗑 ${tr('إلغاء التحدي', 'Cancel Challenge')}</button>`;
  openModal(
    tr('⏳ بانتظار الخصم', '⏳ Waiting for Opponent'),
    `<div class="async-waiting"${waitingIdAttr}>
      <p>${tr('بانتظار', 'Waiting for')} <b>${escapeHtml(oppName)}</b>${presenceDot} ${tr('ليلعب جولته.', 'to play their round.')}</p>
      <p>${tr('لعبْتَ جولتك:', 'You played your round:')} <b>${myScore} ${tr('نقطة', 'pts')}</b> · ${myCorrect}/${total} ${tr('إجابات صحيحة', 'correct')}</p>
      <p class="async-countdown${soon ? ' soon' : ''}">⏰ ${tr('تنتهي المهلة بعد:', 'Deadline in:')} <b>${escapeHtml(formatAsyncCountdown(match.expires_at))}</b></p>
      ${actionBtn}
      <button type="button" class="ghost-button" data-action="async-home">${tr('العودة للرئيسية', 'Back to Home')}</button>
    </div>`,
    'info',
  );
  ensureAsyncPresence();
  refreshAsyncPresenceDots();
  // 400 (v1.5.19): the full waiting screen used to render once and never
  // update — the opponent could join and play while it still said
  // «بانتظار الخصم». A Realtime subscription on the match row re-routes
  // through openAsyncMatchScreen the moment the row changes (join / play /
  // finish / cancel). The callback only fires while THIS waiting screen
  // is still the open modal — minimised, replaced or closed screens stop
  // the channel instead of hijacking the UI.
  if (supabaseClient && match && match.id) {
    try {
      const channel = supabaseClient.channel(`async-wait-${match.id}`)
        .on('postgres_changes', { event: 'UPDATE', schema: 'public', table: 'matches', filter: `id=eq.${match.id}` }, (payload) => {
          const row = payload.new || {};
          if (ui.modal.hidden || !document.querySelector('.async-waiting')) { stopAsyncWaitChannel(); return; }
          if (!asyncModalContext || !asyncModalContext.match || asyncModalContext.match.id !== match.id) { stopAsyncWaitChannel(); return; }
          stopAsyncWaitChannel();
          openAsyncMatchScreen(row, room);
        })
        .subscribe();
      asyncWaitChannel = channel;
    } catch (error) { /* Realtime unavailable — the screen stays static */ }
  }
}

async function openAsyncExpiredScreen(match, room, myResult) {
  const oppId = match.player1_id === supabaseUser.id ? match.player2_id : match.player1_id;
  const oppName = oppId ? await sbDisplayName(oppId) : tr('الخصم', 'Opponent');
  const iWon = Boolean(match.winner_id && supabaseUser && match.winner_id === supabaseUser.id);
  const oppWon = Boolean(match.winner_id && match.winner_id !== supabaseUser.id);
  if (iWon && myResult) await maybeCountAsyncMatchLocally(match, myResult, null, true);
  asyncModalContext = { match, room, myResult, oppResult: null, oppName };
  // 210 (v1.5.15): show my own score/answers when I played — the same
  // lines as the waiting screen — instead of hiding the result.
  const settings = room ? roomRaceSettings(room) : { count: 10, seconds: 15, totalSeconds: null };
  const total = settings.count;
  const scoreLine = myResult
    ? `<p>${tr('لعبْتَ جولتك:', 'You played your round:')} <b>${Number(myResult.score) || 0} ${tr('نقطة', 'pts')}</b> · ${Number(myResult.correct_answers) || 0}/${total} ${tr('إجابات صحيحة', 'correct')}</p>`
    : `<p>${tr('لم تلعب جولتك.', 'You did not play your round.')}</p>`;
  const body = iWon
    ? `<p>🏆 ${tr('فزتَ بالانسحاب — لم يلعب', 'Won by forfeit —')} <b>${escapeHtml(oppName)}</b> ${tr('جولته خلال 48 ساعة', 'did not play their round within 48 hours')}</p>`
    : oppWon
      ? `<p>😔 ${tr('انتهت المهلة — فاز', 'Deadline passed —')} <b>${escapeHtml(oppName)}</b> ${tr('بالانسحاب لأنك لم تلعب جولتك', 'won by forfeit because you did not play your round')}</p>`
      : `<p>⏳ ${tr('انتهت مهلة هذه المباراة دون أن يلعب أحد', 'This match expired without anyone playing')}</p>`;
  openModal(
    tr('⏳ انتهت المهلة', '⏳ Deadline Passed'),
    `<div class="async-waiting">${body}${scoreLine}<button type="button" class="ghost-button" data-action="async-home">${tr('العودة للرئيسية', 'Back to Home')}</button></div>`,
    'info',
  );
}

// 243 (v1.5.17): friend presence — one Realtime presence channel for
// the whole app lifetime, tracked only while signed in. Dots appear
// only on rows of people you already played against (your matches
// list + match details + waiting screen) — no location, no last-seen,
// no tracking of anyone else.
let asyncPresenceChannel = null;
let asyncPresenceIds = new Set();
function ensureAsyncPresence() {
  if (asyncPresenceChannel || !supabaseClient || !supabaseUser || supabaseUser.is_anonymous) return;
  try {
    const channel = supabaseClient.channel('sibaq-presence')
      .on('presence', { event: 'sync' }, () => {
        const state = channel.presenceState();
        const ids = new Set();
        Object.values(state || {}).forEach((presences) => {
          (presences || []).forEach((p) => { if (p && p.user_id) ids.add(p.user_id); });
        });
        asyncPresenceIds = ids;
        refreshAsyncPresenceDots();
      })
      .subscribe((status) => {
        if (status === 'SUBSCRIBED') { try { channel.track({ user_id: supabaseUser.id }); } catch (error) { /* ignore */ } }
      });
    asyncPresenceChannel = channel;
  } catch (error) { /* presence unavailable — dots stay hidden */ }
}
function refreshAsyncPresenceDots() {
  document.querySelectorAll('[data-presence-for]').forEach((el) => {
    el.hidden = !asyncPresenceIds.has(el.dataset.presenceFor);
  });
}

// 240 (v1.5.17): best-of-three series vs the same friend — local state
// above the async matches (series score + «next round» with the same
// opponent). First to 2 round wins takes the series. Local only: each
// device tracks its own series; the server rows stay the source of
// truth for the rounds themselves. (Loser-picks-next-topic is deferred:
// room settings have no category/topic dimension to pick from.)
const ASYNC_SERIES_KEY_PREFIX = 'sibaq-async-series-';
const ASYNC_SERIES_TARGET = 2;
function loadAsyncSeries(oppId) {
  if (!oppId) return null;
  try {
    const raw = JSON.parse(localStorage.getItem(ASYNC_SERIES_KEY_PREFIX + oppId) || 'null');
    if (!raw || typeof raw.wins !== 'number') return null;
    return raw;
  } catch (error) { return null; }
}
function saveAsyncSeries(oppId, rec) {
  if (!oppId) return;
  try { localStorage.setItem(ASYNC_SERIES_KEY_PREFIX + oppId, JSON.stringify(rec)); } catch (error) { /* no storage */ }
}
function clearAsyncSeries(oppId) {
  if (!oppId) return;
  try { localStorage.removeItem(ASYNC_SERIES_KEY_PREFIX + oppId); } catch (error) { /* ignore */ }
}
function asyncSeriesOpponentId(match) {
  if (!match || !supabaseUser) return null;
  if (match.player1_id === supabaseUser.id) return match.player2_id || null;
  return match.player1_id || null;
}
function recordAsyncSeriesResult(match, won, tied) {
  const oppId = asyncSeriesOpponentId(match);
  if (!oppId) return null;
  const rec = loadAsyncSeries(oppId) || { wins: 0, losses: 0, ties: 0, rounds: 0, lastMatchId: null };
  if (rec.lastMatchId === match.id) return rec; // already recorded
  rec.rounds += 1;
  if (tied) rec.ties += 1;
  else if (won) rec.wins += 1;
  else rec.losses += 1;
  rec.lastMatchId = match.id;
  rec.decided = rec.wins >= ASYNC_SERIES_TARGET || rec.losses >= ASYNC_SERIES_TARGET;
  saveAsyncSeries(oppId, rec);
  return rec;
}

// 241 (v1.5.17): ghost-challenge links — share your result as a link
// that opens the same questions against a ghost of your answers and
// per-question times. The payload rides in the URL (?ghost=…), so it
// works across devices with no server row; capped at 30 questions so
// the link stays shareable. The ghost replays deterministically:
// it answers question i at your recorded seconds with your recorded
// correctness (see startGhost/renderQuestion).
const GHOST_LINK_MAX_QUESTIONS = 30;
let ghostRace = null; // { answers: [{q, chosen, correct, seconds}], name, score }
function base64UrlEncode(str) {
  const bytes = new TextEncoder().encode(str);
  let bin = '';
  bytes.forEach((b) => { bin += String.fromCharCode(b); });
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
function base64UrlDecode(str) {
  const b64 = str.replace(/-/g, '+').replace(/_/g, '/');
  const bin = atob(b64 + '='.repeat((4 - (b64.length % 4)) % 4));
  const bytes = Uint8Array.from(bin, (c) => c.charCodeAt(0));
  return new TextDecoder().decode(bytes);
}
function buildGhostLink(match, room, myResult, oppName) {
  if (!match || !myResult) return null;
  const questions = asyncMatchQuestions(room, match);
  if (!questions.length || questions.length > GHOST_LINK_MAX_QUESTIONS) return null;
  const answers = Array.isArray(myResult.answers) ? myResult.answers : [];
  const answerAt = (i) => answers.find((x) => x && x.q === i) || null;
  const payload = {
    v: 1,
    q: questions.map((q) => q.id),
    a: questions.map((_, i) => { const a = answerAt(i); return a ? (a.chosen === undefined ? null : a.chosen) : null; }),
    c: questions.map((_, i) => Boolean(answerAt(i) && answerAt(i).correct)),
    s: questions.map((_, i) => { const a = answerAt(i); return a ? Math.max(0, Number(a.seconds) || 0) : 0; }),
    sc: Number(myResult.score) || 0,
    n: displayProfileName(),
    qs: room ? roomRaceSettings(room).seconds : 15,
  };
  const base = isNativeCapacitorApp() ? SHOWCASE_INVITE_URL : `${location.origin}${location.pathname}`;
  return `${base}?ghost=${base64UrlEncode(JSON.stringify(payload))}`;
}
function parseGhostLink(raw) {
  if (!raw || typeof raw !== 'string') return null;
  try {
    const payload = JSON.parse(base64UrlDecode(raw));
    if (!payload || payload.v !== 1 || !Array.isArray(payload.q) || !payload.q.length || payload.q.length > GHOST_LINK_MAX_QUESTIONS) return null;
    if (!Array.isArray(payload.c) || payload.c.length !== payload.q.length) return null;
    if (!Array.isArray(payload.s) || payload.s.length !== payload.q.length) return null;
    // N5 (v1.5.18, team reviewer): clamp the ghost's per-question seconds
    // to the allowed list — a doctored link used to grant any timer
    // (e.g. 3600s). Out-of-list values fall back to the default 15s.
    if (payload.qs !== undefined) payload.qs = ROOM_QUESTION_SECONDS.includes(Number(payload.qs)) ? Number(payload.qs) : 15;
    return payload;
  } catch (error) { return null; }
}
function startGhostRace(payload) {
  const byId = new Map(QUESTION_BANK.map((q) => [q.id, q]));
  const questions = [];
  for (const id of payload.q) {
    const q = byId.get(Number(id));
    if (!q) { showToast(tr('رابط الشبح يشير إلى أسئلة غير موجودة في هذا الإصدار', 'This ghost link points to questions missing in this version')); return; }
    questions.push(q);
  }
  const answers = payload.q.map((_, i) => ({ q: i, chosen: Array.isArray(payload.a) ? payload.a[i] : null, correct: Boolean(payload.c[i]), seconds: Math.max(0, Number(payload.s[i]) || 0) }));
  ghostRace = { answers, name: (payload.n || tr('صديق', 'Friend')), score: Number(payload.sc) || 0 };
  // N5 (v1.5.18): clamp again at use — parseGhostLink already clamps,
  // but a hand-built payload must never reach startRace unclamped.
  const ghostSeconds = ROOM_QUESTION_SECONDS.includes(Number(payload.qs)) ? Number(payload.qs) : 15;
  startRace(`${ghostRace.name} 👻`, 'ghost', questions, null, ghostSeconds);
}
function startGhost() {
  if (state.mode !== 'ghost' || !ghostRace) return;
  const rec = ghostRace.answers[state.index];
  // The ghost only «answers» when it was right — a wrong/timeout ghost
  // simply never responds on that question (like a player who gave up).
  if (!rec || !rec.correct) { state.botCorrect = false; return; }
  state.botCorrect = true;
  const delay = Math.min((state.questionSeconds || 15) * 1000, Math.max(500, (Number(rec.seconds) || 0) * 1000));
  state.botTimer = window.setTimeout(botRespond, delay);
}

async function openAsyncFinalScreen(match, room, myResult, oppResult) {
  const oppId = match.player1_id === supabaseUser.id ? match.player2_id : match.player1_id;
  const oppName = oppId ? await sbDisplayName(oppId) : tr('خصم', 'Opponent');
  const myName = displayProfileName();
  const settings = room ? roomRaceSettings(room) : { count: 10, seconds: 15, totalSeconds: null };
  const total = settings.count;
  const decision = asyncDecideWinner(myResult, oppResult);
  if (myResult && match.status === 'finished') await maybeCountAsyncMatchLocally(match, myResult, oppResult);
  asyncModalContext = { match, room, myResult, oppResult, oppName };
  // 240 (v1.5.17): best-of-three series line + next-round button.
  const seriesOppId = asyncSeriesOpponentId(match);
  const series = seriesOppId ? loadAsyncSeries(seriesOppId) : null;
  const seriesText = series && series.rounds > 0
    ? tr(`سلسلة أفضل-من-ثلاث ضد ${oppName}: أنت ${series.wins} – ${series.losses} ${oppName}`, `Best-of-three series vs ${oppName}: you ${series.wins} – ${series.losses} ${oppName}`)
    : null;
  const seriesBanner = series && series.decided
    ? (series.wins >= ASYNC_SERIES_TARGET ? tr('🏆 فزتَ بالسلسلة!', '🏆 You won the series!') : tr('😔 خسرتَ السلسلة هذه المرة', '😔 You lost the series this time'))
    : null;
  // 241 (v1.5.17): the ghost link is offered for short matches only.
  const ghostOk = Boolean(myResult) && asyncMatchQuestions(room, match).length <= GHOST_LINK_MAX_QUESTIONS;
  const title = decision.winner === 'me'
    ? tr('🏆 فزتَ!', '🏆 You Won!')
    : decision.winner === 'opponent' ? tr('😔 خسرتَ', '😔 You Lost') : tr('🤝 تعادل', '🤝 Draw');
  const avg = (r) => {
    if (!r) return '—';
    // المتوسط على الأسئلة المُجابة فعلاً (seconds > 0) لا على العدد الكلي،
    // حتى لا يقلّل الخروج المبكر المتوسط ظلماً.
    const answered = Array.isArray(r.answers) ? r.answers.filter((a) => a && Number(a.seconds) > 0).length : 0;
    const n = answered || (Number(r.correct_answers) || 0) + (Number(r.wrong_answers) || 0) || 1;
    return `${(Number(r.duration_seconds || 0) / n).toFixed(1)}${tr(' ث', 's')}`;
  };
  const myScore = myResult ? Number(myResult.score) || 0 : 0;
  const oppScore = oppResult ? Number(oppResult.score) || 0 : 0;
  const myCorrect = myResult ? Number(myResult.correct_answers) || 0 : 0;
  const oppCorrect = oppResult ? Number(oppResult.correct_answers) || 0 : 0;
  openModal(
    title,
    `<div class="async-final">
      <p class="async-final-score"><b>${escapeHtml(myName)}</b> ${myScore} — ${oppScore} <b>${escapeHtml(oppName)}</b></p>
      <p>✅ ${tr('إجابات صحيحة:', 'Correct:')} ${myCorrect}/${total} ${tr('مقابل', 'vs')} ${oppCorrect}/${total}</p>
      <p>⏱ ${tr('متوسط زمن الإجابة:', 'Avg answer time:')} ${avg(myResult)} ${tr('مقابل', 'vs')} ${avg(oppResult)}</p>
      <button type="button" class="primary-button" data-action="async-compare">📊 ${tr('مقارنة سؤالاً بسؤال', 'Question-by-Question Comparison')}</button>
      ${seriesText ? `<p class="async-series">🏅 ${escapeHtml(seriesText)}</p>` : ''}${seriesBanner ? `<p class="async-series-won">${escapeHtml(seriesBanner)}</p>` : ''}
      <button type="button" class="ghost-button" data-action="async-new-challenge">🔁 ${tr('تحدٍّ جديد ضد', 'New challenge vs')} ${escapeHtml(oppName)}</button>${ghostOk ? `<button type="button" class="ghost-button" data-action="async-ghost-link">👻 ${tr('تحدَّ نتيجتي', 'Challenge My Score')}</button>` : ''}${series && series.rounds > 0 && !series.decided ? `<button type="button" class="ghost-button" data-action="async-series-next">🔁 ${tr('الجولة التالية', 'Next Round')}</button>` : ''}${series && series.decided ? `<button type="button" class="ghost-button" data-action="async-series-reset">🆕 ${tr('سلسلة جديدة', 'New Series')}</button>` : ''}
      <button type="button" class="ghost-button" data-action="async-home">${tr('العودة للرئيسية', 'Back to Home')}</button>
    </div>`,
    'info',
  );
}

// شاشة «مقارنة سؤالاً بسؤال» (البند 75) — تُبنى هنا لأنها صغيرة: قراءة
// answers من صفي results وعرضهما. ممكنة لأن ترتيب الخيارات لا يُخلط عند
// العرض (renderQuestionContent يعرض question.options بترتيبها المخزن)،
// ففهرس chosen المختار مطابق بين اللاعبَين.
async function openAsyncCompareScreen() {
  const ctx = asyncModalContext;
  if (!ctx || !ctx.myResult || !ctx.oppResult || !ctx.room) return;
  // 216 (v1.5.14 fix round): the comparison must re-derive the SAME set
  // the race used — the pool of the MATCH language (rooms.question_lang),
  // not the local UI language and not the full bank for an EN match.
  // 217 (v1.5.15): prefer the stored question ids (validated, with
  // fallback to this same derivation) — see asyncMatchQuestions.
  const questions = asyncMatchQuestions(ctx.room, ctx.match);
  const myAnswers = Array.isArray(ctx.myResult.answers) ? ctx.myResult.answers : [];
  const oppAnswers = Array.isArray(ctx.oppResult.answers) ? ctx.oppResult.answers : [];
  const byQ = (arr, i) => arr.find((a) => a && a.q === i);
  const cell = (q, a) => {
    if (!a) return '<span class="async-cmp-none">—</span>';
    if (a.chosen === null || a.chosen === undefined) return `<span class="async-cmp-wrong">⏱ ${tr('انتهى الوقت', 'Time up')}</span>`;
    if (q.type === 'order' && Array.isArray(a.chosen)) {
      const pickedText = a.chosen.map((ci) => q.options[ci]).join(' ← ');
      return a.correct ? `<span class="async-cmp-right">✓ ${escapeHtml(pickedText)}</span>` : `<span class="async-cmp-wrong">✗ ${escapeHtml(pickedText)}</span>`;
    }
    const txt = q.options[a.chosen];
    const safe = txt === null || txt === undefined ? '' : txt;
    return a.correct ? `<span class="async-cmp-right">✓ ${escapeHtml(safe)}</span>` : `<span class="async-cmp-wrong">✗ ${escapeHtml(safe)}</span>`;
  };
  const rows = questions.map((q, i) => {
    const mine = byQ(myAnswers, i);
    const theirs = byQ(oppAnswers, i);
    const correctText = q.type === 'order' && Array.isArray(q.correctOrder)
      ? q.correctOrder.map((ci) => q.options[ci]).join(' ← ')
      : q.options[q.correct];
    return `<div class="async-cmp-row"><p class="async-cmp-q"><b>${i + 1}.</b> ${escapeHtml(q.question)}</p><p class="async-cmp-a">${tr('أنت:', 'You:')} ${cell(q, mine)} · ${escapeHtml(ctx.oppName)}: ${cell(q, theirs)}</p><p class="async-cmp-correct">${tr('الصحيحة:', 'Correct:')} ${escapeHtml(correctText || '')}</p></div>`;
  }).join('');
  // 244 (v1.5.17): rematch on what I missed — the ids of the questions
  // I got wrong, replayed against the same opponent.
  const myWrongIds = questions.map((q, i) => ({ id: q.id, a: byQ(myAnswers, i) })).filter((x) => x.a && !x.a.correct).map((x) => x.id);
  ctx.wrongQuestionIds = myWrongIds;
  const wrongBtn = myWrongIds.length
    ? `<button type="button" class="primary-button" data-action="async-rematch-wrong">🔁 ${tr(`تحدٍّ جديد بما أخطأت فيه (${myWrongIds.length})`, `New challenge on what you missed (${myWrongIds.length})`)}</button>`
    : '';
  openModal(
    tr('📊 مقارنة سؤالاً بسؤال', '📊 Question-by-Question Comparison'),
    `<div class="async-compare">${rows}</div>${wrongBtn}`,
    'info',
  );
}

// 208 (v1.5.14): match-details screen for a match awaiting the player.
// Shows opponent, settings, deadline and status — and nothing else the
// player has not earned yet (the opponent's score stays hidden until the
// player plays). One explicit «العب جولتك» button starts the round.
async function openAsyncMatchDetailsScreen(match, room) {
  const oppId = match.player1_id === supabaseUser.id ? match.player2_id : match.player1_id;
  const oppName = oppId ? await sbDisplayName(oppId) : tr('لم ينضم أحد بعد', 'No one joined yet');
  const settings = room ? roomRaceSettings(room) : { count: 10, seconds: 15, totalSeconds: null };
  const hostPlayed = Number(match.current_question_index || 0) >= 1;
  asyncModalContext = { match, room, myResult: null, oppResult: null, oppName };
  openModal(
    tr('⏳ تفاصيل المباراة', '⏳ Match Details'),
    `<div class="async-waiting">
      <p>${tr('مباراة غير متزامنة ضد', 'Async match vs')} <b>${escapeHtml(oppName)}</b>${oppId ? ` <span class="async-presence" data-presence-for="${oppId}" hidden>🟢 ${tr('متصل', 'Online')}</span>` : ''}</p>
      <p>${tr('الإعدادات:', 'Settings:')} <b>${roomSettingsLine(settings)}</b></p>
      <p class="async-countdown">⏰ ${tr('تنتهي المهلة بعد:', 'Deadline in:')} <b>${escapeHtml(formatAsyncCountdown(match.expires_at))}</b></p>
      <p>${hostPlayed ? tr('✅ لعب المنشئ جولته — دورك الآن.', '✅ The host played their round — your turn now.') : tr('المنشئ لم يلعب جولته بعد — يمكنك أن تلعب قبله.', 'The host has not played yet — you can play first.')}</p>
      <p>${tr('لا تظهر نتيجة الخصم قبل أن تلعب جولتك.', 'Your opponent’s score stays hidden until you play your round.')}</p>
      <button type="button" class="primary-button" data-action="async-play-round">🎮 ${tr('العب جولتك', 'Play Your Round')}</button>
      <button type="button" class="ghost-button" data-action="async-home">${tr('العودة للرئيسية', 'Back to Home')}</button>
    </div>`,
    'info',
  );
  ensureAsyncPresence();
  refreshAsyncPresenceDots();
}

// موجّه واحد: يقرأ الحالة الحالية ويعرض الشاشة المناسبة — دون قراءة نتيجة
// الخصم قبل اللعب (يقرأ صف الخصم فقط بعد انتهاء المباراة أو بعد إرسالي).
// 438 (v1.5.19): join a group challenge — find-or-create MY match row
// for the room (player1 = self, player2 = null). The room cap is a soft
// cap: two simultaneous joiners can both pass the count check, so the
// board may show one player over the cap; the cap is enforced at join
// time, not atomically.
async function sbJoinAsyncGroupMatch(room) {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { ok: false, reason: tr('سجّل الدخول بـ Google أولاً', 'Sign in with Google first') };
  if (room.created_at && Date.now() - new Date(room.created_at).getTime() > ASYNC_MATCH_EXPIRY_MS) return { ok: false, reason: asyncExpiredMessage() };
  const { data: mine, error: mineError } = await client.from('matches').select('*').eq('room_id', room.id).eq('match_type', 'async').eq('player1_id', supabaseUser.id).order('created_at', { ascending: false }).limit(1).maybeSingle();
  if (mineError) return { ok: false, reason: friendlyDbError(mineError, 'join-group') };
  if (mine) return { ok: true, match: mine, alreadyJoined: true };
  const { data: rows, error: rowsError } = await client.from('matches').select('player1_id').eq('room_id', room.id).eq('match_type', 'async');
  if (rowsError) return { ok: false, reason: friendlyDbError(rowsError, 'join-group') };
  const players = new Set((rows || []).map((r) => r.player1_id));
  if (players.size >= (Number(room.max_players) || 2)) return { ok: false, reason: tr('اكتمل هذا التحدي الجماعي — لا مقاعد متبقية', 'This group challenge is full — no seats left') };
  const created = await sbCreateAsyncMatch(room);
  if (!created.ok) return created;
  return { ok: true, match: created.match };
}

async function joinAsyncGroupRoom(room) {
  const joined = await sbJoinAsyncGroupMatch(room);
  if (!joined.ok) { openModal(tr('🚪 تعذّر الانضمام', '🚪 Join Failed'), `<p>${escapeHtml(joined.reason || '')}</p>`, 'info'); return; }
  openAsyncGroupScreen(joined.match, room);
}

// 438 (v1.5.19): the ranking board of a group challenge — all match rows
// of the room with their results rows, sorted by score desc, then correct
// desc, then fastest round. Unplayed players sort last. Names come from
// sbDisplayName (441 cache), so a board of 8 costs one profiles read per
// player at most.
async function sbFetchAsyncGroupBoard(room) {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { ok: false, reason: tr('سجّل الدخول بـ Google أولاً', 'Sign in with Google first') };
  const { data: matches, error } = await client.from('matches').select('id,player1_id,player2_id,status,expires_at,created_at').eq('room_id', room.id).eq('match_type', 'async');
  if (error) return { ok: false, reason: friendlyDbError(error, 'fetch-group-board') };
  const rows = matches || [];
  if (!rows.length) return { ok: true, entries: [], matchCount: 0 };
  const { data: results, error: resError } = await client.from('results').select('*').in('match_id', rows.map((m) => m.id));
  if (resError) return { ok: false, reason: friendlyDbError(resError, 'fetch-group-board') };
  const byMatch = {};
  (results || []).forEach((r) => { byMatch[r.match_id] = r; });
  const entries = [];
  for (const m of rows) {
    const r = byMatch[m.id];
    entries.push({
      playerId: m.player1_id,
      name: await sbDisplayName(m.player1_id),
      played: Boolean(r),
      score: r ? Number(r.score) || 0 : 0,
      correct: r ? Number(r.correct_answers) || 0 : 0,
      duration: r ? Number(r.duration_seconds) || 0 : 0,
      matchId: m.id,
    });
  }
  entries.sort((a, b) => {
    if (a.played !== b.played) return a.played ? -1 : 1;
    if (a.score !== b.score) return b.score - a.score;
    if (a.correct !== b.correct) return b.correct - a.correct;
    return a.duration - b.duration;
  });
  return { ok: true, entries, matchCount: rows.length };
}

// 438 (v1.5.19): the group challenge screen — my round status, the
// ranking board, the deadline. The play button reuses the existing
// 'async-play-round' action via asyncModalContext (player1 is me in a
// group row, so the isHost flag is right). Refresh re-opens through
// 'open-async-match', which re-fetches the board.
async function openAsyncGroupScreen(match, room, myResultOpt) {
  stopAsyncWaitChannel();
  // 438: the router already fetched my result (and checked the fetch) —
  // reuse it instead of fetching the same row twice.
  const mine = myResultOpt !== undefined ? { ok: true, result: myResultOpt } : await sbFetchAsyncResult(match.id, supabaseUser.id);
  if (!mine.ok) { showToast(tr('تعذّر تحميل نتيجتك — تحقق من الاتصال وحاول مجدداً', 'Could not load your result — check your connection and try again')); return; }
  const myResult = mine.result;
  const board = await sbFetchAsyncGroupBoard(room);
  const settings = room ? roomRaceSettings(room) : { count: 10, seconds: 15, totalSeconds: null };
  const expired = isAsyncMatchExpired(match);
  asyncModalContext = { match, room, myResult, oppResult: null, oppName: tr('تحدٍّ جماعي', 'Group challenge') };
  const myLine = myResult
    ? `<p>✅ ${tr('لعبت جولتك:', 'You played your round:')} <b>${myResult.score} ${tr('نقطة', 'pts')}</b> · ${myResult.correct_answers}/${settings.count} ${tr('إجابات صحيحة', 'correct')}</p>`
    : (expired ? `<p>⏰ ${tr('انتهت مهلة التحدي', 'The challenge deadline has passed')}</p>` : `<button type="button" class="primary-button" data-action="async-play-round">🎮 ${tr('العب جولتك', 'Play Your Round')}</button>`);
  const boardHtml = board.ok && board.entries.length
    ? board.entries.map((e, i) => {
        const medal = i === 0 ? '🥇' : i === 1 ? '🥈' : i === 2 ? '🥉' : `${i + 1}.`;
        const me = e.playerId === supabaseUser.id ? ` · ${tr('أنت', 'You')}` : '';
        const line = e.played
          ? `<b>${escapeHtml(e.name)}</b>${me} — <b>${e.score} ${tr('نقطة', 'pts')}</b> · ${e.correct}/${settings.count} ${tr('إجابات صحيحة', 'correct')}`
          : `<b>${escapeHtml(e.name)}</b>${me} — ${tr('لم يلعب بعد', 'Has not played yet')}`;
        return `<div class="source-item"><strong>${medal}</strong><span>${line}</span></div>`;
      }).join('')
    : `<div class="empty-state">${tr('تعذّر تحميل لوحة الترتيب — تحقق من الاتصال', 'Could not load the leaderboard — check your connection')}</div>`;
  openModal(
    tr('👥 تحدٍّ جماعي', '👥 Group Challenge'),
    `<div class="async-details">
      <p>🔑 ${tr('رمز التحدي:', 'Challenge code:')} <b>${escapeHtml(room.code || '')}</b> · ${tr('الإعدادات:', 'Settings:')} <b>${roomSettingsLine(settings)}</b></p>
      <p>⏳ ${tr('المهلة:', 'Deadline:')} ${formatAsyncCountdown(match.expires_at)}</p>
      ${myLine}
      <div class="source-list">${boardHtml}</div>
      <button type="button" class="ghost-button" data-action="open-async-match" data-match-id="${match.id}">🔄 ${tr('تحديث اللوحة', 'Refresh Board')}</button>
      <button type="button" class="ghost-button" data-action="async-home">${tr('العودة للرئيسية', 'Back to Home')}</button>
    </div>`,
    'info',
  );
}

async function openAsyncMatchScreen(match, room) {
  // 400 (v1.5.19): the router re-enters on every match change — stop the
  // waiting screen's channel first, so it is never duplicated.
  stopAsyncWaitChannel();
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return;
  let roomRow = room;
  if (!roomRow) {
    const { data } = await client.from('rooms').select('*').eq('id', match.room_id).maybeSingle();
    roomRow = data || null;
  }
  const mine = await sbFetchAsyncResult(match.id, supabaseUser.id);
  // N23 (v1.5.19): my own result fetch failing used to be treated as
  // absence (myResult = null) — the finished branch then opened the final
  // screen showing me as 0. Treat it exactly like the opponent-fetch
  // failure (R2 pattern): honest toast + stop.
  if (!mine.ok) {
    showToast(tr('تعذّر تحميل نتيجتك — تحقق من الاتصال وحاول مجدداً', 'Could not load your result — check your connection and try again'));
    return;
  }
  const myResult = mine.result;
  // 438 (v1.5.19): a group room has its own screen (ranking board + my
  // round) — before the 2-player status branches below: an expired group
  // match still shows its final board, and a group match is never
  // 'finished' by the 2-player finaliser.
  if (isGroupAsyncRoom(roomRow)) { openAsyncGroupScreen(match, roomRow, myResult); return; }
  const status = asyncMatchStatusForMe(match, myResult, null, supabaseUser.id);
  // 211 (v1.5.15): a cancelled challenge has no screen — say so and stop
  // (rows hide it, and joining refuses it explicitly; this is the guard
  // for stale links/objects that still reach the router).
  if (status === 'cancelled') { showToast(tr('أُلغي هذا التحدي من قبل منشئه', 'This challenge was cancelled by its creator')); return; }
  if (status === 'expired') { openAsyncExpiredScreen(match, roomRow, myResult); return; }
  if (status === 'finished') {
    const otherId = match.player1_id === supabaseUser.id ? match.player2_id : match.player1_id;
    let oppResult = null;
    let oppFetchFailed = false;
    if (otherId) {
      const o = await sbFetchAsyncResult(match.id, otherId);
      if (o.ok) oppResult = o.result;
      else oppFetchFailed = true;
    }
    // Fix round (R2, F1): a failed opponent-result fetch is not a
    // zero — never open the final screen with oppResult null (it would
    // score the opponent as 0 and count a local win). Say so and stop;
    // reopening the match retries the fetch.
    if (oppFetchFailed) {
      showToast(tr('تعذّر تحميل نتيجة الخصم — تحقق من الاتصال وحاول مجدداً', 'Could not load the opponent’s result — check your connection and try again'));
      return;
    }
    openAsyncFinalScreen(match, roomRow, myResult, oppResult);
    return;
  }
  if (!myResult) {
    // 208 (v1.5.14): never auto-start — show the match details first; the
    // player starts the round explicitly from there («العب جولتك»).
    openAsyncMatchDetailsScreen(match, roomRow);
    return;
  }
  // لعبتُ والطرف الآخر لم يكمل بعد: إن اكتمل الطرفان دون حسم (عطل سابق)
  // حسمها الآن، وإلا شاشة الانتظار.
  const fin = await sbFinalizeAsyncMatchIfComplete(match, myResult, roomRow);
  if (fin.finalized) { openAsyncFinalScreen(fin.finalized, roomRow, myResult, fin.oppResult); return; }
  openAsyncWaitingScreen(match, roomRow, myResult);
}

// --- إنشاء/انضمام وقائمة «مبارياتي» ---
async function openAsyncChoiceStep() {
  const choice = await openConfirm(
    tr('🚪 تحدَّ صديقاً على وقتك', '🚪 Challenge a Friend on Your Time'),
    tr('<p>أنشئ تحدياً غير متزامن برمز ورابط دعوة، أو انضم إلى تحدٍّ برمز. كل منكما يلعب جولته على وقته خلال 48 ساعة.</p>', '<p>Create an async challenge with a code & invite link, or join one with a code. Each of you plays your round on your own time within 48 hours.</p>'),
    tr('إنشاء تحدٍّ', 'Create Challenge'),
    tr('الانضمام برمز', 'Join with Code'),
  );
  return choice === true ? 'create' : choice === 'secondary' ? 'join' : null;
}

async function openAsyncSettingsStep() {
  pendingRoomSettings = { ...DEFAULT_ROOM_SETTINGS, totalSeconds: null };
  const go = await openConfirm(
    tr('⚙️ إعدادات المباراة', '⚙️ Match Settings'),
    roomSettingsPickerHtml({ hideTotal: true, showPlayers: true }),
    tr('إنشاء التحدي', 'Create Challenge'),
    tr('إلغاء', 'Cancel'),
  );
  return go === true ? { ...pendingRoomSettings, totalSeconds: null } : null;
}

async function openAsync() {
  if (!isAppOnline()) {
    showOfflineRequiredMessage();
    return;
  }
  const choice = await openAsyncChoiceStep();
  if (!choice) return;
  if (choice === 'join') { await openAsyncJoinStep(); return; }
  const settings = await openAsyncSettingsStep();
  if (!settings) return;
  pendingRoomSettings = { ...settings };
  const signedIn = await ensureSupabaseSignedIn('async');
  if (!signedIn) { showToast(tr('سجّل الدخول بـ Google أولاً للمباريات غير المتزامنة', 'Sign in with Google first for async matches')); return; }
  const created = await sbCreateRoom('async', pendingRoomSettings);
  if (!created.ok) { openModal(tr('🚪 تعذّر إنشاء التحدي', '🚪 Challenge Creation Failed'), `<p>${escapeHtml(created.reason || '')}</p>`, 'info'); return; }
  const matchRes = await sbCreateAsyncMatch(created.room);
  // 236 (v1.5.17): the room was created but the match failed — close
  // the room at once instead of leaving an orphan 'waiting' room.
  if (!matchRes.ok) { await sbCloseRoom(created.room); openModal(tr('🚪 تعذّر إنشاء التحدي', '🚪 Challenge Creation Failed'), `<p>${escapeHtml(matchRes.reason || '')}</p>`, 'info'); return; }
  const code = created.room.code;
  const link = buildRoomInviteLink(code);
  try { await navigator.clipboard.writeText(link); } catch (error) { /* clipboard unavailable */ }
  // 438 (v1.5.19): a group challenge says so in the created confirm.
  const groupLineAr = isGroupAsyncRoom(created.room)
    ? `<p>👥 تحدٍّ جماعي — يلعب كل لاعب جولته على وقته خلال 48 ساعة، وتظهر لوحة الترتيب في «مبارياتي».</p><p>أُرسل الرابط إلى أصدقائك، ويمكنك أن تلعب جولتك الآن دون انتظارهم.</p>`
    : `<p>⏳ المهلة: 48 ساعة من الآن — يلعب كل منكما جولته على وقته.</p><p>أُرسل الرابط إلى صديقك، ويمكنك أن تلعب جولتك الآن دون انتظاره.</p>`;
  const groupLineEn = isGroupAsyncRoom(created.room)
    ? `<p>👥 Group challenge — each player plays their round on their own time within 48 hours; the leaderboard shows in “My Matches”.</p><p>Share the link with your friends — you can play your round now without waiting for them.</p>`
    : `<p>⏳ Deadline: 48 hours from now — each of you plays your round on your own time.</p><p>Share the link with your friend — you can play your round now without waiting for them.</p>`;
  const play = await openConfirm(
    tr('✅ تم إنشاء التحدي', '✅ Challenge Created'),
    tr(`<p>رمز التحدي: <b>${code}</b></p><p>الإعدادات: <b>${roomSettingsLine(roomRaceSettings(created.room))}</b></p>${groupLineAr}<p>رابط الدعوة: <b>${link}</b></p>`, `<p>Challenge Code: <b>${code}</b></p><p>Settings: <b>${roomSettingsLine(roomRaceSettings(created.room))}</b></p>${groupLineEn}<p>Invite Link: <b>${link}</b></p>`),
    tr('🎮 العب جولتك الآن', '🎮 Play Your Round Now'),
    tr('نسخ الرابط مجدداً', 'Copy Link Again'),
  );
  if (play === true) startAsyncRace(created.room, matchRes.match, tr('صديق', 'Friend'), true);
  else if (play === 'secondary') {
    try { await navigator.clipboard.writeText(link); showToast(tr('تم نسخ رابط الدعوة', 'Invite link copied')); } catch (error) { /* clipboard unavailable */ }
  }
}

// 209 (v1.5.15): true rematch — a finished match's «new challenge vs X»
// button now creates a NEW challenge with the SAME settings (count,
// seconds, language) and a fresh code/link, instead of dropping the
// player at the choose/setup steps with no opponent context. The link is
// copied automatically, exactly like openAsync(); reaching X still needs
// the player to share it (no in-app messaging — item 228 is parked).
async function startRematch(ctx, opts) {
  const room = ctx && ctx.room ? ctx.room : null;
  const oppName = (ctx && ctx.oppName) || tr('صديق', 'Friend');
  if (!room) { openAsync(); return; }
  if (!isAppOnline()) { showOfflineRequiredMessage(); return; }
  const signedIn = await ensureSupabaseSignedIn('async-rematch');
  if (!signedIn) { showToast(tr('سجّل الدخول بـ Google أولاً للمباريات غير المتزامنة', 'Sign in with Google first for async matches')); return; }
  const baseSettings = roomRaceSettings(room);
  // 244 (v1.5.17): a rematch on missed questions replays exactly those
  // questions (forced ids) with the count set to their number.
  const forcedIds = (opts && Array.isArray(opts.questionIds) && opts.questionIds.length) ? opts.questionIds : null;
  const settings = forcedIds ? { ...baseSettings, count: forcedIds.length } : baseSettings;
  const created = await sbCreateRoom('async', settings, settings.lang);
  if (!created.ok) { openModal(tr('🚪 تعذّر إنشاء التحدي', '🚪 Challenge Creation Failed'), `<p>${escapeHtml(created.reason || '')}</p>`, 'info'); return; }
  const matchRes = await sbCreateAsyncMatch(created.room, forcedIds);
  // 236 (v1.5.17): the room was created but the match failed — close
  // the room at once instead of leaving an orphan 'waiting' room.
  if (!matchRes.ok) { await sbCloseRoom(created.room); openModal(tr('🚪 تعذّر إنشاء التحدي', '🚪 Challenge Creation Failed'), `<p>${escapeHtml(matchRes.reason || '')}</p>`, 'info'); return; }
  const code = created.room.code;
  const link = buildRoomInviteLink(code);
  try { await navigator.clipboard.writeText(link); } catch (error) { /* clipboard unavailable */ }
  const play = await openConfirm(
    tr('✅ تحدٍّ جديد جاهز', '✅ New Challenge Ready'),
    tr(`<p>تحدٍّ جديد ضد <b>${escapeHtml(oppName)}</b> جاهز — الرابط منسوخ، أرسله إليه.</p><p>رمز التحدي: <b>${code}</b></p><p>الإعدادات: <b>${roomSettingsLine(roomRaceSettings(created.room))}</b></p><p>⏳ المهلة: 48 ساعة من الآن — يلعب كل منكما جولته على وقته.</p><p>رابط الدعوة: <b>${link}</b></p>`, `<p>A new challenge vs <b>${escapeHtml(oppName)}</b> is ready — the link is copied, send it to them.</p><p>Challenge Code: <b>${code}</b></p><p>Settings: <b>${roomSettingsLine(roomRaceSettings(created.room))}</b></p><p>⏳ Deadline: 48 hours from now — each of you plays your round on your own time.</p><p>Invite Link: <b>${link}</b></p>`),
    tr('🎮 العب جولتك الآن', '🎮 Play Your Round Now'),
    tr('نسخ الرابط مجدداً', 'Copy Link Again'),
  );
  if (play === true) startAsyncRace(created.room, matchRes.match, oppName, true);
  else if (play === 'secondary') {
    try { await navigator.clipboard.writeText(link); showToast(tr('تم نسخ رابط الدعوة', 'Invite link copied')); } catch (error) { /* clipboard unavailable */ }
  }
}

async function openAsyncJoinStep() {
  const rawCode = await openPrompt(
    tr('🚪 الانضمام إلى تحدٍّ', '🚪 Join a Challenge'),
    tr('أدخل رمز التحدي (6 أحرف):', 'Enter the 6-character challenge code:'),
    '',
    'ABC123',
    tr('انضمام', 'Join'),
  );
  const code = (rawCode || '').trim().toUpperCase();
  if (code) joinAsyncByCode(code);
}

async function joinAsyncByCode(code) {
  code = (code || '').trim().toUpperCase();
  if (!code) return;
  if (!isAppOnline()) {
    showOfflineRequiredMessage();
    return;
  }
  const signedIn = await ensureSupabaseSignedIn(`join:${code}`);
  if (!signedIn) { showToast(tr('سجّل الدخول بـ Google أولاً للانضمام إلى تحدٍّ', 'Sign in with Google first to join a challenge')); return; }
  const res = await sbJoinRoom(code);
  if (!res.ok) { openModal(tr('🚪 تعذّر الانضمام', '🚪 Join Failed'), `<p>${escapeHtml(res.reason || '')}</p>`, 'info'); return; }
  if (res.room.mode !== 'async') {
    // رمز غرفة حية أُدخل في حوار التحدي — يُحوَّل إلى المسار الحي الحالي دون تغيير.
    joinRoomByCode(code);
    return;
  }
  await joinAsyncRoom(res.room);
}

async function joinAsyncRoom(room) {
  // 438 (v1.5.19): a group room joins with the player's own match row.
  if (isGroupAsyncRoom(room)) { await joinAsyncGroupRoom(room); return; }
  const joined = await sbJoinAsyncMatch(room);
  if (!joined.ok) { openModal(tr('🚪 تعذّر الانضمام', '🚪 Join Failed'), `<p>${escapeHtml(joined.reason || '')}</p>`, 'info'); return; }
  const match = joined.match;
  // 206 (v1.5.14): the match may have expired between the join and this
  // screen — route to the expired screen instead of offering a round.
  if (isAsyncMatchExpired(match) || match.status !== 'playing') { openAsyncMatchScreen(match, room); return; }
  const settings = roomRaceSettings(room);
  const hostName = await sbDisplayName(room.host_id);
  // هل لعب المنشئ جولته؟ من عدّاد المرسلين — دون قراءة نتيجته (§6.3).
  const hostPlayed = Number(match.current_question_index || 0) >= 1;
  const mine = await sbFetchAsyncResult(match.id, supabaseUser.id);
  const myResult = mine.ok ? mine.result : null;
  if (myResult) { openAsyncMatchScreen(match, room); return; }
  const play = await openConfirm(
    tr(`📩 تحدٍّ من ${hostName}`, `📩 Challenge from ${hostName}`),
    tr(
      `<p><b>${escapeHtml(hostName)}</b> ${tr('تحدّاك في مباراة غير متزامنة.', 'challenged you to an async match.')}</p><p>${tr('الإعدادات:', 'Settings:')} <b>${roomSettingsLine(settings)}</b></p><p>⏰ ${tr('تنتهي المهلة بعد:', 'Deadline in:')} <b>${escapeHtml(formatAsyncCountdown(match.expires_at))}</b></p><p>${hostPlayed ? '✅ لعب المنشئ جولته — دورك الآن.' : 'المنشئ لم يلعب جولته بعد — يمكنك أن تلعب قبله.'}</p><p>${tr('لا تظهر نتيجة الخصم قبل أن تلعب جولتك.', 'Your opponent’s score stays hidden until you play your round.')}</p>`,
      `<p><b>${escapeHtml(hostName)}</b> challenged you to an async match.</p><p>Settings: <b>${roomSettingsLine(settings)}</b></p><p>⏰ Deadline in: <b>${escapeHtml(formatAsyncCountdown(match.expires_at))}</b></p><p>${hostPlayed ? '✅ The host played their round — your turn now.' : 'The host has not played yet — you can play first.'}</p><p>Your opponent’s score stays hidden until you play your round.</p>`,
    ),
    tr('🎮 العب جولتك الآن', '🎮 Play Your Round Now'),
    tr('لاحقاً', 'Later'),
  );
  if (play === true) startAsyncRace(room, match, hostName, false);
}

async function asyncMatchRowHtml(entry) {
  const { match, room, myResult } = entry;
  const meId = supabaseUser.id;
  const isPlayer1 = match.player1_id === meId;
  const oppId = isPlayer1 ? match.player2_id : match.player1_id;
  const oppName = oppId ? await sbDisplayName(oppId) : tr('لم ينضم أحد بعد', 'No one joined yet');
  const status = asyncMatchStatusForMe(match, myResult, null, meId);
  const badge = status === 'awaiting-you'
    ? `<span class="async-badge async-badge-your-turn">🔴 ${tr('دورك', 'Your turn')}</span>`
    : status === 'awaiting-opponent'
      ? `<span class="async-badge async-badge-waiting">${tr('بانتظار الخصم', 'Waiting for opponent')}</span>`
      : status === 'created'
        ? `<span class="async-badge async-badge-created">${tr('أُنشئت — بانتظار انضمام', 'Created — awaiting join')}</span>`
        : status === 'played-awaiting-join'
          ? `<span class="async-badge async-badge-created">${tr('لعبتَ — بانتظار انضمام', 'You played — awaiting join')}</span>`
          : status === 'finished'
          ? `<span class="async-badge async-badge-finished">${match.winner_id === meId ? tr('🏆 فزتَ', '🏆 You won') : match.winner_id ? tr('😔 خسرتَ', '😔 You lost') : tr('🤝 تعادل', '🤝 Draw')}</span>`
          : `<span class="async-badge async-badge-expired">${match.winner_id === meId ? tr('🏆 فوز بالانسحاب', '🏆 Forfeit win') : match.winner_id ? tr('انتهت — فاز الخصم بالانسحاب', 'Expired — opponent won by forfeit') : tr('⏳ انتهت المهلة', '⏳ Expired')}</span>`;
  const settings = room ? roomRaceSettings(room) : { count: 10, seconds: 15, totalSeconds: null };
  const remain = match.status === 'playing' && match.expires_at
    ? `<span class="async-remain">⏰ ${escapeHtml(formatAsyncCountdown(match.expires_at))}</span>` : '';
  const code = room ? room.code : '';
  let actionBtn = '';
  if (status === 'awaiting-you' || status === 'created') {
    actionBtn = `<button type="button" class="primary-button" data-action="play-async-match" data-match-id="${match.id}">🎮 ${tr('العب جولتك', 'Play Your Round')}</button>`;
  } else if (status === 'awaiting-opponent' || status === 'played-awaiting-join' || status === 'finished' || status === 'expired') {
    actionBtn = `<button type="button" class="ghost-button" data-action="open-async-match" data-match-id="${match.id}">${tr('عرض', 'View')}</button>`;
  }
  const copyBtn = status === 'created' || status === 'played-awaiting-join'
    ? `<button type="button" class="ghost-button" data-action="async-copy-link" data-room-code="${code}">📋 ${tr('نسخ الرابط', 'Copy Link')}</button>` : '';
  // 211 (v1.5.15): the creator may cancel while nobody joined yet
  // (player2_id empty — status 'created' or 'played-awaiting-join').
  // The UPDATE itself enforces player1_id + empty seat + status='playing'.
  const cancelBtn = status === 'created' || status === 'played-awaiting-join'
    ? `<button type="button" class="ghost-button" data-action="async-cancel-match" data-match-id="${match.id}" data-from="list">🗑 ${tr('إلغاء التحدي', 'Cancel Challenge')}</button>` : '';
  const presenceDot = oppId ? ` <span class="async-presence" data-presence-for="${oppId}" hidden>🟢 ${tr('متصل', 'Online')}</span>` : '';
  return `<div class="async-match-row"><div class="async-match-info"><strong>${escapeHtml(oppName)}</strong>${presenceDot} ${badge}<span class="async-match-meta">${roomSettingsLine(settings)}${code ? ` · ${code}` : ''}</span>${remain}</div><div class="async-match-actions">${actionBtn}${copyBtn}${cancelBtn}</div></div>`;
}

// 398 (v1.5.19): «مبارياتي» pagination state — how many rows are loaded
// and whether the server has more pages. Reset on every fresh open.
let asyncListState = { offset: 0, hasMore: false, loading: false };

// 398 (v1.5.19): append one more page of «مبارياتي» rows to the open
// modal — active rows to the main list, finished rows into the finished
// <details> section (creating it if this page is the first with any).
async function appendAsyncListEntries(entries) {
  const modal = ui.modal;
  if (!modal || modal.hidden) return;
  const list = modal.querySelector('.async-list');
  if (!list) return;
  const withStatus = entries.map((e) => ({ entry: e, status: asyncMatchStatusForMe(e.match, e.myResult, null, supabaseUser.id) }));
  const visible = withStatus.filter((x) => x.status !== 'cancelled');
  const activeList = visible.filter((x) => x.status !== 'finished' && x.status !== 'expired');
  const doneAll = visible.filter((x) => x.status === 'finished' || x.status === 'expired');
  const moreBtn = modal.querySelector('[data-action="async-list-more"]');
  for (const x of activeList) {
    const row = await asyncMatchRowHtml(x.entry);
    const tmp = document.createElement('div');
    tmp.innerHTML = row;
    const node = tmp.firstElementChild;
    if (node) list.insertBefore(node, moreBtn || null);
  }
  if (doneAll.length) {
    let doneSection = modal.querySelector('.async-done');
    if (!doneSection) {
      const details = document.createElement('details');
      details.className = 'async-done';
      details.innerHTML = `<summary class="async-list-heading">${tr('آخر المباريات المنتهية', 'Recent finished matches')}</summary><div class="async-list"></div>`;
      list.insertBefore(details, moreBtn || null);
      doneSection = details;
    }
    const doneList = doneSection.querySelector('.async-list');
    for (const x of doneAll) {
      const row = await asyncMatchRowHtml(x.entry);
      const tmp = document.createElement('div');
      tmp.innerHTML = row;
      const node = tmp.firstElementChild;
      if (node && doneList) doneList.appendChild(node);
    }
    const summary = doneSection.querySelector('summary');
    if (summary) {
      const count = doneSection.querySelectorAll('.async-match-row').length;
      summary.textContent = `${tr('آخر المباريات المنتهية', 'Recent finished matches')} (${count})`;
    }
  }
}

async function openAsyncMatches() {
  if (!isAppOnline()) {
    showOfflineRequiredMessage();
    return;
  }
  const client = await getSupabaseClient();
  if (!client) {
    showOfflineRequiredMessage();
    return;
  }
  if (!supabaseUser || supabaseUser.is_anonymous) {
    const signedIn = await ensureSupabaseSignedIn('async-list');
    if (!signedIn) return;
  }
  openModal(
    tr('⏳ مبارياتي', '⏳ My Matches'),
    `<div class="modal-loading"><span class="modal-spinner" aria-hidden="true"></span><p>${tr('جارٍ تحميل مبارياتك…', 'Loading your matches…')}</p></div>`,
    'info',
  );
  const res = await sbFetchMyAsyncMatches();
  if (!res.ok) { openModal(tr('⏳ مبارياتي', '⏳ My Matches'), `<p>${escapeHtml(res.reason || '')}</p>`, 'info'); return; }
  // 233 (v1.5.17): one fetch — expiry and finalisation patch the same
  // entries in place (their return values carry the fresh rows) instead
  // of re-fetching the list 2–3 times (9 queries instead of 3).
  const expiredRes = await sbExpireStaleAsyncMatches(res.matches);
  const entries = expiredRes.entries || res.matches;
  // حسم أي مباراة اكتمل طرفاها دون كتابة finished (عطل سابق) قبل العرض.
  for (const entry of entries) {
    if (entry.myResult && entry.match.status === 'playing') {
      const fin = await sbFinalizeAsyncMatchIfComplete(entry.match, entry.myResult, entry.room);
      if (fin.finalized) entry.match = fin.finalized;
    }
  }
  if (!entries.length) {
    openModal(tr('⏳ مبارياتي', '⏳ My Matches'), `<div class="empty-state">${tr('لا مباريات غير متزامنة بعد — أنشئ تحدياً من البطاقة الرئيسية.', 'No async matches yet — create a challenge from the home card.')}</div>`, 'info');
    return;
  }
  const withStatus = entries.map((e) => ({ entry: e, status: asyncMatchStatusForMe(e.match, e.myResult, null, supabaseUser.id) }));
  // 211 (v1.5.15): cancelled challenges are hidden — as if they never were.
  const visible = withStatus.filter((x) => x.status !== 'cancelled');
  const activeList = visible.filter((x) => x.status !== 'finished' && x.status !== 'expired');
  const doneAll = visible.filter((x) => x.status === 'finished' || x.status === 'expired');
  const rows = [];
  for (const x of activeList) rows.push(await asyncMatchRowHtml(x.entry));
  // 212 (v1.5.15): the finished section is collapsed by default (native
  // <details>) and «عرض المزيد» reveals batches of 5 from the
  // already-fetched 20 — no real cursor pagination in this cycle.
  if (doneAll.length) {
    const doneRows = [];
    for (const x of doneAll) doneRows.push(await asyncMatchRowHtml(x.entry));
    const firstBatch = doneRows.slice(0, 5).join('');
    const restBatches = [];
    for (let i = 5; i < doneRows.length; i += 5) {
      restBatches.push(`<div class="async-done-batch" hidden>${doneRows.slice(i, i + 5).join('')}</div>`);
    }
    const remaining = doneRows.length - 5;
    const moreBtn = remaining > 0
      ? `<button type="button" class="ghost-button async-done-more" data-action="async-done-more">${tr('عرض المزيد', 'Show more')} (${remaining})</button>` : '';
    rows.push(`<details class="async-done"><summary class="async-list-heading">${tr('آخر المباريات المنتهية', 'Recent finished matches')} (${doneAll.length})</summary><div class="async-list">${firstBatch}${restBatches.join('')}${moreBtn}</div></details>`);
  }
  // 398 (v1.5.19): the list used to stop at 20 with no way to reach older
  // matches. A «load more» button fetches the next page and appends it
  // (async-list-more action); the note now says how many are shown.
  asyncListState = { offset: entries.length, hasMore: res.hasMore === true, loading: false };
  if (asyncListState.hasMore) {
    rows.push(`<button type="button" class="ghost-button" data-action="async-list-more">${tr('عرض مباريات أقدم', 'Show older matches')} (${tr('عرضت', 'showing')} ${entries.length})</button>`);
  } else if (entries.length >= 20) {
    rows.push(`<p class="async-list-note">${tr(`عرضت كل مبارياتك (${entries.length}).`, `Showing all your matches (${entries.length}).`)}</p>`);
  }
  openModal(tr('⏳ مبارياتي', '⏳ My Matches'), `<div class="async-list">${rows.join('')}</div>`, 'info');
  refreshAsyncTurnBadge(true);
  ensureAsyncPresence();
  refreshAsyncPresenceDots();
}

async function findMyAsyncEntry(matchId) {
  // 398 (v1.5.19): page through the list (max 5 pages / 100 matches)
  // instead of only the first page — a match on page 2+ is reachable
  // from the list but used to be unfindable here.
  let offset = 0;
  for (let page = 0; page < 5; page++) {
    const res = await sbFetchMyAsyncMatches({ offset });
    if (!res.ok) return null;
    const found = res.matches.find((e) => e.match.id === matchId);
    if (found) return found;
    if (!res.hasMore) return null;
    offset += res.matches.length;
  }
  return null;
}

async function playAsyncMatchById(matchId) {
  const entry = await findMyAsyncEntry(matchId);
  if (!entry) return;
  closeModal();
  if (entry.myResult) { openAsyncMatchScreen(entry.match, entry.room); return; }
  // 362 (v1.5.18): re-fetch a missing room before racing — the list
  // fetch may have failed on weak 2G while the matches fetch succeeded.
  // openAsyncMatchScreen re-fetches it too, so a still-missing room
  // lands on the match screen with a message, never a silent TypeError.
  if (!entry.room) {
    try {
      const roomClient = await getSupabaseClient();
      if (roomClient) {
        const { data: roomRow } = await roomClient.from('rooms').select('*').eq('id', entry.match.room_id).maybeSingle();
        if (roomRow) entry.room = roomRow;
      }
    } catch (error) { /* fall through — startAsyncRace re-fetches again */ }
  }
  const oppId = entry.match.player1_id === supabaseUser.id ? entry.match.player2_id : entry.match.player1_id;
  const oppName = oppId ? await sbDisplayName(oppId) : tr('صديق', 'Friend');
  startAsyncRace(entry.room, entry.match, oppName, entry.match.player1_id === supabaseUser.id);
}

async function openAsyncMatchById(matchId) {
  const entry = await findMyAsyncEntry(matchId);
  if (!entry) return;
  closeModal();
  openAsyncMatchScreen(entry.match, entry.room);
}

// 219 (v1.5.16): the «ذكّر» button used to copy the reminder endlessly
// with no record. The last-remind time is saved per match (localStorage,
// keyed by match id); re-reminds are throttled to one per 6 hours, and
// the waiting screen shows «ذُكّرت قبل X». The message text itself is
// unchanged.
const ASYNC_REMIND_THROTTLE_MS = 6 * 60 * 60 * 1000;
const ASYNC_REMIND_KEY_PREFIX = 'sibaq-async-remind-';
function asyncRemindLastAt(matchId) {
  if (!matchId) return null;
  try {
    const n = Number(localStorage.getItem(ASYNC_REMIND_KEY_PREFIX + matchId));
    return Number.isFinite(n) && n > 0 ? n : null;
  } catch (error) { return null; }
}
function asyncRemindSaveNow(matchId) {
  if (!matchId) return;
  try { localStorage.setItem(ASYNC_REMIND_KEY_PREFIX + matchId, String(Date.now())); } catch (error) { /* storage unavailable — the throttle just doesn't persist */ }
}
// Small Arabic duration: «5 دقائق», «ساعة», «ساعتان», «3 ساعات».
// (No relative-time helper exists in the app yet — grep: «منذ» 0 hits.)
function formatArabicDurationAgo(ms) {
  const totalMinutes = Math.max(0, Math.floor(ms / 60000));
  if (totalMinutes < 60) {
    if (totalMinutes <= 1) return tr('دقيقة', 'a minute');
    // N6 (v1.5.17): the dual already means two — «دقيقتان» with no
    // numeral (the v1.5.16 convention); 11+ take the singular («11 دقيقة»).
    if (totalMinutes === 2) return tr('دقيقتان', 'two minutes');
    return tr(`${totalMinutes} ${arabicCountUnit(totalMinutes, 'دقيقة', 'دقيقتان', 'دقائق')}`, `${totalMinutes} minutes`);
  }
  const hours = Math.floor(totalMinutes / 60);
  if (hours === 1) return tr('ساعة', 'an hour');
  if (hours === 2) return tr('ساعتان', 'two hours');
  // N6 (v1.5.17): 11+ hours take the singular («11 ساعة»).
  return tr(`${hours} ${arabicCountUnit(hours, 'ساعة', 'ساعتان', 'ساعات')}`, `${hours} hours`);
}
function asyncRemindAgoText(matchId, nowMs = Date.now()) {
  const last = asyncRemindLastAt(matchId);
  if (!last) return null;
  return tr(`ذُكّرت قبل ${formatArabicDurationAgo(nowMs - last)}`, `Reminded ${formatArabicDurationAgo(nowMs - last)} ago`);
}

async function copyAsyncRemind() {
  const ctx = asyncModalContext;
  if (!ctx || !ctx.match) return;
  // 219 (v1.5.16): throttle — one remind per match per 6 hours.
  const last = asyncRemindLastAt(ctx.match.id);
  if (last && Date.now() - last < ASYNC_REMIND_THROTTLE_MS) {
    const ago = asyncRemindAgoText(ctx.match.id);
    showToast(tr(`${ago} — يمكنك التذكير مجدداً بعد 6 ساعات من آخر تذكير`, `${ago} — you can remind again 6 hours after the last reminder`));
    return;
  }
  const text = asyncRemindText(ctx.match, ctx.room, ctx.oppName || tr('صديقك', 'Your friend'));
  try {
    await navigator.clipboard.writeText(text);
    asyncRemindSaveNow(ctx.match.id);
    showToast(tr('تم نسخ رسالة التذكير — شاركها مع صديقك في واتساب', 'Reminder copied — share it with your friend on WhatsApp'));
  } catch (error) {
    // 248 (v1.5.17, reviewer O1): record the remind time when the
    // fallback modal opens too — not only on clipboard success — or the
    // throttle never engages on devices where the clipboard fails.
    asyncRemindSaveNow(ctx.match.id);
    openModal(tr('🔔 تذكير', '🔔 Reminder'), `<p>${escapeHtml(text)}</p>`, 'info');
  }
}

async function copyAsyncInviteLink(code) {
  const linkCode = code || (asyncModalContext && asyncModalContext.room ? asyncModalContext.room.code : '');
  if (!linkCode) return;
  try {
    await navigator.clipboard.writeText(buildRoomInviteLink(linkCode));
    showToast(tr('تم نسخ رابط الدعوة', 'Invite link copied'));
  } catch (error) { /* clipboard unavailable */ }
}

async function sbFetchLeaderboard() {
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { ok: false, reason: tr('سجّل الدخول بـ Google أولاً', 'Sign in with Google first') };
  // 442 (v1.5.19): the fetch used to rely on the view's own ordering
  // (.limit(25), no .order()) — «top 10 are actually top» rested on the
  // view definition alone, which is missing from the repo. Order
  // explicitly by the columns the UI reads (points, then wins).
  const { data, error } = await client.from('leaderboard').select('*').order('total_score', { ascending: false }).order('games_won', { ascending: false }).limit(25);
  if (error) return { ok: false, reason: friendlyDbError(error, 'fetch-leaderboard') };
  const cleanRows = (data || []).filter((r) => !isExcludedPlayerName(r.display_name) && !isExcludedPlayerName(r.username));
  return { ok: true, rows: cleanRows.slice(0, 10) };
}

async function sbFetchRemoteQuestions() {
  if (!isAppOnline()) return { ok: false, reason: tr('هذا الوضع يحتاج اتصالاً بالإنترنت', 'This mode requires an internet connection') };
  const client = await getSupabaseClient();
  if (!client) return { ok: false, reason: tr('مكتبة Supabase غير متاحة', 'Supabase library unavailable') };
  // 449 (v1.5.20): the single .limit(1000) read silently dropped every active
  // row past the first 1,000 — after the v1.5.20 bank sync the table holds
  // 1,110 active rows. Page with .range() (page size 1000) until a short page;
  // .order() is required for stable pagination (supabase-js docs: a range
  // without an order clause "could behave unexpectedly") — created_at, then
  // id as the tiebreak. The { ok, rows } shape and the error path are unchanged.
  const rows = [];
  const PAGE = 1000;
  let from = 0;
  for (;;) {
    const { data, error } = await client.from('questions').select('*').eq('is_active', true).order('created_at', { ascending: true }).order('id', { ascending: true }).range(from, from + PAGE - 1);
    if (error) return { ok: false, reason: friendlyDbError(error, 'fetch-questions') };
    const page = data || [];
    rows.push(...page);
    if (page.length < PAGE) break;
    from += PAGE;
  }
  return { ok: true, rows };
}

function mapRemoteQuestion(row) {
  if (!row || !row.question_text || !Array.isArray(row.options) || row.options.length < 2) return null;
  if (row.correct_option === null || row.correct_option === undefined) return null;
  const correct = Number(row.correct_option);
  if (!Number.isInteger(correct) || correct < 0 || correct >= row.options.length) return null;
  const diff = { easy: 'سهل', medium: 'متوسط', hard: 'صعب' }[row.difficulty] || 'سهل';
  const isBool = row.options.length === 2 && (row.options.includes('صحيح') || row.options.includes('خطأ'));
  const rawExp = (row.explanation || '').trim();
  let explanation = '';
  let source = rawExp || 'جدول أسئلة Supabase';
  const match = rawExp.match(/^(.*?)\s*\(المصدر:\s*(.+?)\)\s*$/);
  if (match) {
    explanation = match[1].trim();
    source = match[2].trim();
  }
  const q = { id: `sb-${row.id}`, category: row.category, difficulty: diff, type: isBool ? 'boolean' : 'mcq', question: row.question_text, options: row.options, correct, source };
  if (explanation) q.explanation = explanation;
  return q;
}

function loadCachedRemoteQuestions() {
  try {
    const cached = JSON.parse(localStorage.getItem(CACHED_QUESTIONS_KEY) || '[]');
    if (!Array.isArray(cached) || !cached.length) return;
    const seen = new Set(QUESTION_BANK.map((q) => q.question));
    for (const row of cached) {
      const q = mapRemoteQuestion(row);
      if (q && !seen.has(q.question)) { QUESTION_BANK.push(q); seen.add(q.question); }
    }
  } catch (error) { /* ignore invalid cache */ }
}

async function mergeRemoteQuestions() {
  if (remoteQuestionsMerged || !SUPABASE_CONFIGURED || !isAppOnline()) return;
  try {
    const res = await sbFetchRemoteQuestions();
    if (!res.ok) return;
    try { localStorage.setItem(CACHED_QUESTIONS_KEY, JSON.stringify(res.rows)); } catch (error) { /* quota */ }
    const seen = new Set(QUESTION_BANK.map((q) => q.question));
    let added = 0;
    for (const row of res.rows) {
      const q = mapRemoteQuestion(row);
      if (q && !seen.has(q.question)) { QUESTION_BANK.push(q); seen.add(q.question); added += 1; }
    }
    // 440 (v1.5.19): the flag used to be set BEFORE the fetch — one
    // transient failure disabled the merge for the whole session (no retry
    // until app restart). Set it only after a successful merge.
    remoteQuestionsMerged = true;
    if (added > 0) console.info(`أُضيفت ${added} أسئلة من جدول Supabase إلى بنك الأسئلة`);
  } catch (error) { console.warn('تعذّر دمج أسئلة Supabase', error); }
}

async function recordDailyChallengeOnline() {
  if (!isAppOnline()) return;
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return;
  try {
    const today = todayKey();
    // 397 (v1.5.19): re-check before inserting — two devices finishing
    // the daily challenge at the same time used to record it twice.
    // The re-check is racy; the unique index matches_daily_one_per_day
    // is the real guarantee, and a 23505 below means "already recorded"
    // (skip silently). The daily room row above stays in that case — a
    // finished daily record, harmless (the daily lookup reads matches).
    const server = await sbHasDailyChallengeToday();
    if (server.checked && server.done) return;
    const duration = Math.round(state.times.reduce((sum, t) => sum + t, 0));
    const { data: room } = await client.from('rooms').insert({ code: genRoomCode(), host_id: supabaseUser.id, status: 'finished', mode: 'daily', max_players: 1, daily_challenge_date: today, started_at: new Date().toISOString(), finished_at: new Date().toISOString() }).select().single();
    if (!room) return;
    const { data: match, error: matchError } = await client.from('matches').insert({ room_id: room.id, player1_id: supabaseUser.id, player2_id: null, player1_score: state.playerScore, player2_score: 0, status: 'finished', match_type: 'daily', challenge_date: today, current_question_index: state.raceTotal }).select().single();
    if (matchError) return;
    if (match) await client.from('results').insert({ match_id: match.id, player_id: supabaseUser.id, score: state.playerScore, correct_answers: state.correct, wrong_answers: Math.max(0, state.raceTotal - state.correct), best_streak: state.streak, duration_seconds: duration });
  } catch (error) { /* best-effort */ }
}

// 361 (v1.5.18): a live tie is now a tie in the DATABASE too
// (winner_id: null), not a win for the opponent — finishRace already
// shows «تعادل» locally, but recordOnlineResult used to write the
// opponent as winner. The write is guarded by .eq('status','playing')
// so the two devices cannot overwrite each other's finish, and the
// winner is decided from the STORED scores (re-read first), not the
// possibly-stale local Realtime copy. 365: the profiles push goes
// through the retry queue.
async function recordOnlineResult() {
  if (state.mode === 'online' && onlineMatch) {
    const match = onlineMatch.match;
    const room = onlineMatch.room;
    const opponentId = onlineMatch.opponentId;
    const channel = onlineMatch.channel;
    // Decide from the stored scores when they can be read: the last
    // Realtime push may never have arrived on this device.
    // Fix round (R1, 361): a failed stored-score re-read must never
    // decide a winner from possibly-stale local scores (same class as
    // 359) — retry the re-read once, then skip the winner write and
    // the Elo call entirely. There is no retry trigger on this device
    // after a skip (single caller finishRace, onlineMatch = null
    // afterwards) — finalisation then falls to the opponent's finish
    // or the 30-min lazy expiry (server-side RPC). Only the
    // profile-totals push still runs: those totals are local and
    // winner-independent.
    let myScore = state.playerScore;
    let oppScore = state.opponentScore;
    let storedReadFailed = false;
    if (isAppOnline() && supabaseClient) {
      let stored = null;
      let storedReadOk = false;
      for (let attempt = 0; attempt < 2 && !storedReadOk; attempt++) {
        try {
          const { data, error } = await supabaseClient.from('matches').select('player1_score,player2_score').eq('id', match.id).maybeSingle();
          if (error) throw error;
          stored = data;
          storedReadOk = true;
        } catch (error) { stored = null; }
      }
      storedReadFailed = !storedReadOk;
      if (stored && typeof stored.player1_score === 'number' && typeof stored.player2_score === 'number') {
        const iAmP1 = supabaseUser && match.player1_id === supabaseUser.id;
        myScore = iAmP1 ? stored.player1_score : stored.player2_score;
        oppScore = iAmP1 ? stored.player2_score : stored.player1_score;
      }
    }
    const tie = myScore === oppScore;
    const won = myScore > oppScore;
    const winnerId = tie ? null : (won ? (supabaseUser ? supabaseUser.id : null) : (opponentId || null));
    if (!storedReadFailed && isAppOnline() && supabaseClient && supabaseUser) {
      // Guarded write: only the first finisher lands; the loser's
      // device gets no row back and does not overwrite it.
      // N16/N24 (v1.5.19): the update used to destructure `data` only —
      // an update ERROR looked exactly like "the opponent finished first"
      // (empty data), and the branch below then called Elo with the
      // LOCALLY computed winnerId. Check the error first; on empty data
      // re-read the STORED winner_id and pass that to Elo instead of the
      // local computation — the loser device must not decide the winner.
      const { data, error: finishError } = await supabaseClient.from('matches').update({ status: 'finished', winner_id: winnerId }).eq('id', match.id).eq('status', 'playing').select().maybeSingle();
      if (finishError) {
        console.warn('تعذّر حسم المباراة الحية — لم يُستدعَ Elo', finishError);
      } else if (data) {
        // 242 (v1.5.17): Elo moves once per match (RPC dedupes via elo_applied).
        if (opponentId) sbApplyMatchElo(match, winnerId);
      } else if (opponentId) {
        // The opponent finished first — Elo is still owed once, and the
        // RPC itself dedupes, so calling it here is safe — but with the
        // STORED winner, not the locally computed one, and only when the
        // stored match is actually finished.
        let storedWinnerId = null;
        let storedWinnerOk = false;
        try {
          const { data: stored, error: storedError } = await supabaseClient.from('matches').select('status,winner_id').eq('id', match.id).maybeSingle();
          if (!storedError && stored && stored.status === 'finished') { storedWinnerId = stored.winner_id || null; storedWinnerOk = true; }
        } catch (error) { /* fall through — no Elo call */ }
        if (storedWinnerOk) sbApplyMatchElo(match, storedWinnerId);
        else console.warn('تعذّر قراءة الفائز المخزّن — لم يُستدعَ Elo', match.id);
      }
      // 430 (v1.5.19): the rooms_update_close policy now lets the
      // joiner close the room too (not only the host). A refusal is
      // warned, never swallowed — the old .then(() => {}, () => {})
      // discarded the RLS error entirely. (0 rows with no error means
      // the opponent already closed it — benign, stays silent.)
      supabaseClient.from('rooms').update({ status: 'finished', finished_at: new Date().toISOString() }).eq('id', room.id).then((res) => { if (res && res.error) console.warn('تعذّر إغلاق الغرفة بعد السباق الحي — بقيت playing', res.error); }, (error) => { console.warn('تعذّر إغلاق الغرفة بعد السباق الحي — بقيت playing', error); });
    }
    // R1: the totals push is winner-independent, so it still runs when
    // the stored re-read failed and the winner write was skipped.
    if (isAppOnline() && supabaseClient && supabaseUser) {
      enqueueProfileTotalsPush();
      flushProfileTotalsQueue();
      flushEloRetryQueue();
    }
    if (channel) { try { supabaseClient.removeChannel(channel); } catch (error) { /* ignore */ } }
    onlineMatch = null;
  } else if (state.mode === 'daily') {
    recordDailyChallengeOnline();
  }
}

window.sibaqSupabase = {
  getClient: getSupabaseClient,
  refreshSession: refreshSupabaseSession,
  signInWithGoogle: signInWithGoogleSupabase,
  ensureSignedIn: ensureSupabaseSignedIn,
  createRoom: sbCreateRoom,
  joinRoom: sbJoinRoom,
  findRandomRoom: sbFindRandomRoom,
  createMatch: sbCreateMatch,
  waitForOpponent,
  fetchLeaderboard: sbFetchLeaderboard,
  fetchRemoteQuestions: sbFetchRemoteQuestions,
  mergeRemoteQuestions,
  startOnlineRace,
  createAsyncMatch: sbCreateAsyncMatch,
  joinAsyncMatch: sbJoinAsyncMatch,
  submitAsyncResult: sbSubmitAsyncResult,
  fetchMyAsyncMatches: sbFetchMyAsyncMatches,
  expireStaleAsyncMatches: sbExpireStaleAsyncMatches,
  finalizeAsyncMatchIfComplete: sbFinalizeAsyncMatchIfComplete,
  asyncStatusForMe: asyncMatchStatusForMe,
  asyncDecideWinner,
  asyncPointsForAnswer,
  formatAsyncCountdown,
  arabicCountUnit,
  roomCreateThrottleRemainingMs,
  closeRoom: sbCloseRoom,
  expireStaleLiveMatches: sbExpireStaleLiveMatches,
  flushProfileTotalsQueue,
  enqueueProfileTotalsPush,
  isLiveRoomStale,
  isLiveRoomFresh,
  recentOpponents,
  openFriendsScreen,
  hasDailyChallengeToday: sbHasDailyChallengeToday,
  applyMatchElo: sbApplyMatchElo,
  fetchMyRating: sbFetchMyRating,
  buildAsyncAnswers,
  get user() { return supabaseUser; },
  get match() { return onlineMatch; },
};


const BASE_QUESTIONS = [
  { id: 1, category: 'القرآن', difficulty: 'سهل', type: 'mcq', question: 'ما أول سورة في ترتيب المصحف؟', options: ['الفاتحة', 'البقرة', 'الإخلاص', 'الناس'], correct: 0, explanation: 'سورة الفاتحة هي فاتحة كتاب الله وأول سور المصحف ترتيباً.', source: 'سورة الفاتحة، ترتيب المصحف' },
  { id: 2, category: 'القرآن', difficulty: 'سهل', type: 'mcq', question: 'ما أطول سورة في القرآن الكريم؟', options: ['البقرة', 'آل عمران', 'النساء', 'المائدة'], correct: 0, explanation: 'سورة البقرة أطول سور القرآن الكريم، وعدد آياتها 286 آية.', source: 'سورة البقرة، أطول سورة' },
  { id: 3, category: 'القرآن', difficulty: 'سهل', type: 'mcq', question: 'كم عدد سور القرآن الكريم؟', options: ['110 سور', '112 سورة', '114 سورة', '120 سورة'], correct: 2, explanation: 'عدد سور القرآن الكريم 114 سورة.', source: 'المصحف الشريف، عدد السور' },
  { id: 4, category: 'القرآن', difficulty: 'متوسط', type: 'mcq', question: 'في أي شهر أنزل القرآن؟', options: ['رجب', 'شعبان', 'رمضان', 'ذو الحجة'], correct: 2, explanation: 'قال تعالى: «شَهْرُ رَمَضَانَ الَّذِي أُنزِلَ فِيهِ الْقُرْآنُ» (البقرة: 185).', source: 'سورة البقرة، الآية 185' },
  { id: 5, category: 'القرآن', difficulty: 'متوسط', type: 'mcq', question: 'ما السورة التي لا تبدأ بالبسملة؟', options: ['الأنفال', 'التوبة', 'يونس', 'هود'], correct: 1, explanation: 'سورة التوبة (براءة) تبدأ بلا بسملة، وهي السورة الوحيدة كذلك.', source: 'سورة التوبة، افتتاح السورة' },
  { id: 6, category: 'القرآن', difficulty: 'متوسط', type: 'mcq', question: 'في أي سورة توجد آية الكرسي؟', options: ['آل عمران', 'طه', 'البقرة', 'الرحمن'], correct: 2, explanation: 'آية الكرسي هي الآية 255 من سورة البقرة.', source: 'سورة البقرة، الآية 255' },
  { id: 7, category: 'الفقه', difficulty: 'سهل', type: 'boolean', question: 'الصلوات المفروضة في اليوم والليلة خمس صلوات.', options: ['صحيح', 'خطأ'], correct: 0, explanation: 'الصلوات الخمس المفروضة: الفجر والظهر والعصر والمغرب والعشاء.', source: 'حديث جبريل، صحيح مسلم، حديث 8' },
  { id: 8, category: 'الفقه', difficulty: 'سهل', type: 'mcq', question: 'إلى أي جهة يتوجه المسلمون في الصلاة؟', options: ['إلى الكعبة المشرفة', 'إلى جبل عرفات', 'إلى المدينة المنورة', 'إلى المسجد الأقصى'], correct: 0, explanation: 'يتوجه المسلمون إلى القبلة — الكعبة المشرفة في مكة المكرمة.', source: 'سورة البقرة، الآية 144' },
  { id: 9, category: 'الفقه', difficulty: 'سهل', type: 'mcq', question: 'ما الشهر الذي يصومه المسلمون فرضاً؟', options: ['محرم', 'رمضان', 'شوال', 'ذو القعدة'], correct: 1, explanation: 'صيام شهر رمضان هو الركن الرابع من أركان الإسلام.', source: 'سورة البقرة، الآية 185' },
  { id: 10, category: 'الفقه', difficulty: 'متوسط', type: 'boolean', question: 'صلاة الجمعة تؤدى جماعة في يوم الجمعة.', options: ['صحيح', 'خطأ'], correct: 0, explanation: 'صلاة الجمعة واجبة جماعةً يوم الجمعة.', source: 'سورة الجمعة، الآيات 9-10' },
  { id: 11, category: 'الفقه', difficulty: 'متوسط', type: 'mcq', question: 'ما العبادة التي تسبقها الطهارة غالبا؟', options: ['الحج', 'الصيام', 'الصلاة', 'الصدقة'], correct: 2, explanation: 'الطهارة (الوضوء) شرط لصحة الصلاة.', source: 'سورة المائدة، الآية 6' },
  { id: 13, category: 'السيرة', difficulty: 'سهل', type: 'mcq', question: 'أين نزل أول الوحي على النبي محمد ﷺ؟', options: ['في غار ثور', 'في غار حراء', 'في مسجد قباء', 'في جبل عرفات'], correct: 1, explanation: 'نزل أول الوحي على النبي ﷺ في غار حراء بجبل النور.', source: 'كتب السيرة النبوية، حديث 3' },
  { id: 14, category: 'السيرة', difficulty: 'سهل', type: 'mcq', question: 'ما أول كلمة نزلت من الوحي؟', options: ['قل', 'اقرأ', 'سبح', 'استغفر'], correct: 1, explanation: 'أول كلمة نزلت من الوحي «اقرأ» من سورة العلق.', source: 'سورة العلق، الآيات 1-5؛ صحيح البخاري، حديث 3' },
  { id: 15, category: 'السيرة', difficulty: 'سهل', type: 'mcq', question: 'في أي مدينة وُلد النبي محمد ﷺ؟', options: ['المدينة المنورة', 'الطائف', 'مكة المكرمة', 'القدس'], correct: 2, explanation: 'وُلد النبي محمد ﷺ في مكة المكرمة.', source: 'كتب السيرة النبوية، مولده' },
  { id: 16, category: 'السيرة', difficulty: 'سهل', type: 'mcq', question: 'إلى أي مدينة هاجر النبي ﷺ من مكة؟', options: ['إلى الطائف', 'إلى المدينة المنورة', 'إلى اليمن', 'إلى مصر'], correct: 1, explanation: 'هاجر النبي ﷺ من مكة إلى المدينة المنورة (يثرب).', source: 'سورة التوبة، الآية 40' },
  { id: 17, category: 'السيرة', difficulty: 'متوسط', type: 'mcq', question: 'من صاحب النبي ﷺ في الهجرة؟', options: ['علي بن أبي طالب', 'عمر بن الخطاب', 'أبو بكر الصديق', 'عثمان بن عفان'], correct: 2, explanation: 'صاحب النبي ﷺ في الهجرة أبو بكر الصديق رضي الله عنه، وكان معه في الغار.', source: 'سورة التوبة، الآية 40' },
  { id: 18, category: 'السيرة', difficulty: 'متوسط', type: 'mcq', question: 'ما اسم أول مسجد بناه النبي ﷺ عند قدومه إلى المدينة؟', options: ['مسجد قباء', 'المسجد الحرام', 'مسجد القبلتين', 'المسجد النبوي'], correct: 0, explanation: 'مسجد قباء هو أول مسجد أُسس عند قدوم النبي ﷺ إلى المدينة.', source: 'صحيح البخاري، كتاب الصلاة' },
  { id: 19, category: 'السيرة', difficulty: 'متوسط', type: 'mcq', question: 'في أي غار اختبأ النبي ﷺ وأبو بكر أثناء الهجرة؟', options: ['في غار ثور', 'في غار حراء', 'في غار الكهف', 'في غار أُحد'], correct: 0, explanation: 'اختبأ النبي ﷺ وأبو بكر في غار ثور جنوب مكة ثلاث ليالٍ.', source: 'سورة التوبة، الآية 40؛ كتب السيرة النبوية' },
  { id: 20, category: 'السيرة', difficulty: 'صعب', type: 'mcq', question: 'في أي سنة هجرية كان فتح مكة؟', options: ['5 هـ', '8 هـ', '10 هـ', '2 هـ'], correct: 1, explanation: 'كان فتح مكة في رمضان سنة 8 هـ.', source: 'كتب السيرة النبوية، غزوة فتح مكة' },
  { id: 21, category: 'الحديث', difficulty: 'سهل', type: 'mcq', question: 'ما أول الأعمال بالنيات كما في الحديث المشهور؟', options: ['الأعمال بالنيات', 'الأعمال بالأقوال', 'الأعمال بالأموال', 'الأعمال بالعدد'], correct: 0, explanation: 'يفتتح الحديث: «إنما الأعمال بالنيات».', source: 'صحيح البخاري، حديث 1' },
  { id: 22, category: 'الحديث', difficulty: 'سهل', type: 'boolean', question: 'بُني الإسلام على خمسة أركان.', options: ['صحيح', 'خطأ'], correct: 0, explanation: 'نعم: الشهادتان والصلاة والزكاة وصيام رمضان والحج.', source: 'صحيح البخاري، حديث 8؛ صحيح مسلم، حديث 16' },
  { id: 23, category: 'الحديث', difficulty: 'متوسط', type: 'mcq', question: 'من الصحابي المعروف بكثرة رواية الحديث؟', options: ['أبو هريرة', 'زيد بن ثابت', 'سعد بن أبي وقاص', 'عبد الله بن عمر'], correct: 0, explanation: 'أبو هريرة رضي الله عنه أكثر الصحابة روايةً للحديث.', source: 'كتب التراجم، أبو هريرة' },
  { id: 24, category: 'الحديث', difficulty: 'متوسط', type: 'mcq', question: 'من الملك الذي جاء في حديث جبريل عليه السلام؟', options: ['إسرافيل', 'جبريل', 'ميكائيل', 'ملك الموت'], correct: 1, explanation: 'جاء جبريل عليه السلام في صورة رجل ليعلّم الصحابة الإسلام والإيمان والإحسان.', source: 'صحيح مسلم، حديث 8' },
  { id: 25, category: 'الحديث', difficulty: 'سهل', type: 'boolean', question: 'حديث «إنما الأعمال بالنيات» رواه البخاري ومسلم.', options: ['صحيح', 'خطأ'], correct: 0, explanation: 'الحديث متفق عليه رواه البخاري ومسلم.', source: 'صحيح البخاري، حديث 1؛ صحيح مسلم، حديث 1907' },
  { id: 26, category: 'الحديث', difficulty: 'متوسط', type: 'mcq', question: 'ما العمل الذي وُصف بأنه من الإيمان في حديث شعب الإيمان؟', options: ['إماطة الأذى عن الطريق', 'كثرة المال', 'جمع الصدقة', 'السفر'], correct: 0, explanation: 'ذكر النبي ﷺ إماطة الأذى عن الطريق أدنى شعب الإيمان.', source: 'صحيح مسلم، حديث 35' },
  { id: 27, category: 'التاريخ', difficulty: 'سهل', type: 'mcq', question: 'ما الاسم القديم للمدينة المنورة؟', options: ['مكة', 'يثرب', 'بدر', 'الطائف'], correct: 1, explanation: 'كانت المدينة المنورة تُعرف قبل الهجرة باسم يثرب.', source: 'سورة الأحزاب، الآية 13' },
  { id: 28, category: 'التاريخ', difficulty: 'متوسط', type: 'mcq', question: 'في أي سنة هجرية وقعت غزوة بدر الكبرى؟', options: ['1 هـ', '2 هـ', '3 هـ', '4 هـ'], correct: 1, explanation: 'وقعت غزوة بدر الكبرى في 2 هـ في 17 رمضان.', source: 'كتب السيرة، التاريخ الإسلامي، غزوة بدر' },
  { id: 29, category: 'التاريخ', difficulty: 'متوسط', type: 'mcq', question: 'ماذا سُمّي المسلمون الذين هاجروا من مكة إلى المدينة؟', options: ['الأنصار', 'المهاجرون', 'التابعون', 'الأعراب'], correct: 1, explanation: 'المهاجرون هم الذين هاجروا من مكة إلى المدينة في سبيل الله.', source: 'سورة الحشر، الآية 8' },
  { id: 30, category: 'التاريخ', difficulty: 'متوسط', type: 'mcq', question: 'ماذا سُمّي أهل المدينة الذين نصروا النبي ﷺ؟', options: ['المهاجرون', 'الأعراب', 'الأنصار', 'الأحزاب'], correct: 2, explanation: 'الأنصار هم أهل المدينة الذين نصروا النبي ﷺ وآووه.', source: 'سورة الحشر، الآية 9' },
  { id: 31, category: 'التاريخ', difficulty: 'سهل', type: 'mcq', question: 'من أول الخلفاء الراشدين؟', options: ['عمر بن الخطاب', 'أبو بكر الصديق', 'عثمان بن عفان', 'علي بن أبي طالب'], correct: 1, explanation: 'أبو بكر الصديق رضي الله عنه أول الخلفاء الراشدين (11–13 هـ).', source: 'التاريخ الإسلامي، الخلافة الراشدة' },
  { id: 32, category: 'التاريخ', difficulty: 'سهل', type: 'mcq', question: 'من أول مؤذن في الإسلام؟', options: ['بلال بن رباح', 'عبد الله بن مسعود', 'زيد بن ثابت', 'خالد بن الوليد'], correct: 0, explanation: 'بلال بن رباح رضي الله عنه أول مؤذن في الإسلام.', source: 'كتب السيرة النبوية' },
  { id: 33, category: 'العقيدة', difficulty: 'سهل', type: 'mcq', question: 'كم عدد أركان الإيمان المذكورة في حديث جبريل؟', options: ['أربعة أركان', 'خمسة أركان', 'ستة أركان', 'سبعة أركان'], correct: 2, explanation: 'أركان الإيمان الستة: الإيمان بالله وملائكته وكتبه ورسله واليوم الآخر والقدر.', source: 'صحيح مسلم، حديث 8' },
  { id: 34, category: 'العقيدة', difficulty: 'سهل', type: 'boolean', question: 'الإيمان بالملائكة أحد أركان الإيمان.', options: ['صحيح', 'خطأ'], correct: 0, explanation: 'نعم، الإيمان بالملائكة هو الركن الثاني من أركان الإيمان.', source: 'صحيح مسلم، حديث 8' },
  { id: 35, category: 'العقيدة', difficulty: 'سهل', type: 'mcq', question: 'من خاتم الأنبياء والمرسلين؟', options: ['موسى عليه السلام', 'عيسى عليه السلام', 'محمد ﷺ', 'إبراهيم عليه السلام'], correct: 2, explanation: 'محمد ﷺ خاتم الأنبياء والمرسلين (الأحزاب: 40).', source: 'سورة الأحزاب، الآية 40' },
  { id: 36, category: 'العقيدة', difficulty: 'متوسط', type: 'mcq', question: 'ما السورة التي اشتهرت ببيان توحيد الله؟', options: ['الفلق', 'الإخلاص', 'الكوثر', 'الماعون'], correct: 1, explanation: 'سورة الإخلاص تُثبت توحيد الله خالصاً.', source: 'سورة الإخلاص، الآيات 1-4' },
];

const EN_BASE_TRANSLATIONS = {
  1: { question: 'Which is the first Surah in the order of the Mushaf?', options: ['Al-Fatihah', 'Al-Baqarah', 'Al-Ikhlas', 'An-Nas'], explanation: 'Surah Al-Fatihah is the opening chapter of the Noble Quran.' },
  2: { question: 'Which is the longest Surah in the Noble Quran?', options: ['Al-Baqarah', 'Ali \'Imran', 'An-Nisa', 'Al-Ma\'idah'], explanation: 'Surah Al-Baqarah is the longest Surah with 286 verses.' },
  3: { question: 'How many Surahs are in the Noble Quran?', options: ['110 Surahs', '112 Surahs', '114 Surahs', '120 Surahs'], explanation: 'The Noble Quran contains 114 Surahs.' },
  4: { question: 'In which month was the Quran revealed?', options: ['Rajab', 'Sha\'ban', 'Ramadan', 'Dhul-Hijjah'], explanation: 'Allah says: "The month of Ramadan in which was revealed the Quran."' },
  5: { question: 'Which Surah does not begin with the Basmalah?', options: ['Al-Anfal', 'At-Tawbah', 'Yunus', 'Hud'], explanation: 'Surah At-Tawbah (Bara\'ah) begins without Bismillah ir-Rahman ir-Rahim.' },
  6: { question: 'In which Surah is Ayat al-Kursi located?', options: ['Ali \'Imran', 'Ta-Ha', 'Al-Baqarah', 'Ar-Rahman'], explanation: 'Ayat al-Kursi is verse 255 of Surah Al-Baqarah.' },
  7: { question: 'The obligatory prayers in a day and night are five prayers.', options: ['True', 'False'], explanation: 'Fajr, Dhuhr, Asr, Maghrib, and Isha are the five daily obligatory prayers.' },
  8: { question: 'In which direction do Muslims face during prayer?', options: ['Toward the Noble Ka\'bah', 'Toward Mount Arafat', 'Toward Al-Madinah', 'Toward Al-Aqsa Mosque'], explanation: 'Muslims face the Qiblah — the Noble Ka\'bah in Makkah.' },
  9: { question: 'Which month do Muslims fast as an obligation?', options: ['Muharram', 'Ramadan', 'Shawwal', 'Dhul-Qi\'dah'], explanation: 'Fasting the month of Ramadan is the fourth pillar of Islam.' },
  10: { question: 'Friday (Jumu\'ah) prayer is performed in congregation on Friday.', options: ['True', 'False'], explanation: 'Jumu\'ah prayer is an obligatory congregational prayer on Friday.' },
  11: { question: 'Which act of worship is generally preceded by ritual purification (Taharah/Wudu)?', options: ['Hajj', 'Fasting', 'Prayer (Salah)', 'Charity'], explanation: 'Ritual purity (Wudu) is a condition for the validity of prayer.' },
  13: { question: 'Where did the first revelation descend upon Prophet Muhammad ﷺ?', options: ['In Cave Thawr', 'In Cave Hira', 'In Quba Mosque', 'On Mount Arafat'], explanation: 'The first revelation came to the Prophet ﷺ in Cave Hira on Jabal an-Nur.' },
  14: { question: 'What was the first word revealed from the revelation?', options: ['Say (Qul)', 'Read (Iqra\')', 'Glorify (Sabbih)', 'Seek forgiveness'], explanation: 'The first word revealed was "Iqra\'" (Read) from Surah Al-Alaq.' },
  15: { question: 'In which city was Prophet Muhammad ﷺ born?', options: ['Al-Madinah al-Munawwarah', 'Ta\'if', 'Makkah al-Mukarramah', 'Jerusalem'], explanation: 'Prophet Muhammad ﷺ was born in Makkah al-Mukarramah.' },
  16: { question: 'To which city did the Prophet ﷺ migrate from Makkah?', options: ['To Ta\'if', 'To Al-Madinah al-Munawwarah', 'To Yemen', 'To Egypt'], explanation: 'The Prophet ﷺ migrated from Makkah to Al-Madinah al-Munawwarah (Yathrib).' },
  17: { question: 'Who accompanied the Prophet ﷺ during the Hijrah (migration)?', options: ['Ali ibn Abi Talib', 'Umar ibn al-Khattab', 'Abu Bakr as-Siddiq', 'Uthman ibn Affan'], explanation: 'Abu Bakr as-Siddiq (may Allah be pleased with him) was the Prophet\'s companion in the cave.' },
  18: { question: 'What is the name of the first mosque the Prophet ﷺ built upon arriving in Al-Madinah?', options: ['Quba Mosque', 'Al-Masjid al-Haram', 'Masjid al-Qiblatayn', 'The Prophet\'s Mosque'], explanation: 'Quba Mosque was the first mosque built upon the Prophet\'s ﷺ arrival in Al-Madinah.' },
  19: { question: 'In which cave did the Prophet ﷺ and Abu Bakr take shelter during the Hijrah?', options: ['In Cave Thawr', 'In Cave Hira', 'In Cave of the Kahf', 'In Cave Uhud'], explanation: 'They stayed in Cave Thawr south of Makkah for three nights.' },
  20: { question: 'In which Hijri year did the Conquest of Makkah take place?', options: ['5 AH', '8 AH', '10 AH', '2 AH'], explanation: 'The Conquest of Makkah took place in Ramadan of 8 AH.' },
  21: { question: 'What comes first in the famous hadith about deeds?', options: ['Actions are judged by intentions', 'Actions are by speech', 'Actions are by wealth', 'Actions are by count'], explanation: 'The hadith opens with: "Actions are judged only by intentions."' },
  22: { question: 'Islam is built upon five pillars.', options: ['True', 'False'], explanation: 'Yes: the two testimonies, prayer, Zakah, fasting Ramadan, and Hajj.' },
  23: { question: 'Which Companion is famous for narrating the largest number of hadiths?', options: ['Abu Hurayrah', 'Zayd ibn Thabit', 'Sa\'d ibn Abi Waqqas', 'Abdullah ibn Umar'], explanation: 'Abu Hurayrah (may Allah be pleased with him) is the most prolific narrator of hadith.' },
  24: { question: 'Which angel appeared in the Hadith of Jibril (peace be upon him)?', options: ['Israfil', 'Jibril (Gabriel)', 'Mika\'il', 'Angel of Death'], explanation: 'Angel Jibril came in human form to teach the Companions Islam, Iman, and Ihsan.' },
  25: { question: 'The hadith "Actions are judged by intentions" was narrated by Al-Bukhari and Muslim.', options: ['True', 'False'], explanation: 'It is agreed upon (Muttafaqun Alayh) by Al-Bukhari and Muslim.' },
  26: { question: 'Which act is described as a branch of Iman in the hadith of Branches of Faith?', options: ['Removing a harmful object from the road', 'Abundance of wealth', 'Collecting charity', 'Traveling'], explanation: 'The Prophet ﷺ mentioned removing harm from the road as the lowest branch of Iman.' },
  27: { question: 'What was the ancient name of Al-Madinah al-Munawwarah?', options: ['Makkah', 'Yathrib', 'Badr', 'Ta\'if'], explanation: 'Before the Hijrah, Al-Madinah was known as Yathrib.' },
  28: { question: 'In which Hijri year did the Great Battle of Badr occur?', options: ['1 AH', '2 AH', '3 AH', '4 AH'], explanation: 'The Battle of Badr took place in 2 AH on the 17th of Ramadan.' },
  29: { question: 'What were the Muslims who migrated from Makkah to Al-Madinah called?', options: ['Al-Ansar', 'Al-Muhajirun', 'At-Tabi\'un', 'Al-A\'rab'], explanation: 'Al-Muhajirun are those who migrated from Makkah to Al-Madinah for the sake of Allah.' },
  30: { question: 'What were the people of Al-Madinah who supported the Prophet ﷺ called?', options: ['Al-Muhajirun', 'Al-A\'rab', 'Al-Ansar', 'Al-Ahzab'], explanation: 'Al-Ansar (the Helpers) are the people of Al-Madinah who welcomed and aided the Prophet ﷺ.' },
  31: { question: 'Who was the first of the Rightly Guided Caliphs?', options: ['Umar ibn al-Khattab', 'Abu Bakr as-Siddiq', 'Uthman ibn Affan', 'Ali ibn Abi Talib'], explanation: 'Abu Bakr as-Siddiq (may Allah be pleased with him) was the first Caliph (11–13 AH).' },
  32: { question: 'Who was the first Mu\'adhdhin (caller to prayer) in Islam?', options: ['Bilal ibn Rabah', 'Abdullah ibn Mas\'ud', 'Zayd ibn Thabit', 'Khalid ibn al-Walid'], explanation: 'Bilal ibn Rabah (may Allah be pleased with him) was the first to call the Adhan in Islam.' },
  33: { question: 'How many pillars of Iman (faith) are mentioned in the Hadith of Jibril?', options: ['Four pillars', 'Five pillars', 'Six pillars', 'Seven pillars'], explanation: 'The six pillars: Allah, His angels, His books, His messengers, the Last Day, and Qadar.' },
  34: { question: 'Belief in the angels is one of the pillars of Iman.', options: ['True', 'False'], explanation: 'Yes, belief in the angels is the second pillar of Iman.' },
  35: { question: 'Who is the Seal of the Prophets and Messengers?', options: ['Musa (peace be upon him)', 'Isa (peace be upon him)', 'Muhammad ﷺ', 'Ibrahim (peace be upon him)'], explanation: 'Prophet Muhammad ﷺ is the Seal of the Prophets (Surah Al-Ahzab, 40).' },
  36: { question: 'Which Surah is renowned for affirming the Oneness of Allah?', options: ['Al-Falaq', 'Al-Ikhlas', 'Al-Kawthar', 'Al-Ma\'un'], explanation: 'Surah Al-Ikhlas purely affirms the Oneness (Tawhid) of Allah.' },
};

for (const q of BASE_QUESTIONS) {
  if (EN_BASE_TRANSLATIONS[q.id]) {
    q.en = EN_BASE_TRANSLATIONS[q.id];
  }
}

const QUESTION_BANK = [...BASE_QUESTIONS, ...EXTRA_QUESTIONS];

function countEnglishQuestions() {
  return QUESTION_BANK.filter((q) => Boolean(q && q.en && q.en.question)).length;
}

const STORAGE_KEY = 'sibaq-profile-v1';
const HISTORY_KEY = 'sibaq-history-v1';
const DAILY_KEY = 'sibaq-daily-v1';
const ROOMS_KEY = 'sibaq-rooms-v1';
const CAMPAIGN_KEY = 'sibaq-campaign-v1';
const LEAGUE_KEY = 'sibaq-league-v1';
const HIFZ_KEY = 'sibaq-hifz-v1';
const KIDS_KEY = 'sibaq-kids-v1';
const QUESTS_KEY = 'sibaq-quests-v1';
const TEAM_KEY = 'sibaq-team-v1';
const TEAMS_DIR_KEY = 'sibaq-teams-dir-v1';
const DISCOVER_KEY = 'sibaq-discover-v1';
const DISCOVER_LB_CACHE_KEY = 'sibaq-discover-lb-cache-v1';
const TEACHER_KEY = 'sibaq-teacher-v1';
const TEACHER_SESSIONS_KEY = 'sibaq-teacher-sessions-v1';
const CAMPAIGN_TOTAL_LEVELS = 50;

const RIVAL_TEAMS = [
  { id: 'dawn', ar: 'فرسان الفجر', en: 'Dawn Knights', icon: '🛡️', baseMembers: [{ name: 'خالد', score: 30 }, { name: 'عمر', score: 25 }] },
  { id: 'seerah', ar: 'نخبة السيرة', en: 'Seerah Elite', icon: '🦁', baseMembers: [{ name: 'سارة', score: 35 }, { name: 'يوسف', score: 20 }] },
  { id: 'knowledge', ar: 'حماة المعرفة', en: 'Knowledge Guardians', icon: '🦅', baseMembers: [{ name: 'مريم', score: 28 }, { name: 'أنس', score: 27 }] },
];

const AVATARS = [
  { id: 'default', icon: null, ar: 'الحرف الأول', en: 'Initial', bg: 'linear-gradient(135deg, #d9a441, #0d9f74)' },
  { id: 'lion', icon: '🦁', ar: 'الأسد', en: 'Lion', bg: 'linear-gradient(135deg, #f59e0b, #b45309)' },
  { id: 'falcon', icon: '🦅', ar: 'الصقر', en: 'Falcon', bg: 'linear-gradient(135deg, #06b6d4, #0e7490)' },
  { id: 'crescent', icon: '🌙', ar: 'الهلال', en: 'Crescent', bg: 'linear-gradient(135deg, #6366f1, #312e81)' },
  { id: 'book', icon: '📖', ar: 'المصحف', en: 'Book', bg: 'linear-gradient(135deg, #10b981, #065f46)' },
  { id: 'star', icon: '⭐', ar: 'النجم', en: 'Star', bg: 'linear-gradient(135deg, #fbbf24, #d97706)' },
  { id: 'lantern', icon: '🏮', ar: 'الفانوس', en: 'Lantern', bg: 'linear-gradient(135deg, #f43f5e, #9f1239)' },
  { id: 'shield', icon: '🛡️', ar: 'الدرع', en: 'Shield', bg: 'linear-gradient(135deg, #8b5cf6, #4c1d95)' },
];

const COMPANIONS = [
  {
    id: 'siraj', icon: '🌟', ar: 'سراج', en: 'Siraj',
    cheersAr: ['أحسنت! خطوة واثقة نحو القمة!', 'ما شاء الله! سرعة وتركيز رائع!', 'أبدعت! واصل هذا التألق!'],
    cheersEn: ['Well done! A confident step forward!', 'Great focus and speed!', 'Awesome! Keep shining!'],
    winAr: 'مبارك الفوز! سراج فخور بأدائك الرائع!',
    winEn: 'Victory is yours! Siraj is proud of you!',
  },
  {
    id: 'noor', icon: '💡', ar: 'نور', en: 'Noor',
    cheersAr: ['إجابة منيرة! علمك يتألق!', 'رائع! ذكاء وسرعة بديهة!', 'بارك الله في فهمك!'],
    cheersEn: ['Bright answer! Your knowledge shines!', 'Brilliant and quick!', 'Keep that light glowing!'],
    winAr: 'انتصار مشرق! أحسنت يا نجم المعرفة!',
    winEn: 'A shining victory! Well played!',
  },
  {
    id: 'hakeem', icon: '🦉', ar: 'حكيم', en: 'Hakeem',
    cheersAr: ['اختيار حكيم ومتقن!', 'تثبت في إجابتك — ممتاز!', 'علم راسخ وإجابة موفقة!'],
    cheersEn: ['A wise and steady choice!', 'Spot-on reasoning!', 'Solid knowledge!'],
    winAr: 'فوز مستحق بحكمتك وتركيزك!',
    winEn: 'A well-earned victory through wisdom!',
  },
  {
    id: 'badr', icon: '🌙', ar: 'بدر', en: 'Badr',
    cheersAr: ['ممتاز! مضيء كالبدر!', 'رائع جداً، إلى الأمام!', 'إصابة دقيقة ما شاء الله!'],
    cheersEn: ['Shining bright like the full moon!', 'Spot on, keep going!', 'Amazing accuracy!'],
    winAr: 'مبارك! أتممت السباق كالبدر في كماله!',
    winEn: 'Congratulations! You completed the race brightly!',
  },
];

const HIFZ_SURAH_TRACKER = [
  { id: 'fatihah', ar: 'سورة الفاتحة', en: 'Al-Fatihah', meta: '7 آيات' },
  { id: 'ikhlas', ar: 'سورة الإخلاص', en: 'Al-Ikhlas', meta: '4 آيات' },
  { id: 'falaq', ar: 'سورة الفلق', en: 'Al-Falaq', meta: '5 آيات' },
  { id: 'nas', ar: 'سورة الناس', en: 'An-Nas', meta: '6 آيات' },
  { id: 'kawthar', ar: 'سورة الكوثر', en: 'Al-Kawthar', meta: '3 آيات' },
  { id: 'asr', ar: 'سورة العصر', en: 'Al-Asr', meta: '3 آيات' },
  { id: 'nasr', ar: 'سورة النصر', en: 'An-Nasr', meta: '3 آيات' },
  { id: 'kafirun', ar: 'سورة الكافرون', en: 'Al-Kafirun', meta: '6 آيات' },
  { id: 'quraysh', ar: 'سورة قريش', en: 'Quraysh', meta: '4 آيات' },
  { id: 'maun', ar: 'سورة الماعون', en: 'Al-Ma’un', meta: '7 آيات' },
  { id: 'duha', ar: 'سورة الضحى', en: 'Ad-Duha', meta: '11 آية' },
  { id: 'juz-amma', ar: 'جزء عمّ (مراجعة)', en: 'Juz Amma Review', meta: 'الجزء 30' },
];

const HIFZ_TRAINING_MODES = [
  { id: 'complete-ayah', icon: '✍️', ar: 'أكمل الآية', en: 'Complete Verse', descAr: 'أكمل الكلمة الناقصة في الآيات القصيرة', descEn: 'Finish the missing word in short verses' },
  { id: 'order-ayat', icon: '🔢', ar: 'رتّب الآيات', en: 'Order Verses', descAr: 'رتّب آيات السورة القصيرة بالتسلسل الصحيح', descEn: 'Put short Surah verses in sequence' },
  { id: 'mutashabihat', icon: '🔎', ar: 'الآيات المتشابهة', en: 'Similar Verses', descAr: 'ميّز بين نهايات ومطالع الآيات المتشابهة', descEn: 'Distinguish similar verse openings & endings' },
  { id: 'identify-surah', icon: '📖', ar: 'حدّد السورة', en: 'Identify Surah', descAr: 'تعرّف على السورة التي وردت فيها الآية', descEn: 'Identify which Surah contains the verse' },
];

const HIFZ_QUESTIONS = [
  { id: 9001, hifzType: 'complete-ayah', category: 'القرآن', difficulty: 'سهل', type: 'complete', question: 'أكمل الآية: «قُلْ هُوَ اللَّهُ أَحَدٌ * اللَّهُ ...»', options: ['الصَّمَدُ', 'الْعَزِيزُ', 'الْغَفُورُ', 'الرَّحِيمُ'], correct: 0, source: 'سورة الإخلاص، الآية 2', explanation: 'الآية الثانية من سورة الإخلاص: «اللَّهُ الصَّمَدُ».', en: { question: 'Complete the verse: “Qul Huwa Allahu Ahad * Allahu ...”', options: ['As-Samad', 'Al-Aziz', 'Al-Ghafur', 'Ar-Rahim'] } },
  { id: 9002, hifzType: 'complete-ayah', category: 'القرآن', difficulty: 'سهل', type: 'complete', question: 'أكمل الآية: «وَالْعَصْرِ * إِنَّ الْإِنسَانَ لَفِي ...»', options: ['نِعْمَةٍ', 'خُسْرٍ', 'سَعَادَةٍ', 'غَفْلَةٍ'], correct: 1, source: 'سورة العصر، الآية 2', explanation: 'الآية الثانية من سورة العصر: «إِنَّ الْإِنسَانَ لَفِي خُسْرٍ».', en: { question: 'Complete the verse: “Wal-Asr * Innal-insana lafi ...”', options: ['Ni’matin', 'Khusrin', 'Sa’adatin', 'Ghaflatin'] } },
  { id: 9003, hifzType: 'complete-ayah', category: 'القرآن', difficulty: 'سهل', type: 'complete', question: 'أكمل الآية: «إِذَا جَاءَ نَصْرُ اللَّهِ وَ...»', options: ['الْبَرَكَةُ', 'النُّورُ', 'الْفَتْحُ', 'الْيُسْرُ'], correct: 2, source: 'سورة النصر، الآية 1', explanation: 'مطلع سورة النصر: «إِذَا جَاءَ نَصْرُ اللَّهِ وَالْفَتْحُ».', en: { question: 'Complete the verse: “Idha ja’a nasrullahi wal- ...”', options: ['Barakah', 'Nur', 'Fath', 'Yusr'] } },
  { id: 9004, hifzType: 'complete-ayah', category: 'القرآن', difficulty: 'سهل', type: 'complete', question: 'أكمل الآية: «قُلْ أَعُوذُ بِرَبِّ النَّاسِ * مَلِكِ ...»', options: ['السَّمَاءِ', 'الْمُلْكِ', 'الْخَلْقِ', 'النَّاسِ'], correct: 3, source: 'سورة الناس، الآية 2', explanation: 'الآية الثانية من سورة الناس: «مَلِكِ النَّاسِ».', en: { question: 'Complete the verse: “Qul a’udhu bi-Rabbin-nas * Maliki ...”', options: ['As-Sama’', 'Al-Mulk', 'Al-Khalq', 'An-Nas'] } },
  { id: 9005, hifzType: 'complete-ayah', category: 'القرآن', difficulty: 'سهل', type: 'complete', question: 'أكمل الآية: «تَبَّتْ يَدَا أَبِي لَهَبٍ وَ...»', options: ['تَبَّ', 'خَسِرَ', 'ذَهَبَ', 'نَدِمَ'], correct: 0, source: 'سورة المسد، الآية 1', explanation: 'الآية الأولى من سورة المسد: «تَبَّتْ يَدَا أَبِي لَهَبٍ وَتَبَّ».', en: { question: 'Complete the verse: “Tabbat yada Abi Lahabin wa ...”', options: ['Tabb', 'Khasira', 'Dhahaba', 'Nadima'] } },

  { id: 9006, hifzType: 'order-ayat', category: 'القرآن', difficulty: 'سهل', type: 'order', question: 'رتّب آيات سورة الإخلاص من الآية 1 إلى الآية 4:', options: ['«لَمْ يَلِدْ وَلَمْ يُولَدْ»', '«قُلْ هُوَ اللَّهُ أَحَدٌ»', '«وَلَمْ يَكُن لَّهُ كُفُوًا أَحَدٌ»', '«اللَّهُ الصَّمَدُ»'], correct: 0, correctOrder: [1, 3, 0, 2], source: 'سورة الإخلاص، الآيات 1–4', explanation: 'ترتيب سورة الإخلاص: قُلْ هُوَ اللَّهُ أَحَدٌ ← اللَّهُ الصَّمَدُ ← لَمْ يَلِدْ وَلَمْ يُولَدْ ← وَلَمْ يَكُن لَّهُ كُفُوًا أَحَدٌ.', en: { question: 'Order the verses of Surah Al-Ikhlas from verse 1 to 4:', options: ['Lam yalid wa lam yulad', 'Qul Huwa Allahu Ahad', 'Wa lam yakun lahu kufuwan ahad', 'Allahu as-Samad'] } },
  { id: 9007, hifzType: 'order-ayat', category: 'القرآن', difficulty: 'سهل', type: 'order', question: 'رتّب آيات سورة قريش من الآية 1 إلى الآية 4:', options: ['«فَلْيَعْبُدُوا رَبَّ هَٰذَا الْبَيْتِ»', '«لِإِيلَافِ قُرَيْشٍ»', '«الَّذِي أَطْعَمَهُم مِّن جُوعٍ وَآمَنَهُم مِّنْ خَوْفٍ»', '«إِيلَافِهِمْ رِحْلَةَ الشِّتَاءِ وَالصَّيْفِ»'], correct: 0, correctOrder: [1, 3, 0, 2], source: 'سورة قريش، الآيات 1–4', explanation: 'ترتيب سورة قريش: لإيلاف قريش ← إيلافهم رحلة الشتاء والصيف ← فليعبدوا رب هذا البيت ← الذي أطعمهم من جوع وآمنهم من خوف.', en: { question: 'Order the verses of Surah Quraysh from verse 1 to 4:', options: ['Fal-ya’budu Rabba hadhal-bayt', 'Li-ilafi Quraysh', 'Alladhi at’amahum min ju’in...', 'Ilafihim rihlatash-shita’i was-sayf'] } },
  { id: 9008, hifzType: 'order-ayat', category: 'القرآن', difficulty: 'سهل', type: 'order', question: 'رتّب آيات سورة العصر من الأولى إلى الثالثة:', options: ['«إِلَّا الَّذِينَ آمَنُوا وَعَمِلُوا الصَّالِحَاتِ وَتَوَاصَوْا بِالْحَقِّ وَتَوَاصَوْا بِالصَّبْرِ»', '«وَالْعَصْرِ»', '«إِنَّ الْإِنسَانَ لَفِي خُسْرٍ»'], correct: 0, correctOrder: [1, 2, 0], source: 'سورة العصر، الآيات 1–3', explanation: 'سورة العصر ثلاث آيات تبدأ بالقسم بالعصر ثم بيان خسران الإنسان إلا أهل الإيمان والعمل الصالح والتواصي.', en: { question: 'Order the three verses of Surah Al-Asr (1 to 3):', options: ['Illal-ladhina amanu wa amilus-salihat...', 'Wal-Asr', 'Innal-insana lafi khusr'] } },
  { id: 9009, hifzType: 'order-ayat', category: 'القرآن', difficulty: 'متوسط', type: 'order', question: 'رتّب أول أربع آيات من سورة التين (من الآية 1 إلى 4):', options: ['«وَهَٰذَا الْبَلَدِ الْأَمِينِ»', '«وَالتِّينِ وَالزَّيْتُونِ»', '«لَقَدْ خَلَقْنَا الْإِنسَانَ فِي أَحْسَنِ تَقْوِيمٍ»', '«وَطُورِ سِينِينَ»'], correct: 0, correctOrder: [1, 3, 0, 2], source: 'سورة التين، الآيات 1–4', explanation: 'أول أربع آيات: والتين والزيتون ← وطور سينين ← وهذا البلد الأمين ← لقد خلقنا الإنسان في أحسن تقويم.', en: { question: 'Order the first 4 verses of Surah At-Tin (1 to 4):', options: ['Wa hadhal-baladil-amin', 'Wat-tini waz-zaytun', 'Laqad khalaqnal-insana fi ahsani taqwim', 'Wa turi sinin'] } },
  { id: 9010, hifzType: 'order-ayat', category: 'القرآن', difficulty: 'سهل', type: 'order', question: 'رتّب آيات سورة النصر من الأولى إلى الثالثة:', options: ['«فَسَبِّحْ بِحَمْدِ رَبِّكَ وَاسْتَغْفِرْهُ ۚ إِنَّهُ كَانَ تَوَّابًا»', '«إِذَا جَاءَ نَصْرُ اللَّهِ وَالْفَتْحُ»', '«وَرَأَيْتَ النَّاسَ يَدْخُلُونَ فِي دِينِ اللَّهِ أَفْوَاجًا»'], correct: 0, correctOrder: [1, 2, 0], source: 'سورة النصر، الآيات 1–3', explanation: 'ترتيب سورة النصر يبدأ بمجيء نصر الله والفتح، ثم دخول الناس أفواجاً، ثم الأمر بالتسبيح والاستغفار.', en: { question: 'Order the three verses of Surah An-Nasr (1 to 3):', options: ['Fa-sabbih bihamdi Rabbika wastaghfirh...', 'Idha ja’a nasrullahi wal-fath', 'Wa ra’aytan-nasa yadkhuluna fi dinillahi afwaja'] } },

  { id: 9011, hifzType: 'mutashabihat', category: 'القرآن', difficulty: 'سهل', type: 'mcq', question: 'ما الختام الصحيح للآية الأخيرة في سورة الكافرون: «لَكُمْ دِينُكُمْ...»؟', options: ['وَلِيَ دِينِ', 'وَلَنَا دِينُنَا', 'وَلَكُمْ أَعْمَالُكُمْ', 'وَاللَّهُ يَحْكُمُ بَيْنَنَا'], correct: 0, source: 'سورة الكافرون، الآية 6', explanation: 'ختام سورة الكافرون في الآية 6: «لَكُمْ دِينُكُمْ وَلِيَ دِينِ».', en: { question: 'What is the exact ending of the last verse of Surah Al-Kafirun: “Lakum dinukum...”?', options: ['Wa liya din', 'Wa lana dinuna', 'Wa lakum a’malukum', 'Wallahu yahkumu baynana'] } },
  { id: 9012, hifzType: 'mutashabihat', category: 'القرآن', difficulty: 'سهل', type: 'mcq', question: 'في أي سورة قصيرة ورد قوله تعالى: «فَصَلِّ لِرَبِّكَ وَانْحَرْ»؟', options: ['سورة الماعون', 'سورة الكوثر', 'سورة الضحى', 'سورة الشرح'], correct: 1, source: 'سورة الكوثر، الآية 2', explanation: 'وردت الآية الكريمة «فَصَلِّ لِرَبِّكَ وَانْحَرْ» في سورة الكوثر، الآية 2.', en: { question: 'In which short Surah does the verse “Fa-salli li-Rabbika wanhar” appear?', options: ['Surah Al-Ma’un', 'Surah Al-Kawthar', 'Surah Ad-Duha', 'Surah Ash-Sharh'] } },
  { id: 9013, hifzType: 'mutashabihat', category: 'القرآن', difficulty: 'متوسط', type: 'mcq', question: 'في المتشابهات: كم مرة وردت آية «وَلَا أَنتُمْ عَابِدُونَ مَا أَعْبُدُ» بلفظها في سورة الكافرون؟', options: ['مرة واحدة', 'مرتين', 'ثلاث مرات', 'أربع مرات'], correct: 1, source: 'سورة الكافرون، الآيتان 3 و5', explanation: 'تكررت هذه الآية مرتين في سورة الكافرون في الموضعين 3 و5.', en: { question: 'In Al-Kafirun, how many times is “Wa la antum abiduna ma a’bud” repeated?', options: ['Once', 'Twice', 'Three times', 'Four times'] } },
  { id: 9014, hifzType: 'mutashabihat', category: 'القرآن', difficulty: 'متوسط', type: 'mcq', question: 'ورد «أَلَمْ تَرَ كَيْفَ فَعَلَ رَبُّكَ بِأَصْحَابِ الْفِيلِ» في سورة الفيل؛ فأي سورة ورد فيها «أَلَمْ تَرَ كَيْفَ فَعَلَ رَبُّكَ بِعَادٍ»؟', options: ['سورة القارعة', 'سورة العاديات', 'سورة الفجر', 'سورة الغاشية'], correct: 2, source: 'سورة الفجر، الآية 6', explanation: 'ورد قوله تعالى «أَلَمْ تَرَ كَيْفَ فَعَلَ رَبُّكَ بِعَادٍ» في سورة الفجر، الآية 6.', en: { question: '“Alam tara kayfa fa’ala Rabbuka bi-Adin” appears in which Surah (distinct from Surah Al-Fil)?', options: ['Surah Al-Qari’ah', 'Surah Al-Adiyat', 'Surah Al-Fajr', 'Surah Al-Ghashiyah'] } },
  { id: 9015, hifzType: 'mutashabihat', category: 'القرآن', difficulty: 'سهل', type: 'mcq', question: 'ما الكلمة الأخيرة في سورة الشرح: «فَإِذَا فَرَغْتَ فَانصَبْ * وَإِلَىٰ رَبِّكَ...»؟', options: ['فَاشْكُرْ', 'فَاسْجُدْ', 'فَارْجِعْ', 'فَارْغَبْ'], correct: 3, source: 'سورة الشرح، الآيتان 7–8', explanation: 'ختام سورة الشرح: «وَإِلَىٰ رَبِّكَ فَارْغَب».', en: { question: 'What is the final word in Surah Ash-Sharh: “Wa ila Rabbika...”?', options: ['Fashkur', 'Fasjud', 'Farji’', 'Farghab'] } },

  { id: 9016, hifzType: 'identify-surah', category: 'القرآن', difficulty: 'سهل', type: 'mcq', question: 'حدّد السورة التي ورد فيها قوله تعالى: «فَوَيْلٌ لِّلْمُصَلِّينَ * الَّذِينَ هُمْ عَن صَلَاتِهِمْ سَاهُونَ»:', options: ['سورة الماعون', 'سورة الكوثر', 'سورة العصر', 'سورة الهمزة'], correct: 0, source: 'سورة الماعون، الآيتان 4–5', explanation: 'وردت الآيتان في سورة الماعون (الآيتان 4 و5).', en: { question: 'Identify the Surah containing: “Fawaylun lil-musallin * Alladhina hum an salatihim sahun”:', options: ['Surah Al-Ma’un', 'Surah Al-Kawthar', 'Surah Al-Asr', 'Surah Al-Humazah'] } },
  { id: 9017, hifzType: 'identify-surah', category: 'القرآن', difficulty: 'سهل', type: 'mcq', question: 'حدّد السورة التي ورد فيها قوله تعالى: «أَلَمْ يَجِدْكَ يَتِيمًا فَآوَىٰ»:', options: ['سورة الشرح', 'سورة الضحى', 'سورة التين', 'سورة العلق'], correct: 1, source: 'سورة الضحى، الآية 6', explanation: 'وردت هذه الآية في سورة الضحى، الآية 6.', en: { question: 'Identify the Surah containing: “Alam yajidka yatiman fa-awa”:', options: ['Surah Ash-Sharh', 'Surah Ad-Duha', 'Surah At-Tin', 'Surah Al-Alaq'] } },
  { id: 9018, hifzType: 'identify-surah', category: 'القرآن', difficulty: 'متوسط', type: 'mcq', question: 'حدّد السورة التي تبدأ بقوله تعالى: «لَا أُقْسِمُ بِهَٰذَا الْبَلَدِ»:', options: ['سورة الفجر', 'سورة الشمس', 'سورة البلد', 'سورة الليل'], correct: 2, source: 'سورة البلد، الآية 1', explanation: 'مطلع سورة البلد: «لَا أُقْسِمُ بِهَٰذَا الْبَلَدِ» أي مكة المكرمة.', en: { question: 'Identify the Surah that begins with: “La uqsimu bi-hadhal-balad”:', options: ['Surah Al-Fajr', 'Surah Ash-Shams', 'Surah Al-Balad', 'Surah Al-Layl'] } },
  { id: 9019, hifzType: 'identify-surah', category: 'القرآن', difficulty: 'سهل', type: 'mcq', question: 'حدّد السورة التي ورد فيها قوله تعالى: «فَأَمَّا مَن ثَقُلَتْ مَوَازِينُهُ * فَهُوَ فِي عِيشَةٍ رَّاضِيَةٍ»:', options: ['سورة الزلزلة', 'سورة العاديات', 'سورة التكاثر', 'سورة القارعة'], correct: 3, source: 'سورة القارعة، الآيتان 6–7', explanation: 'وردتا في سورة القارعة، الآيتان 6 و7.', en: { question: 'Identify the Surah containing: “Fa-amma man thaqulat mawazinuhu * Fahuwa fi \'ishatin radiyah”:', options: ['Surah Az-Zalzalah', 'Surah Al-Adiyat', 'Surah At-Takathur', 'Surah Al-Qari’ah'] } },
  { id: 9020, hifzType: 'identify-surah', category: 'القرآن', difficulty: 'سهل', type: 'mcq', question: 'حدّد السورة التي تبدأ بقوله تعالى: «أَلْهَاكُمُ التَّكَاثُرُ * حَتَّىٰ زُرْتُمُ الْمَقَابِرَ»:', options: ['سورة التكاثر', 'سورة العصر', 'سورة الهمزة', 'سورة الفيل'], correct: 0, source: 'سورة التكاثر، الآيتان 1–2', explanation: 'مطلع سورة التكاثر: «أَلْهَاكُمُ التَّكَاثُرُ * حَتَّىٰ زُرْتُمُ الْمَقَابِرَ».', en: { question: 'Identify the Surah that begins with: “Alhakumut-takathur * Hatta zurtumul-maqabir”:', options: ['Surah At-Takathur', 'Surah Al-Asr', 'Surah Al-Humazah', 'Surah Al-Fil'] } },
];

const DAILY_QUESTS = [
  { id: 'play1', target: 1, rewardXp: 30, ar: 'العب سباقاً واحداً اليوم', en: 'Play 1 race today' },
  { id: 'correct10', target: 10, rewardXp: 50, ar: 'أجب 10 إجابات صحيحة اليوم', en: 'Answer 10 questions correctly today' },
  { id: 'daily1', target: 1, rewardXp: 60, ar: 'أكمل تحدي اليوم', en: 'Complete today’s Daily Challenge' },
];

const WHEEL_SEGMENTS = [
  { id: 'xp25', type: 'xp', value: 25, ar: '+25 نقطة خبرة', en: '+25 XP' },
  { id: 'xp50', type: 'xp', value: 50, ar: '+50 نقطة خبرة', en: '+50 XP' },
  { id: 'skip1', type: 'power', key: 'skip', value: 1, ar: 'تعزيز تخطّ +1 ↷', en: '+1 Skip Booster ↷' },
  { id: 'xp100', type: 'xp', value: 100, ar: '+100 نقطة خبرة', en: '+100 XP' },
  { id: 'freeze1', type: 'power', key: 'freeze', value: 1, ar: 'تعزيز تجميد +1 ❄️', en: '+1 Freeze Booster ❄️' },
  { id: 'double1', type: 'power', key: 'double', value: 1, ar: 'تعزيز مضاعفة +1 ×2', en: '+1 Double Booster ×2' },
];

const CAMPAIGN_CHAPTERS = [
  { id: 1, from: 1, to: 10, title: 'الفصل 1: بدايات طالب العلم', difficulty: 'سهل', badgeClass: '', questionCount: 5, passRatio: 0.6 },
  { id: 2, from: 11, to: 20, title: 'الفصل 2: نور المعرفة', difficulty: 'سهل إلى متوسط', badgeClass: '', questionCount: 6, passRatio: 0.65 },
  { id: 3, from: 21, to: 30, title: 'الفصل 3: مضمار الحفّاظ', difficulty: 'متوسط', badgeClass: 'medium', questionCount: 7, passRatio: 0.7 },
  { id: 4, from: 31, to: 40, title: 'الفصل 4: تحدي العلماء', difficulty: 'متوسط متقدّم', badgeClass: 'medium', questionCount: 8, passRatio: 0.75 },
  { id: 5, from: 41, to: 50, title: 'الفصل 5: قمة الأبطال', difficulty: 'صعب', badgeClass: 'hard', questionCount: 10, passRatio: 0.8 },
];

const LEAGUES = [
  { id: 'iron', name: 'حديد', en: 'Iron', icon: '🔩', promoteAt: 100, safeAt: 0 },
  { id: 'bronze', name: 'برونز', en: 'Bronze', icon: '🥉', promoteAt: 140, safeAt: 40 },
  { id: 'silver', name: 'فضة', en: 'Silver', icon: '🥈', promoteAt: 180, safeAt: 60 },
  { id: 'gold', name: 'ذهب', en: 'Gold', icon: '🥇', promoteAt: 220, safeAt: 80 },
  { id: 'platinum', name: 'بلاتين', en: 'Platinum', icon: '💠', promoteAt: 260, safeAt: 100 },
  { id: 'diamond', name: 'ماسي', en: 'Diamond', icon: '💎', promoteAt: 320, safeAt: 130 },
  { id: 'master', name: 'أستاذ', en: 'Master', icon: '🎖️', promoteAt: 400, safeAt: 160 },
  { id: 'champion', name: 'بطل', en: 'Champion', icon: '👑', promoteAt: null, safeAt: 200 },
];

const TITLES = [
  { min: 0, title: 'طالب علم' },
  { min: 100, title: 'قارئ صاعد' },
  { min: 250, title: 'حافظ' },
  { min: 500, title: 'عالم صغير' },
  { min: 1000, title: 'إمام المعرفة' },
  { min: 2000, title: 'شيخ السباق' },
];

const ACHIEVEMENTS = [
  { id: 'first-win', icon: '🏆', title: 'أول فوز', desc: 'فُز بأول سباق' },
  { id: 'streak-3', icon: '🔥', title: 'سلسلة نارية', desc: '3 إجابات صحيحة متتالية' },
  { id: 'perfect', icon: '💯', title: 'علامة كاملة', desc: 'أجب كل أسئلة السباق إجابة صحيحة' },
  { id: 'daily', icon: '📅', title: 'تحدي اليوم', desc: 'أكمل التحدي اليومي' },
  { id: 'races-10', icon: '🎖️', title: 'متسابق مخضرم', desc: 'أكمل 10 سباقات' },
  { id: 'xp-500', icon: '💎', title: 'جامع النقاط', desc: 'اجمع 500 نقطة خبرة' },
  { id: 'champion', icon: '👑', title: 'بطل البطولة', desc: 'فُز ببطولة كاملة' },
];

const TOURNAMENT_OPPONENTS = ['سراج', 'حافظ', 'قارئ'];
const OPPONENT_EN = { 'سراج': 'Siraj', 'حافظ': 'Hafiz', 'قارئ': 'Qari', 'تحدي اليوم': 'Daily Challenge' };
const BOT_ACCURACY = { 'سهل': 0.85, 'متوسط': 0.65, 'صعب': 0.45 };
const TYPE_LABELS = { mcq: 'اختيار من متعدد', boolean: 'صح أم خطأ', order: 'رتّب بالترتيب', complete: 'أكمل الآية / الحديث' };
const TYPE_EN = { mcq: 'Multiple Choice', boolean: 'True / False', order: 'Put in Order', complete: 'Complete Verse / Hadith' };
const CAT_EN = { 'القرآن': 'Quran', 'الفقه': 'Fiqh', 'السيرة': 'Seerah', 'الحديث': 'Hadith', 'التاريخ': 'History', 'العقيدة': 'Aqeedah' };
const DIFF_EN = { 'سهل': 'Easy', 'متوسط': 'Medium', 'صعب': 'Hard', 'سهل إلى متوسط': 'Easy to Medium', 'متوسط متقدّم': 'Upper Medium' };
const TITLE_EN = {
  'طالب علم': 'Seeker of Knowledge',
  'قارئ صاعد': 'Rising Reader',
  'حافظ': 'Hafiz',
  'عالم صغير': 'Young Scholar',
  'إمام المعرفة': 'Knowledge Leader',
  'شيخ السباق': 'Master of the Race',
};
const ACH_EN = {
  'first-win': { title: 'First Victory', desc: 'Win your first race' },
  'streak-3': { title: 'Hot Streak', desc: '3 correct answers in a row' },
  'perfect': { title: 'Perfect Score', desc: 'Answer all race questions correctly' },
  'daily': { title: 'Daily Challenge', desc: 'Complete the Daily Challenge' },
  'races-10': { title: 'Veteran Racer', desc: 'Complete 10 races' },
  'xp-500': { title: 'XP Collector', desc: 'Collect 500 experience points' },
  'champion': { title: 'Tournament Champion', desc: 'Win a full tournament' },
};
const CHAPTER_EN = {
  1: 'Chapter 1: Foundations of Knowledge',
  2: 'Chapter 2: Light of Understanding',
  3: 'Chapter 3: Track of Memorizers',
  4: 'Chapter 4: Scholars’ Challenge',
  5: 'Chapter 5: Champions’ Summit',
};
const LETTERS = ['أ', 'ب', 'ج', 'د', 'هـ', 'و'];
const LETTERS_EN = ['A', 'B', 'C', 'D', 'E', 'F'];

const I18N = {
  ar: {
    brandName: 'سباق المعلومات',
    brandTag: 'المعرفة أسرع مما تتوقع',
    heroTitle: 'كل إجابة صحيحة<br /><span>خطوة إلى الأمام.</span>',
    heroDesc: 'اختبر معلوماتك الإسلامية في سباق سريع ضد الكمبيوتر. أجب بثقة، راقب مضمارك، واصل إلى الراية قبل منافسك.',
    startRace: 'ابدأ السباق',
    playGuest: 'العب كضيف',
    howToPlay: 'كيف تُلعب؟',
    questionsLabel: 'أسئلة',
    secondsLabel: 'ثانية',
    quickProfile: 'ملفك السريع',
    xpLabel: 'الخبرة',
    winsLabel: 'انتصارات',
    accuracyLabel: 'دقة الإجابة',
    bestStreakLabel: 'أفضل سلسلة',
    ourApps: '📱 تطبيقاتنا',
    chooseMode: 'اختر نمط اللعب',
    modeSectionNote: 'الحملة الفردية والتدريب والتحدي اليومي تعمل دون إنترنت — وأوضاع الأونلاين متاحة عند الاتصال',
    modeReady: 'جاهز',
    modeTrainingTitle: 'تدريب ضد الكمبيوتر',
    modeTrainingDesc: 'سباق 10 أسئلة ضد سراج، كل سؤال 15 ثانية.',
    modeTimeTrialTitle: 'سباق الزمن',
    modeTimeTrialDesc: 'كم إجابة صحيحة تستطيع قبل انتهاء الوقت؟ 15 ثانية لكل سؤال، بلا قدرات.',
    modeTimeTrialStatus: '60 أو 120 ثانية',
    modeTimeTrial60: '60 ثانية',
    modeTimeTrial120: '120 ثانية',
    modePlayNow: 'العب الآن <b>←</b>',
    modeCampaignTitle: 'الحملة الفردية',
    modeOpenMap: 'افتح الخريطة <b>←</b>',
    modeOnlineStatus: 'مطابقة عشوائية',
    modeOnlineTitle: 'سباق سريع عبر الإنترنت',
    modeOnlineDesc: 'ابحث عن منافس عشوائي والعب ضده لحظياً (يعمل عند ربط Supabase).',
    modeFindMatch: 'ابحث عن منافس <b>←</b>',
    modeTourneyStatus: '3 جولات',
    modeTourneyTitle: 'بطولة الموسم',
    modeTourneyDesc: 'ثلاث جولات إقصائية ضد سراج وحافظ وقارئ — فُز بها كلها لتصبح البطل.',
    modeStartTourney: 'ابدأ البطولة <b>←</b>',
    modeHifzTitle: 'اختبر حفظك',
    modeHifzDesc: 'أكمل الآية، رتّب الآيات، المتشابهات، وحدّد السورة — مع تتبّع السور المحفوظة.',
    modeStartHifz: 'ابدأ الحفظ <b>←</b>',
    modeRoomStatus: 'رمز ورابط دعوة',
    modeRoomTitle: 'غرفة الأصدقاء',
    modeRoomDesc: 'أنشئ غرفة خاصة برمز ورابط دعوة، أو انضم إلى غرفة صديقك.',
    modeOpenRoom: 'إنشاء / انضمام <b>←</b>',
    didYouKnow: 'هل تعلم؟',
    insightText: 'أول ما نزل من القرآن: ﴿اقْرَأْ بِاسْمِ رَبِّكَ الَّذِي خَلَقَ﴾ — سورة العلق، الآيات 1-5.',
    usedSources: 'المصادر المستخدمة',
    backHome: 'العودة للرئيسية',
    campaignEyebrow: 'مسار التعلّم المتدرج · يعمل دون إنترنت',
    campaignTitle: 'الحملة الفردية — 50 مستوى',
    hifzEyebrow: 'قرآن كريم · تدريب حفظ دون إنترنت',
    hifzTitle: 'اختبر حفظك — 4 أنواع تدريب',
    hifzMixedBtn: 'تدريب شامل ←',
    hifzTrackerTitle: 'تتبّع الأجزاء والسور القصيرة المحفوظة',
    hifzTrackerNote: 'اضغط على أي سورة أو جزء لتعليمها بعلامة «محفوظ ✓» وحفظ تقدّمك محلياً.',
    hifzBackBtn: 'اختبر حفظك',
    endRace: 'إنهاء السباق',
    questionWord: 'السؤال',
    ofWord: 'من',
    completedWord: 'مكتملة',
    opponentRole: 'الخصم',
    youLabel: 'أنت',
    sourceBtn: 'المصدر',
    reportBtn: '⚑ أبلغ عن خطأ',
    correctAnswerLabel: 'الإجابة الصحيحة',
    explanationLabel: 'الشرح',
    sourceLabel: 'المصدر',
    boostersLabel: 'تعزيزاتك',
    oncePerRace: 'مرة واحدة في كل سباق',
    boosterSkip: 'تخطّ',
    boosterFreeze: 'جمّد الخصم',
    boosterDouble: 'ضاعف التالية',
    raceTip: 'أجب قبل الخصم لتحصل على 10 نقاط بدلاً من 5.',
    pointsLabel: 'النقاط',
    correctAnswersLabel: 'إجابات صحيحة',
    avgTimeLabel: 'متوسط زمن الإجابة',
    campaignMapBtn: 'خريطة الحملة',
    shareResultBtn: 'شارك النتيجة',
    navHome: 'الرئيسية',
    navCampaign: 'الحملة',
    navRace: 'السباق',
    navStart: 'ابدأ',
    navRanks: 'الترتيب',
    navProfile: 'ملفي',
    modalGotIt: 'فهمت',
    spectateBtn: '👁️ مشاهدة',
    modeTeamsTitle: 'الفرق والتحالفات',
    modeTeamsDesc: 'أنشئ فريقك بشعار خاص أو انضم برمز، وخض معركة فريق ضد فريق.',
    modeOpenTeams: 'إدارة الفريق <b>←</b>',
    modeTeacherStatus: 'رمز 5 أرقام',
    modeTeacherTitle: 'وضع المعلم',
    modeTeacherDesc: 'أنشئ جلسة حية برمز من 5 أرقام لطلابك وتابع إجاباتهم مباشرة.',
    modeOpenTeacher: 'افتح الجلسة <b>←</b>',
    discoverEyebrow: 'تفاعلات الأسبوع',
    discoverTitle: 'اكتشف',
    discoverAllRanks: 'لوحة المتصدرين',
    discoverTopPlayersTitle: '🌟 أفضل لاعبي الأسبوع',
    discoverTrendingTitle: '🔥 المواضيع الرائجة',
    teacherEyebrow: 'فصل تفاعلي · محلي ومتزامن',
    teacherTitle: 'وضع المعلم — الجلسة الحية',
    teacherRoleHost: 'لوحة المعلم',
    teacherRoleStudent: 'انضمام طالب',
  },
  en: {
    brandName: 'Knowledge Race',
    brandTag: 'Knowledge faster than you expect',
    heroTitle: 'Every right answer<br /><span>is a step forward.</span>',
    heroDesc: 'Test your Islamic knowledge in a fast-paced trivia race against the computer. Answer with confidence, watch your track, and cross the finish line first.',
    startRace: 'Start Race',
    playGuest: 'Play as Guest',
    howToPlay: 'How to Play',
    questionsLabel: 'Questions',
    secondsLabel: 'Seconds',
    quickProfile: 'Quick Profile',
    xpLabel: 'Experience',
    winsLabel: 'Wins',
    accuracyLabel: 'Accuracy',
    bestStreakLabel: 'Best Streak',
    ourApps: '📱 Our Apps',
    chooseMode: 'Choose Game Mode',
    modeSectionNote: 'Solo Campaign, Practice, and Daily Challenge work offline — Online modes unlock when connected',
    modeReady: 'Ready',
    modeTrainingTitle: 'Practice vs Computer',
    modeTrainingDesc: 'A 10-question race against Siraj, 15 seconds per question.',
    modeTimeTrialTitle: 'Time Trial',
    modeTimeTrialDesc: 'How many correct answers before the clock runs out? 15 seconds per question, no powers.',
    modeTimeTrialStatus: '60 or 120 seconds',
    modeTimeTrial60: '60 seconds',
    modeTimeTrial120: '120 seconds',
    modePlayNow: 'Play Now <b>→</b>',
    modeCampaignTitle: 'Solo Campaign',
    modeOpenMap: 'Open Map <b>→</b>',
    modeOnlineStatus: 'Random Match',
    modeOnlineTitle: 'Quick Online Race',
    modeOnlineDesc: 'Find a random opponent and race live in real time (powered by Supabase).',
    modeFindMatch: 'Find Match <b>→</b>',
    modeTourneyStatus: '3 Rounds',
    modeTourneyTitle: 'Season Tournament',
    modeTourneyDesc: 'Three knockout rounds against Siraj, Hafiz, and Qari — win them all to become champion.',
    modeStartTourney: 'Start Tournament <b>→</b>',
    modeHifzTitle: 'Test Your Hifz',
    modeHifzDesc: 'Complete verse, order verses, similar verses, and identify the Surah — with saved Surah tracking.',
    modeStartHifz: 'Start Hifz <b>→</b>',
    modeRoomStatus: 'Code & Invite Link',
    modeRoomTitle: 'Friends Room',
    modeRoomDesc: 'Create a private room with a code and invite link, or join a friend’s room.',
    modeOpenRoom: 'Create / Join <b>→</b>',
    didYouKnow: 'Did You Know?',
    insightText: 'The first verses revealed of the Quran: “Read in the name of your Lord who created” — Surah Al-Alaq, 1–5.',
    usedSources: 'Sources Used',
    backHome: 'Back to Home',
    campaignEyebrow: 'Progressive Learning Path · Works Offline',
    campaignTitle: 'Solo Campaign — 50 Levels',
    hifzEyebrow: 'Noble Quran · Offline Memorization Drill',
    hifzTitle: 'Test Your Hifz — 4 Practice Modes',
    hifzMixedBtn: 'Mixed Practice →',
    hifzTrackerTitle: 'Track Memorized Juz & Short Surahs',
    hifzTrackerNote: 'Tap any Surah or Juz to mark it as “Memorized ✓” and save locally.',
    hifzBackBtn: 'Test Your Hifz',
    endRace: 'End Race',
    questionWord: 'Question',
    ofWord: 'of',
    completedWord: 'done',
    opponentRole: 'Opponent',
    youLabel: 'You',
    sourceBtn: 'Source',
    reportBtn: '⚑ Report an Error',
    correctAnswerLabel: 'Correct Answer',
    explanationLabel: 'Explanation',
    sourceLabel: 'Source',
    boostersLabel: 'Boosters',
    oncePerRace: 'Once per race',
    boosterSkip: 'Skip',
    boosterFreeze: 'Freeze Opponent',
    boosterDouble: 'Double Next',
    raceTip: 'Answer before your opponent to earn 10 points instead of 5.',
    pointsLabel: 'Score',
    correctAnswersLabel: 'Correct Answers',
    avgTimeLabel: 'Avg. Response',
    campaignMapBtn: 'Campaign Map',
    shareResultBtn: 'Share Result',
    navHome: 'Home',
    navCampaign: 'Campaign',
    navRace: 'Race',
    navStart: 'Start',
    navRanks: 'Ranks',
    navProfile: 'Profile',
    modalGotIt: 'Got it',
    spectateBtn: '👁️ Watch',
    modeTeamsTitle: 'Teams & Clans',
    modeTeamsDesc: 'Create a team with an avatar emblem or join by code, and play Team vs Team battles.',
    modeOpenTeams: 'Manage Team <b>→</b>',
    modeTeacherStatus: '5-Digit Code',
    modeTeacherTitle: 'Teacher Mode',
    modeTeacherDesc: 'Host a live 5-digit classroom session and track student answers live.',
    modeOpenTeacher: 'Open Session <b>→</b>',
    discoverEyebrow: 'Weekly Highlights',
    discoverTitle: 'Discover',
    discoverAllRanks: 'Leaderboard',
    discoverTopPlayersTitle: '🌟 Top Players This Week',
    discoverTrendingTitle: '🔥 Trending Topics',
    teacherEyebrow: 'Interactive Class · Local & Synced',
    teacherTitle: 'Teacher Mode — Live Session',
    teacherRoleHost: 'Teacher Host',
    teacherRoleStudent: 'Join as Student',
  },
};

const ui = {
  shell: document.querySelector('#appShell'),
  home: document.querySelector('#homeScreen'),
  campaign: document.querySelector('#campaignScreen'),
  hifz: document.querySelector('#hifzScreen'),
  teacher: document.querySelector('#teacherScreen'),
  race: document.querySelector('#raceScreen'),
  result: document.querySelector('#resultScreen'),
  campaignChapters: document.querySelector('#campaignChapters'),
  campaignSummaryBar: document.querySelector('#campaignSummaryBar'),
  playNextCampaignBtn: document.querySelector('#playNextCampaignBtn'),
  hifzModesGrid: document.querySelector('#hifzModesGrid'),
  hifzTrackerGrid: document.querySelector('#hifzTrackerGrid'),
  hifzSavedCounter: document.querySelector('#hifzSavedCounter'),
  teacherHostPanel: document.querySelector('#teacherHostPanel'),
  teacherStudentPanel: document.querySelector('#teacherStudentPanel'),
  teacherRoleHostBtn: document.querySelector('#teacherRoleHostBtn'),
  teacherRoleStudentBtn: document.querySelector('#teacherRoleStudentBtn'),
  discoverTopPlayers: document.querySelector('#discoverTopPlayers'),
  discoverTrendingTopics: document.querySelector('#discoverTrendingTopics'),
  resultPrimaryBtn: document.querySelector('#resultPrimaryBtn'),
  resultCampaignBtn: document.querySelector('#resultCampaignBtn'),
  resultHifzBtn: document.querySelector('#resultHifzBtn'),
  kidsModeBanner: document.querySelector('#kidsModeBanner'),
  spectatorBanner: document.querySelector('#spectatorBanner'),
  teamBattleBanner: document.querySelector('#teamBattleBanner'),
  companionBubble: document.querySelector('#companionBubble'),
  resultCompanionBubble: document.querySelector('#resultCompanionBubble'),
  raceEyebrow: document.querySelector('#raceEyebrow'),
  raceTitle: document.querySelector('#raceTitle'),
  questionNumber: document.querySelector('#questionNumber'),
  questionTotal: document.querySelector('#questionTotal'),
  answeredCount: document.querySelector('#answeredCount'),
  answeredTotal: document.querySelector('#answeredTotal'),
  tiebreakBanner: document.querySelector('#tiebreakBanner'),
  category: document.querySelector('#questionCategory'),
  difficulty: document.querySelector('#questionDifficulty'),
  questionType: document.querySelector('#questionType'),
  questionText: document.querySelector('#questionText'),
  questionTranslationNotice: document.querySelector('#questionTranslationNotice'),
  questionArabicCompanion: document.querySelector('#questionArabicCompanion'),
  answers: document.querySelector('#answersGrid'),
  feedback: document.querySelector('#answerFeedback'),
  card: document.querySelector('#questionCard'),
  timerRing: document.querySelector('#timerRing'),
  timerValue: document.querySelector('#timerValue'),
  playerRunner: document.querySelector('#playerRunner'),
  opponentRunner: document.querySelector('#opponentRunner'),
  playerScore: document.querySelector('#playerScore'),
  opponentScore: document.querySelector('#opponentScore'),
  opponentName: document.querySelector('#opponentName'),
  opponentAvatar: document.querySelector('#opponentAvatar'),
  opponentRoleLabel: document.querySelector('#opponentRoleLabel'),
  raceStreak: document.querySelector('#raceStreak'),
  totalTimeValue: document.querySelector('#totalTimeValue'),
  finalScore: document.querySelector('#finalScore'),
  finalCorrect: document.querySelector('#finalCorrect'),
  finalAccuracy: document.querySelector('#finalAccuracy'),
  finalSpeed: document.querySelector('#finalSpeed'),
  resultEyebrow: document.querySelector('#resultEyebrow'),
  resultTitle: document.querySelector('#resultTitle'),
  resultSubtitle: document.querySelector('#resultSubtitle'),
  toast: document.querySelector('#toast'),
  toastText: document.querySelector('#toastText'),
  modal: document.querySelector('#modalBackdrop'),
  modalTitle: document.querySelector('#modalTitle'),
  modalBody: document.querySelector('#modalBody'),
  modalPrimary: document.querySelector('.modal-primary'),
  dailyMiniText: document.querySelector('#dailyMiniText'),
  homeEyebrow: document.querySelector('#homeEyebrow'),
  explanationCard: document.querySelector('#answerExplanationCard'),
  explanationCorrect: document.querySelector('#explanationCorrect'),
  explanationText: document.querySelector('#explanationText'),
  explanationSource: document.querySelector('#explanationSource'),
  explanationArabicRow: document.querySelector('#explanationArabicRow'),
  explanationArabicCompanion: document.querySelector('#explanationArabicCompanion'),
  nextQuestionBtn: document.querySelector('#nextQuestionBtn'),
  googleSignInTopBtn: document.querySelector('.topbar .google-button'),
  langSwitch: document.querySelector('#langSwitch'),
};

function applyLanguageToDOM() {
  const dict = I18N[currentLang] || I18N.ar;
  if (document.documentElement) {
    document.documentElement.lang = isEn() ? 'en' : 'ar';
    document.documentElement.dir = isEn() ? 'ltr' : 'rtl';
  }
  document.title = isEn() ? 'Knowledge Race · Sibaq Al-Maalumat' : 'سباق المعلومات';
  const metaDesc = document.querySelector('meta[name="description"]');
  if (metaDesc && typeof metaDesc.setAttribute === 'function') {
    metaDesc.setAttribute(
      'content',
      isEn()
        ? 'Knowledge Race — A fast and engaging Islamic trivia racing game'
        : 'سباق المعلومات — لعبة أسئلة إسلامية سريعة وممتعة',
    );
  }
  document.querySelectorAll('[data-i18n]').forEach((el) => {
    const key = el.dataset.i18n;
    if (key && dict[key] !== undefined) el.textContent = dict[key];
  });
  // تسمية صف الخصم تتبع الوضع: «الهدف» في الحملة و«الخصم» في غيرها.
  if (ui.opponentRoleLabel) ui.opponentRoleLabel.textContent = state.mode === 'campaign' ? tr('الهدف', 'Goal') : tr('الخصم', 'Opponent');
  document.querySelectorAll('[data-i18n-html]').forEach((el) => {
    const key = el.dataset.i18nHtml;
    if (key && dict[key] !== undefined) el.innerHTML = dict[key];
  });
  document.querySelectorAll('.lang-btn').forEach((btn) => {
    const active = btn.dataset.lang === currentLang;
    btn.classList.toggle('active', active);
    btn.setAttribute('aria-pressed', active ? 'true' : 'false');
  });
  const expArLabel = document.querySelector('#explanationArabicRow .explanation-label');
  if (expArLabel) {
    expArLabel.textContent = tr('النص والمصدر العربي الأصلي', 'Original Arabic Text & Source');
  }
  const verFooter = document.getElementById('appVersionFooter');
  if (verFooter) {
    verFooter.textContent = tr('سباق المعلومات · v1.5.22', 'Knowledge Race · v1.5.22');
  }
  updateHomeStats();
  applyKidsMode();
  if (state.screen === 'campaign') renderCampaignScreen();
  if (state.screen === 'hifz') renderHifzScreen();
  if (state.screen === 'teacher') renderTeacherScreen();
  if (ui.spectatorBanner && !ui.spectatorBanner.hidden) {
    ui.spectatorBanner.textContent = tr('👁️ وضع المشاهدة المباشر — تتابع السباق دون مشاركة في الإجابة', '👁️ Live Spectator Mode — Watching race without answering');
  }
  if (state.teamBattle) updateTeamBattleBanner();
  if (state.screen === 'race' && state.currentQuestion && !state.gameOver) refreshRaceLanguage();
  if (state.screen === 'result' && ui.resultPrimaryBtn) {
    const act = ui.resultPrimaryBtn.dataset.action;
    if (act === 'start-race') ui.resultPrimaryBtn.textContent = tr('إعادة المباراة', 'Play Again');
    else if (act === 'replay-hifz') ui.resultPrimaryBtn.textContent = tr('أعد التدريب', 'Practice Again');
    else if (act === 'replay-team-battle') ui.resultPrimaryBtn.textContent = tr('أعد معركة الفريق', 'Rematch Team Battle');
    else if (act === 'replay-campaign-level') ui.resultPrimaryBtn.textContent = tr('إعادة المستوى', 'Replay Level');
    else if (act === 'next-campaign-level' && state.campaignLevel) {
      ui.resultPrimaryBtn.textContent = tr(`المستوى ${state.campaignLevel + 1} ←`, `Level ${state.campaignLevel + 1} →`);
    }
  }
}

function setLanguage(lang) {
  const next = lang === 'en' ? 'en' : 'ar';
  if (next === currentLang) return;
  currentLang = next;
  try { localStorage.setItem(LANG_KEY, next); } catch (error) { /* ignore */ }
  applyLanguageToDOM();
  showToast(next === 'en' ? 'Switched to English (LTR)' : 'تم التبديل إلى العربية');
}

const state = {
  screen: 'home',
  mode: 'training',
  campaignLevel: null,
  opponentName: 'سراج',
  questions: [],
  index: 0,
  playerProgress: 0,
  opponentProgress: 0,
  playerScore: 0,
  opponentScore: 0,
  streak: 0,
  maxStreak: 0,
  correct: 0,
  times: [],
  answers: [],
  remaining: 15,
  questionSeconds: 15,
  matchSeconds: null,
  matchEndsAt: null,
  matchTimerId: null,
  matchEndedByTotalTime: false,
  timerId: null,
  botTimer: null,
  pendingBotTimer: null,
  nextTimer: null,
  nextCountdownTimer: null,
  lastPlayerCorrect: false,
  botResponded: false,
  botCorrect: false,
  locked: false,
  gameOver: false,
  survivalEnded: false,
  currentQuestion: null,
  startedAt: 0,
  powers: { skip: 1, freeze: 1, double: 1 },
  doubleNext: false,
  frozenUntil: 0,
  tiebreakRound: 0,
  raceTotal: 10,
  orderPicked: [],
  tournament: null,
  hifzType: 'all',
  spectating: false,
  spectatorTimer: null,
  spectatorChannel: null,
  teamBattle: null,
  categoryFilter: null,
};

// واجهة أوضاع الإنترنت (Supabase Realtime) — جاهزة للربط.
// ما دامت بيانات مشروع Supabase غير متوفرة في config.js، تعيد الدوال
// سبباً واضحاً بدلاً من ادعاء اتصال غير موجود.
const networkAdapter = {
  mode: SUPABASE_CONFIGURED ? 'supabase' : 'local-training',
  status: () => (SUPABASE_CONFIGURED ? 'متصل بـ Supabase Realtime' : 'بانتظار بيانات Supabase'),
  async createRoom(mode = 'friend') {
    return sbCreateRoom(mode);
  },
  async joinRoom(code) {
    return sbJoinRoom(code);
  },
  async randomMatch() {
    if (!SUPABASE_CONFIGURED) return { ok: false, reason: 'بانتظار بيانات مشروع Supabase (الرابط والمفتاح العام)' };
    const found = await sbFindRandomRoom();
    if (!found.ok) return found;
    if (found.room) return { ok: true, room: found.room, joined: true };
    const created = await sbCreateRoom('random');
    if (!created.ok) return created;
    return { ok: true, room: created.room, joined: false };
  },
  subscribeToRaceState(onOpponent) {
    return sbSubscribeToMatch(onOpponent);
  },
};
window.sibaqNetwork = networkAdapter;
// FIX2 — QA-1.5.21 finding 1: this const MUST be declared before
// `loadProfile()` runs — it was below the call, so on a fresh load the
// backup branch threw a TDZ ReferenceError (swallowed by the empty catch)
// and a corrupt primary save fell through to guest defaults.
const PROFILE_BACKUP_KEY = 'sibaq-profile-backup-v1';
let profile = loadProfile();
let campaignState = loadCampaign();
let leagueState = loadLeague();
let hifzState = loadHifz();
let kidsMode = loadKidsMode();
let questsState = loadQuests();
let teamState = loadTeam();
let discoverStats = loadDiscoverStats();
let teacherState = loadTeacherState();
let confirmResolver = null;

// 402 (v1.5.19): backup of the last good profile save — see saveProfile.
// (FIX2: the const itself moved above `let profile = loadProfile()`;
// it used to sit here, below the call, dead on a fresh load.)
function loadProfile() {
  const parseSaved = (raw) => {
    const saved = JSON.parse(raw || 'null');
    if (!saved) return null;
    // FIX2 — QA-1.5.21 finding 2: `|| 0` keeps a truthy non-numeric
    // string ('abc'), which then can never be beaten or replaced
    // (`state.correct > "abc"` is always false). Coerce every numeric
    // field; non-finite → 0. Legitimate stored values are numbers (or
    // missing), so this changes no real-play behaviour.
    const num = (v) => { const n = Number(v); return Number.isFinite(n) ? n : 0; };
    return {
        name: saved.name || 'ضيف',
        isGuest: saved.isGuest !== undefined ? Boolean(saved.isGuest) : !saved.google,
        wins: num(saved.wins),
        games: num(saved.games),
        totalAnswered: num(saved.totalAnswered),
        totalCorrect: num(saved.totalCorrect),
        bestStreak: num(saved.bestStreak),
        bestSurvivalStreak: num(saved.bestSurvivalStreak),
        // 453 (v1.5.21): best correct-count per Time Trial length —
        // sanitised like bestSurvivalStreak; unknown keys are dropped.
        bestTimeTrial: (saved.bestTimeTrial && typeof saved.bestTimeTrial === 'object')
          ? { '60': num(saved.bestTimeTrial['60']), '120': num(saved.bestTimeTrial['120']) }
          : { '60': 0, '120': 0 },
        soundFx: saved.soundFx !== false,
        music: saved.music === true,
        xp: num(saved.xp),
        achievements: Array.isArray(saved.achievements) ? saved.achievements : [],
        google: saved.google || null,
        avatarId: saved.avatarId || 'default',
        companionId: saved.companionId || 'siraj',
    };
  };
  try {
    const parsed = parseSaved(localStorage.getItem(STORAGE_KEY));
    if (parsed) return parsed;
  } catch (error) {
    console.warn('Could not load profile', error);
  }
  // 402 (v1.5.19): the primary save is corrupt — fall back to the backup
  // of the last good save instead of resetting the player to a guest.
  try {
    const backup = parseSaved(localStorage.getItem(PROFILE_BACKUP_KEY));
    if (backup) return backup;
  } catch (error) { /* backup corrupt too — default below */ }
  return { name: 'ضيف', isGuest: true, wins: 0, games: 0, totalAnswered: 0, totalCorrect: 0, bestStreak: 0, bestSurvivalStreak: 0, bestTimeTrial: { '60': 0, '120': 0 }, soundFx: true, music: false, xp: 0, achievements: [], google: null, avatarId: 'default', companionId: 'siraj' };
}

function saveProfile() {
  // 402 (v1.5.19): saveProfile used to be a bare localStorage.setItem —
  // one quota/corruption failure threw out of every caller, and a corrupt
  // primary save reset the player to a guest on next load. Save a backup
  // of the last good save first (loadProfile falls back to it); every
  // write is guarded like the siblings (saveHifz/saveCampaign/saveLeague).
  let serialized = null;
  try { serialized = JSON.stringify(profile); } catch (error) { return; }
  try {
    const prev = localStorage.getItem(STORAGE_KEY);
    if (prev) { try { localStorage.setItem(PROFILE_BACKUP_KEY, prev); } catch (error) { /* backup best-effort */ } }
    localStorage.setItem(STORAGE_KEY, serialized);
  } catch (error) { /* storage unavailable — the in-memory profile survives this session */ }
}

function loadHifz() {
  try {
    const saved = JSON.parse(localStorage.getItem(HIFZ_KEY) || 'null');
    if (saved && typeof saved === 'object') {
      return { memorized: Array.isArray(saved.memorized) ? saved.memorized : [] };
    }
  } catch (error) { /* ignore */ }
  return { memorized: [] };
}

function saveHifz() {
  try { localStorage.setItem(HIFZ_KEY, JSON.stringify(hifzState)); } catch (error) { /* ignore */ }
}

function loadKidsMode() {
  try { return localStorage.getItem(KIDS_KEY) === 'true'; } catch (error) { return false; }
}

function saveKidsMode() {
  try { localStorage.setItem(KIDS_KEY, kidsMode ? 'true' : 'false'); } catch (error) { /* ignore */ }
}

function loadQuests() {
  const today = todayKey();
  const base = {
    date: today,
    racesPlayed: 0,
    correctToday: 0,
    dailyDone: 0,
    claimed: {},
    streakDays: 0,
    lastActiveDate: null,
    streakRewardDate: null,
    lastSpinDate: null,
    lastSpinPrize: null,
    bonusPowers: { skip: 0, freeze: 0, double: 0 },
  };
  try {
    const saved = JSON.parse(localStorage.getItem(QUESTS_KEY) || 'null');
    if (saved && typeof saved === 'object') {
      const sameDay = saved.date === today;
      return {
        ...base,
        streakDays: Number(saved.streakDays) || 0,
        lastActiveDate: saved.lastActiveDate || null,
        streakRewardDate: saved.streakRewardDate || null,
        lastSpinDate: saved.lastSpinDate || null,
        lastSpinPrize: saved.lastSpinPrize || null,
        bonusPowers: {
          skip: Number(saved.bonusPowers && saved.bonusPowers.skip) || 0,
          freeze: Number(saved.bonusPowers && saved.bonusPowers.freeze) || 0,
          double: Number(saved.bonusPowers && saved.bonusPowers.double) || 0,
        },
        ...(sameDay ? {
          racesPlayed: Number(saved.racesPlayed) || 0,
          correctToday: Number(saved.correctToday) || 0,
          dailyDone: Number(saved.dailyDone) || 0,
          claimed: saved.claimed && typeof saved.claimed === 'object' ? saved.claimed : {},
        } : {}),
      };
    }
  } catch (error) { /* ignore */ }
  return base;
}

function saveQuests() {
  try { localStorage.setItem(QUESTS_KEY, JSON.stringify(questsState)); } catch (error) { /* ignore */ }
}

function ensureQuestsToday() {
  const today = todayKey();
  if (questsState.date !== today) {
    questsState.date = today;
    questsState.racesPlayed = 0;
    questsState.correctToday = 0;
    questsState.dailyDone = 0;
    questsState.claimed = {};
    saveQuests();
  }
}

function currentSeasonId(date = new Date()) {
  const utc = new Date(Date.UTC(date.getFullYear(), date.getMonth(), date.getDate()));
  const day = utc.getUTCDay() || 7;
  utc.setUTCDate(utc.getUTCDate() + 4 - day);
  const yearStart = new Date(Date.UTC(utc.getUTCFullYear(), 0, 1));
  const weekNo = Math.ceil((((utc - yearStart) / 86400000) + 1) / 7);
  return `${utc.getUTCFullYear()}-W${String(weekNo).padStart(2, '0')}`;
}

function loadCampaign() {
  try {
    const saved = JSON.parse(localStorage.getItem(CAMPAIGN_KEY) || 'null');
    if (saved && typeof saved === 'object') {
      const unlocked = Math.min(CAMPAIGN_TOTAL_LEVELS, Math.max(1, Number(saved.unlockedLevel) || 1));
      const completed = saved.completed && typeof saved.completed === 'object' ? saved.completed : {};
      return { unlockedLevel: unlocked, completed };
    }
  } catch (error) { /* ignore */ }
  return { unlockedLevel: 1, completed: {} };
}

function saveCampaign() {
  try { localStorage.setItem(CAMPAIGN_KEY, JSON.stringify(campaignState)); } catch (error) { /* ignore */ }
}

function mergeCampaignData(localData, remoteData) {
  const a = localData || { unlockedLevel: 1, completed: {} };
  const b = remoteData || { unlockedLevel: 1, completed: {} };
  const completed = { ...(a.completed || {}) };
  for (const [lvl, entry] of Object.entries(b.completed || {})) {
    if (!entry) continue;
    const prev = completed[lvl];
    if (!prev) {
      completed[lvl] = entry;
    } else {
      completed[lvl] = {
        stars: Math.max(prev.stars || 0, entry.stars || 0),
        bestCorrect: Math.max(prev.bestCorrect || 0, entry.bestCorrect || 0),
        total: Math.max(prev.total || 0, entry.total || 0),
        bestScore: Math.max(prev.bestScore || 0, entry.bestScore || 0),
      };
    }
  }
  const unlockedLevel = Math.min(CAMPAIGN_TOTAL_LEVELS, Math.max(1, Number(a.unlockedLevel) || 1, Number(b.unlockedLevel) || 1));
  return { unlockedLevel, completed };
}

function loadLeague() {
  const sid = currentSeasonId();
  try {
    const saved = JSON.parse(localStorage.getItem(LEAGUE_KEY) || 'null');
    if (saved && typeof saved === 'object') {
      return {
        seasonId: saved.seasonId || sid,
        leagueIndex: Math.min(LEAGUES.length - 1, Math.max(0, Number(saved.leagueIndex) || 0)),
        points: Math.max(0, Number(saved.points) || 0),
        seasonRaces: Math.max(0, Number(saved.seasonRaces) || 0),
        seasonWins: Math.max(0, Number(saved.seasonWins) || 0),
        lastEvaluation: saved.lastEvaluation || null,
      };
    }
  } catch (error) { /* ignore */ }
  return { seasonId: sid, leagueIndex: 0, points: 0, seasonRaces: 0, seasonWins: 0, lastEvaluation: null };
}

function saveLeague() {
  try { localStorage.setItem(LEAGUE_KEY, JSON.stringify(leagueState)); } catch (error) { /* ignore */ }
}

function mergeLeagueData(localData, remoteData) {
  const a = localData || loadLeague();
  const b = remoteData || null;
  if (!b) return a;
  const pickRemote = (b.leagueIndex || 0) > (a.leagueIndex || 0) || ((b.leagueIndex || 0) === (a.leagueIndex || 0) && (b.points || 0) > (a.points || 0));
  const best = pickRemote ? b : a;
  return {
    seasonId: currentSeasonId(),
    leagueIndex: Math.min(LEAGUES.length - 1, Math.max(0, Number(best.leagueIndex) || 0)),
    points: Math.max(0, Number(best.points) || 0),
    seasonRaces: Math.max(a.seasonRaces || 0, b.seasonRaces || 0),
    seasonWins: Math.max(a.seasonWins || 0, b.seasonWins || 0),
    lastEvaluation: best.lastEvaluation || a.lastEvaluation || b.lastEvaluation || null,
  };
}

function syncProgressToSupabaseMetadata() {
  if (!isAppOnline() || !supabaseClient || !supabaseUser || supabaseUser.is_anonymous) return;
  try {
    supabaseClient.auth.updateUser({
      data: { sibaq_campaign: campaignState, sibaq_league: leagueState, sibaq_team: teamState },
    }).catch(() => {});
  } catch (error) { /* best-effort */ }
}

function titleFor(xp) {
  let title = TITLES[0].title;
  for (const t of TITLES) if (xp >= t.min) title = t.title;
  return title;
}

function displayTitle(arTitle) {
  return isEn() ? (TITLE_EN[arTitle] || arTitle) : arTitle;
}

function displayOpponent(name) {
  if (!name) return tr('المنافس', 'Opponent');
  if (!isEn()) return name;
  return OPPONENT_EN[name] || name;
}

function unlockAchievement(id) {
  if (!profile.achievements.includes(id)) {
    profile.achievements.push(id);
    const ach = ACHIEVEMENTS.find((a) => a.id === id);
    if (ach) {
      const label = isEn() && ACH_EN[id] ? ACH_EN[id].title : ach.title;
      showToast(tr(`إنجاز جديد: ${ach.icon} ${label}`, `New Achievement: ${ach.icon} ${label}`));
    }
  }
}

function loadHistory() {
  try { return JSON.parse(localStorage.getItem(HISTORY_KEY) || '[]'); } catch (error) { return []; }
}

function saveRaceHistory(entry) {
  const history = loadHistory();
  history.push(entry);
  localStorage.setItem(HISTORY_KEY, JSON.stringify(history.slice(-50)));
}

// 234 (v1.5.17): the LOCAL calendar date, not UTC — toISOString() is
// midnight 03:00 in Damascus, so a UTC key allowed two daily challenges
// in one local day. Every daily key (challenge, quests, streak, wheel)
// reads this one function, so they all move together.
function localDateKey(d = new Date()) {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}
function todayKey() {
  return localDateKey();
}

function mulberry32(seed) {
  let a = seed >>> 0;
  return function () {
    a |= 0; a = (a + 0x6D2B79F5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

function genRoomCode() {
  const chars = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  let code = '';
  for (let i = 0; i < 6; i++) code += chars[Math.floor(Math.random() * chars.length)];
  return code;
}

function notify(title, body) {
  if ('Notification' in window && Notification.permission === 'granted') {
    try { new Notification(title, { body }); return; } catch (error) { /* fall through */ }
  }
  showToast(body || title);
}

function enableNotifications() {
  if (!('Notification' in window)) { showToast(tr('هذا المتصفح لا يدعم الإشعارات', 'This browser does not support notifications')); return; }
  Notification.requestPermission().then((permission) => {
    showToast(permission === 'granted' ? tr('تم تفعيل الإشعارات 🔔', 'Notifications enabled 🔔') : tr('لم يتم تفعيل الإشعارات', 'Notifications not enabled'));
  });
}

function displayProfileName() {
  if (profile.name === 'ضيف' && isEn()) return 'Guest';
  return profile.name || tr('ضيف', 'Guest');
}

function updateHomeStats() {
  const wins = document.querySelector('#winsValue');
  const accuracy = document.querySelector('#accuracyValue');
  const streak = document.querySelector('#streakValue');
  const xpValue = document.querySelector('#xpValue');
  const xpBar = document.querySelector('#xpBar');
  const xpCap = 250;
  const accPct = profile.totalAnswered ? Math.round((profile.totalCorrect / profile.totalAnswered) * 100) : 0;
  if (wins) animateCount(wins, profile.wins);
  if (accuracy) animateCount(accuracy, accPct, (n) => `${n}%`);
  if (streak) animateCount(streak, profile.bestStreak);
  if (xpValue) animateCount(xpValue, profile.xp, (n) => `${n} / ${xpCap} XP`);
  if (xpBar) xpBar.style.width = `${Math.min(100, (profile.xp % xpCap) / xpCap * 100)}%`;
  const level = Math.floor(profile.xp / xpCap) + 1;
  const title = displayTitle(titleFor(profile.xp));
  const shownName = displayProfileName();
  const firstName = shownName.trim().split(' ')[0] || tr('ضيف', 'Guest');
  const initial = firstName.charAt(0).toUpperCase() || tr('ض', 'G');
  const avatarCfg = AVATARS.find((a) => a.id === profile.avatarId) || AVATARS[0];
  const avatarSymbol = avatarCfg.icon || initial;
  const set = (id, value) => { const el = document.getElementById(id); if (el) el.textContent = value; };
  set('miniPlayerName', firstName);
  set('miniPlayerTitle', title);
  set('profilePlayerName', shownName);
  set('racePlayerTitle', title);
  ['miniAvatar', 'largeAvatar', 'playerAvatar'].forEach((id) => {
    const el = document.getElementById(id);
    if (!el) return;
    el.textContent = avatarSymbol;
    el.style.background = avatarCfg.bg;
  });
  const levelEl = document.getElementById('profileLevel');
  if (levelEl) levelEl.innerHTML = `${String(level).padStart(2, '0')}<small>${tr('مستوى', 'LVL')}</small>`;
  const rankEl = document.getElementById('profilePlayerTitle');
  if (rankEl) rankEl.innerHTML = `${title} <i></i>`;
  if (ui.dailyMiniText) {
    const done = localStorage.getItem(DAILY_KEY) === todayKey();
    ui.dailyMiniText.textContent = done
      ? tr('أكملت تحدي اليوم ✓ — عُد غداً', 'Daily Challenge done ✓ — Come back tomorrow')
      : tr('لم تُكمل تحدي اليوم بعد', 'Daily Challenge ready — Play now');
  }
  // 453 (v1.5.21): the Time Trial card shows the stored best per length —
  // only when a best exists, so the first sight has no zero-clutter.
  const ttBestEl = document.getElementById('timeTrialBestLine');
  if (ttBestEl) {
    const best = profile.bestTimeTrial || { '60': 0, '120': 0 };
    const parts = [];
    if ((best['60'] || 0) > 0) parts.push(tr(`60 ثانية: ${best['60']}`, `60s: ${best['60']}`));
    if ((best['120'] || 0) > 0) parts.push(tr(`120 ثانية: ${best['120']}`, `120s: ${best['120']}`));
    ttBestEl.hidden = parts.length === 0;
    ttBestEl.textContent = parts.length ? tr(`أفضل نتيجة: ${parts.join(' · ')}`, `Best: ${parts.join(' · ')}`) : '';
  }
  if (ui.googleSignInTopBtn) {
    // UI-03 (v1.5.22): the label lives in .google-button-text now, so
    // the ≤560px icon-only collapse can hide the text without losing it;
    // the aria-label carries the same text for the icon-only state.
    const googleLabel = isLinkedGoogleAccount()
      ? tr('حساب Gmail ✓', 'Gmail Linked ✓')
      : tr('تسجيل الدخول بـ Google', 'Sign in with Google');
    const googleLabelEl = ui.googleSignInTopBtn.querySelector('.google-button-text');
    if (googleLabelEl) googleLabelEl.textContent = googleLabel;
    else ui.googleSignInTopBtn.textContent = googleLabel;
    ui.googleSignInTopBtn.setAttribute('aria-label', googleLabel);
  }
  updateLeagueHomeUI();
  updateCampaignHomeUI();
  updatePhase5HomeUI();
  updateTeamsHomeUI();
  renderDiscoverSection();
  updateConnectionStatus();
}

function getLeagueStatus() {
  const index = Math.min(LEAGUES.length - 1, Math.max(0, leagueState.leagueIndex || 0));
  const league = LEAGUES[index];
  const nextLeague = index + 1 < LEAGUES.length ? LEAGUES[index + 1] : null;
  const points = leagueState.points || 0;
  let zone = 'safe';
  let zoneLabel = tr('منطقة الثبات', 'Safe Zone');
  if (nextLeague && points >= league.promoteAt) {
    zone = 'promote';
    zoneLabel = tr(`منطقة الترقية إلى ${nextLeague.name}`, `Promotion Zone → ${nextLeague.en}`);
  } else if (index > 0 && points < league.safeAt) {
    zone = 'relegate';
    zoneLabel = tr(`منطقة الهبوط (الحد الآمن ${league.safeAt})`, `Relegation Zone (Safe: ${league.safeAt})`);
  } else if (index === LEAGUES.length - 1 && points >= league.safeAt) {
    zone = 'promote';
    zoneLabel = tr('قمة الأبطال · ثبات مضمون', 'Champion Summit · Secured');
  }
  const target = nextLeague ? league.promoteAt : league.safeAt;
  const progressPct = target ? Math.min(100, Math.round((points / target) * 100)) : 100;
  const nextText = nextLeague
    ? tr(`${points} / ${league.promoteAt} نقطة نحو ${nextLeague.name}`, `${points} / ${league.promoteAt} pts toward ${nextLeague.en}`)
    : tr(`${points} نقطة · القمة (${league.name})`, `${points} pts · Summit (${league.en})`);
  return { league, nextLeague, index, points, seasonRaces: leagueState.seasonRaces || 0, seasonWins: leagueState.seasonWins || 0, zone, zoneLabel, progressPct, nextText };
}

function updateLeagueHomeUI() {
  const info = getLeagueStatus();
  const iconEl = document.getElementById('homeLeagueIcon');
  const nameEl = document.getElementById('homeLeagueName');
  const nextEl = document.getElementById('homeLeagueProgressText');
  const barEl = document.getElementById('homeLeagueBar');
  const zoneEl = document.getElementById('homeLeagueZone');
  if (iconEl) iconEl.textContent = info.league.icon;
  if (nameEl) nameEl.textContent = tr(`دوري ${info.league.name} (${info.league.en})`, `${info.league.en} League`);
  if (nextEl) nextEl.textContent = info.nextText;
  if (barEl) barEl.style.width = `${info.progressPct}%`;
  if (zoneEl) zoneEl.textContent = tr(`${info.zoneLabel} · عرض الدوريات الـ 8 ›`, `${info.zoneLabel} · View 8 Leagues ›`);
}

function updateCampaignHomeUI() {
  const completedCount = Object.keys(campaignState.completed || {}).length;
  const badgeEl = document.getElementById('campaignHomeBadge');
  const descEl = document.getElementById('campaignHomeDesc');
  if (badgeEl) badgeEl.textContent = tr(`${completedCount}/${CAMPAIGN_TOTAL_LEVELS} مستوى · أوفلاين`, `${completedCount}/${CAMPAIGN_TOTAL_LEVELS} Levels · Offline`);
  if (descEl) descEl.textContent = tr(`المستوى المتاح الآن: ${campaignState.unlockedLevel} من ${CAMPAIGN_TOTAL_LEVELS} — صعوبة تصاعدية وتعمل دون إنترنت.`, `Unlocked now: Level ${campaignState.unlockedLevel} of ${CAMPAIGN_TOTAL_LEVELS} — rising difficulty, works offline.`);
}

function getQuestProgress(quest) {
  ensureQuestsToday();
  if (quest.id === 'play1') return Math.min(quest.target, questsState.racesPlayed || 0);
  if (quest.id === 'correct10') return Math.min(quest.target, questsState.correctToday || 0);
  if (quest.id === 'daily1') return Math.min(quest.target, questsState.dailyDone || 0);
  return 0;
}

function updatePhase5HomeUI() {
  ensureQuestsToday();
  const hifzCount = (hifzState.memorized || []).length;
  const hifzBadge = document.getElementById('hifzHomeBadge');
  if (hifzBadge) {
    hifzBadge.textContent = tr(`${hifzCount}/${HIFZ_SURAH_TRACKER.length} محفوظ · أوفلاين`, `${hifzCount}/${HIFZ_SURAH_TRACKER.length} Memorized · Offline`);
  }
  const kidsBtn = document.getElementById('kidsToggleBtn');
  const kidsLbl = document.getElementById('kidsToggleLabel');
  if (kidsBtn) {
    kidsBtn.classList.toggle('active', kidsMode);
    kidsBtn.setAttribute('aria-pressed', kidsMode ? 'true' : 'false');
  }
  if (kidsLbl) {
    kidsLbl.textContent = kidsMode
      ? tr('وضع الأطفال: مفعّل', 'Kids Mode: ON')
      : tr('وضع الأطفال: إيقاف', 'Kids Mode: OFF');
  }
  const doneQuests = DAILY_QUESTS.filter((q) => getQuestProgress(q) >= q.target).length;
  const qMini = document.getElementById('questsMiniText');
  if (qMini) qMini.textContent = tr(`المهام: ${doneQuests}/${DAILY_QUESTS.length}`, `Quests: ${doneQuests}/${DAILY_QUESTS.length}`);
  const spinAvailable = questsState.lastSpinDate !== todayKey();
  const wBtn = document.getElementById('openWheelBtn');
  const wLbl = document.getElementById('wheelMiniText');
  if (wBtn) wBtn.classList.toggle('has-spin', spinAvailable);
  if (wLbl) {
    wLbl.textContent = spinAvailable
      ? tr('عجلة الحظ (مجاني)', 'Spin Wheel (Free)')
      : tr('عجلة الحظ ✓', 'Spin Wheel ✓');
  }
}

function applyKidsMode() {
  if (document.documentElement) document.documentElement.dataset.kids = kidsMode ? 'true' : 'false';
  if (ui.shell) ui.shell.dataset.kids = kidsMode ? 'true' : 'false';
  if (ui.kidsModeBanner) {
    ui.kidsModeBanner.hidden = !kidsMode;
    ui.kidsModeBanner.textContent = tr('🧸 وضع الأطفال نشط — أسئلة سهلة ومبسطة مع تشجيع مستمر', '🧸 Kids Mode Active — Simple easy questions & cheerful guidance');
  }
  updatePhase5HomeUI();
}

function toggleKidsMode() {
  kidsMode = !kidsMode;
  saveKidsMode();
  applyKidsMode();
  showToast(kidsMode
    ? tr('🧸 تم تفعيل وضع الأطفال — أسئلة سهلة وخط أكبر', '🧸 Kids Mode ON — Easy questions & larger text')
    : tr('تم إيقاف وضع الأطفال', 'Kids Mode turned OFF'));
}

function getCurrentCompanion() {
  return COMPANIONS.find((c) => c.id === profile.companionId) || COMPANIONS[0];
}

function showCompanionMessage(kind = 'correct', kidsCustom = '') {
  const comp = getCurrentCompanion();
  const compName = tr(comp.ar, comp.en);
  let text = '';
  if (kind === 'win') {
    text = `${comp.icon} ${compName}: ${tr(comp.winAr, comp.winEn)}`;
  } else if (kind === 'kids-encourage') {
    text = `${comp.icon} ${compName}: ${kidsCustom}`;
  } else {
    const list = isEn() ? comp.cheersEn : comp.cheersAr;
    const msg = list[Math.floor(Math.random() * list.length)];
    text = `${comp.icon} ${compName}: ${msg}`;
  }
  if (kind === 'win' && ui.resultCompanionBubble) {
    ui.resultCompanionBubble.textContent = text;
    ui.resultCompanionBubble.hidden = false;
  } else if (ui.companionBubble) {
    ui.companionBubble.textContent = text;
    ui.companionBubble.hidden = false;
  }
}

function renderHifzScreen() {
  if (ui.hifzModesGrid) {
    ui.hifzModesGrid.innerHTML = HIFZ_TRAINING_MODES.map((m) => `
      <button type="button" class="hifz-mode-btn" data-action="start-hifz" data-hifz-type="${m.id}">
        <strong>${m.icon} ${tr(m.ar, m.en)}</strong>
        <small>${tr(m.descAr, m.descEn)}</small>
      </button>
    `).join('');
  }
  const savedSet = new Set(hifzState.memorized || []);
  if (ui.hifzSavedCounter) {
    ui.hifzSavedCounter.textContent = tr(`${savedSet.size} / ${HIFZ_SURAH_TRACKER.length} محفوظ`, `${savedSet.size} / ${HIFZ_SURAH_TRACKER.length} Memorized`);
  }
  if (ui.hifzTrackerGrid) {
    ui.hifzTrackerGrid.innerHTML = HIFZ_SURAH_TRACKER.map((item) => {
      const isSaved = savedSet.has(item.id);
      return `
        <button type="button" class="hifz-surah-chip ${isSaved ? 'saved' : ''}" data-action="toggle-hifz-surah" data-surah-id="${item.id}">
          <span><b>${tr(item.ar, item.en)}</b><small>${item.meta}</small></span>
          <span class="hifz-mark">${isSaved ? tr('محفوظ ✓', 'Memorized ✓') : tr('علّم كمحفوظ', 'Mark')}</span>
        </button>
      `;
    }).join('');
  }
}

function openHifz() {
  clearRoundTimers();
  renderHifzScreen();
  showScreen('hifz');
}

function toggleHifzSurah(surahId) {
  if (!surahId) return;
  const list = new Set(hifzState.memorized || []);
  if (list.has(surahId)) {
    list.delete(surahId);
  } else {
    list.add(surahId);
    showToast(tr('📖 أحسنت! تم حفظ التقدّم: محفوظ ✓', '📖 Well done! Marked as Memorized ✓'));
  }
  hifzState.memorized = [...list];
  saveHifz();
  renderHifzScreen();
  updatePhase5HomeUI();
}

function startHifzPractice(hifzType = 'all') {
  clearRoundTimers();
  const pool = hifzType === 'all'
    ? [...HIFZ_QUESTIONS]
    : HIFZ_QUESTIONS.filter((q) => q.hifzType === hifzType);
  const picked = shuffle(pool).slice(0, hifzType === 'all' ? 8 : pool.length);
  state.mode = 'hifz';
  state.hifzType = hifzType;
  state.campaignLevel = null;
  state.opponentName = 'اختبر حفظك';
  state.tiebreakRound = 0;
  state.raceTotal = picked.length;
  state.powers = applyWheelBonusPowers({ skip: 1, freeze: 1, double: 1 });
  state.doubleNext = false;
  state.frozenUntil = 0;
  state.tournament = null;
  state.questions = picked;
  resetRaceState();
  const modeMeta = HIFZ_TRAINING_MODES.find((m) => m.id === hifzType);
  const modeLabel = modeMeta ? tr(modeMeta.ar, modeMeta.en) : tr('تدريب شامل', 'Mixed Practice');
  if (ui.opponentName) ui.opponentName.textContent = tr('الحفظ القرآني', 'Quran Hifz');
  if (ui.opponentAvatar) ui.opponentAvatar.textContent = '📖';
  if (ui.raceEyebrow) ui.raceEyebrow.textContent = tr(`اختبر حفظك · ${modeLabel}`, `Test Your Hifz · ${modeLabel}`);
  if (ui.questionTotal) ui.questionTotal.textContent = String(picked.length);
  if (ui.answeredTotal) ui.answeredTotal.textContent = String(picked.length);
  if (ui.tiebreakBanner) ui.tiebreakBanner.hidden = true;
  showScreen('race');
  renderQuestion();
}

function applyWheelBonusPowers(basePowers) {
  const b = questsState.bonusPowers || { skip: 0, freeze: 0, double: 0 };
  const merged = {
    skip: basePowers.skip + (b.skip || 0),
    freeze: basePowers.freeze + (b.freeze || 0),
    double: basePowers.double + (b.double || 0),
  };
  if (b.skip || b.freeze || b.double) {
    questsState.bonusPowers = { skip: 0, freeze: 0, double: 0 };
    saveQuests();
  }
  return merged;
}

function yesterdayKey() {
  const d = new Date();
  d.setDate(d.getDate() - 1);
  return localDateKey(d);
}

function awardDailyStreakBonus() {
  ensureQuestsToday();
  const today = todayKey();
  if (questsState.streakRewardDate === today) return 0;
  const yest = yesterdayKey();
  if (questsState.lastActiveDate === yest) {
    questsState.streakDays = (questsState.streakDays || 0) + 1;
  } else if (questsState.lastActiveDate !== today) {
    questsState.streakDays = 1;
  }
  questsState.lastActiveDate = today;
  questsState.streakRewardDate = today;
  const bonus = 15 * Math.min(7, Math.max(1, questsState.streakDays));
  profile.xp += bonus;
  saveProfile();
  saveQuests();
  showToast(tr(`🔥 مكافأة سلسلة ${questsState.streakDays} يوم: +${bonus} XP!`, `🔥 ${questsState.streakDays}-Day Streak Bonus: +${bonus} XP!`));
  return bonus;
}

function recordDailyActivity({ raceCompleted = false, correctAdded = 0, dailyCompleted = false } = {}) {
  ensureQuestsToday();
  awardDailyStreakBonus();
  if (raceCompleted) questsState.racesPlayed = (questsState.racesPlayed || 0) + 1;
  if (correctAdded > 0) questsState.correctToday = (questsState.correctToday || 0) + correctAdded;
  if (dailyCompleted) questsState.dailyDone = 1;
  saveQuests();
  updatePhase5HomeUI();
}

function claimQuest(questId) {
  ensureQuestsToday();
  const quest = DAILY_QUESTS.find((q) => q.id === questId);
  if (!quest) return;
  if (questsState.claimed && questsState.claimed[questId]) return;
  if (getQuestProgress(quest) < quest.target) {
    showToast(tr('أكمل المهمة أولاً لاستلام المكافأة', 'Complete the quest first to claim reward'));
    return;
  }
  questsState.claimed[questId] = true;
  profile.xp += quest.rewardXp;
  saveProfile();
  saveQuests();
  updateHomeStats();
  showToast(tr(`🎁 استلمت +${quest.rewardXp} نقطة خبرة!`, `🎁 Claimed +${quest.rewardXp} XP!`));
  openQuestsModal();
}

function openQuestsModal() {
  ensureQuestsToday();
  const rows = DAILY_QUESTS.map((q) => {
    const progress = getQuestProgress(q);
    const completed = progress >= q.target;
    const claimed = Boolean(questsState.claimed && questsState.claimed[q.id]);
    const actionBtn = claimed
      ? `<span class="quest-done-pill">✓ ${tr('مُستَلَمة', 'Claimed')}</span>`
      : completed
        ? `<button type="button" class="primary-button" data-action="claim-quest" data-quest-id="${q.id}">${tr(`استلم +${q.rewardXp} XP`, `Claim +${q.rewardXp} XP`)}</button>`
        : `<small>${progress}/${q.target}</small>`;
    return `
      <div class="quest-row ${completed ? 'done' : ''}">
        <div class="quest-row-info">
          <strong>${tr(q.ar, q.en)}</strong>
          <small>${tr(`التقدم: ${progress} / ${q.target} · المكافأة: +${q.rewardXp} XP`, `Progress: ${progress} / ${q.target} · Reward: +${q.rewardXp} XP`)}</small>
        </div>
        <div>${actionBtn}</div>
      </div>
    `;
  }).join('');
  openModal(
    tr('🎯 المهام اليومية وسلسلة الأيام', '🎯 Daily Quests & Day Streak'),
    `
      <div class="streak-banner-box">
        <span>🔥 <b>${tr(`سلسلة الأيام المتتالية: ${questsState.streakDays || 0} يوم`, `Day Streak: ${questsState.streakDays || 0} days`)}</b></span>
        <small>${tr('مكافأة يومية تلقائية حتى +105 XP', 'Auto daily bonus up to +105 XP')}</small>
      </div>
      <div class="quests-list">${rows}</div>
      <button type="button" class="ghost-button modal-secondary" data-action="open-wheel">${tr('🎡 افتح عجلة الحظ اليومية', '🎡 Open Daily Spin Wheel')}</button>
    `,
    'info',
  );
}

function openSpinWheelModal() {
  ensureQuestsToday();
  const canSpin = questsState.lastSpinDate !== todayKey();
  const legend = WHEEL_SEGMENTS.map((seg) => `<div class="wheel-prize-pill">${tr(seg.ar, seg.en)}</div>`).join('');
  const lastPrizeText = questsState.lastSpinPrize
    ? `<p id="wheelStatusText">🎉 ${tr('جائزة اليوم:', 'Today’s prize:')} <b>${questsState.lastSpinPrize}</b></p>`
    : `<p id="wheelStatusText">${tr('لك دوران واحد مجاني كل يوم!', 'You get 1 free spin every day!')}</p>`;
  openModal(
    tr('🎡 عجلة الحظ اليومية', '🎡 Daily Spin Wheel'),
    `
      <div class="wheel-stage">
        <div class="wheel-pointer">🔻</div>
        <div class="wheel-disc" id="wheelDisc"><div class="wheel-center">★</div></div>
      </div>
      ${lastPrizeText}
      <div class="wheel-prizes-legend">${legend}</div>
      <button type="button" class="primary-button" id="spinWheelBtn" data-action="spin-wheel" ${canSpin ? '' : 'disabled'}>${canSpin ? tr('أدر العجلة مجاناً!', 'Spin Free Now!') : tr('استخدمت دوران اليوم ✓ — عُد غداً', 'Used Today’s Spin ✓ — Come back tomorrow')}</button>
    `,
    'info',
  );
}

function spinDailyWheel() {
  ensureQuestsToday();
  const today = todayKey();
  if (questsState.lastSpinDate === today) {
    showToast(tr('استخدمت دوران اليوم — عُد غداً!', 'Already spun today — come back tomorrow!'));
    return;
  }
  const idx = Math.floor(Math.random() * WHEEL_SEGMENTS.length);
  const seg = WHEEL_SEGMENTS[idx];
  const disc = document.getElementById('wheelDisc');
  const btn = document.getElementById('spinWheelBtn');
  if (btn) btn.disabled = true;
  if (disc) {
    const angle = 1080 + (360 - idx * 60 - 30);
    disc.style.transform = `rotate(${angle}deg)`;
  }
  const label = tr(seg.ar, seg.en);
  questsState.lastSpinDate = today;
  questsState.lastSpinPrize = label;
  if (seg.type === 'xp') {
    profile.xp += seg.value;
    saveProfile();
  } else if (seg.type === 'power') {
    questsState.bonusPowers = questsState.bonusPowers || { skip: 0, freeze: 0, double: 0 };
    questsState.bonusPowers[seg.key] = (questsState.bonusPowers[seg.key] || 0) + seg.value;
  }
  saveQuests();
  updateHomeStats();
  window.setTimeout(() => {
    const status = document.getElementById('wheelStatusText');
    if (status) status.innerHTML = `🎉 ${tr('مبروك! ربحت:', 'Congrats! You won:')} <b>${label}</b>`;
    if (btn) btn.textContent = tr('تم السحب ✓ — عُد غداً', 'Spun ✓ — Come back tomorrow');
    showToast(`🎡 ${tr('ربحت:', 'Won:')} ${label}`);
  }, 600);
}

function selectAvatar(avatarId) {
  if (!AVATARS.some((a) => a.id === avatarId)) return;
  profile.avatarId = avatarId;
  saveProfile();
  updateHomeStats();
  openProfile();
}

function selectCompanion(companionId) {
  const comp = COMPANIONS.find((c) => c.id === companionId);
  if (!comp) return;
  profile.companionId = companionId;
  saveProfile();
  showToast(tr(`رفيقك الآن: ${comp.icon} ${comp.ar}`, `Your companion is now: ${comp.icon} ${comp.en}`));
  openProfile();
}

// ===== المرحلة 6: الفرق/التحالفات، اكتشف، وضع المعلم، المشاهدة =====
let selectedTeamAvatarId = 'shield';
let teacherBroadcast = typeof BroadcastChannel === 'function' ? new BroadcastChannel('sibaq-teacher-sync') : null;
let teacherRealtimeChannel = null;

function loadTeamsDirectory() {
  try {
    const dir = JSON.parse(localStorage.getItem(TEAMS_DIR_KEY) || '{}');
    return dir && typeof dir === 'object' ? dir : {};
  } catch (error) { return {}; }
}

function saveTeamsDirectory(dir) {
  try { localStorage.setItem(TEAMS_DIR_KEY, JSON.stringify(dir)); } catch (error) { /* ignore */ }
}

function loadTeam() {
  try {
    const saved = JSON.parse(localStorage.getItem(TEAM_KEY) || 'null');
    if (saved && saved.code && saved.name) return saved;
  } catch (error) { /* ignore */ }
  return null;
}

function saveTeam() {
  try {
    if (teamState) {
      localStorage.setItem(TEAM_KEY, JSON.stringify(teamState));
      const dir = loadTeamsDirectory();
      dir[teamState.code] = teamState;
      saveTeamsDirectory(dir);
    } else {
      localStorage.removeItem(TEAM_KEY);
    }
  } catch (error) { /* ignore */ }
}

function getTeamTotalPoints(team = teamState) {
  if (!team || !Array.isArray(team.members)) return 0;
  return team.members.reduce((sum, m) => sum + (Number(m.score) || 0), 0);
}

function updateTeamsHomeUI() {
  const badge = document.getElementById('teamsHomeBadge');
  const desc = document.getElementById('teamsHomeDesc');
  if (teamState) {
    const total = getTeamTotalPoints(teamState);
    if (badge) badge.textContent = `${teamState.icon || '🛡️'} ${teamState.name}`;
    if (desc) desc.textContent = tr(
      `الرمز: ${teamState.code} · الأعضاء: ${teamState.members.length} · مجموع النقاط: ${total}`,
      `Code: ${teamState.code} · Members: ${teamState.members.length} · Total: ${total} pts`,
    );
  } else {
    if (badge) badge.textContent = tr('بلا فريق', 'No Team');
    if (desc) desc.textContent = tr('أنشئ فريقك بشعار خاص أو انضم برمز، وخض معركة فريق ضد فريق.', 'Create a team with an avatar emblem or join by code, and play Team vs Team battles.');
  }
}

function createTeam(nameInput, avatarIdInput) {
  const cleanName = String(nameInput || '').trim();
  if (!cleanName) {
    showToast(tr('اكتب اسم الفريق أولاً', 'Enter a team name first'));
    return;
  }
  const av = AVATARS.find((a) => a.id === (avatarIdInput || selectedTeamAvatarId)) || AVATARS[7];
  const code = genRoomCode();
  const pName = displayProfileName();
  const pAv = AVATARS.find((a) => a.id === profile.avatarId) || AVATARS[0];
  teamState = {
    code,
    name: cleanName,
    avatarId: av.id,
    icon: av.icon || '🛡️',
    bg: av.bg,
    wins: 0,
    matches: 0,
    members: [
      { id: 'me', name: pName, icon: pAv.icon || pName.charAt(0), score: Math.max(0, profile.xp || 0), isPlayer: true },
      { id: 'ally-1', name: tr('طارق', 'Tariq'), icon: '⭐', score: 65, isPlayer: false },
      { id: 'ally-2', name: tr('زينب', 'Zaynab'), icon: '🌙', score: 55, isPlayer: false },
    ],
  };
  saveTeam();
  syncProgressToSupabaseMetadata();
  updateTeamsHomeUI();
  showToast(tr(`🛡️ تم إنشاء فريق «${cleanName}» برمز ${code}`, `🛡️ Created team "${cleanName}" (${code})`));
  openTeamsModal();
}

function joinTeamByCode(rawCode) {
  const code = String(rawCode || '').trim().toUpperCase();
  if (!code || code.length < 4) {
    showToast(tr('أدخل رمز الفريق الصحيح', 'Enter a valid team code'));
    return;
  }
  const dir = loadTeamsDirectory();
  const existing = dir[code];
  const pName = displayProfileName();
  const pAv = AVATARS.find((a) => a.id === profile.avatarId) || AVATARS[0];
  if (existing) {
    const members = Array.isArray(existing.members) ? [...existing.members] : [];
    if (!members.some((m) => m.isPlayer)) {
      members.unshift({ id: 'me', name: pName, icon: pAv.icon || pName.charAt(0), score: Math.max(0, profile.xp || 0), isPlayer: true });
    }
    teamState = { ...existing, members };
  } else {
    const seed = roomSeed(code);
    const av = AVATARS[1 + (seed % (AVATARS.length - 1))];
    teamState = {
      code,
      name: tr(`تحالف ${code}`, `Alliance ${code}`),
      avatarId: av.id,
      icon: av.icon || '🛡️',
      bg: av.bg,
      wins: 0,
      matches: 0,
      members: [
        { id: 'me', name: pName, icon: pAv.icon || pName.charAt(0), score: Math.max(0, profile.xp || 0), isPlayer: true },
        { id: 'ally-1', name: tr('سلمان', 'Salman'), icon: '🦁', score: 80 + (seed % 40), isPlayer: false },
        { id: 'ally-2', name: tr('حفصة', 'Hafsah'), icon: '📖', score: 65 + (seed % 35), isPlayer: false },
      ],
    };
  }
  saveTeam();
  syncProgressToSupabaseMetadata();
  updateTeamsHomeUI();
  showToast(tr(`🛡️ انضممت إلى فريق «${teamState.name}»`, `🛡️ Joined team "${teamState.name}"`));
  openTeamsModal();
}

function addLocalTeamMember(memberName) {
  if (!teamState) return;
  const clean = String(memberName || '').trim();
  if (!clean) return;
  const icon = AVATARS[1 + (teamState.members.length % (AVATARS.length - 1))].icon || '⭐';
  teamState.members.push({ id: `m-${Date.now()}`, name: clean, icon, score: 40, isPlayer: false });
  saveTeam();
  updateTeamsHomeUI();
  showToast(tr(`تمت إضافة ${clean} إلى الفريق`, `Added ${clean} to team`));
  openTeamsModal();
}

function leaveTeam() {
  teamState = null;
  saveTeam();
  syncProgressToSupabaseMetadata();
  updateTeamsHomeUI();
  showToast(tr('غادرت الفريق', 'Left team'));
  openTeamsModal();
}

function updateTeamBattleBanner() {
  if (!ui.teamBattleBanner) return;
  if (state.mode !== 'team' || !state.teamBattle) {
    ui.teamBattleBanner.hidden = true;
    return;
  }
  const b = state.teamBattle;
  ui.teamBattleBanner.hidden = false;
  ui.teamBattleBanner.textContent = tr(
    `🛡️ معركة الفرق · فريقك «${b.teamName}»: ${state.playerScore} ن (مساهمة الفريق +${b.allyPoints}) ⚔️ ${b.rivalName}: ${state.opponentScore} ن`,
    `🛡️ Team Battle · "${b.teamName}": ${state.playerScore} pts (Team +${b.allyPoints}) ⚔️ ${b.rivalName}: ${state.opponentScore} pts`,
  );
}

function startTeamBattle() {
  if (!teamState) {
    showToast(tr('أنشئ فريقاً أو انضم برمز أولاً', 'Create or join a team first'));
    return;
  }
  closeModal();
  const rival = RIVAL_TEAMS[Math.floor(Math.random() * RIVAL_TEAMS.length)];
  const rivalName = tr(rival.ar, rival.en);
  const allyContributors = Math.max(1, teamState.members.length - 1);
  const allyBonusPerCorrect = Math.min(8, allyContributors * 2);
  state.teamBattle = {
    teamName: teamState.name,
    teamIcon: teamState.icon || '🛡️',
    rivalName,
    rivalIcon: rival.icon,
    allyPoints: allyBonusPerCorrect * 2,
  };
  startRace(rivalName, 'team');
  state.playerScore = state.teamBattle.allyPoints;
  state.opponentScore = 10;
  updateScoreboard();
  if (ui.opponentAvatar) ui.opponentAvatar.textContent = rival.icon;
  if (ui.raceEyebrow) ui.raceEyebrow.textContent = tr(`معركة الفرق · ${teamState.icon} ${teamState.name}`, `Team Battle · ${teamState.icon} ${teamState.name}`);
  updateTeamBattleBanner();
}

function openTeamsModal() {
  if (teamState) {
    const total = getTeamTotalPoints(teamState);
    const membersHtml = teamState.members.map((m) => `
      <div class="team-member-row">
        <span>${m.icon || '👤'} <b>${escapeHtml(m.name)}</b> ${m.isPlayer ? tr('(أنت)', '(You)') : ''}</span>
        <b>${m.score || 0} ${tr('نقطة', 'pts')}</b>
      </div>
    `).join('');
    openModal(
      tr('🛡️ فريقك والتحالف', '🛡️ Your Team & Alliance'),
      `<div class="team-modal-box">
        <div class="team-header-card">
          <div class="team-emblem" style="background: ${teamState.bg || AVATARS[7].bg}">${teamState.icon || '🛡️'}</div>
          <div>
            <strong>${escapeHtml(teamState.name)}</strong>
            <div><span class="team-code-pill">${tr('الرمز:', 'Code:')} ${teamState.code}</span></div>
            <small>${tr(`مجموع نقاط الفريق: ${total} · انتصارات: ${teamState.wins || 0}`, `Total Team Points: ${total} · Wins: ${teamState.wins || 0}`)}</small>
          </div>
        </div>
        <div class="team-members-list">${membersHtml}</div>
        <div class="team-actions-row">
          <button type="button" class="primary-button" data-action="start-team-battle">⚔️ ${tr('معركة فريق ضد فريق', 'Team vs Team Battle')}</button>
          <button type="button" class="ghost-button" data-action="add-team-member">➕ ${tr('أضف عضواً محلياً', 'Add Member')}</button>
        </div>
        <div class="team-actions-row">
          <button type="button" class="ghost-button" data-action="copy-team-code">📋 ${tr('نسخ الرمز', 'Copy Code')}</button>
          <button type="button" class="ghost-button" data-action="leave-team">${tr('مغادرة الفريق', 'Leave Team')}</button>
        </div>
      </div>`,
      'info',
    );
    return;
  }
  const avatarChoices = AVATARS.filter((a) => a.icon).map((a) => `
    <button type="button" class="avatar-option ${selectedTeamAvatarId === a.id ? 'active' : ''}" data-action="pick-team-avatar" data-avatar-id="${a.id}">
      <span class="avatar-dot" style="background: ${a.bg}">${a.icon}</span>
      <span>${tr(a.ar, a.en)}</span>
    </button>
  `).join('');
  openModal(
    tr('🛡️ الفرق والتحالفات', '🛡️ Teams & Alliances'),
    `<div class="team-modal-box">
      <div class="team-form">
        <strong>${tr('إنشاء فريق جديد', 'Create a New Team')}</strong>
        <input type="text" id="teamNameInput" class="team-input" maxlength="24" placeholder="${tr('اسم الفريق (مثلاً: فرسان القرآن)', 'Team name')}" />
        <div class="avatar-grid">${avatarChoices}</div>
        <button type="button" class="primary-button" data-action="create-team">${tr('إنشاء الفريق', 'Create Team')}</button>
      </div>
      <div class="team-form">
        <strong>${tr('أو انضم لفريق برمز', 'Or Join a Team by Code')}</strong>
        <input type="text" id="teamCodeInput" class="team-input" maxlength="8" placeholder="${tr('أدخل رمز الفريق (6 أحرف)', 'Enter 6-char team code')}" />
        <button type="button" class="ghost-button" data-action="join-team">${tr('انضمام للفريق', 'Join Team')}</button>
      </div>
    </div>`,
    'info',
  );
}

// 2) بطاقة «اكتشف Discover»
function defaultDiscoverStats(seasonId) {
  return {
    seasonId,
    categories: { 'القرآن': 14, 'السيرة': 11, 'الفقه': 9, 'الحديث': 10, 'التاريخ': 7, 'العقيدة': 8 },
  };
}

function loadDiscoverStats() {
  const sid = currentSeasonId();
  try {
    const saved = JSON.parse(localStorage.getItem(DISCOVER_KEY) || 'null');
    if (saved && saved.seasonId === sid && saved.categories) return saved;
  } catch (error) { /* ignore */ }
  return defaultDiscoverStats(sid);
}

function saveDiscoverStats() {
  try { localStorage.setItem(DISCOVER_KEY, JSON.stringify(discoverStats)); } catch (error) { /* ignore */ }
}

function recordCategoryPlay(category) {
  if (!category) return;
  const sid = currentSeasonId();
  if (discoverStats.seasonId !== sid) discoverStats = defaultDiscoverStats(sid);
  discoverStats.categories[category] = (discoverStats.categories[category] || 0) + 1;
  saveDiscoverStats();
}

function renderDiscoverSection() {
  if (ui.discoverTopPlayers) {
    let cachedGlobal = [];
    try { cachedGlobal = JSON.parse(localStorage.getItem(DISCOVER_LB_CACHE_KEY) || '[]'); } catch (error) { cachedGlobal = []; }
    const weeklyLocal = loadHistory()
      .slice(-10)
      .map((h, idx) => ({
        name: displayProfileName(),
        score: h.score || 0,
        wins: h.won ? 1 : 0,
        tag: idx,
      }));
    const playerEntry = {
      name: displayProfileName(),
      score: Math.max(profile.xp || 0, weeklyLocal.reduce((mx, r) => Math.max(mx, r.score), 0)),
      wins: profile.wins || 0,
      isYou: true,
    };
    const combined = [
      playerEntry,
      ...cachedGlobal.map((r) => ({ name: r.display_name || r.username || tr('متسابق', 'Racer'), score: Number(r.total_score) || 0, wins: Number(r.games_won) || 0 })),
      { name: tr('سراج (حافظ)', 'Siraj'), score: 420, wins: 6 },
      { name: tr('حفصة القارئة', 'Hafsah'), score: 340, wins: 5 },
      { name: tr('طارق المتسابق', 'Tariq'), score: 260, wins: 4 },
    ].filter((r) => !isExcludedPlayerName(r.name));
    const deduped = [];
    const seenNames = new Set();
    for (const row of combined) {
      if (seenNames.has(row.name)) continue;
      seenNames.add(row.name);
      deduped.push(row);
    }
    deduped.sort((a, b) => b.score - a.score);
    ui.discoverTopPlayers.innerHTML = deduped.slice(0, 4).map((p, idx) => `
      <div class="discover-row">
        <span class="discover-row-main"><span class="discover-rank">${idx + 1}</span><b>${escapeHtml(p.name)} ${p.isYou ? tr('(أنت)', '(You)') : ''}</b></span>
        <small>${p.score} ${tr('نقطة', 'pts')} · ${p.wins} ${tr('فوز', 'W')}</small>
      </div>
    `).join('');
  }
  if (ui.discoverTrendingTopics) {
    const entries = Object.entries(discoverStats.categories || {})
      .sort((a, b) => b[1] - a[1])
      .slice(0, 4);
    ui.discoverTrendingTopics.innerHTML = entries.map(([cat, count], idx) => `
      <button type="button" class="discover-row discover-topic-btn" data-action="play-category" data-category="${cat}">
        <span class="discover-row-main"><span class="discover-rank">#${idx + 1}</span><b>${isEn() ? (CAT_EN[cat] || cat) : cat}</b></span>
        <small>${count} ${tr('مشاركة · العب ←', 'plays · Play →')}</small>
      </button>
    `).join('');
  }
}

// 3) وضع المعلم Teacher (5 أرقام + متابعة إجابات المنضمين)
function genTeacherCode() {
  return String(Math.floor(10000 + Math.random() * 90000));
}

function loadTeacherSessions() {
  try {
    const map = JSON.parse(localStorage.getItem(TEACHER_SESSIONS_KEY) || '{}');
    return map && typeof map === 'object' ? map : {};
  } catch (error) { return {}; }
}

function saveTeacherSessionRecord(session) {
  if (!session || !session.code) return;
  try {
    const map = loadTeacherSessions();
    map[session.code] = session;
    localStorage.setItem(TEACHER_SESSIONS_KEY, JSON.stringify(map));
  } catch (error) { /* ignore */ }
}

function loadTeacherState() {
  try {
    const saved = JSON.parse(localStorage.getItem(TEACHER_KEY) || 'null');
    if (saved && typeof saved === 'object') return saved;
  } catch (error) { /* ignore */ }
  return { role: 'host', hostCode: null, questionIndex: 0, studentCode: null, studentName: '', studentAnsweredKey: null };
}

function saveTeacherState() {
  try { localStorage.setItem(TEACHER_KEY, JSON.stringify(teacherState)); } catch (error) { /* ignore */ }
}

function broadcastTeacherUpdate(session) {
  if (!session || !session.code) return;
  saveTeacherSessionRecord(session);
  if (teacherBroadcast) {
    try { teacherBroadcast.postMessage({ type: 'teacher-session', session }); } catch (error) { /* ignore */ }
  }
  if (teacherRealtimeChannel && supabaseClient && isAppOnline()) {
    try {
      teacherRealtimeChannel.send({ type: 'broadcast', event: 'session', payload: session });
    } catch (error) { /* ignore */ }
  }
}

function connectTeacherRealtime(code) {
  if (!code || !supabaseClient || !isAppOnline()) return;
  if (teacherRealtimeChannel && teacherRealtimeChannel._teacherCode === code) return;
  if (teacherRealtimeChannel) {
    try { supabaseClient.removeChannel(teacherRealtimeChannel); } catch (error) { /* ignore */ }
    teacherRealtimeChannel = null;
  }
  try {
    const ch = supabaseClient.channel(`teacher-${code}`);
    ch._teacherCode = code;
    ch.on('broadcast', { event: 'session' }, ({ payload }) => {
      if (payload && payload.code === code) {
        saveTeacherSessionRecord(payload);
        if (state.screen === 'teacher') renderTeacherScreen();
      }
    }).subscribe();
    teacherRealtimeChannel = ch;
  } catch (error) { /* ignore */ }
}

function createTeacherSession() {
  const code = genTeacherCode();
  const q = QUESTION_BANK[Math.floor(Math.random() * QUESTION_BANK.length)];
  const session = {
    code,
    hostName: displayProfileName(),
    questionId: q.id,
    round: 1,
    students: [],
    updatedAt: Date.now(),
  };
  teacherState.role = 'host';
  teacherState.hostCode = code;
  saveTeacherState();
  broadcastTeacherUpdate(session);
  connectTeacherRealtime(code);
  showToast(tr(`🏫 تم إنشاء جلسة المعلم برمز: ${code}`, `🏫 Teacher session created: ${code}`));
  renderTeacherScreen();
}

function nextTeacherQuestion() {
  const sessions = loadTeacherSessions();
  const session = teacherState.hostCode && sessions[teacherState.hostCode];
  if (!session) { createTeacherSession(); return; }
  const pool = isEn() ? QUESTION_BANK.filter((q) => Boolean(q.en && q.en.question)) : QUESTION_BANK;
  const q = pool[Math.floor(Math.random() * pool.length)];
  session.questionId = q.id;
  session.round = (session.round || 1) + 1;
  session.students = (session.students || []).map((st) => ({ ...st, lastAnswerIndex: null, lastCorrect: null }));
  session.updatedAt = Date.now();
  broadcastTeacherUpdate(session);
  showToast(tr(`📢 تم عرض السؤال #${session.round} للطلاب`, `📢 Question #${session.round} pushed to students`));
  renderTeacherScreen();
}

function joinTeacherSession(rawCode, rawName) {
  const code = String(rawCode || '').trim();
  if (!/^\d{5}$/.test(code)) {
    showToast(tr('أدخل رمز الجلسة المكوّن من 5 أرقام', 'Enter the 5-digit session code'));
    return;
  }
  const sName = String(rawName || displayProfileName()).trim() || tr('طالب', 'Student');
  const sessions = loadTeacherSessions();
  let session = sessions[code];
  if (!session) {
    // Allow cross-device/tab join using deterministic seed if Supabase broadcast hasn't synced yet
    const seed = Number(code) || 10000;
    const q = QUESTION_BANK[seed % QUESTION_BANK.length];
    session = { code, hostName: tr('المعلم', 'Teacher'), questionId: q.id, round: 1, students: [], updatedAt: Date.now() };
  }
  if (!session.students.some((s) => s.name === sName)) {
    session.students.push({ name: sName, score: 0, lastAnswerIndex: null, lastCorrect: null });
  }
  teacherState.role = 'student';
  teacherState.studentCode = code;
  teacherState.studentName = sName;
  saveTeacherState();
  broadcastTeacherUpdate(session);
  connectTeacherRealtime(code);
  showToast(tr(`🎓 انضممت إلى الجلسة ${code}`, `🎓 Joined session ${code}`));
  renderTeacherScreen();
}

function submitStudentAnswer(answerIdx) {
  const sessions = loadTeacherSessions();
  const session = teacherState.studentCode && sessions[teacherState.studentCode];
  if (!session) return;
  const q = QUESTION_BANK.find((item) => item.id === session.questionId) || QUESTION_BANK[0];
  const sName = teacherState.studentName || displayProfileName();
  const isCorrect = answerIdx === q.correct;
  const student = (session.students || []).find((s) => s.name === sName);
  const roundKey = `${session.code}-${session.round}`;
  if (teacherState.studentAnsweredKey === roundKey) return;
  teacherState.studentAnsweredKey = roundKey;
  saveTeacherState();
  if (student) {
    student.lastAnswerIndex = answerIdx;
    student.lastCorrect = isCorrect;
    if (isCorrect) student.score = (student.score || 0) + 10;
  } else {
    session.students.push({ name: sName, score: isCorrect ? 10 : 0, lastAnswerIndex: answerIdx, lastCorrect: isCorrect });
  }
  session.updatedAt = Date.now();
  broadcastTeacherUpdate(session);
  showToast(isCorrect ? tr('✓ إجابة صحيحة (+10 نقاط)', '✓ Correct (+10 pts)') : tr('✕ إجابة غير صحيحة', '✕ Incorrect'));
  renderTeacherScreen();
}

function switchTeacherRole(role) {
  teacherState.role = role === 'student' ? 'student' : 'host';
  saveTeacherState();
  renderTeacherScreen();
}

function renderTeacherScreen() {
  const isHost = teacherState.role !== 'student';
  if (ui.teacherRoleHostBtn) ui.teacherRoleHostBtn.classList.toggle('active', isHost);
  if (ui.teacherRoleStudentBtn) ui.teacherRoleStudentBtn.classList.toggle('active', !isHost);
  if (ui.teacherHostPanel) ui.teacherHostPanel.hidden = !isHost;
  if (ui.teacherStudentPanel) ui.teacherStudentPanel.hidden = isHost;

  const sessions = loadTeacherSessions();
  const letters = isEn() ? LETTERS_EN : LETTERS;

  if (ui.teacherHostPanel && isHost) {
    const session = teacherState.hostCode ? sessions[teacherState.hostCode] : null;
    if (!session) {
      ui.teacherHostPanel.innerHTML = `
        <article class="glass-card teacher-card">
          <h2>${tr('🏫 ابدأ جلسة معلم حية', '🏫 Start a Live Teacher Session')}</h2>
          <p>${tr('أنشئ رمزاً من 5 أرقام ليتمكن طلابك من الانضمام، ثم اعرض لهم الأسئلة وتابع إجاباتهم مباشرة.', 'Generate a 5-digit code for your students, display questions, and track their live answers.')}</p>
          <button type="button" class="primary-button" data-action="create-teacher-session">${tr('إنشاء جلسة برمز 5 أرقام ←', 'Create 5-Digit Session →')}</button>
        </article>
      `;
    } else {
      const q = QUESTION_BANK.find((item) => item.id === session.questionId) || QUESTION_BANK[0];
      const qText = isEn() && q.en && q.en.question ? q.en.question : q.question;
      const qOpts = isEn() && q.en && Array.isArray(q.en.options) ? q.en.options : q.options;
      const students = session.students || [];
      const studentsHtml = students.length
        ? students.map((st) => {
          const cls = st.lastCorrect === true ? 'ok' : st.lastCorrect === false ? 'bad' : '';
          const ansLabel = st.lastAnswerIndex !== null && st.lastAnswerIndex !== undefined
            ? `${letters[st.lastAnswerIndex] || ''} ${st.lastCorrect ? '✓' : '✕'}`
            : tr('بانتظار الإجابة…', 'Waiting…');
          return `<div class="teacher-student-row ${cls}"><div><b>${escapeHtml(st.name)}</b><div><small>${ansLabel}</small></div></div><strong>${st.score || 0} ${tr('ن', 'pts')}</strong></div>`;
        }).join('')
        : `<p><small>${tr('لم ينضم طلاب بعد — شارك الرمز 5 أرقام أو جرّب تبويب «انضمام طالب».', 'No students yet — share the 5-digit code or test via the Student tab.')}</small></p>`;
      ui.teacherHostPanel.innerHTML = `
        <article class="glass-card teacher-card">
          <div class="teacher-code-box">
            <div>
              <small>${tr('رمز الجلسة الحية (5 أرقام)', 'Live Session Code (5 digits)')}</small>
              <div class="teacher-code-digits" id="teacherLiveCode">${session.code}</div>
            </div>
            <div class="team-actions-row">
              <button type="button" class="ghost-button" data-action="copy-teacher-code">📋 ${tr('نسخ الرمز', 'Copy')}</button>
              <button type="button" class="primary-button" data-action="next-teacher-question">${tr('السؤال التالي للطلاب ←', 'Next Question →')}</button>
            </div>
          </div>
          <div class="teacher-q-preview">
            <small>${tr(`السؤال المعروض الآن (جولة #${session.round || 1}) · ${q.category}`, `Live Question (Round #${session.round || 1}) · ${CAT_EN[q.category] || q.category}`)}</small>
            <h3>${escapeHtml(qText)}</h3>
            <div class="teacher-opts-preview">${qOpts.map((opt, idx) => `<div class="teacher-opt-chip ${idx === q.correct ? 'is-correct' : ''}">${letters[idx]}: ${escapeHtml(opt)}</div>`).join('')}</div>
          </div>
          <div>
            <strong>${tr(`إجابات المنضمين (${students.length})`, `Joined Students (${students.length})`)}</strong>
            <div class="teacher-students-list" id="teacherStudentsList">${studentsHtml}</div>
          </div>
        </article>
      `;
    }
  }

  if (ui.teacherStudentPanel && !isHost) {
    const activeSession = teacherState.studentCode ? sessions[teacherState.studentCode] : null;
    if (!activeSession) {
      ui.teacherStudentPanel.innerHTML = `
        <article class="glass-card teacher-card student-join-box">
          <h2>${tr('🎓 انضمام طالب برمز المعلم', '🎓 Join Session as Student')}</h2>
          <input type="text" id="teacherStudentNameInput" class="team-input" maxlength="24" value="${escapeHtml(displayProfileName())}" placeholder="${tr('اسم الطالب', 'Student name')}" />
          <input type="text" id="teacherJoinCodeInput" class="team-input" maxlength="5" inputmode="numeric" value="${teacherState.hostCode || ''}" placeholder="${tr('رمز المعلم (5 أرقام)', '5-digit teacher code')}" />
          <button type="button" class="primary-button" data-action="join-teacher-session">${tr('انضم للجلسة ←', 'Join Session →')}</button>
        </article>
      `;
    } else {
      const q = QUESTION_BANK.find((item) => item.id === activeSession.questionId) || QUESTION_BANK[0];
      const qText = isEn() && q.en && q.en.question ? q.en.question : q.question;
      const qOpts = isEn() && q.en && Array.isArray(q.en.options) ? q.en.options : q.options;
      const roundKey = `${activeSession.code}-${activeSession.round}`;
      const alreadyAnswered = teacherState.studentAnsweredKey === roundKey;
      const me = (activeSession.students || []).find((s) => s.name === (teacherState.studentName || displayProfileName()));
      ui.teacherStudentPanel.innerHTML = `
        <article class="glass-card teacher-card" id="studentQuestionBox">
          <div class="card-heading"><span>${tr(`جلسة ${activeSession.code} · جولة #${activeSession.round || 1}`, `Session ${activeSession.code} · Round #${activeSession.round || 1}`)}</span><strong>${tr('نقاطك:', 'Score:')} ${me ? me.score : 0}</strong></div>
          <h3>${escapeHtml(qText)}</h3>
          <div class="answers-grid">${qOpts.map((opt, idx) => `
            <button type="button" class="answer-button ${alreadyAnswered && idx === q.correct ? 'correct' : alreadyAnswered && me && me.lastAnswerIndex === idx && !me.lastCorrect ? 'wrong' : ''}" data-action="answer-teacher-question" data-answer-index="${idx}" ${alreadyAnswered ? 'disabled' : ''}>
              <span class="answer-letter">${letters[idx]}</span><span class="answer-text">${escapeHtml(opt)}</span>
            </button>
          `).join('')}</div>
          ${alreadyAnswered ? `<p><small>${tr('تم إرسال إجابتك للمعلم — بانتظار السؤال التالي…', 'Answer sent to teacher — waiting for next question…')}</small></p>` : ''}
        </article>
      `;
    }
  }
}

function openTeacherScreen() {
  clearRoundTimers();
  renderTeacherScreen();
  showScreen('teacher');
}

// 4) وضع المشاهدة Spectator (عرض مباشر لمسار السباق دون مشاركة)
function startSpectatorMode(roomCode = '') {
  const rooms = (() => { try { return JSON.parse(localStorage.getItem(ROOMS_KEY) || '[]'); } catch (e) { return []; } })();
  const code = (roomCode || (rooms.length ? rooms[rooms.length - 1].code : 'LIVE01')).toUpperCase();
  // إعدادات الغرفة التي نشاهدها (محلية أو افتراضية) — حتى لا تبقى المشاهدة على 10 أسئلة دائماً.
  const localRoom = rooms.find((r) => r && String(r.code).toUpperCase() === code);
  const specSettings = localRoom ? roomRaceSettings(localRoom) : { count: 10, seconds: 15, totalSeconds: null };
  clearRoundTimers();
  state.mode = 'spectator';
  state.spectating = true;
  state.campaignLevel = null;
  state.teamBattle = null;
  state.opponentName = tr('المتسابق ٢', 'Racer B');
  state.tiebreakRound = 0;
  state.raceTotal = specSettings.count;
  state.powers = { skip: 0, freeze: 0, double: 0 };
  state.doubleNext = false;
  state.frozenUntil = 0;
  state.tournament = null;
  state.questions = seededPick(roomSeed(code), specSettings.count);
  resetRaceState();
  state.locked = true;
  if (ui.race) ui.race.classList.add('is-spectating');
  if (ui.spectatorBanner) {
    ui.spectatorBanner.hidden = false;
    ui.spectatorBanner.textContent = tr(`👁️ وضع المشاهدة المباشر (غرفة ${code}) — تتابع السباق دون مشاركة في الإجابة`, `👁️ Live Spectator Mode (Room ${code}) — Watching without answering`);
  }
  if (ui.opponentName) ui.opponentName.textContent = tr('المتسابق ٢', 'Racer B');
  if (ui.opponentAvatar) ui.opponentAvatar.textContent = '٢';
  if (ui.raceEyebrow) ui.raceEyebrow.textContent = tr(`مشاهدة حية · غرفة ${code}`, `Live Spectate · Room ${code}`);
  if (ui.questionTotal) ui.questionTotal.textContent = String(state.questions.length);
  if (ui.answeredTotal) ui.answeredTotal.textContent = String(state.questions.length);
  if (ui.tiebreakBanner) ui.tiebreakBanner.hidden = true;
  showScreen('race');
  renderQuestion();

  // Read-only live tick advancing both racers on the track until finish (unless live Supabase updates arrive)
  state.spectatorTimer = window.setInterval(() => {
    if (!state.spectating || state.gameOver || state.screen !== 'race') {
      clearInterval(state.spectatorTimer);
      state.spectatorTimer = null;
      return;
    }
    const pHit = Math.random() < 0.72;
    const oHit = Math.random() < 0.68;
    const spectatorStep = 10 / (state.raceTotal || 10);
    if (pHit) {
      state.playerProgress = Math.min(10, state.playerProgress + spectatorStep);
      state.playerScore += 10;
    }
    if (oHit) {
      state.opponentProgress = Math.min(10, state.opponentProgress + spectatorStep);
      state.opponentScore += 10;
    }
    triggerRunnerReaction(ui.playerRunner, pHit ? 'happy' : 'sad');
    triggerRunnerReaction(ui.opponentRunner, oHit ? 'happy' : 'sad');
    updateScoreboard();
    state.index += 1;
    if (state.index >= state.questions.length) {
      finishRace();
    } else {
      renderQuestion();
    }
  }, 2600);

  if (SUPABASE_CONFIGURED && isAppOnline() && supabaseClient) {
    (async () => {
      try {
        const { data: room } = await supabaseClient.from('rooms').select('*').eq('code', code).maybeSingle();
        if (!room || !state.spectating) return;
        const liveSettings = roomRaceSettings(room);
        state.raceTotal = liveSettings.count;
        state.questions = seededPick(roomSeed(code), liveSettings.count);
        const { data: match } = await supabaseClient.from('matches').select('*').eq('room_id', room.id).order('created_at', { ascending: false }).limit(1).maybeSingle();
        if (!match || !state.spectating) return;
        clearInterval(state.spectatorTimer);
        state.spectatorTimer = null;
        const ch = supabaseClient.channel(`spectate-${match.id}`)
          .on('postgres_changes', { event: 'UPDATE', schema: 'public', table: 'matches', filter: `id=eq.${match.id}` }, (payload) => {
            const row = payload.new || {};
            if (!state.spectating) return;
            if (typeof row.player1_score === 'number') state.playerScore = row.player1_score;
            if (typeof row.player2_score === 'number') state.opponentScore = row.player2_score;
            // 399 (v1.5.19): each racer's bar reads their OWN progress
            // column now; the shared column is only the fallback for a
            // race driven by an old client (both per-player columns 0).
            // The shown question follows the furthest racer.
            if (typeof row.player1_question_index === 'number' || typeof row.player2_question_index === 'number' || typeof row.current_question_index === 'number') {
              const p1Idx = typeof row.player1_question_index === 'number' ? row.player1_question_index : 0;
              const p2Idx = typeof row.player2_question_index === 'number' ? row.player2_question_index : 0;
              const legacyIdx = typeof row.current_question_index === 'number' ? row.current_question_index : 0;
              const showP1 = (p1Idx > 0 || p2Idx > 0) ? p1Idx : legacyIdx;
              const showP2 = (p1Idx > 0 || p2Idx > 0) ? p2Idx : legacyIdx;
              const liveTotal = state.raceTotal || 10;
              state.index = Math.min(state.questions.length - 1, Math.max(showP1, showP2));
              state.playerProgress = Math.min(10, ((showP1 + 1) / liveTotal) * 10);
              state.opponentProgress = Math.min(10, ((showP2 + 1) / liveTotal) * 10);
              renderQuestion();
            }
            updateScoreboard();
            if (row.status === 'finished') finishRace();
          })
          .subscribe();
        state.spectatorChannel = ch;
      } catch (error) { /* fall back cleanly to local track simulation */ }
    })();
  }
}

async function openSpectatorModal() {
  const rooms = (() => { try { return JSON.parse(localStorage.getItem(ROOMS_KEY) || '[]'); } catch (e) { return []; } })();
  const suggested = rooms.length ? rooms[rooms.length - 1].code : 'LIVE01';
  const raw = await openPrompt(
    tr('👁️ مشاهدة سباق مباشر', '👁️ Watch a Live Race'),
    tr('أدخل رمز الغرفة للمشاهدة المباشرة:', 'Enter room code to watch live:'),
    suggested,
    'LIVE01',
    tr('مشاهدة الآن', 'Watch Now'),
  );
  const code = (raw || '').trim().toUpperCase();
  if (!code) return;
  closeModal();
  startSpectatorMode(code);
}

function awardLeaguePoints({ won = false, tie = false, campaignPassed = false, stars = 0 } = {}) {
  let gain = 8;
  if (state.mode === 'campaign') {
    gain = campaignPassed ? (20 + stars * 5) : 6;
  } else if (state.mode === 'daily') {
    gain = 25;
  } else if (won) {
    const accuracy = state.raceTotal ? Math.round((state.correct / state.raceTotal) * 100) : 0;
    gain = 35 + (accuracy >= 80 ? 10 : 0);
  } else if (tie) {
    gain = 15;
  }
  leagueState.points = (leagueState.points || 0) + gain;
  leagueState.seasonRaces = (leagueState.seasonRaces || 0) + 1;
  if (won || campaignPassed) leagueState.seasonWins = (leagueState.seasonWins || 0) + 1;
  saveLeague();
  return gain;
}

function evaluateSeasonSettlement(manual = false) {
  const idx = Math.min(LEAGUES.length - 1, Math.max(0, leagueState.leagueIndex || 0));
  const cur = LEAGUES[idx];
  const points = leagueState.points || 0;
  let outcome = 'stay';
  let nextIdx = idx;
  if (cur.promoteAt !== null && points >= cur.promoteAt && idx < LEAGUES.length - 1) {
    outcome = 'promoted';
    nextIdx = idx + 1;
  } else if (idx > 0 && points < cur.safeAt) {
    outcome = 'relegated';
    nextIdx = idx - 1;
  }
  const summary = {
    seasonId: leagueState.seasonId,
    fromLeague: cur.name,
    fromLeagueEn: cur.en,
    toLeague: LEAGUES[nextIdx].name,
    toLeagueEn: LEAGUES[nextIdx].en,
    toIcon: LEAGUES[nextIdx].icon,
    points,
    outcome,
    evaluatedAt: new Date().toISOString(),
  };
  leagueState.leagueIndex = nextIdx;
  leagueState.points = 0;
  leagueState.seasonRaces = 0;
  leagueState.seasonWins = 0;
  leagueState.seasonId = currentSeasonId();
  leagueState.lastEvaluation = summary;
  saveLeague();
  syncProgressToSupabaseMetadata();
  updateHomeStats();
  if (manual) {
    const toName = tr(summary.toLeague, summary.toLeagueEn);
    const headline = outcome === 'promoted'
      ? tr(`🎉 مبروك الترقية إلى دوري ${summary.toIcon} ${toName}!`, `🎉 Promoted to ${summary.toIcon} ${toName} League!`)
      : outcome === 'relegated'
        ? tr(`📉 هبوط موسمي إلى دوري ${summary.toIcon} ${toName}`, `📉 Seasonal relegation to ${summary.toIcon} ${toName} League`)
        : tr(`🛡️ ثبات في دوري ${summary.toIcon} ${toName}`, `🛡️ Stayed in ${summary.toIcon} ${toName} League`);
    openModal(
      tr('📊 نتيجة تقييم نهاية الموسم', '📊 Season Settlement Result'),
      tr(
        `<p><b>${headline}</b></p><p>أنهيت الموسم برصيد <b>${summary.points}</b> نقطة دوري. بدأ موسم جديد من الصفر — اجمع النقاط للترقية التالية!</p>`,
        `<p><b>${headline}</b></p><p>You finished the season with <b>${summary.points}</b> league points. A new season has begun from 0 — earn points toward your next promotion!</p>`,
      ),
      'info',
    );
  }
  return summary;
}

function checkSeasonRolloverOnBoot() {
  const sid = currentSeasonId();
  if (leagueState.seasonId === sid) return;
  if ((leagueState.seasonRaces || 0) > 0) {
    const summary = evaluateSeasonSettlement(false);
    const toName = tr(summary.toLeague, summary.toLeagueEn || summary.toLeague);
    const msg = summary.outcome === 'promoted'
      ? tr(`موسم جديد: ترقيت إلى دوري ${toName}!`, `New season: Promoted to ${toName} League!`)
      : summary.outcome === 'relegated'
        ? tr(`موسم جديد: هبوط إلى دوري ${toName}`, `New season: Relegated to ${toName} League`)
        : tr(`بدأ موسم جديد في دوري ${toName}`, `New season started in ${toName} League`);
    window.setTimeout(() => showToast(msg), 700);
  } else {
    leagueState.seasonId = sid;
    saveLeague();
  }
}

function getCampaignChapter(level) {
  return CAMPAIGN_CHAPTERS.find((ch) => level >= ch.from && level <= ch.to) || CAMPAIGN_CHAPTERS[CAMPAIGN_CHAPTERS.length - 1];
}

function getCampaignLevelConfig(level) {
  const lvl = Math.min(CAMPAIGN_TOTAL_LEVELS, Math.max(1, Number(level) || 1));
  const chapter = getCampaignChapter(lvl);
  const passCount = Math.max(1, Math.ceil(chapter.questionCount * chapter.passRatio));
  return { level: lvl, chapter, questionCount: chapter.questionCount, passCount, difficulty: chapter.difficulty };
}

function getCampaignLevelQuestions(level) {
  const cfg = getCampaignLevelConfig(level);
  const rand = mulberry32(cfg.level * 977 + 131);
  const pickOneGroup = (candidates, count, seen) => {
    const copy = [...candidates];
    const chosen = [];
    while (chosen.length < count && copy.length) {
      const idx = Math.floor(rand() * copy.length);
      const q = copy.splice(idx, 1)[0];
      seen.add(q.id);
      chosen.push(q);
    }
    return chosen;
  };
  const pickFrom = (pool, count, seen) => {
    const avail = pool.filter((q) => !seen.has(q.id));
    if (!isEn()) return pickOneGroup(avail, count, seen);
    const translated = avail.filter((q) => Boolean(q.en && q.en.question));
    const chosen = pickOneGroup(translated, count, seen);
    if (chosen.length < count) {
      const rest = avail.filter((q) => !seen.has(q.id));
      chosen.push(...pickOneGroup(rest, count - chosen.length, seen));
    }
    return chosen;
  };
  const easyPool = QUESTION_BANK.filter((q) => q.difficulty === 'سهل');
  const medPool = QUESTION_BANK.filter((q) => q.difficulty === 'متوسط');
  const hardPool = QUESTION_BANK.filter((q) => q.difficulty === 'صعب');
  const seen = new Set();
  let selected = [];
  if (cfg.level <= 10) {
    selected = pickFrom(easyPool, cfg.questionCount, seen);
  } else if (cfg.level <= 20) {
    const easyCount = Math.ceil(cfg.questionCount * 0.6);
    selected = [...pickFrom(easyPool, easyCount, seen), ...pickFrom(medPool, cfg.questionCount - easyCount, seen)];
  } else if (cfg.level <= 30) {
    selected = pickFrom(medPool, cfg.questionCount, seen);
  } else if (cfg.level <= 40) {
    const hardPick = pickFrom(hardPool, 1, seen);
    selected = [...hardPick, ...pickFrom(medPool, cfg.questionCount - hardPick.length, seen)];
  } else {
    const hardPick = pickFrom(hardPool, Math.min(2, hardPool.length), seen);
    selected = [...hardPick, ...pickFrom(medPool, cfg.questionCount - hardPick.length, seen)];
  }
  if (selected.length < cfg.questionCount) {
    selected = [...selected, ...pickFrom(QUESTION_BANK, cfg.questionCount - selected.length, seen)];
  }
  return selected;
}

function renderCampaignScreen() {
  if (!ui.campaignChapters || !ui.campaignSummaryBar) return;
  const completedMap = campaignState.completed || {};
  const completedCount = Object.keys(completedMap).length;
  const totalStars = Object.values(completedMap).reduce((sum, item) => sum + (item.stars || 0), 0);
  const maxStars = CAMPAIGN_TOTAL_LEVELS * 3;
  ui.campaignSummaryBar.innerHTML = `
    <div class="campaign-stat-box"><strong>${completedCount} / ${CAMPAIGN_TOTAL_LEVELS}</strong><span>${tr('مستويات مكتملة', 'Levels Completed')}</span></div>
    <div class="campaign-stat-box"><strong>${campaignState.unlockedLevel}</strong><span>${tr('المستوى المتاح', 'Unlocked Level')}</span></div>
    <div class="campaign-stat-box"><strong>${totalStars} / ${maxStars} ★</strong><span>${tr('مجموع النجوم', 'Total Stars')}</span></div>
    <div class="campaign-stat-box"><strong>${isLinkedGoogleAccount() ? tr('متزامن ✓', 'Synced ✓') : tr('محلي + أوفلاين', 'Local + Offline')}</strong><span>${tr('حالة الحفظ', 'Save Status')}</span></div>
  `;
  if (ui.playNextCampaignBtn) {
    ui.playNextCampaignBtn.textContent = tr(`العب المستوى ${campaignState.unlockedLevel} ←`, `Play Level ${campaignState.unlockedLevel} →`);
  }
  ui.campaignChapters.innerHTML = CAMPAIGN_CHAPTERS.map((ch) => {
    const nodes = [];
    for (let lvl = ch.from; lvl <= ch.to; lvl += 1) {
      const done = completedMap[lvl];
      const unlocked = lvl <= campaignState.unlockedLevel;
      const isCurrent = lvl === campaignState.unlockedLevel && !done;
      const statusClass = done ? 'completed' : isCurrent ? 'current' : unlocked ? '' : 'locked';
      const starsStr = done ? `${'★'.repeat(done.stars || 1)}${'☆'.repeat(Math.max(0, 3 - (done.stars || 1)))}` : (unlocked ? tr('جاهز', 'Ready') : '🔒');
      nodes.push(`
        <button type="button" class="campaign-level-node ${statusClass}" data-action="play-campaign-level" data-level="${lvl}" aria-label="${tr('المستوى', 'Level')} ${lvl}">
          <span class="campaign-level-num">${lvl}</span>
          <span class="campaign-level-stars">${starsStr}</span>
          <span class="campaign-level-info">${ch.questionCount} ${tr('أسئلة', 'Qs')}</span>
        </button>
      `);
    }
    const chCompleted = Array.from({ length: ch.to - ch.from + 1 }, (_, i) => ch.from + i).filter((l) => completedMap[l]).length;
    const chTitle = isEn() ? (CHAPTER_EN[ch.id] || ch.title) : ch.title;
    const chDiff = isEn() ? (DIFF_EN[ch.difficulty] || ch.difficulty) : ch.difficulty;
    return `
      <article class="campaign-chapter-card glass-card">
        <div class="campaign-chapter-head">
          <h2>${chTitle}</h2>
          <div class="campaign-chapter-meta">
            <span class="chapter-diff-pill ${ch.badgeClass}">${chDiff}</span>
            <span>${chCompleted} / 10 ${tr('مكتمل', 'done')}</span>
          </div>
        </div>
        <div class="campaign-levels-grid">${nodes.join('')}</div>
      </article>
    `;
  }).join('');
}

function openCampaign() {
  clearRoundTimers();
  renderCampaignScreen();
  showScreen('campaign');
}

function startCampaignLevel(level) {
  const lvl = Number(level) || 1;
  if (lvl > campaignState.unlockedLevel) {
    showToast(tr(`أكمل المستوى ${campaignState.unlockedLevel} أولاً لفتح المستوى ${lvl}`, `Complete Level ${campaignState.unlockedLevel} first to unlock Level ${lvl}`));
    return;
  }
  clearRoundTimers();
  const cfg = getCampaignLevelConfig(lvl);
  state.mode = 'campaign';
  state.campaignLevel = lvl;
  state.opponentName = tr(`هدف المستوى ${lvl}`, `Level ${lvl} Target`);
  state.tiebreakRound = 0;
  state.raceTotal = cfg.questionCount;
  state.powers = applyWheelBonusPowers({ skip: 1, freeze: 1, double: 1 });
  state.doubleNext = false;
  state.frozenUntil = 0;
  state.tournament = null;
  state.questions = getCampaignLevelQuestions(lvl);
  resetRaceState();
  state.opponentScore = cfg.passCount;
  state.opponentProgress = Math.min(10, (cfg.passCount / cfg.questionCount) * 10);
  updateScoreboard();
  if (ui.opponentName) ui.opponentName.textContent = tr(`الهدف (${cfg.passCount}/${cfg.questionCount})`, `Target (${cfg.passCount}/${cfg.questionCount})`);
  if (ui.opponentAvatar) ui.opponentAvatar.textContent = '🎯';
  const diffLabel = isEn() ? (DIFF_EN[cfg.difficulty] || cfg.difficulty) : cfg.difficulty;
  if (ui.raceEyebrow) ui.raceEyebrow.textContent = tr(`الحملة الفردية · المستوى ${lvl} من ${CAMPAIGN_TOTAL_LEVELS} (${diffLabel})`, `Solo Campaign · Level ${lvl} of ${CAMPAIGN_TOTAL_LEVELS} (${diffLabel})`);
  if (ui.questionTotal) ui.questionTotal.textContent = String(cfg.questionCount);
  if (ui.answeredTotal) ui.answeredTotal.textContent = String(cfg.questionCount);
  if (ui.tiebreakBanner) ui.tiebreakBanner.hidden = true;
  showScreen('race');
  renderQuestion();
  showToast(tr(`المستوى ${lvl}: أجب ${cfg.passCount} من ${cfg.questionCount} إجابة صحيحة للنجاح`, `Level ${lvl}: Answer ${cfg.passCount} of ${cfg.questionCount} correctly to pass`));
}

function openLeaguesModal() {
  const info = getLeagueStatus();
  const rows = LEAGUES.map((lg, i) => {
    const isCurrent = i === info.index;
    const isPassed = i < info.index;
    const reqText = lg.promoteAt ? tr(`ترقية: ${lg.promoteAt} ن`, `Promote: ${lg.promoteAt} pts`) : tr('أعلى دوري', 'Top League');
    const safeText = lg.safeAt > 0 ? tr(`ثبات: ${lg.safeAt} ن`, `Safe: ${lg.safeAt} pts`) : tr('بداية', 'Start');
    return `
      <div class="league-row ${isCurrent ? 'current' : isPassed ? 'passed' : ''}">
        <div class="league-row-title"><span>${lg.icon}</span><div><b>${tr(lg.name, lg.en)}</b><small>${tr(lg.en, lg.name)}</small></div></div>
        <div class="league-row-meta">${safeText} · ${reqText}${isCurrent ? tr(' · <b>أنت هنا</b>', ' · <b>You</b>') : ''}</div>
      </div>
    `;
  }).join('');
  const evalDisabled = info.seasonRaces < 3;
  const lastEvalHtml = leagueState.lastEvaluation
    ? `<p><small>${tr(
      `آخر تقييم موسمي (${leagueState.lastEvaluation.seasonId}): ${leagueState.lastEvaluation.fromLeague} ← ${leagueState.lastEvaluation.toLeague} (${leagueState.lastEvaluation.points} نقطة)`,
      `Last settlement (${leagueState.lastEvaluation.seasonId}): ${leagueState.lastEvaluation.fromLeagueEn || leagueState.lastEvaluation.fromLeague} → ${leagueState.lastEvaluation.toLeagueEn || leagueState.lastEvaluation.toLeague} (${leagueState.lastEvaluation.points} pts)`,
    )}</small></p>`
    : '';
  openModal(tr('🏅 نظام الدوريات (8 دوريات)', '🏅 League System (8 Leagues)'), `
    <div class="profile-league-box">
      <div class="profile-league-head">
        <strong>${info.league.icon} ${tr(`دوري ${info.league.name} (${info.league.en})`, `${info.league.en} League`)}</strong>
        <span class="league-zone-chip ${info.zone}">${info.zoneLabel}</span>
      </div>
      <div class="xp-row"><div><span>${tr('نقاط الموسم', 'Season Points')} (${leagueState.seasonId})</span><b>${info.nextText}</b></div><div class="progress-track league-track"><span style="width: ${info.progressPct}%"></span></div></div>
      <small>${tr(`سباقات الموسم: ${info.seasonRaces} · انتصارات الموسم: ${info.seasonWins}`, `Season Races: ${info.seasonRaces} · Season Wins: ${info.seasonWins}`)}</small>
    </div>
    <div class="leagues-list">${rows}</div>
    <div class="season-eval-box">
      <small>${evalDisabled
        ? tr(`تحتاج ${3 - info.seasonRaces} سباقات إضافية في هذا الموسم لتقييم نهاية الموسم يدوياً (أو يُقيَّم تلقائياً بنهاية الأسبوع).`, `Play ${3 - info.seasonRaces} more races this season to settle manually (or wait for weekly auto-settlement).`)
        : tr('يمكنك إنهاء الموسم وتطبيق الترقية أو الهبوط الآن:', 'You can settle this season and apply promotion or relegation now:')}</small>
      <button type="button" class="primary-button" data-action="settle-season" ${evalDisabled ? 'disabled' : ''}>${tr('تقييم نهاية الموسم الآن', 'Settle Season Now')}</button>
      ${lastEvalHtml}
    </div>
  `, 'info');
}

function showScreen(name) {
  state.screen = name;
  // O1 (v1.5.17): the 218 badge poll lives only on the home screen.
  if (name === 'home') { startAsyncBadgePoll(); stopBackgroundMusic(); }
  else stopAsyncBadgePoll();
  [ui.home, ui.campaign, ui.hifz, ui.teacher, ui.race, ui.result].forEach((screen) => {
    if (!screen) return;
    const active = screen.id === `${name}Screen`;
    screen.classList.toggle('active', active);
    screen.hidden = !active;
  });
  if (ui.race) ui.race.classList.toggle('is-racing', name === 'race' && !state.gameOver);
  document.querySelectorAll('.bottom-nav .nav-item[data-nav]').forEach((item) => {
    item.classList.toggle('active', item.dataset.nav === name);
  });
  window.scrollTo({ top: 0, behavior: 'smooth' });
  if (name === 'home') refreshAsyncTurnBadge();
}

function shuffle(list) {
  const items = [...list];
  for (let i = items.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [items[i], items[j]] = [items[j], items[i]];
  }
  return items;
}

function validateQuestionBank() {
  // A single bad question must never kill the whole app again (v1.4.2 bug:
  // a duplicated question text threw here, boot() died before bindEvents(),
  // and no button worked). Skip invalid questions with a warning instead.
  const seenIds = new Set();
  const seenTexts = new Set();
  const categories = new Set();
  const invalid = [];
  for (const question of QUESTION_BANK) {
    let reason = null;
    if (seenIds.has(question.id)) reason = `Duplicate question id: ${question.id}`;
    else if (seenTexts.has(question.question)) reason = `Duplicate question text: ${question.question}`;
    else if (!question.source || typeof question.source !== 'string') reason = `Question ${question.id} has no source`;
    else if (!Array.isArray(question.options) || question.correct < 0 || question.correct >= question.options.length) reason = `Invalid correct index for question ${question.id}`;
    else if (question.type === 'order' && (!Array.isArray(question.correctOrder) || question.correctOrder.length !== question.options.length || new Set(question.correctOrder).size !== question.options.length || question.correctOrder.some((i) => i < 0 || i >= question.options.length))) reason = `Invalid order for question ${question.id}`;
    if (reason) {
      console.warn(`تخطَّى سؤالاً غير صالح في بنك الأسئلة: ${reason}`);
      invalid.push(question);
      continue;
    }
    seenIds.add(question.id);
    seenTexts.add(question.question);
    categories.add(question.category);
  }
  if (invalid.length) {
    for (let i = QUESTION_BANK.length - 1; i >= 0; i--) {
      if (invalid.includes(QUESTION_BANK[i])) QUESTION_BANK.splice(i, 1);
    }
  }
  if (QUESTION_BANK.length < 10) throw new Error(`Question bank too small after validation: ${QUESTION_BANK.length} questions`);
  if (categories.size < 6) throw new Error(`Expected 6 categories, found ${categories.size}`);
}

function resetRaceState() {
  state.index = 0;
  state.playerProgress = 0;
  state.opponentProgress = 0;
  state.playerScore = 0;
  state.opponentScore = 0;
  state.streak = 0;
  state.maxStreak = 0;
  state.correct = 0;
  state.times = [];
  state.answers = [];
  state.gameOver = false;
  state.locked = false;
  clearRunnerReactions();
  if (ui.playerScore) {
    ui.playerScore.dataset.countVal = '0';
    ui.playerScore.textContent = '0';
  }
  if (ui.opponentScore) {
    ui.opponentScore.dataset.countVal = '0';
    ui.opponentScore.textContent = '0';
  }
  if (ui.raceStreak) {
    ui.raceStreak.dataset.countVal = '0';
    ui.raceStreak.textContent = '0';
  }
  setProgress(ui.playerRunner, 0);
  setProgress(ui.opponentRunner, 0);
  // في وضع الحملة: الصف الثاني هدف نجاح لا خصماً — تسميته «الهدف» وعلامته 🎯.
  const isCampaignGoal = state.mode === 'campaign';
  if (ui.opponentRoleLabel) ui.opponentRoleLabel.textContent = isCampaignGoal ? tr('الهدف', 'Goal') : tr('الخصم', 'Opponent');
  if (ui.opponentRunner) ui.opponentRunner.classList.toggle('goal-marker', isCampaignGoal);
}

function getModeQuestionSource() {
  if (!kidsMode) return [...QUESTION_BANK];
  const easy = QUESTION_BANK.filter((q) => q.difficulty === 'سهل');
  const shortEasy = easy.filter((q) => q.question.length <= 78);
  return shortEasy.length >= 15 ? shortEasy : easy;
}

function startRace(opponentName = 'سراج', mode = 'training', sharedQuestions = null, categoryFilter = null, questionSeconds = 15, totalSeconds = null) {
  clearRoundTimers();
  startBackgroundMusic();
  // 241 (v1.5.17): only a ghost race keeps the ghost record.
  if (mode !== 'ghost') ghostRace = null;
  state.mode = mode;
  state.spectating = false;
  state.categoryFilter = categoryFilter;
  if (mode !== 'team') state.teamBattle = null;
  if (ui.race) ui.race.classList.remove('is-spectating');
  if (ui.race) ui.race.classList.toggle('is-async', mode === 'async');
  if (ui.spectatorBanner) ui.spectatorBanner.hidden = true;
  if (ui.teamBattleBanner) ui.teamBattleBanner.hidden = mode !== 'team';
  state.campaignLevel = null;
  state.opponentName = opponentName;
  state.tiebreakRound = 0;
  state.raceTotal = 10;
  state.powers = applyWheelBonusPowers({ skip: 1, freeze: 1, double: 1 });
  if (mode === 'async') state.powers = { skip: 0, freeze: 0, double: 0 }; // القوى مخفية في الوضع غير المتزامن (§6.4)
  // 366 (v1.5.18): survival — one life, no powers, no second chances.
  if (mode === 'survival') { state.powers = { skip: 0, freeze: 0, double: 0 }; state.survivalEnded = false; }
  state.questionSeconds = questionSeconds || 15;
  state.matchSeconds = totalSeconds || null;
  state.matchEndsAt = null;
  state.matchEndedByTotalTime = false;
  state.doubleNext = false;
  state.frozenUntil = 0;
  if (mode !== 'tournament') state.tournament = null;
  const categories = ['القرآن', 'السيرة', 'الفقه', 'الحديث', 'التاريخ', 'العقيدة'];
  const picked = [];
  const baseSource = getModeQuestionSource();
  const filteredSource = categoryFilter ? baseSource.filter((q) => q.category === categoryFilter) : baseSource;
  const effectiveSource = filteredSource.length >= 10 ? filteredSource : baseSource;
  const pool = isEn() ? effectiveSource.filter((q) => Boolean(q.en && q.en.question)) : [...effectiveSource];
  if (!categoryFilter) {
    for (const category of categories) {
      const candidates = pool.filter((question) => question.category === category);
      if (candidates.length) {
        const chosen = candidates[Math.floor(Math.random() * candidates.length)];
        picked.push(chosen);
        pool.splice(pool.indexOf(chosen), 1);
      }
    }
  }
  while (picked.length < 10 && pool.length) {
    picked.push(pool.splice(Math.floor(Math.random() * pool.length), 1)[0]);
  }
  // 216 (v1.5.14): NO silent Arabic backfill in EN mode. The old
  // fallback loop filled a short EN race with untranslated questions
  // without telling the player. Now the race is simply shorter, the total
  // stays honest, and the existing in-race translation notice (see
  // renderQuestionContent) tells the player on the first question.
  // (In AR mode pool IS the full source, so nothing changes there.)
  state.enShortfall = null;
  if (isEn() && picked.length < 10) state.enShortfall = { wanted: 10, have: picked.length };
  if (!picked.length && !sharedQuestions) {
    showToast(tr('لا توجد أسئلة إنجليزية متاحة في هذا النمط بعد — جرّب نمطاً آخر أو بدّل إلى العربية.', 'No English questions are available in this mode yet — try another mode or switch to Arabic.'));
    return;
  }
  state.questions = shuffle(picked);
  if (sharedQuestions && sharedQuestions.length) { state.questions = [...sharedQuestions]; state.raceTotal = state.questions.length; state.enShortfall = null; }
  // Keep the total honest when the EN pool ran out (finishRace, progress
  // and the perfect-race check all read raceTotal, not questions.length).
  if (isEn() && !sharedQuestions && state.questions.length < state.raceTotal) state.raceTotal = state.questions.length;
  resetRaceState();
  const shownOpp = displayOpponent(opponentName);
  if (ui.opponentName) ui.opponentName.textContent = shownOpp;
  if (ui.opponentAvatar) ui.opponentAvatar.textContent = shownOpp.charAt(0);
  if (ui.raceEyebrow) {
    ui.raceEyebrow.textContent = mode === 'async'
      ? (onlineEyebrowBase || tr('⏳ مباراة غير متزامنة', '⏳ Async Match'))
      : mode === 'ghost'
        ? tr('👻 سباق الشبح — تجاوز نتيجة صديقك', '👻 Ghost Race — beat your friend’s score')
        : mode === 'survival'
      ? tr('🔥 وضع البقاء — خطأ واحد ينهي الجولة', '🔥 Survival Mode — one wrong answer ends the run')
      : mode === 'tournament' && state.tournament
      ? tr(`بطولة الموسم · الجولة ${state.tournament.round + 1} من 3`, `Season Tournament · Round ${state.tournament.round + 1} of 3`)
      : categoryFilter
        ? tr(`اكتشف · سباق ${categoryFilter}`, `Discover · ${CAT_EN[categoryFilter] || categoryFilter} Race`)
        : kidsMode
          ? tr('🧸 وضع الأطفال · أسئلة سهلة ومبسطة', '🧸 Kids Mode · Easy Questions')
          : tr('تدريب محلي · سباق جديد', 'Local Practice · New Race');
  }
  const raceTipEl = document.querySelector('.race-tip');
  if (raceTipEl) {
    raceTipEl.textContent = mode === 'async'
      ? tr('أجب في النصف الأول من وقت السؤال لتحصل على 10 نقاط بدلاً من 5.', 'Answer in the first half of the question time to earn 10 points instead of 5.')
      : mode === 'survival'
        ? tr('خطأ واحد ينهي الجولة — حافظ على سلسلتك!', 'One wrong answer ends the run — keep your streak alive!')
        : tr('أجب قبل الخصم لتحصل على 10 نقاط بدلاً من 5.', 'Answer before your opponent to earn 10 points instead of 5.');
  }
  if (ui.questionTotal) ui.questionTotal.textContent = String(state.questions.length);
  if (ui.answeredTotal) ui.answeredTotal.textContent = String(state.questions.length);
  if (ui.tiebreakBanner) ui.tiebreakBanner.hidden = true;
  showScreen('race');
  renderQuestion();
}

// 234 (v1.5.17): one read-only server check — has this account already
// completed today's challenge (a finished 'daily' match with today's
// challenge_date)? The server row is the truth: localStorage alone is
// wiped by clearing data, reinstalling, or a second device. A failed
// check (offline, or the row unreadable) returns { checked: false } and
// the caller falls back to the local key — never blocks play on a
// network error.
async function sbHasDailyChallengeToday() {
  if (!isAppOnline()) return { checked: false, done: false };
  const client = await getSupabaseClient();
  if (!client || !supabaseUser) return { checked: false, done: false };
  try {
    const { data, error } = await client.from('matches').select('id').eq('match_type', 'daily').eq('challenge_date', todayKey()).eq('player1_id', supabaseUser.id).limit(1);
    if (error) return { checked: false, done: false };
    return { checked: true, done: Boolean(data && data.length) };
  } catch (error) { return { checked: false, done: false }; }
}

async function startDaily() {
  const today = todayKey();
  if (localStorage.getItem(DAILY_KEY) === today) {
    showToast(tr('لقد أكملت تحدي اليوم — عُد غداً لتحدٍّ جديد!', 'You already completed today’s challenge — come back tomorrow!'));
    return;
  }
  // 234 (v1.5.17): the server decides — a local key is not proof.
  const server = await sbHasDailyChallengeToday();
  if (server.checked && server.done) {
    try { localStorage.setItem(DAILY_KEY, today); } catch (error) { /* no storage */ }
    showToast(tr('لقد أكملت تحدي اليوم — عُد غداً لتحدٍّ جديد!', 'You already completed today’s challenge — come back tomorrow!'));
    return;
  }
  clearRoundTimers();
  const seed = [...today].reduce((sum, ch) => (sum * 31 + ch.charCodeAt(0)) >>> 0, 7);
  const rand = mulberry32(seed);
  const baseSource = getModeQuestionSource();
  const enPool = baseSource.filter((q) => Boolean(q.en && q.en.question));
  const pool = isEn() && enPool.length >= 5 ? [...enPool] : [...baseSource];
  const picked = [];
  while (picked.length < 5 && pool.length) picked.push(pool.splice(Math.floor(rand() * pool.length), 1)[0]);
  state.mode = 'daily';
  state.campaignLevel = null;
  state.opponentName = 'تحدي اليوم';
  state.tiebreakRound = 0;
  state.raceTotal = 5;
  state.powers = applyWheelBonusPowers({ skip: 1, freeze: 1, double: 1 });
  state.doubleNext = false;
  state.frozenUntil = 0;
  state.tournament = null;
  state.questions = picked;
  resetRaceState();
  if (ui.opponentName) ui.opponentName.textContent = tr('تحدي اليوم', 'Daily Challenge');
  if (ui.opponentAvatar) ui.opponentAvatar.textContent = '📅';
  if (ui.raceEyebrow) ui.raceEyebrow.textContent = tr('تحدي اليوم · 5 أسئلة · محاولة واحدة يومياً', 'Daily Challenge · 5 Questions · Once a day');
  if (ui.questionTotal) ui.questionTotal.textContent = '5';
  if (ui.answeredTotal) ui.answeredTotal.textContent = '5';
  if (ui.tiebreakBanner) ui.tiebreakBanner.hidden = true;
  showScreen('race');
  renderQuestion();
  showToast(tr('تحدي اليوم: 5 أسئلة — بالتوفيق!', 'Daily Challenge: 5 questions — Good luck!'));
}

// 453 (v1.5.21): Time Trial («سباق الزمن») — solo, clock-bound.
// Two lengths (60s / 120s, default 120). Questions come one after another
// from the local bank — a seeded shuffle of the WHOLE bank, no repeats
// within the run, no count cap: the run ends only when the mode clock
// hits zero. The bank can never run out mid-run in practice: the fastest
// possible cycle (answer + tap «next») is ~0.5s, so 120s reaches at most
// ~240 questions < 1000 bank questions (AR); a 15s-timeout cycle reaches
// at most 8. In EN mode the translated pool is smaller (230), so only a
// superhuman sub-0.5s pace could exhaust it — advanceQuestion then ends
// the run early through the existing finish path, with correct counts.
// No powers (same as Survival), no bot, no online/Elo/leaderboard.
function startTimeTrial(seconds = 120) {
  const length = seconds === 60 ? 60 : 120;
  clearRoundTimers();
  startBackgroundMusic();
  ghostRace = null;
  state.mode = 'timetrial';
  state.spectating = false;
  state.categoryFilter = null;
  state.teamBattle = null;
  if (ui.race) ui.race.classList.remove('is-spectating');
  if (ui.race) ui.race.classList.toggle('is-async', false);
  if (ui.race) ui.race.classList.add('is-timetrial');
  if (ui.spectatorBanner) ui.spectatorBanner.hidden = true;
  if (ui.teamBattleBanner) ui.teamBattleBanner.hidden = true;
  state.campaignLevel = null;
  state.opponentName = tr('سباق الزمن', 'Time Trial');
  state.tiebreakRound = 0;
  // Clock-bound, not count-bound: raceTotal stays null for the whole run;
  // finishRace sets it to the answered count (see there).
  state.raceTotal = null;
  state.powers = { skip: 0, freeze: 0, double: 0 };
  state.questionSeconds = 15;
  state.matchSeconds = length;
  state.matchEndsAt = null;
  state.matchEndedByTotalTime = false;
  state.doubleNext = false;
  state.frozenUntil = 0;
  state.tournament = null;
  state.enShortfall = null;
  const seed = (Date.now() ^ Math.floor(Math.random() * 0x7fffffff)) >>> 0;
  const rand = mulberry32(seed);
  const source = getModeQuestionSource();
  const pool = isEn() ? source.filter((q) => Boolean(q.en && q.en.question)) : [...source];
  const bank = pool.length ? pool : [...source];
  for (let i = bank.length - 1; i > 0; i--) {
    const j = Math.floor(rand() * (i + 1));
    [bank[i], bank[j]] = [bank[j], bank[i]];
  }
  state.questions = bank;
  resetRaceState();
  if (ui.opponentName) ui.opponentName.textContent = tr('سباق الزمن', 'Time Trial');
  if (ui.opponentAvatar) ui.opponentAvatar.textContent = '⏱';
  if (ui.raceEyebrow) ui.raceEyebrow.textContent = tr(`⏱ سباق الزمن · ${length} ثانية — أجب أكبر عدد ممكن!`, `⏱ Time Trial · ${length}s — answer as many as you can!`);
  // FIX2 — QA-1.5.21 finding 4: the ⏱ lived here AND updateMatchClock
  // prepends another one, so the eyebrow read «⏱ سباق الزمن · ⏱ 2:00».
  // The clock keeps its ⏱; the base keeps only the name.
  onlineEyebrowBase = tr('سباق الزمن', 'Time Trial');
  const raceTipEl = document.querySelector('.race-tip');
  if (raceTipEl) {
    raceTipEl.textContent = tr('أجب أكبر عدد ممكن من الإجابات الصحيحة قبل انتهاء الوقت — كل إجابة صحيحة 10 نقاط.', 'Answer as many questions correctly as you can before time runs out — each correct answer is 10 points.');
  }
  if (ui.tiebreakBanner) ui.tiebreakBanner.hidden = true;
  showScreen('race');
  renderQuestion();
  // The mode clock IS the match clock: matchEndsAt is derived from
  // performance.now() (F3 pattern), so minimising/backgrounding cannot
  // drift it — the 250ms tick only reads the derived remaining time.
  startMatchClock();
}

function startTournament() {
  if (!isAppOnline()) {
    showOfflineRequiredMessage();
    return;
  }
  state.mode = 'tournament';
  state.tournament = { round: 0, opponents: shuffle([...TOURNAMENT_OPPONENTS]) };
  showToast(tr('بطولة الموسم: 3 جولات إقصائية — فُز بها كلها لتصبح البطل!', 'Season Tournament: 3 knockout rounds — win all to become Champion!'));
  startRace(state.tournament.opponents[0], 'tournament');
}

function startTiebreakRound() {
  state.tiebreakRound += 1;
  const usedIds = new Set(state.questions.map((q) => q.id));
  const baseSource = getModeQuestionSource();
  const unused = baseSource.filter((q) => !usedIds.has(q.id));
  const enUnused = unused.filter((q) => Boolean(q.en && q.en.question));
  const pool = isEn() && enUnused.length ? enUnused : unused;
  // 395 (v1.5.19): the tiebreak question used to be drawn with Math.random
  // per device — both devices could play DIFFERENT questions. In an online
  // race both devices share the room code and the tiebreak round number,
  // so the draw is seeded from them (mulberry32, same as seededPick):
  // both devices draw the same question. Local modes have no shared room,
  // so they keep the Math.random draw. (Same-language pools are assumed —
  // a device playing in English draws from its EN pool.)
  const tiebreakIndex = (state.mode === 'online' && onlineMatch && onlineMatch.room && onlineMatch.room.code && pool.length)
    ? Math.floor(mulberry32((roomSeed(onlineMatch.room.code) + state.tiebreakRound * 7919) >>> 0)() * pool.length)
    : Math.floor(Math.random() * pool.length);
  const question = pool[tiebreakIndex];
  state.questions = [question];
  state.index = 0;
  state.raceTotal += 1;
  state.gameOver = false;
  state.locked = false;
  showToast(tr(`⚡ سؤال فاصل — الجولة ${state.tiebreakRound}!`, `⚡ Tiebreaker — Round ${state.tiebreakRound}!`));
  showScreen('race');
  renderQuestion();
}

function renderQuestionContent(question) {
  if (!question) return;
  const enData = question.en && question.en.question ? question.en : null;
  const useEn = isEn() && Boolean(enData);
  const letters = isEn() ? LETTERS_EN : LETTERS;

  ui.category.textContent = isEn() ? (CAT_EN[question.category] || question.category) : question.category;
  ui.difficulty.textContent = isEn() ? (DIFF_EN[question.difficulty] || question.difficulty) : question.difficulty;
  ui.questionType.textContent = isEn() ? (TYPE_EN[question.type] || 'Multiple Choice') : (TYPE_LABELS[question.type] || 'اختيار من متعدد');

  if (ui.questionTranslationNotice) {
    // 216 (v1.5.14): the same notice slot also carries the short-race
    // honesty — on the first question only, when the EN pool ran out in
    // startRace (no second notice UI anywhere).
    const shortfall = isEn() && state.enShortfall && state.index === 0 ? state.enShortfall : null;
    if (isEn() && !enData) {
      ui.questionTranslationNotice.textContent = 'Notice: This question is not yet translated and appears in Arabic — it will be translated later. · ملاحظة: هذا السؤال بالعربية وسيُترجم لاحقاً.';
      ui.questionTranslationNotice.hidden = false;
    } else if (shortfall) {
      ui.questionTranslationNotice.textContent = `Notice: Only ${shortfall.have} of ${shortfall.wanted} questions are available in English — playing ${shortfall.have}. More translations are coming. · ملاحظة: الأسئلة المتاحة بالإنجليزية ${shortfall.have} من ${shortfall.wanted} فقط — ستلعب ${shortfall.have} أسئلة، والمزيد من الترجمات قادم.`;
      ui.questionTranslationNotice.hidden = false;
    } else {
      ui.questionTranslationNotice.hidden = true;
      ui.questionTranslationNotice.textContent = '';
    }
  }

  if (useEn) {
    ui.questionText.innerHTML = `${escapeHtml(enData.question)} <span class="translation-badge" title="ترجمة مساعدة وليست بديلاً عن النص العربي الموثّق">Translation · ترجمة</span>`;
    if (ui.questionArabicCompanion) {
      ui.questionArabicCompanion.textContent = `النص العربي الأصلي: ${question.question}`;
      ui.questionArabicCompanion.hidden = false;
    }
  } else {
    ui.questionText.textContent = question.question;
    if (ui.questionArabicCompanion) {
      ui.questionArabicCompanion.textContent = '';
      ui.questionArabicCompanion.hidden = true;
    }
  }

  if (ui.tiebreakBanner) {
    ui.tiebreakBanner.hidden = state.tiebreakRound === 0;
    if (state.tiebreakRound > 0) {
      ui.tiebreakBanner.textContent = tr(
        `⚡ سؤال فاصل — الجولة ${state.tiebreakRound} · أول من يجيب صحيحاً يحسم السباق`,
        `⚡ Tiebreaker — Round ${state.tiebreakRound} · First right answer wins`,
      );
    }
  }

  ui.answers.innerHTML = '';
  const renderOptInner = (index, arOption) => {
    const enOption = useEn && Array.isArray(enData.options) ? enData.options[index] : null;
    if (useEn && enOption) {
      return `<span class="answer-letter">${letters[index]}</span><span class="answer-option-stack"><span class="answer-text">${escapeHtml(enOption)}</span><small class="answer-ar-sub">${escapeHtml(arOption)}</small></span>`;
    }
    return `<span class="answer-letter">${letters[index]}</span><span class="answer-text">${escapeHtml(arOption)}</span>`;
  };

  if (question.type === 'order') {
    if (!state.locked) {
      ui.feedback.textContent = tr('اضغط على الخيارات بالترتيب الصحيح، ثم اضغط «تأكيد الترتيب».', 'Tap the options in order, then press “Confirm Order”.');
      ui.feedback.className = 'answer-feedback';
    }
    question.options.forEach((option, index) => {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'answer-button order-button';
      button.dataset.answerIndex = index;
      const pickedIndex = state.orderPicked.indexOf(index);
      if (pickedIndex !== -1) button.classList.add('picked');
      button.innerHTML = `${renderOptInner(index, option)}<span class="order-num">${pickedIndex !== -1 ? pickedIndex + 1 : ''}</span>`;
      ui.answers.appendChild(button);
    });
    const confirm = document.createElement('button');
    confirm.type = 'button';
    confirm.className = 'confirm-order-button';
    confirm.textContent = tr('تأكيد الترتيب', 'Confirm Order');
    confirm.disabled = state.spectating || state.locked || state.orderPicked.length !== question.options.length;
    confirm.dataset.action = 'confirm-order';
    ui.answers.appendChild(confirm);
  } else {
    question.options.forEach((option, index) => {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'answer-button';
      button.dataset.answerIndex = index;
      if (state.spectating) button.disabled = true;
      button.innerHTML = renderOptInner(index, option);
      ui.answers.appendChild(button);
    });
  }
}

function refreshRaceLanguage() {
  if (!state.currentQuestion) return;
  if (state.mode === 'campaign' && state.campaignLevel) {
    const cfg = getCampaignLevelConfig(state.campaignLevel);
    const diffLabel = isEn() ? (DIFF_EN[cfg.difficulty] || cfg.difficulty) : cfg.difficulty;
    if (ui.opponentName) ui.opponentName.textContent = tr(`الهدف (${cfg.passCount}/${cfg.questionCount})`, `Target (${cfg.passCount}/${cfg.questionCount})`);
    if (ui.raceEyebrow) ui.raceEyebrow.textContent = tr(`الحملة الفردية · المستوى ${cfg.level} من ${CAMPAIGN_TOTAL_LEVELS} (${diffLabel})`, `Solo Campaign · Level ${cfg.level} of ${CAMPAIGN_TOTAL_LEVELS} (${diffLabel})`);
  } else if (state.mode === 'hifz') {
    const modeMeta = HIFZ_TRAINING_MODES.find((m) => m.id === state.hifzType);
    const modeLabel = modeMeta ? tr(modeMeta.ar, modeMeta.en) : tr('تدريب شامل', 'Mixed Practice');
    if (ui.opponentName) ui.opponentName.textContent = tr('الحفظ القرآني', 'Quran Hifz');
    if (ui.raceEyebrow) ui.raceEyebrow.textContent = tr(`اختبر حفظك · ${modeLabel}`, `Test Your Hifz · ${modeLabel}`);
  } else if (state.mode === 'async') {
    if (ui.opponentName) ui.opponentName.textContent = displayOpponent(state.opponentName);
    if (ui.raceEyebrow) ui.raceEyebrow.textContent = onlineEyebrowBase || tr('⏳ مباراة غير متزامنة', '⏳ Async Match');
  } else if (state.mode === 'daily') {
    if (ui.opponentName) ui.opponentName.textContent = tr('تحدي اليوم', 'Daily Challenge');
    if (ui.raceEyebrow) ui.raceEyebrow.textContent = tr('تحدي اليوم · 5 أسئلة · محاولة واحدة يومياً', 'Daily Challenge · 5 Questions · Once a day');
  } else if (state.mode === 'online') {
    if (ui.opponentName) ui.opponentName.textContent = displayOpponent(state.opponentName);
    if (ui.raceEyebrow) ui.raceEyebrow.textContent = onlineEyebrowBase || tr('سباق مباشر عبر الإنترنت · 10 أسئلة', 'Live Online Race · 10 Questions');
    updateMatchClock();
  } else if (state.mode === 'timetrial') {
    // UI-06 (v1.5.22): a mid-race language switch must keep the
    // «سباق الزمن» eyebrow — the old else-branch fell through to
    // «تدريب محلي · سباق جديد». Re-derive the base in the new language,
    // then let updateMatchClock rewrite the eyebrow and the total-time chip.
    if (ui.opponentName) ui.opponentName.textContent = tr('سباق الزمن', 'Time Trial');
    onlineEyebrowBase = tr('سباق الزمن', 'Time Trial');
    updateMatchClock();
  } else {
    if (ui.opponentName) ui.opponentName.textContent = displayOpponent(state.opponentName);
    if (ui.raceEyebrow) {
      ui.raceEyebrow.textContent = state.mode === 'tournament' && state.tournament
        ? tr(`بطولة الموسم · الجولة ${state.tournament.round + 1} من 3`, `Season Tournament · Round ${state.tournament.round + 1} of 3`)
        : kidsMode
          ? tr('🧸 وضع الأطفال · أسئلة سهلة ومبسطة', '🧸 Kids Mode · Easy Questions')
          : tr('تدريب محلي · سباق جديد', 'Local Practice · New Race');
    }
  }
  renderQuestionContent(state.currentQuestion);
  if (state.locked) {
    const q = state.currentQuestion;
    if (q.type === 'order') {
      markOrderButtons();
    } else {
      ui.answers.querySelectorAll('.answer-button').forEach((button) => {
        const index = Number(button.dataset.answerIndex);
        button.disabled = true;
        if (index === q.correct) button.classList.add('correct');
      });
    }
    if (ui.explanationCard && !ui.explanationCard.hidden) {
      updateExplanationCardBody(q);
    }
  }
}

function renderQuestion() {
  clearTimeout(state.nextTimer);
  state.nextTimer = null;
  clearInterval(state.nextCountdownTimer);
  state.nextCountdownTimer = null;
  clearTimeout(state.pendingBotTimer);
  state.pendingBotTimer = null;
  const question = state.questions[state.index];
  state.currentQuestion = question;
  state.locked = false;
  state.botResponded = false;
  state.botCorrect = Math.random() < (BOT_ACCURACY[question.difficulty] || 0.65);
  // 241 (v1.5.17): the ghost replays its recorded correctness.
  if (state.mode === 'ghost' && ghostRace) {
    const ghostRec = ghostRace.answers[state.index];
    state.botCorrect = Boolean(ghostRec && ghostRec.correct);
  }
  state.startedAt = performance.now();
  state.remaining = state.questionSeconds || 15;
  state.orderPicked = [];
  ui.questionNumber.textContent = state.index + 1;
  if (ui.questionTotal) ui.questionTotal.textContent = state.questions.length;
  ui.answeredCount.textContent = state.index;
  if (ui.answeredTotal) ui.answeredTotal.textContent = state.questions.length;
  ui.feedback.textContent = '';
  ui.feedback.className = 'answer-feedback';
  if (ui.companionBubble) ui.companionBubble.hidden = true;
  if (ui.explanationCard) ui.explanationCard.hidden = true;
  if (ui.explanationArabicRow) ui.explanationArabicRow.hidden = true;
  ui.card.classList.remove('answer-correct', 'answer-wrong');
  ui.raceStreak.textContent = state.streak;
  ui.answers.innerHTML = '';
  renderQuestionContent(question);
  if (state.spectating) {
    state.locked = true;
    updatePowers();
    return;
  }
  updatePowers();
  startTimer();
  startBot();
  if (state.mode === 'ghost') startGhost();
}

function pickOrder(index, button) {
  if (state.locked || state.orderPicked.includes(index)) return;
  state.orderPicked.push(index);
  button.classList.add('picked');
  const num = button.querySelector('.order-num');
  if (num) num.textContent = state.orderPicked.length;
  const question = state.currentQuestion;
  if (state.orderPicked.length === question.options.length) {
    const confirm = document.querySelector('.confirm-order-button');
    if (confirm) confirm.disabled = false;
  }
}

function markOrderButtons() {
  const question = state.currentQuestion;
  ui.answers.querySelectorAll('.answer-button').forEach((button) => {
    const index = Number(button.dataset.answerIndex);
    button.disabled = true;
    const pickedPos = state.orderPicked.indexOf(index);
    const correctPos = question.correctOrder.indexOf(index);
    if (pickedPos !== -1 && pickedPos === correctPos) button.classList.add('correct');
    else if (pickedPos !== -1) button.classList.add('wrong');
    const num = button.querySelector('.order-num');
    if (num) num.textContent = correctPos + 1;
  });
}

function answerOrder() {
  if (state.locked) return;
  const question = state.currentQuestion;
  if (state.orderPicked.length !== question.options.length) return;
  state.locked = true;
  clearInterval(state.timerId);
  state.timerId = null;
  clearTimeout(state.botTimer);
  markOrderButtons();
  const isCorrect = state.orderPicked.join(',') === question.correctOrder.join(',');
  const useEn = isEn() && question.en && Array.isArray(question.en.options);
  const correctOrderText = question.correctOrder
    .map((i) => (useEn ? question.en.options[i] : question.options[i]))
    .join(isEn() ? ' → ' : ' ← ');
  const wrongFeedback = tr(
    `الترتيب الصحيح: ${correctOrderText} · المرجع: ${question.source}`,
    `Correct order: ${correctOrderText} · Source: ${question.source}`,
  );
  scoreAnswer(isCorrect, wrongFeedback, [...state.orderPicked]);
}

// 360 (v1.5.18): startTimer accepts the seconds left to resume from.
// A plain start (no argument) is unchanged; a resume shifts the start
// backwards so BOTH the ring and scoreAnswer's startedAt-based elapsed
// keep the time already spent — cancelling «إنهاء الجولة» no longer
// resets the question clock to a full round.
// 370 (v1.5.18): sounds + music, WebAudio only — no audio assets to
// ship. Effects (correct / wrong / win / click) and background music
// have SEPARATE mute toggles in the profile (soundFx on by default,
// music off by default — never autoplay anything annoying). Every call
// is guarded by its toggle; the AudioContext is created lazily on the
// first user gesture so it never blocks boot.
let sibaqAudioCtx = null;
function sibaqAudioContext() {
  try {
    if (!sibaqAudioCtx) {
      const AC = window.AudioContext || window.webkitAudioContext;
      if (!AC) return null;
      sibaqAudioCtx = new AC();
    }
    if (sibaqAudioCtx.state === 'suspended') sibaqAudioCtx.resume();
    return sibaqAudioCtx;
  } catch (error) { return null; }
}
function sibaqPlayTone(freq, delayMs, durMs, type, gainVal) {
  const ctx = sibaqAudioContext();
  if (!ctx) return;
  try {
    const osc = ctx.createOscillator();
    const gain = ctx.createGain();
    osc.type = type || 'sine';
    osc.frequency.value = freq;
    gain.gain.setValueAtTime(gainVal || 0.06, ctx.currentTime + delayMs / 1000);
    gain.gain.exponentialRampToValueAtTime(0.0001, ctx.currentTime + (delayMs + durMs) / 1000);
    osc.connect(gain);
    gain.connect(ctx.destination);
    osc.start(ctx.currentTime + delayMs / 1000);
    osc.stop(ctx.currentTime + (delayMs + durMs) / 1000);
  } catch (error) { /* audio unavailable — the game plays on silently */ }
}
function playSoundEffect(kind) {
  if (!profile || profile.soundFx === false) return;
  if (kind === 'correct') { sibaqPlayTone(880, 0, 140, 'sine', 0.07); sibaqPlayTone(1318.5, 110, 200, 'sine', 0.07); }
  else if (kind === 'wrong') { sibaqPlayTone(196, 0, 260, 'sawtooth', 0.05); }
  else if (kind === 'win') { [523.25, 659.25, 783.99, 1046.5].forEach((f, i) => sibaqPlayTone(f, i * 130, 220, 'sine', 0.07)); }
  else if (kind === 'click') { sibaqPlayTone(660, 0, 60, 'sine', 0.04); }
}
const SIBAQ_MUSIC_NOTES = [523.25, 587.33, 659.25, 783.99, 880.0, 783.99, 659.25, 587.33];
let sibaqMusicTimer = null;
let sibaqMusicStep = 0;
function startBackgroundMusic() {
  if (!profile || profile.music !== true || sibaqMusicTimer !== null) return;
  if (!sibaqAudioContext()) return;
  sibaqMusicStep = 0;
  sibaqMusicTimer = window.setInterval(() => {
    const note = SIBAQ_MUSIC_NOTES[sibaqMusicStep % SIBAQ_MUSIC_NOTES.length];
    sibaqMusicStep += 1;
    sibaqPlayTone(note, 0, 450, 'sine', 0.03);
  }, 520);
}
function stopBackgroundMusic() {
  if (sibaqMusicTimer !== null) { window.clearInterval(sibaqMusicTimer); sibaqMusicTimer = null; }
}

function startTimer(resumeSeconds = null) {
  clearInterval(state.timerId);
  const total = state.questionSeconds || 15;
  const start = resumeSeconds === null ? performance.now() : performance.now() - Math.max(0, total - resumeSeconds) * 1000;
  if (resumeSeconds !== null) state.startedAt = start;
  state.timerId = window.setInterval(() => {
    const elapsed = (performance.now() - start) / 1000;
    state.remaining = Math.max(0, total - elapsed);
    updateTimer();
    if (state.remaining <= 0) {
      clearInterval(state.timerId);
      state.timerId = null;
      handleAnswer(null);
    }
  }, 50);
  updateTimer();
}

// F3 (v1.5.19, independent reviewer F3 / QA M1): the remaining time,
// derived LIVE from startedAt — never from the 50ms-tick snapshot.
// state.remaining is only refreshed on the tick, so cancelling between
// ticks used to resume from a stale (too large) value and gain up to
// one tick (~50ms) per cancel (~34ms measured over 20 cancels, +682ms
// total). It also fixed the N17 sub-case: cancelling inside the first
// 50ms of a question resumed from the PREVIOUS question's remaining.
// While the timer runs, startedAt is the effective start (set by
// renderQuestion on a fresh question, by startTimer on a resume), so
// this is exact; otherwise fall back to the stored remaining.
function timerRemainingSeconds() {
  const total = state.questionSeconds || 15;
  if (state.timerId !== null && state.startedAt > 0) {
    return Math.max(0, total - (performance.now() - state.startedAt) / 1000);
  }
  return typeof state.remaining === 'number' ? state.remaining : total;
}

function updateTimer() {
  const value = Math.ceil(state.remaining);
  ui.timerValue.textContent = value;
  ui.timerRing.style.setProperty('--timer-progress', `${(state.remaining / (state.questionSeconds || 15)) * 100}%`);
  ui.timerRing.classList.toggle('timer-urgent', state.remaining <= 5 && state.remaining > 0);
  ui.timerRing.classList.toggle('timer-done', state.remaining <= 0);
}

function startMatchClock() {
  stopMatchClock();
  if (!state.matchSeconds) return;
  state.matchEndsAt = performance.now() + state.matchSeconds * 1000;
  state.matchEndedByTotalTime = false;
  updateMatchClock();
  state.matchTimerId = window.setInterval(() => {
    if (state.gameOver) { stopMatchClock(); return; }
    if (state.matchEndsAt && performance.now() >= state.matchEndsAt) {
      state.matchEndedByTotalTime = true;
      stopMatchClock();
      updateMatchClock();
      finishRace();
      return;
    }
    updateMatchClock();
  }, 250);
}

function stopMatchClock() {
  if (state.matchTimerId) { clearInterval(state.matchTimerId); state.matchTimerId = null; }
}

function updateMatchClock() {
  if (!ui.raceEyebrow || !state.matchEndsAt) return;
  const remainSec = Math.max(0, Math.ceil((state.matchEndsAt - performance.now()) / 1000));
  // UI-06 follow-up (v1.5.22, BUILD §11): in Time Trial the eyebrow
  // shows the mode name alone — the total-time chip next to the streak
  // chip already shows the same remaining time, so the clock suffix
  // only duplicated it and squeezed the eyebrow out of its ~84px middle
  // column at 360px. Other modes keep the clock suffix exactly as before.
  ui.raceEyebrow.textContent = state.mode === 'timetrial'
    ? onlineEyebrowBase
    : `${onlineEyebrowBase} · ⏱ ${formatClock(remainSec)}`;
  // UI-06 (v1.5.22): the Time Trial total-time chip shows the same
  // remaining time as the eyebrow, from the same value.
  if (ui.totalTimeValue) ui.totalTimeValue.textContent = formatClock(remainSec);
}

function startBot() {
  if (state.mode === 'daily' || state.mode === 'online' || state.mode === 'campaign' || state.mode === 'hifz' || state.mode === 'async' || state.mode === 'ghost' || state.mode === 'timetrial') return;
  const delay = 2200 + Math.random() * 3900;
  state.botTimer = window.setTimeout(botRespond, delay);
}

function botRespond() {
  if (state.botResponded || state.gameOver) return;
  if (Date.now() < state.frozenUntil) {
    state.botTimer = window.setTimeout(botRespond, state.frozenUntil - Date.now() + 200);
    return;
  }
  state.botResponded = true;
  const opp = displayOpponent(state.opponentName);
  if (state.botCorrect) {
    const botFirst = !state.locked;
    state.opponentProgress = Math.min(10, state.opponentProgress + 1);
    state.opponentScore += botFirst ? 10 : 5;
    updateScoreboard();
    triggerRunnerReaction(ui.opponentRunner, 'happy');
    if (!state.locked) showToast(tr(`⚡ ${opp} أجاب قبلك — تقدّم خطوة`, `⚡ ${opp} answered first — moved ahead`));
  } else {
    triggerRunnerReaction(ui.opponentRunner, 'sad');
    if (!state.locked) showToast(tr(`💨 ${opp} أخطأ — فرصتك الآن`, `💨 ${opp} missed — your chance!`));
  }
}

function applyPendingBotResult(playerWasCorrect) {
  if (state.botResponded || state.gameOver) return;
  if (Date.now() < state.frozenUntil) {
    state.botTimer = window.setTimeout(() => applyPendingBotResult(playerWasCorrect), state.frozenUntil - Date.now() + 200);
    return;
  }
  state.botResponded = true;
  if (state.botCorrect) {
    state.opponentProgress = Math.min(10, state.opponentProgress + 1);
    state.opponentScore += playerWasCorrect ? 5 : 10;
    updateScoreboard();
    triggerRunnerReaction(ui.opponentRunner, 'happy');
  } else {
    triggerRunnerReaction(ui.opponentRunner, 'sad');
  }
}

function formatCorrectAnswerText(question, forceArabic = false) {
  if (!question) return '';
  const useEn = !forceArabic && isEn() && question.en && Array.isArray(question.en.options);
  const opts = useEn ? question.en.options : question.options;
  if (question.type === 'order' && Array.isArray(question.correctOrder)) {
    return question.correctOrder.map((i) => opts[i]).join(forceArabic || !isEn() ? ' ← ' : ' → ');
  }
  return opts && opts[question.correct] !== undefined ? opts[question.correct] : '';
}

function getQuestionExplanation(question, correctText) {
  if (isEn() && question && question.en) {
    if (question.en.explanation && question.en.explanation.trim()) {
      return question.en.explanation.trim();
    }
    const cat = CAT_EN[question.category] || question.category;
    return `In ${cat}, the confirmed answer is “${correctText}” (Translation · ترجمة).`;
  }
  if (question && question.explanation && question.explanation.trim()) {
    return question.explanation.trim();
  }
  return `الإجابة المعتمدة في باب ${question.category} هي: «${correctText}».`;
}

function updateExplanationCardBody(question) {
  if (!ui.explanationCard || !question) return;
  const correctText = formatCorrectAnswerText(question);
  const arCorrectText = formatCorrectAnswerText(question, true);
  if (ui.explanationCorrect) ui.explanationCorrect.textContent = correctText;
  if (ui.explanationText) ui.explanationText.textContent = getQuestionExplanation(question, correctText);
  if (ui.explanationSource) ui.explanationSource.textContent = question.source || tr('بنك الأسئلة الموثّق', 'Question Bank');
  if (ui.explanationArabicRow && ui.explanationArabicCompanion) {
    if (isEn()) {
      const arExp = question.explanation && question.explanation.trim() ? ` · ${question.explanation.trim()}` : '';
      ui.explanationArabicCompanion.textContent = `${question.question} — الإجابة: ${arCorrectText}${arExp} (المصدر: ${question.source})`;
      ui.explanationArabicRow.hidden = false;
    } else {
      ui.explanationArabicCompanion.textContent = '';
      ui.explanationArabicRow.hidden = true;
    }
  }
}

function showAnswerExplanationCard(question) {
  if (!ui.explanationCard || !question) return;
  updateExplanationCardBody(question);
  ui.explanationCard.hidden = false;
  // 9/3 (v1.5.15): scroll the card into view — the fixed bottom nav
  // (styles.css .bottom-nav, y 926–986 at 1920×998) otherwise covers the
  // «next question» button at the bottom of a tall card. The
  // scroll-margin-bottom: 112px on .explanation-card (styles.css, kept in
  // sync with features.css:526) keeps it clear of the dock.
  // behavior MUST be 'instant', not 'smooth': a CDP probe on the real
  // 1920×998 render (sibaq-probe-scroll.mjs) showed the app's smooth call
  // leaving scrollY = 0 after 1.2s (headless Chrome never advances the
  // smooth animation), while 'instant' scrolled immediately (scrollY 46,
  // button bottom 1022 → 976, clickable). The button lives inside a 3s
  // auto-advance window, so a scroll that may never land is a defect.
  ui.explanationCard.scrollIntoView({ block: 'nearest', behavior: 'instant' });

  const isLast = state.index + 1 >= state.questions.length;
  const baseLabel = isLast ? tr('عرض النتيجة ←', 'View Results →') : tr('السؤال التالي ←', 'Next Question →');
  let secondsLeft = 3;
  if (ui.nextQuestionBtn) ui.nextQuestionBtn.textContent = `${baseLabel} (${secondsLeft})`;
  clearInterval(state.nextCountdownTimer);
  state.nextCountdownTimer = window.setInterval(() => {
    secondsLeft -= 1;
    if (secondsLeft <= 0) {
      clearInterval(state.nextCountdownTimer);
      state.nextCountdownTimer = null;
      return;
    }
    if (ui.nextQuestionBtn) ui.nextQuestionBtn.textContent = `${baseLabel} (${secondsLeft})`;
  }, 1000);
}

function scoreAnswer(isCorrect, wrongFeedback, chosen = null) {
  if (state.spectating) return;
  const elapsed = Math.min(state.questionSeconds || 15, Math.max(0.1, (performance.now() - state.startedAt) / 1000));
  state.times.push(elapsed);
  // تسجيل إجابة كل سؤال لعمود results.answers (شاشة المقارنة، §4.2ب) — في
  // الوضع غير المتزامن فقط؛ الأوضاع الأخرى لا تتأثر.
  if (state.mode === 'async') {
    state.answers.push({ q: state.index, chosen: chosen === undefined ? null : chosen, correct: isCorrect, seconds: Math.round(elapsed * 10) / 10 });
  }
  if (state.currentQuestion && state.currentQuestion.category) recordCategoryPlay(state.currentQuestion.category);
  state.lastPlayerCorrect = isCorrect;
  const hasOpponent = state.mode !== 'daily' && state.mode !== 'campaign' && state.mode !== 'hifz' && state.mode !== 'async' && state.mode !== 'timetrial';
  if (isCorrect) {
    const faster = !hasOpponent || !state.botResponded;
    // الوضع غير المتزامن (§6.2): 10 نقاط في النصف الأول من وقت السؤال، 5 في
    // النصف الثاني — لا «قبل الخصم» لحظياً ولا مضاعفة.
    let points = state.mode === 'async'
      ? asyncPointsForAnswer(isCorrect, elapsed, state.questionSeconds)
      : (faster ? 10 : 5);
    if (state.doubleNext && state.mode !== 'async') { points *= 2; state.doubleNext = false; }
    if (state.mode === 'team' && state.teamBattle) {
      const allyBoost = 3;
      points += allyBoost;
      state.teamBattle.allyPoints += allyBoost;
    }
    state.playerScore += points;
    state.correct += 1;
    state.playerProgress = state.raceTotal ? Math.min(10, (state.correct / state.raceTotal) * 10) : Math.min(10, state.playerProgress + 1);
    state.streak += 1;
    // Fix round (B1): track the live maximum — scoreAnswer zeroes
    // state.streak on the first wrong answer, so finishRace can never
    // recover the run's best streak from it afterwards.
    state.maxStreak = Math.max(state.maxStreak || 0, state.streak);
    if (state.streak >= 3) unlockAchievement('streak-3');
    ui.feedback.textContent = kidsMode
      ? tr(`🌟 رائع يا بطل! إجابة صحيحة +${points} نقاط!`, `🌟 Awesome job! Correct answer +${points} pts!`)
      : !hasOpponent
        ? tr(`إجابة صحيحة — +${points} نقاط ✓`, `Correct answer — +${points} pts ✓`)
        : faster
          ? tr(`إجابة صحيحة — +${points} نقاط، أنت الأسرع`, `Correct answer — +${points} pts, you were faster!`)
          : tr(`إجابة صحيحة — +${points} نقاط، الخصم كان أسرع`, `Correct answer — +${points} pts, opponent was faster`);
    ui.feedback.className = 'answer-feedback good';
    playSoundEffect('correct');
    ui.card.classList.add('answer-correct');
    triggerRunnerReaction(ui.playerRunner, 'happy');
    burstSparkles();
    showCompanionMessage('correct');
  } else {
    state.streak = 0;
    // 366 (v1.5.18): in survival the first wrong answer ends the run —
    // advanceQuestion turns this flag into finishRace after the feedback.
    if (state.mode === 'survival') state.survivalEnded = true;
    ui.feedback.textContent = kidsMode
      ? tr('💛 محاولة جميلة! ستصيب الإجابة في السؤال القادم بإذن الله!', '💛 Good try! You will get the next one!')
      : (wrongFeedback || tr('انتهى الوقت — لا تتوقف، السؤال التالي ينتظرك', 'Time is up — keep going!'));
    ui.feedback.className = 'answer-feedback bad';
    playSoundEffect('wrong');
    ui.card.classList.add('answer-wrong');
    triggerRunnerReaction(ui.playerRunner, 'sad');
    if (kidsMode) showCompanionMessage('kids-encourage', tr('لا بأس يا بطل، التعلّم خطوة بخطوة!', 'Keep trying, learning happens step by step!'));
  }
  animateCount(ui.raceStreak, state.streak);
  updateScoreboard();
  updateTeamBattleBanner();
  if (state.mode === 'online') pushOnlineScore();
  if (hasOpponent && !state.botResponded && state.mode !== 'online') {
    clearTimeout(state.pendingBotTimer);
    state.pendingBotTimer = window.setTimeout(() => {
      state.pendingBotTimer = null;
      applyPendingBotResult(isCorrect);
    }, 560);
  }
  showAnswerExplanationCard(state.currentQuestion);
  clearTimeout(state.nextTimer);
  state.nextTimer = window.setTimeout(() => advanceQuestion(), 3000);
}

function handleAnswer(answerIndex) {
  if (state.locked || state.spectating) return;
  const question = state.currentQuestion;
  state.locked = true;
  clearInterval(state.timerId);
  state.timerId = null;
  clearTimeout(state.botTimer);
  const buttons = [...ui.answers.querySelectorAll('.answer-button')];
  if (question.type === 'order') {
    markOrderButtons();
    const isCorrect = state.orderPicked.join(',') === question.correctOrder.join(',');
    const correctOrderText = formatCorrectAnswerText(question);
    scoreAnswer(isCorrect, tr(`الترتيب الصحيح: ${correctOrderText} · المرجع: ${question.source}`, `Correct order: ${correctOrderText} · Source: ${question.source}`), [...state.orderPicked]);
    return;
  }
  buttons.forEach((button) => {
    const index = Number(button.dataset.answerIndex);
    button.disabled = true;
    if (index === question.correct) button.classList.add('correct');
    else if (index === answerIndex) button.classList.add('wrong');
  });
  const isCorrect = answerIndex !== null && answerIndex === question.correct;
  const correctOpt = formatCorrectAnswerText(question);
  const wrongFeedback = answerIndex === null
    ? tr(`انتهى الوقت! الإجابة الصحيحة: ${correctOpt} · المرجع: ${question.source}`, `Time up! Correct answer: ${correctOpt} · Source: ${question.source}`)
    : tr(`ليست الإجابة الصحيحة. المرجع: ${question.source}`, `Incorrect. Source: ${question.source}`);
  scoreAnswer(isCorrect, wrongFeedback, answerIndex);
}

function advanceQuestion() {
  if (state.gameOver || state.screen !== 'race') return;
  // 366 (v1.5.18): survival ends on the first wrong answer — the
  // feedback was already shown for 3s by scoreAnswer's nextTimer.
  if (state.mode === 'survival' && state.survivalEnded) { finishRace(); return; }
  clearTimeout(state.nextTimer);
  state.nextTimer = null;
  clearInterval(state.nextCountdownTimer);
  state.nextCountdownTimer = null;
  if (state.pendingBotTimer) {
    clearTimeout(state.pendingBotTimer);
    state.pendingBotTimer = null;
    applyPendingBotResult(state.lastPlayerCorrect);
  }
  state.index += 1;
  if (state.index >= state.questions.length) finishRace();
  else renderQuestion();
}

function setResultVictoryState(isVictory) {
  const rCard = ui.result ? ui.result.querySelector('.result-card') : null;
  if (rCard) rCard.classList.toggle('is-victory', Boolean(isVictory));
}

function showAnimatedFinalScore(score) {
  if (!ui.finalScore) return;
  ui.finalScore.dataset.countVal = '0';
  ui.finalScore.textContent = '0';
  animateCount(ui.finalScore, score, (n) => String(n), 620);
}

function finishRace() {
  // FIX2 — QA-1.5.21 finding 3: defense-in-depth idempotency guard. A
  // second call used to count the game twice (games/xp double-counted).
  // All six call sites already guard on state.gameOver or are cleared by
  // clearRoundTimers, and every new run resets gameOver in
  // resetRaceState — so no site depends on double-finish behaviour.
  if (state.gameOver) return;
  state.gameOver = true;
  clearRoundTimers();
  stopBackgroundMusic();
  clearRunnerReactions();
  if (ui.race) ui.race.classList.remove('is-racing');
  // 453 (v1.5.21): Time Trial is clock-bound — raceTotal is null during
  // the run. At the finish the run's total IS the answered count
  // (state.times has exactly one entry per scored answer; the question
  // abandoned by the clock has none), so accuracy, profile totals,
  // the result «correct/total» and the race history all read answered.
  if (state.mode === 'timetrial') state.raceTotal = state.times.length;
  const accuracy = state.raceTotal ? Math.round((state.correct / state.raceTotal) * 100) : 0;
  const average = state.times.length ? (state.times.reduce((sum, time) => sum + time, 0) / state.times.length).toFixed(1) : '—';
  const speedSuffix = tr('ث', 's');
  if (ui.resultCompanionBubble) ui.resultCompanionBubble.hidden = true;
  if (ui.resultHifzBtn) ui.resultHifzBtn.hidden = state.mode !== 'hifz';
  if (ui.race) ui.race.classList.remove('is-spectating');
  if (ui.spectatorBanner) ui.spectatorBanner.hidden = true;
  if (ui.teamBattleBanner) ui.teamBattleBanner.hidden = true;

  // الوضع غير المتزامن: إرسال واحد في results + حسم عند اكتمال الطرفين، ثم
  // شاشة الانتظار أو النتيجة — لا نتيجة محلية عامة ولا recordOnlineResult الحي.
  if (state.mode === 'async') {
    finishAsyncRace();
    return;
  }

  if (state.mode === 'spectator' || state.spectating) {
    state.spectating = false;
    showAnimatedFinalScore(state.playerScore);
    ui.finalCorrect.textContent = `${Math.round((state.playerProgress / 10) * state.raceTotal)}/${state.raceTotal}`;
    ui.finalAccuracy.textContent = `${Math.round((state.playerProgress / 10) * 100)}%`;
    ui.finalSpeed.textContent = '—';
    ui.resultEyebrow.textContent = tr('وضع المشاهدة المباشر', 'Live Spectator Mode');
    ui.resultTitle.textContent = tr('👁️ انتهت متابعة السباق', '👁️ Race Watch Finished');
    ui.resultSubtitle.textContent = tr(
      `النتيجة النهائية: ${state.playerScore} مقابل ${state.opponentScore} نقطة.`,
      `Final scoreboard: ${state.playerScore} vs ${state.opponentScore} pts.`,
    );
    if (ui.resultPrimaryBtn) {
      ui.resultPrimaryBtn.textContent = tr('ابدأ سباقك الآن', 'Play Your Own Race');
      ui.resultPrimaryBtn.dataset.action = 'start-race';
    }
    if (ui.resultCampaignBtn) ui.resultCampaignBtn.hidden = true;
    setResultVictoryState(false);
    showScreen('result');
    return;
  }

  if (state.mode === 'hifz') {
    const passed = accuracy >= 60;
    profile.games += 1;
    profile.wins += passed ? 1 : 0;
    profile.totalAnswered += state.raceTotal;
    profile.totalCorrect += state.correct;
    profile.bestStreak = Math.max(profile.bestStreak, state.streak);
    profile.xp += state.playerScore + (passed ? 25 : 8);
    if (state.correct === state.raceTotal && state.raceTotal > 0) unlockAchievement('perfect');
    saveProfile();
    recordDailyActivity({ raceCompleted: true, correctAdded: state.correct });
    const lpGain = awardLeaguePoints({ won: passed });
    showAnimatedFinalScore(state.playerScore);
    ui.finalCorrect.textContent = `${state.correct}/${state.raceTotal}`;
    ui.finalAccuracy.textContent = `${accuracy}%`;
    ui.finalSpeed.textContent = average === '—' ? average : `${average}${speedSuffix}`;
    ui.resultEyebrow.textContent = tr('اختبر حفظك · القرآن الكريم', 'Test Your Hifz · Noble Quran');
    ui.resultTitle.textContent = passed ? tr('📖 حفظ متقن ومبارك!', '📖 Great Hifz Session!') : tr('📖 واصل المراجعة والتثبيت!', '📖 Keep Reviewing!');
    ui.resultSubtitle.textContent = tr(
      `أجبت ${state.correct} من ${state.raceTotal} إجابات صحيحة في الحفظ (+${lpGain} نقطة دوري).`,
      `You answered ${state.correct} of ${state.raceTotal} correctly in Hifz (+${lpGain} League pts).`,
    );
    if (ui.resultPrimaryBtn) {
      ui.resultPrimaryBtn.textContent = tr('أعد التدريب', 'Practice Again');
      ui.resultPrimaryBtn.dataset.action = 'replay-hifz';
    }
    if (ui.resultCampaignBtn) ui.resultCampaignBtn.hidden = true;
    setResultVictoryState(passed);
    showScreen('result');
    if (passed) { createConfetti(); showCompanionMessage('win'); }
    updateHomeStats();
    return;
  }

  if (state.mode === 'campaign' && state.campaignLevel) {
    const cfg = getCampaignLevelConfig(state.campaignLevel);
    const passed = state.correct >= cfg.passCount;
    const stars = !passed ? 0 : state.correct === cfg.questionCount ? 3 : state.correct >= Math.ceil(cfg.questionCount * 0.8) ? 2 : 1;
    if (passed) {
      const prev = campaignState.completed[cfg.level] || {};
      campaignState.completed[cfg.level] = {
        stars: Math.max(prev.stars || 0, stars),
        bestCorrect: Math.max(prev.bestCorrect || 0, state.correct),
        total: cfg.questionCount,
        bestScore: Math.max(prev.bestScore || 0, state.playerScore),
      };
      if (cfg.level >= campaignState.unlockedLevel && cfg.level < CAMPAIGN_TOTAL_LEVELS) {
        campaignState.unlockedLevel = cfg.level + 1;
      }
      saveCampaign();
    }
    profile.games += 1;
    profile.wins += passed ? 1 : 0;
    profile.totalAnswered += state.raceTotal;
    profile.totalCorrect += state.correct;
    profile.bestStreak = Math.max(profile.bestStreak, state.streak);
    const xpGain = state.playerScore + (passed ? 30 + stars * 10 : 8);
    profile.xp += xpGain;
    if (passed) unlockAchievement('first-win');
    if (state.correct === state.raceTotal && state.raceTotal > 0) unlockAchievement('perfect');
    if (profile.games >= 10) unlockAchievement('races-10');
    if (profile.xp >= 500) unlockAchievement('xp-500');
    saveProfile();
    recordDailyActivity({ raceCompleted: true, correctAdded: state.correct });
    const lpGain = awardLeaguePoints({ campaignPassed: passed, stars });
    syncProgressToSupabaseMetadata();
    saveRaceHistory({ date: new Date().toISOString(), mode: `campaign-${cfg.level}`, score: state.playerScore, correct: state.correct, total: state.raceTotal, won: passed });

    ui.finalScore && showAnimatedFinalScore(state.playerScore);
    ui.finalCorrect.textContent = `${state.correct}/${state.raceTotal}`;
    ui.finalAccuracy.textContent = `${accuracy}%`;
    ui.finalSpeed.textContent = average === '—' ? average : `${average}${speedSuffix}`;
    if (passed) {
      const unlockedMsg = cfg.level < CAMPAIGN_TOTAL_LEVELS
        ? tr(` وفُتح المستوى ${cfg.level + 1}!`, ` and Level ${cfg.level + 1} is now unlocked!`)
        : tr(' وأتممت جميع مستويات الحملة الـ 50!', ' and you completed all 50 campaign levels!');
      ui.resultEyebrow.textContent = tr(`الحملة الفردية · المستوى ${cfg.level}`, `Solo Campaign · Level ${cfg.level}`);
      ui.resultTitle.textContent = tr(`🎉 اجتزت المستوى ${cfg.level}! (${'★'.repeat(stars)})`, `🎉 Passed Level ${cfg.level}! (${'★'.repeat(stars)})`);
      ui.resultSubtitle.textContent = tr(
        `حققت ${state.correct}/${cfg.questionCount} إجابات صحيحة${unlockedMsg} (+${lpGain} نقطة دوري)`,
        `You scored ${state.correct}/${cfg.questionCount} correct${unlockedMsg} (+${lpGain} League pts)`,
      );
      if (ui.resultPrimaryBtn) {
        if (cfg.level < CAMPAIGN_TOTAL_LEVELS) {
          ui.resultPrimaryBtn.textContent = tr(`المستوى ${cfg.level + 1} ←`, `Level ${cfg.level + 1} →`);
          ui.resultPrimaryBtn.dataset.action = 'next-campaign-level';
        } else {
          ui.resultPrimaryBtn.textContent = tr('إعادة المستوى', 'Replay Level');
          ui.resultPrimaryBtn.dataset.action = 'replay-campaign-level';
        }
      }
    } else {
      ui.resultEyebrow.textContent = tr(`الحملة الفردية · المستوى ${cfg.level}`, `Solo Campaign · Level ${cfg.level}`);
      ui.resultTitle.textContent = tr('لم تجتز المستوى بعد', 'Level Not Passed Yet');
      ui.resultSubtitle.textContent = tr(
        `تحتاج ${cfg.passCount} من ${cfg.questionCount} إجابات صحيحة لفتح المستوى التالي (+${lpGain} نقطة دوري).`,
        `You need ${cfg.passCount} of ${cfg.questionCount} correct answers to unlock the next level (+${lpGain} League pts).`,
      );
      if (ui.resultPrimaryBtn) {
        ui.resultPrimaryBtn.textContent = tr('إعادة المستوى', 'Replay Level');
        ui.resultPrimaryBtn.dataset.action = 'replay-campaign-level';
      }
    }
    // 368 (v1.5.18): on a PASSED level the map button becomes
    // «↻ إعادة المستوى» beside «المستوى التالي» — chasing 3 stars no
    // longer means leaving for the map and re-picking the level. On a
    // failed level it stays the campaign map.
    if (ui.resultCampaignBtn) {
      if (passed) {
        ui.resultCampaignBtn.textContent = tr('↻ إعادة المستوى', '↻ Replay Level');
        ui.resultCampaignBtn.dataset.action = 'replay-campaign-level';
      } else {
        ui.resultCampaignBtn.textContent = tr('خريطة الحملة', 'Campaign Map');
        ui.resultCampaignBtn.dataset.action = 'open-campaign';
      }
      ui.resultCampaignBtn.hidden = false;
    }
    setResultVictoryState(passed);
    showScreen('result');
    updateHomeStats();
    if (passed) {
      createConfetti();
      playSoundEffect('win');
      showCompanionMessage('win');
      notify(tr(`🏆 اجتزت المستوى ${cfg.level}!`, `🏆 Passed Level ${cfg.level}!`), tr(`حصلت على ${stars} نجوم و+${lpGain} نقطة دوري`, `Earned ${stars} stars & +${lpGain} League pts`));
    }
    return;
  }

  if (ui.resultPrimaryBtn) {
    ui.resultPrimaryBtn.textContent = tr('إعادة المباراة', 'Play Again');
    ui.resultPrimaryBtn.dataset.action = 'start-race';
  }
  if (ui.resultCampaignBtn) ui.resultCampaignBtn.hidden = true;
  // 366 (v1.5.18): a survival run replays as survival, not training.
  // Fix round (N21): the eyebrow/title/subtitle writes that used to
  // live in this block were dead — the second survival block below
  // overwrites them after bestSurvivalStreak is updated — so only the
  // replay button stays here; the result text is set once, below.
  if (state.mode === 'survival' && ui.resultPrimaryBtn) {
    ui.resultPrimaryBtn.textContent = tr('العب وضع البقاء مجدداً', 'Play Survival Again');
    ui.resultPrimaryBtn.dataset.action = 'start-survival';
  }

  const playerWon = state.playerProgress > state.opponentProgress || (state.playerProgress === state.opponentProgress && state.playerScore >= state.opponentScore);
  const tie = state.playerProgress === state.opponentProgress && state.playerScore === state.opponentScore;
  // Fix round (B2): survival ends on the first wrong answer, always —
  // a tie with the bot (including 0–0 on question 1, the common case
  // since the bot answers seconds later) must never open a tiebreak.
  if (tie && !state.matchEndedByTotalTime && state.mode !== 'daily' && state.mode !== 'survival' && state.mode !== 'timetrial' && state.tiebreakRound < 3) { startTiebreakRound(); return; }
  const won = playerWon && !tie;
  profile.games += 1;
  profile.wins += won ? 1 : 0;
  profile.totalAnswered += state.raceTotal;
  profile.totalCorrect += state.correct;
  // Fix round (B1): record from the live maximum, not the streak left
  // standing at the finish — scoreAnswer zeroes state.streak on the
  // first wrong answer, before finishRace ever runs.
  const runBestStreak = Math.max(state.streak, state.maxStreak || 0);
  profile.bestStreak = Math.max(profile.bestStreak, runBestStreak);
  // 366 (v1.5.18): the survival record lives in the profile (and the
  // profile sheet shows it) — the longest run of consecutive correct
  // answers before the run-ending mistake.
  if (state.mode === 'survival') profile.bestSurvivalStreak = Math.max(profile.bestSurvivalStreak || 0, runBestStreak);
  // 453 (v1.5.21): best correct-count per Time Trial length — updated
  // only when beaten. Quitting mid-run never reaches finishRace, so a
  // quit records nothing.
  if (state.mode === 'timetrial') {
    const key = String(state.matchSeconds || 120);
    const best = profile.bestTimeTrial || (profile.bestTimeTrial = { '60': 0, '120': 0 });
    if (state.correct > (best[key] || 0)) best[key] = state.correct;
  }
  let xpGain = state.playerScore + (won ? 15 : 5);
  if (state.mode === 'daily') {
    xpGain += 50;
    // 402 (v1.5.19): same guard as the other DAILY_KEY writes — a
    // storage failure must not throw out of finishRace.
    try { localStorage.setItem(DAILY_KEY, todayKey()); } catch (error) { /* no storage */ }
    unlockAchievement('daily');
  }
  profile.xp += xpGain;
  if (won) unlockAchievement('first-win');
  // 453 (v1.5.21): «perfect» means every question of a fixed-count race
  // — a clock-bound run with all-answered-correct is not a perfect race.
  if (state.mode !== 'timetrial' && state.correct === state.raceTotal && state.raceTotal > 0) unlockAchievement('perfect');
  if (profile.games >= 10) unlockAchievement('races-10');
  if (profile.xp >= 500) unlockAchievement('xp-500');
  saveProfile();
  recordDailyActivity({ raceCompleted: true, correctAdded: state.correct, dailyCompleted: state.mode === 'daily' });
  const lpGain = awardLeaguePoints({ won, tie });
  if (state.mode === 'team' && teamState) {
    const meMember = teamState.members.find((m) => m.isPlayer);
    if (meMember) meMember.score = (meMember.score || 0) + state.playerScore;
    teamState.matches = (teamState.matches || 0) + 1;
    if (won) teamState.wins = (teamState.wins || 0) + 1;
    saveTeam();
    updateTeamsHomeUI();
  }
  syncProgressToSupabaseMetadata();
  saveRaceHistory({ date: new Date().toISOString(), mode: state.mode, score: state.playerScore, correct: state.correct, total: state.raceTotal, won, opponentName: state.mode === 'online' ? state.opponentName : undefined });
  showAnimatedFinalScore(state.playerScore);
  ui.finalCorrect.textContent = `${state.correct}/${state.raceTotal}`;
  ui.finalAccuracy.textContent = `${accuracy}%`;
  ui.finalSpeed.textContent = average === '—' ? average : `${average}${speedSuffix}`;
  const opp = displayOpponent(state.opponentName);
  const pFirst = displayProfileName().trim().split(' ')[0];
  if (state.mode === 'team' && state.teamBattle) {
    if (ui.resultPrimaryBtn) {
      ui.resultPrimaryBtn.textContent = tr('أعد معركة الفريق', 'Rematch Team Battle');
      ui.resultPrimaryBtn.dataset.action = 'replay-team-battle';
    }
    ui.resultEyebrow.textContent = tr(`معركة الفرق · ${state.teamBattle.teamIcon} ${state.teamBattle.teamName}`, `Team Battle · ${state.teamBattle.teamIcon} ${state.teamBattle.teamName}`);
    ui.resultTitle.textContent = won
      ? tr(`🛡️ انتصار فريق «${state.teamBattle.teamName}»!`, `🛡️ Victory for "${state.teamBattle.teamName}"!`)
      : tr(`تقدّم «${state.teamBattle.rivalName}» هذه المرة`, `"${state.teamBattle.rivalName}" edged ahead`);
    ui.resultSubtitle.textContent = tr(
      `مجموع فريقك: ${state.playerScore} مقابل ${state.opponentScore} نقطة (+${lpGain} نقطة دوري).`,
      `Your team total: ${state.playerScore} vs ${state.opponentScore} pts (+${lpGain} League pts).`,
    );
  } else if (state.mode === 'daily') {
    ui.resultEyebrow.textContent = tr('تحدي اليوم', 'Daily Challenge');
    ui.resultTitle.textContent = tr('أكملت تحدي اليوم!', 'Daily Challenge Completed!');
    ui.resultSubtitle.textContent = tr(
      `أجبت ${state.correct} من 5 إجابات صحيحة — مكافأة التحدي +50 XP و+${lpGain} نقطة دوري.`,
      `You answered ${state.correct} of 5 correctly — Bonus +50 XP & +${lpGain} League pts.`,
    );
  } else if (tie) {
    ui.resultEyebrow.textContent = tr('تعادل قوي', 'Close Tie');
    ui.resultTitle.textContent = tr('تعادل بعد 3 أسئلة فاصلة!', 'Tied After 3 Tiebreakers!');
    ui.resultSubtitle.textContent = tr(`تساوى الطرفان حتى بعد الأسئلة الفاصلة — +${lpGain} نقطة دوري.`, `Both sides tied even after tiebreakers — +${lpGain} League pts.`);
  } else if (playerWon) {
    ui.resultEyebrow.textContent = tr('انتصار ذهبي', 'Golden Victory');
    ui.resultTitle.textContent = tr(`أحسنت يا ${pFirst}!`, `Well done, ${pFirst}!`);
    ui.resultSubtitle.textContent = tr(`سرعتك صنعت الفارق. واصلت حتى النهاية (+${lpGain} نقطة دوري).`, `Your speed made the difference (+${lpGain} League pts).`);
  } else {
    ui.resultEyebrow.textContent = tr('سباق قوي', 'Tough Race');
    ui.resultTitle.textContent = tr(`${opp} سبقك هذه المرة`, `${opp} finished ahead this time`);
    ui.resultSubtitle.textContent = tr(`راجع المصادر وحاول مرة أخرى — +${lpGain} نقطة دوري.`, `Review the sources and try again — +${lpGain} League pts.`);
  }
  if (state.tiebreakRound > 0 && !tie) ui.resultSubtitle.textContent += tr(' (حُسم بسؤال فاصل ⚡)', ' (Decided by tiebreaker ⚡)');
  // 366 (v1.5.18): the survival subtitle above must survive the
  // tiebreak suffix — it is set after the generic title block, so a
  // survival run never shows a generic win/lose line. The title names
  // the run's best streak (fix round B1), not the zeroed streak.
  if (state.mode === 'survival') {
    ui.resultEyebrow.textContent = tr('🔥 وضع البقاء', '🔥 Survival Mode');
    ui.resultTitle.textContent = tr(`سلسلتك: ${state.maxStreak || 0} إجابات صحيحة متتالية`, `Your streak: ${state.maxStreak || 0} correct in a row`);
    ui.resultSubtitle.textContent = tr(`أطول سلسلة بقاء لك: ${profile.bestSurvivalStreak || 0} إجابات صحيحة متتالية.`, `Your longest survival streak: ${profile.bestSurvivalStreak || 0} correct in a row.`);
  }
  // 453 (v1.5.21): the Time Trial result names the run's correct count
  // and the stored best for this length; «play again» replays the same
  // length. The standard result screen is otherwise untouched.
  if (state.mode === 'timetrial') {
    const key = String(state.matchSeconds || 120);
    const best = (profile.bestTimeTrial && profile.bestTimeTrial[key]) || 0;
    ui.resultEyebrow.textContent = tr(`⏱ سباق الزمن · ${key} ثانية`, `⏱ Time Trial · ${key}s`);
    ui.resultTitle.textContent = tr(`أجبت ${state.correct} إجابة صحيحة!`, `You answered ${state.correct} correctly!`);
    ui.resultSubtitle.textContent = tr(
      `أفضل نتيجة لك في ${key} ثانية: ${best} إجابة صحيحة.`,
      `Your best in ${key}s: ${best} correct answers.`,
    );
    if (ui.resultPrimaryBtn) {
      ui.resultPrimaryBtn.textContent = tr('العب مجدداً', 'Play Again');
      ui.resultPrimaryBtn.dataset.action = 'start-timetrial';
      ui.resultPrimaryBtn.dataset.seconds = key;
    }
  }
  setResultVictoryState(won || state.mode === 'daily');
  showScreen('result');
  updateHomeStats();
  recordOnlineResult();
  if (won) {
    createConfetti();
    playSoundEffect('win');
    showCompanionMessage('win');
    notify(tr('🏆 فزت بالسباق!', '🏆 You won the race!'), tr(`نتيجتك ${state.playerScore} نقطة`, `Your score: ${state.playerScore} pts`));
  }
  if (state.mode === 'tournament') handleTournamentFinish(won);
}

async function handleTournamentFinish(won) {
  if (!state.tournament) return;
  if (won) {
    if (state.tournament.round < 2) {
      state.tournament.round += 1;
      const next = state.tournament.opponents[state.tournament.round];
      const nextName = displayOpponent(next);
      const go = await openConfirm(
        tr('🎉 فزت بالجولة!', '🎉 Round Won!'),
        tr(`<p>تأهلت إلى الجولة ${state.tournament.round + 1} من 3 — خصمك القادم: <b>${nextName}</b>.</p>`, `<p>You advanced to Round ${state.tournament.round + 1} of 3 — Next opponent: <b>${nextName}</b>.</p>`),
        tr('ابدأ الجولة التالية', 'Start Next Round'),
        tr('العودة للرئيسية', 'Back to Home'),
      );
      if (go === true) startRace(next, 'tournament'); else showScreen('home');
    } else {
      unlockAchievement('champion');
      profile.xp += 100;
      saveProfile();
      const go = await openConfirm(
        tr('👑 بطل البطولة!', '👑 Tournament Champion!'),
        tr('<p>فزت بالبطولة كاملة! مكافأة البطل: +100 نقطة خبرة.</p>', '<p>You won the entire tournament! Champion reward: +100 XP.</p>'),
        tr('العب من جديد', 'Play Again'),
        tr('العودة للرئيسية', 'Back to Home'),
      );
      if (go === true) startRace(); else showScreen('home');
    }
  } else {
    const opp = displayOpponent(state.opponentName);
    const go = await openConfirm(
      tr('💔 خرجت من البطولة', '💔 Eliminated from Tournament'),
      tr(`<p>خسرت الجولة ضد <b>${opp}</b>. درّب أكثر وحاول مرة أخرى!</p>`, `<p>You lost this round against <b>${opp}</b>. Practice more and try again!</p>`),
      tr('إعادة البطولة', 'Retry Tournament'),
      tr('العودة للرئيسية', 'Back to Home'),
    );
    if (go === true) startTournament(); else showScreen('home');
  }
}

function clearRoundTimers() {
  stopMatchClock();
  if (ui.race) ui.race.classList.remove('is-async');
  if (ui.race) ui.race.classList.remove('is-timetrial');
  clearInterval(state.timerId);
  state.timerId = null;
  clearTimeout(state.botTimer);
  state.botTimer = null;
  clearTimeout(state.pendingBotTimer);
  state.pendingBotTimer = null;
  clearTimeout(state.nextTimer);
  state.nextTimer = null;
  clearInterval(state.nextCountdownTimer);
  state.nextCountdownTimer = null;
  clearInterval(state.spectatorTimer);
  state.spectatorTimer = null;
  if (state.spectatorChannel && supabaseClient) {
    try { supabaseClient.removeChannel(state.spectatorChannel); } catch (error) { /* ignore */ }
    state.spectatorChannel = null;
  }
}

function prefersReducedMotion() {
  return Boolean(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);
}

function popElement(el) {
  if (!el || prefersReducedMotion()) return;
  el.classList.remove('is-popping');
  window.requestAnimationFrame(() => el.classList.add('is-popping'));
}

function animateCount(el, targetValue, formatFn = (n) => String(n), duration = 420) {
  if (!el) return;
  const target = Math.max(0, Math.round(Number(targetValue) || 0));
  const prevRaw = el.dataset.countVal;
  const prev = prevRaw === undefined ? NaN : Number(prevRaw);
  el.dataset.countVal = String(target);
  if (el._countRaf) {
    cancelAnimationFrame(el._countRaf);
    el._countRaf = null;
  }
  if (prefersReducedMotion() || Number.isNaN(prev) || prev === target) {
    el.textContent = formatFn(target);
    return;
  }
  if (target > prev) popElement(el);
  const start = performance.now();
  const delta = target - prev;
  const step = (now) => {
    const t = Math.min(1, (now - start) / duration);
    const eased = 1 - Math.pow(1 - t, 3);
    const val = Math.round(prev + delta * eased);
    el.textContent = formatFn(val);
    if (t < 1) {
      el._countRaf = requestAnimationFrame(step);
    } else {
      el._countRaf = null;
      el.textContent = formatFn(target);
    }
  };
  el._countRaf = requestAnimationFrame(step);
}

function triggerRunnerReaction(runner, kind) {
  if (!runner) return;
  const bubble = runner.querySelector('.runner-bubble');
  clearTimeout(runner._reactionTimer);
  runner.classList.remove('is-happy', 'is-sad');
  if (bubble) bubble.textContent = kind === 'happy' ? '🎉😃' : '😢😮💨';
  window.requestAnimationFrame(() => {
    runner.classList.add(kind === 'happy' ? 'is-happy' : 'is-sad');
  });
  runner._reactionTimer = window.setTimeout(() => {
    runner.classList.remove('is-happy', 'is-sad');
    runner._reactionTimer = null;
  }, 1450);
}

function clearRunnerReactions() {
  [ui.playerRunner, ui.opponentRunner].forEach((runner) => {
    if (!runner) return;
    clearTimeout(runner._reactionTimer);
    runner._reactionTimer = null;
    runner.classList.remove('is-happy', 'is-sad');
  });
}

// setProgress takes a 0–10 track value: progress = (correct / totalQuestions) * 10, so the track ratio is correct / totalQuestions.
function setProgress(runner, progress) {
  if (!runner) return;
  const ratio = Math.max(0, Math.min(1, Number(progress || 0) / 10));
  runner.style.setProperty('--progress', progress);
  const track = runner.closest('.track-line');
  if (track) {
    track.style.setProperty('--progress', `${ratio * 100}%`);
    track.style.setProperty('--progress-ratio', String(ratio));
  }
}

function updateScoreboard() {
  animateCount(ui.playerScore, state.playerScore);
  animateCount(ui.opponentScore, state.opponentScore);
  setProgress(ui.playerRunner, state.playerProgress);
  setProgress(ui.opponentRunner, state.opponentProgress);
}

function updatePowers() {
  const map = [
    ['powerSkip', 'powerSkipCount', state.powers.skip],
    ['powerFreeze', 'powerFreezeCount', state.powers.freeze],
    ['powerDouble', 'powerDoubleCount', state.powers.double],
  ];
  for (const [btnId, countId, left] of map) {
    const btn = document.getElementById(btnId);
    const count = document.getElementById(countId);
    if (count) count.textContent = left;
    if (!btn) continue;
    // UI-13 (v1.5.22): freeze has no opponent in Daily / Campaign /
    // Online — disable it outright (visible .disabled state + the
    // disabled attribute, so no tap and no post-tap toast) instead of
    // letting the player tap it and learn it does nothing. The
    // once-per-race rule and the 5-second freeze are unchanged.
    const freezeNoOpponent = btnId === 'powerFreeze'
      && (state.mode === 'daily' || state.mode === 'campaign' || state.mode === 'online');
    btn.classList.toggle('disabled', left <= 0 || freezeNoOpponent);
    btn.disabled = freezeNoOpponent;
  }
}

function usePower(kind) {
  if (state.screen !== 'race' || state.locked || state.gameOver) return;
  if (kind === 'skip') {
    if (state.powers.skip <= 0) { showToast(tr('استُخدم التخطّي في هذا السباق', 'Skip already used this race')); return; }
    state.powers.skip -= 1;
    updatePowers();
    clearRoundTimers();
    state.locked = true;
    ui.feedback.textContent = tr('تم تخطّي السؤال — لا نقاط ولا تقدّم في هذا السؤال', 'Question skipped — no points or progress');
    ui.feedback.className = 'answer-feedback';
    window.setTimeout(() => advanceQuestion(), 900);
  } else if (kind === 'freeze') {
    if (state.powers.freeze <= 0) { showToast(tr('استُخدم التجميد في هذا السباق', 'Freeze already used this race')); return; }
    if (state.mode === 'daily') { showToast(tr('لا خصم في تحدي اليوم لتجميده', 'No opponent to freeze in Daily Challenge')); return; }
    if (state.mode === 'campaign') { showToast(tr('لا خصم في الحملة الفردية لتجميده', 'No opponent to freeze in Solo Campaign')); return; }
    if (state.mode === 'online') { showToast(tr('لا يمكن تجميد خصم حقيقي — التجميد يعمل ضد الكمبيوتر فقط', 'Cannot freeze a live opponent — only works vs Computer')); return; }
    state.powers.freeze -= 1;
    state.frozenUntil = Date.now() + 5000;
    updatePowers();
    showToast(tr(`تم تجميد ${displayOpponent(state.opponentName)} 5 ثوانٍ ❄️`, `Froze ${displayOpponent(state.opponentName)} for 5s ❄️`));
  } else if (kind === 'double') {
    if (state.powers.double <= 0) { showToast(tr('استُخدمت المضاعفة في هذا السباق', 'Double already used this race')); return; }
    if (state.doubleNext) { showToast(tr('المضاعفة مفعّلة بالفعل للإجابة التالية', 'Double Points is already active')); return; }
    state.powers.double -= 1;
    state.doubleNext = true;
    updatePowers();
    showToast(tr('مضاعفة النقاط مفعّلة — أجب صحيحاً لتتضاعف نقاطك ×2', 'Double Points active — next correct answer scores ×2!'));
  }
}

function showToast(message) {
  ui.toastText.textContent = message;
  ui.toast.classList.add('show');
  clearTimeout(showToast._timer);
  showToast._timer = window.setTimeout(() => ui.toast.classList.remove('show'), 3200);
}

function openModal(title, body, symbol = 'clock') {
  ui.modalTitle.textContent = title;
  ui.modalBody.innerHTML = body;
  ui.modalPrimary.textContent = tr('فهمت', 'Got it');
  ui.modalPrimary.dataset.action = 'close-modal';
  const secondary = ui.modal.querySelector('.modal-secondary');
  if (secondary) secondary.hidden = true;
  ui.modal.querySelector('.modal-symbol').innerHTML = symbol === 'book'
    ? '<svg viewBox="0 0 24 24"><path d="M4 5a2 2 0 0 1 2-2h13v16H6a2 2 0 0 0-2 2Z"/><path d="M19 19H6a2 2 0 0 0-2 2"/></svg>'
    : symbol === 'info'
      ? '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"/><path d="M12 11v5M12 8v.1"/></svg>'
      : '<svg viewBox="0 0 24 24"><path d="M12 3a9 9 0 1 0 9 9"/><path d="M12 7v5l3 2"/></svg>';
  ui.modal.hidden = false;
}

function closeModal(result) {
  ui.modal.hidden = true;
  ui.modalPrimary.textContent = tr('فهمت', 'Got it');
  ui.modalPrimary.dataset.action = 'close-modal';
  const secondary = ui.modal.querySelector('.modal-secondary');
  if (secondary) secondary.hidden = true;
  if (confirmResolver) {
    const resolve = confirmResolver;
    confirmResolver = null;
    resolve(result === undefined ? false : result);
  }
}

function openConfirm(title, body, primaryLabel, secondaryLabel) {
  return new Promise((resolve) => {
    // إن كان هناك حوار معلّق (مثل اختيار الغرفة حين يُفتح حوار المشاهدة فوقه)، أنهِ وعده بالإلغاء بدل تركه معلقاً للأبد.
    if (confirmResolver) { const prev = confirmResolver; confirmResolver = null; prev(false); }
    confirmResolver = resolve;
    openModal(title, body, 'info');
    ui.modalPrimary.textContent = primaryLabel;
    ui.modalPrimary.dataset.action = 'confirm-primary';
    let secondary = ui.modal.querySelector('.modal-secondary');
    if (!secondary) {
      secondary = document.createElement('button');
      secondary.type = 'button';
      secondary.className = 'ghost-button modal-secondary';
      secondary.dataset.action = 'confirm-secondary';
      ui.modal.querySelector('.modal-card').appendChild(secondary);
    }
    secondary.textContent = secondaryLabel;
    secondary.hidden = false;
  });
}

function openPrompt(title, message, defaultValue = '', placeholder = '', confirmLabel = '') {
  return new Promise((resolve) => {
    // كما في openConfirm: أنهِ أي وعد معلّق سابق بالإلغاء قبل استبداله.
    if (confirmResolver) { const prev = confirmResolver; confirmResolver = null; prev(false); }
    confirmResolver = (confirmed) => {
      if (confirmed !== true) {
        resolve(null);
        return;
      }
      const input = document.getElementById('modalPromptInput');
      resolve(input ? input.value : '');
    };
    const body = `
      <div class="modal-prompt-wrap">
        <p>${escapeHtml(message)}</p>
        <input type="text" id="modalPromptInput" class="modal-prompt-input" value="${escapeHtml(defaultValue)}" placeholder="${escapeHtml(placeholder)}" />
      </div>
    `;
    openModal(title, body, 'info');
    ui.modalPrimary.textContent = confirmLabel || tr('تأكيد', 'Confirm');
    ui.modalPrimary.dataset.action = 'confirm-primary';
    let secondary = ui.modal.querySelector('.modal-secondary');
    if (!secondary) {
      secondary = document.createElement('button');
      secondary.type = 'button';
      secondary.className = 'ghost-button modal-secondary';
      secondary.dataset.action = 'confirm-secondary';
      ui.modal.querySelector('.modal-card').appendChild(secondary);
    }
    secondary.textContent = tr('إلغاء', 'Cancel');
    secondary.hidden = false;
    window.setTimeout(() => {
      const input = document.getElementById('modalPromptInput');
      if (input) {
        input.focus();
        input.select();
        input.onkeydown = (e) => {
          if (e.key === 'Enter') {
            e.preventDefault();
            closeModal(true);
          }
        };
      }
    }, 30);
  });
}

function openHowToPlay() {
  openModal(
    tr('كيف تُلعب؟', 'How to Play'),
    tr(
      `<p>سباق من 10 أسئلة افتراضياً. لديك 15 ثانية لكل سؤال افتراضياً، وكل إجابة صحيحة تحركك خطوة على المضمار. في غرف الأصدقاء يحدد منشئ الغرفة عدد الأسئلة ووقت كل سؤال ووقت المباراة كلها.</p><ul><li>أجب قبل الخصم لتحصل على 10 نقاط، وإلا 5 نقاط.</li><li>الإجابة الخاطئة توقف تقدمك في السؤال.</li><li>عند التعادل في السباق المباشر يُلعب سؤال فاصل مفاجئ حتى يحسم الفائز (أما المباريات غير المتزامنة فيحسمها مجموع النقاط ثم مجموع الأزمنة).</li><li>قدراتك (مرة في كل سباق): تخطّي سؤال صعب، تجميد الخصم 5 ثوانٍ، مضاعفة النقاط.</li><li>التحدي اليومي: 5 أسئلة جديدة كل يوم بمحاولة واحدة.</li><li>المراجع ظاهرة لكل سؤال حتى تبقى المعرفة دقيقة.</li></ul>`,
      `<p>A 10-question race by default, with 15 seconds per question. Every right answer moves you forward on the track. In Friends Rooms the room host sets the question count, the time per question and the total match time.</p><ul><li>Answer before your opponent to earn 10 points, otherwise 5 points.</li><li>A wrong answer pauses your progress on that question.</li><li>Ties in live races trigger sudden-death tiebreaker rounds until a winner emerges (async matches are decided by total score, then total time).</li><li>Boosters (once per race): Skip question, Freeze opponent for 5s, Double points.</li><li>Daily Challenge: 5 fresh questions each day with one attempt.</li><li>Authentic Arabic sources remain visible for every question.</li></ul>`,
    ),
    'info',
  );
}

function openSources() {
  const counts = QUESTION_BANK.reduce((acc, question) => {
    acc[question.category] = (acc[question.category] || 0) + 1;
    return acc;
  }, {});
  const rows = Object.entries(counts).map(([category, count]) => `<div class="source-item"><strong>${isEn() ? (CAT_EN[category] || category) : category}</strong><span>${count} ${tr('سؤالاً', 'questions')}</span></div>`).join('');
  openModal(
    tr('المصادر المستخدمة', 'Sources Used'),
    tr(
      `<div class="source-list">${rows}</div><p>كل سؤال يذكر مرجعه داخل اللعبة: سورة وآية من القرآن الكريم، أو حديث من الصحيحين برقمه، أو مرجع من كتب السيرة والفقه والتاريخ.</p>`,
      `<div class="source-list">${rows}</div><p>Every question cites its Arabic reference inside the game: Quranic Surah & Ayah, numbered Hadith from Sahihayn, or established Seerah, Fiqh, and History works. (${countEnglishQuestions()} of ${QUESTION_BANK.length} questions currently include English translations.)</p>`,
    ),
    'book',
  );
}

function showQuestionSource() {
  const question = state.currentQuestion;
  if (!question) return;
  const enQ = isEn() && question.en && question.en.question
    ? `<p><b>${escapeHtml(question.en.question)}</b> <span class="translation-badge">Translation · ترجمة</span></p>`
    : '';
  openModal(
    tr('مرجع السؤال', 'Question Source'),
    `${enQ}<p dir="rtl"><b>${escapeHtml(question.question)}</b></p><p dir="rtl">${tr('المرجع', 'Source')}: ${escapeHtml(question.source)}</p><p>${tr('كل سؤال في اللعبة موثّق بمصدره العربي الأصلي.', 'Every question is documented with its original Arabic reference.')}</p>`,
    'book',
  );
}

// ===== الإبلاغ عن خطأ في السؤال (v1.5.11) =====
// زر «أبلغ عن خطأ» داخل شاشة اللعب يفتح حواراً صغيراً بأسباب جاهزة وملاحظة
// اختيارية، ويُرسل البلاغ إلى جدول question_reports في Supabase.
// دون اتصال: لا يُحذف البلاغ بصمت — يُحفظ في localStorage ويُرسل تلقائياً
// عند عودة الإنترنت (مستمع 'online' + محاولة عند كل إقلاع).
const QUESTION_REPORT_REASONS = [
  { id: 'empty', ar: 'سؤال فارغ', en: 'Empty question' },
  { id: 'wrong_answer', ar: 'إجابة خاطئة', en: 'Wrong answer' },
  { id: 'unclear', ar: 'صياغة مبهمة', en: 'Unclear wording' },
  { id: 'other', ar: 'أخرى', en: 'Other' },
];
const PENDING_QUESTION_REPORTS_KEY = 'sibaq-pending-question-reports-v1';

function getPendingQuestionReports() {
  try {
    const raw = localStorage.getItem(PENDING_QUESTION_REPORTS_KEY);
    const parsed = raw ? JSON.parse(raw) : [];
    return Array.isArray(parsed)
      ? parsed.filter((r) => r && typeof r.questionId === 'number' && typeof r.reason === 'string')
      : [];
  } catch (error) {
    return [];
  }
}

function savePendingQuestionReports(list) {
  try {
    localStorage.setItem(PENDING_QUESTION_REPORTS_KEY, JSON.stringify(list));
  } catch (error) { /* مساحة التخزين ممتلئة — يُعاد البلاغ لاحقاً من الذاكرة فقط */ }
}

function queueQuestionReport(report) {
  const list = getPendingQuestionReports();
  list.push(report);
  savePendingQuestionReports(list);
}

async function sendQuestionReport(report) {
  const client = await getSupabaseClient();
  if (!client) return false;
  const reporterId = supabaseUser && supabaseUser.id ? supabaseUser.id : null;
  try {
    const { error } = await client.from('question_reports').insert({
      question_id: report.questionId,
      reason: report.reason,
      note: report.note || null,
      reporter_id: reporterId,
    });
    if (error) {
      console.warn('تعذّر إرسال بلاغ السؤال', error);
      return false;
    }
    return true;
  } catch (error) {
    console.warn('تعذّر إرسال بلاغ السؤال', error);
    return false;
  }
}

async function flushPendingQuestionReports() {
  if (!isAppOnline()) return;
  const pending = getPendingQuestionReports();
  if (!pending.length) return;
  const remaining = [];
  for (const report of pending) {
    const sent = await sendQuestionReport(report);
    if (!sent) remaining.push(report);
  }
  savePendingQuestionReports(remaining);
  const sentCount = pending.length - remaining.length;
  if (sentCount > 0) {
    showToast(tr(`أُرسل ${sentCount} من بلاغاتك المعلّقة ✓`, `Sent ${sentCount} of your pending reports ✓`));
  }
}

async function submitQuestionReport(questionId, reason, note) {
  const report = {
    questionId,
    reason,
    note: (note || '').trim().slice(0, 500),
    createdAt: new Date().toISOString(),
  };
  if (!isAppOnline()) {
    queueQuestionReport(report);
    showToast(tr('لا يوجد اتصال — حُفظ بلاغك وسيُرسل تلقائياً عند عودة الإنترنت', 'No connection — your report was saved and will be sent automatically when you are back online'));
    return;
  }
  const sent = await sendQuestionReport(report);
  if (sent) {
    showToast(tr('شكراً! وصل بلاغك وسنراجع السؤال', 'Thank you! Your report was received and the question will be reviewed'));
  } else {
    queueQuestionReport(report);
    showToast(tr('تعذّر الإرسال الآن — حُفظ بلاغك وسيُرسل تلقائياً عند عودة الإنترنت', 'Could not send right now — your report was saved and will be sent automatically when you are back online'));
  }
}

function openQuestionReport() {
  const question = state.currentQuestion;
  if (!question) return;
  // كما في openPrompt: أنهِ أي وعد معلّق سابق بالإلغاء قبل استبداله.
  if (confirmResolver) { const prev = confirmResolver; confirmResolver = null; prev(false); }
  confirmResolver = (confirmed) => {
    if (confirmed !== true) return;
    const checked = document.querySelector('input[name="reportReason"]:checked');
    const noteEl = document.getElementById('reportNoteInput');
    submitQuestionReport(question.id, checked ? checked.value : 'other', noteEl ? noteEl.value : '');
  };
  const reasonsHtml = QUESTION_REPORT_REASONS.map((r, idx) => `
    <label class="report-reason">
      <input type="radio" name="reportReason" value="${r.id}"${idx === 0 ? ' checked' : ''} />
      <span>${tr(r.ar, r.en)}</span>
    </label>`).join('');
  openModal(
    tr('أبلغ عن خطأ في السؤال', 'Report a Question Error'),
    `<div class="report-form" dir="rtl">
      <p class="report-question-preview">${escapeHtml(question.question)}</p>
      <div class="report-reasons">${reasonsHtml}</div>
      <textarea id="reportNoteInput" class="report-note" rows="2" maxlength="500" placeholder="${escapeHtml(tr('ملاحظة قصيرة (اختياري) — مثال: الإجابة الصحيحة هي…', 'Short note (optional) — e.g. the correct answer is…'))}"></textarea>
      <p class="report-hint">${tr('يُرسل البلاغ لمراجعة فريق اللعبة. إن كنت دون اتصال، يُحفظ ويُرسل تلقائياً عند عودة الإنترنت.', 'Your report goes to the game team for review. If you are offline, it is saved and sent automatically when you are back online.')}</p>
    </div>`,
    'info',
  );
  ui.modalPrimary.textContent = tr('إرسال البلاغ', 'Send Report');
  ui.modalPrimary.dataset.action = 'confirm-primary';
  let secondary = ui.modal.querySelector('.modal-secondary');
  if (!secondary) {
    secondary = document.createElement('button');
    secondary.type = 'button';
    secondary.className = 'ghost-button modal-secondary';
    secondary.dataset.action = 'confirm-secondary';
    ui.modal.querySelector('.modal-card').appendChild(secondary);
  }
  secondary.textContent = tr('إلغاء', 'Cancel');
  secondary.hidden = false;
}

async function openOnlineQuick() {
  if (!isAppOnline()) {
    showOfflineRequiredMessage();
    return;
  }
  if (!SUPABASE_CONFIGURED) {
    openModal(tr('🌐 مطابقة عشوائية', '🌐 Random Match'), `<div class="modal-loading"><span class="modal-spinner" aria-hidden="true"></span><p>${tr('جارٍ البحث عن خصم متصل…', 'Searching for an online opponent…')}</p></div>`, 'info');
    window.setTimeout(async () => {
      if (ui.modal.hidden) return;
      const playBot = await openConfirm(
        tr('🌐 اللعب عبر الإنترنت بانتظار بيانات Supabase', '🌐 Online Mode Awaiting Supabase'),
        tr('<p>لا يوجد خصم متصل بعد، واللعب عبر الإنترنت يحتاج بيانات مشروع Supabase. هل تريد اللعب ضد الكمبيوتر الآن؟</p>', '<p>No online opponent found yet, and online play requires Supabase project credentials. Play vs Computer now?</p>'),
        tr('العب ضد الكمبيوتر', 'Play vs Computer'),
        tr('لاحقاً', 'Later'),
      );
      if (playBot === true) startRace();
    }, 2500);
    return;
  }
  const client = await getSupabaseClient();
  if (!client) {
    showOfflineRequiredMessage();
    return;
  }
  const signedIn = await ensureSupabaseSignedIn('random');
  if (!signedIn) { showToast(tr('سجّل الدخول بـ Google أولاً للمطابقة العشوائية', 'Sign in with Google first for random matchmaking')); return; }
  openModal(tr('🌐 مطابقة عشوائية', '🌐 Random Match'), `<div class="modal-loading"><span class="modal-spinner" aria-hidden="true"></span><p>${tr('جارٍ البحث عن خصم متصل عبر Supabase…', 'Searching for an online opponent via Supabase…')}</p></div>`, 'info');
  // 363 (v1.5.18): expire abandoned live matches before matchmaking.
  sbExpireStaleLiveMatches();
  // 364 (v1.5.18): up to 3 rooms — a lost atomic claim means another
  // seeker took that room; look for the next one instead of starting
  // an orphan race against a host who will never play.
  // 439 (v1.5.19): track the rooms whose claim failed, so the next search
  // skips them instead of re-finding the same (oldest) room.
  const triedRoomIds = [];
  let found = await sbFindRandomRoom(triedRoomIds);
  for (let attempt = 0; attempt < 3 && found.ok && found.room; attempt++) {
    const matchRes = await sbCreateMatch(found.room, found.room.host_id, 'random');
    if (matchRes.ok) {
      const hostName = await sbDisplayName(found.room.host_id);
      closeModal();
      startOnlineRace(found.room, matchRes.match, hostName, false);
      return;
    }
    triedRoomIds.push(found.room.id);
    found = await sbFindRandomRoom(triedRoomIds);
  }
  if (found.ok === false) { openModal(tr('🌐 تعذّرت المطابقة', '🌐 Match Failed'), `<p>${found.reason || tr('حاول مجدداً', 'Try again')}</p>`, 'info'); return; }
  const created = await sbCreateRoom('random');
  if (!created.ok) { openModal(tr('🌐 تعذّرت المطابقة', '🌐 Match Failed'), `<p>${created.reason || tr('حاول مجدداً', 'Try again')}</p>`, 'info'); return; }
  openModal(
    tr('🌐 بانتظار خصم…', '🌐 Waiting for Opponent…'),
    tr('<p>أُنشئت غرفة مطابقة عشوائية. نبحث عن خصم متصل — ستبدأ المباراة فور انضمامه (حتى 60 ثانية).</p>', '<p>Matchmaking room created. Searching for an online opponent — race starts automatically when they join (up to 60s).</p>'),
    'info',
  );
  const waited = await waitForOpponent(created.room, 60);
  if (!waited.ok || !waited.match) {
    // 432 (v1.5.19): there is NO DELETE policy on rooms — a delete is
    // always refused (0 rows, silent), so the timed-out room used to
    // stay 'waiting' forever. Close it as its host instead (sbCloseRoom
    // is host-scoped and proven to succeed; it warns on failure).
    try { await sbCloseRoom(created.room); } catch (error) { console.warn('تعذّر إغلاق الغرفة بعد مهلة انتظار المضيف', error); }
    const playBot = await openConfirm(
      tr('🌐 لم ينضم خصم بعد', '🌐 No Opponent Joined'),
      tr('<p>لم ينضم أي خصم خلال 60 ثانية. هل تريد اللعب ضد الكمبيوتر الآن؟</p>', '<p>No opponent joined within 60 seconds. Play against the computer instead?</p>'),
      tr('العب ضد الكمبيوتر', 'Play vs Computer'),
      tr('لاحقاً', 'Later'),
    );
    if (playBot === true) startRace();
    return;
  }
  const oppName = await sbDisplayName(waited.match.player2_id);
  closeModal();
  startOnlineRace(created.room, waited.match, oppName, true);
}
// غرف الأصدقاء — الخطوة الأولى دائماً: يختار الشخص حاله (إنشاء أو انضمام)؛
// إن اختار «إنشاء» تظهر له إعدادات المباراة، وإن اختار «انضمام» يذهب مباشرة إلى إدخال الرمز — لا تظهر الإعدادات للمنضم أبداً، بل تسري عليه إعدادات منشئ الغرفة.
async function openRoomChoiceStep(local) {
  const choice = await openConfirm(
    tr('🚪 غرف الأصدقاء', '🚪 Friends Rooms'),
    local
      ? tr('<p>أنشئ غرفة خاصة برمز ورابط دعوة، أو انضم إلى غرفة برمز.</p><p>ملاحظة: الغرف عبر الإنترنت تحتاج بيانات مشروع Supabase؛ هذه الغرفة محلية على هذا الجهاز فقط.</p>', '<p>Create a private room with a code & invite link, or join with a code.</p><p>Note: Cross-device online rooms require Supabase credentials; this room is local to this device.</p>')
      : `${tr('<p>أنشئ غرفة خاصة برمز ورابط دعوة عبر Supabase، أو انضم إلى غرفة صديق برمزها.</p>', '<p>Create a private room with a code & invite link via Supabase, or join a friend’s room.</p>')}<div style="margin-top:8px"><button type="button" class="ghost-button" data-action="spectate-room">👁️ ${tr('مشاهدة سباق مباشر', 'Watch a Live Race')}</button></div>`,
    tr('إنشاء غرفة', 'Create Room'),
    tr('الانضمام برمز', 'Join with Code'),
  );
  return choice === true ? 'create' : choice === 'secondary' ? 'join' : null;
}

// الخطوة الثانية (لمنشئ الغرفة فقط): إعدادات المباراة ثم تأكيد الإنشاء بها.
async function openRoomSettingsStep() {
  pendingRoomSettings = { ...DEFAULT_ROOM_SETTINGS };
  const go = await openConfirm(
    tr('⚙️ إعدادات المباراة', '⚙️ Match Settings'),
    roomSettingsPickerHtml(),
    tr('إنشاء الغرفة', 'Create Room'),
    tr('إلغاء', 'Cancel'),
  );
  return go === true ? { ...pendingRoomSettings } : null;
}

async function openRoomJoinStep() {
  const rawCode = await openPrompt(
    tr('🚪 الانضمام إلى غرفة', '🚪 Join a Room'),
    tr('أدخل رمز الغرفة (6 أحرف):', 'Enter 6-character room code:'),
    '',
    'ABC123',
    tr('انضمام', 'Join'),
  );
  const code = (rawCode || '').trim().toUpperCase();
  if (code) joinRoomByCode(code);
}

async function openRoom() {
  if (!isAppOnline()) {
    showOfflineRequiredMessage();
    return;
  }
  const choice = await openRoomChoiceStep(!SUPABASE_CONFIGURED);
  if (!choice) return;
  if (choice === 'join') {
    await openRoomJoinStep();
    return;
  }
  const settings = await openRoomSettingsStep();
  if (!settings) return;
  pendingRoomSettings = { ...settings };
  if (!SUPABASE_CONFIGURED) {
    const code = genRoomCode();
    const rooms = JSON.parse(localStorage.getItem(ROOMS_KEY) || '[]');
    rooms.push({ code, created: Date.now(), question_count: pendingRoomSettings.count, question_seconds: pendingRoomSettings.seconds, match_seconds: pendingRoomSettings.totalSeconds });
    localStorage.setItem(ROOMS_KEY, JSON.stringify(rooms));
    const link = buildRoomInviteLink(code);
    try { await navigator.clipboard.writeText(link); } catch (error) { /* clipboard unavailable */ }
    const copy = await openConfirm(
      tr('✅ تم إنشاء الغرفة', '✅ Room Created'),
      tr(`<p>رمز الغرفة: <b>${code}</b></p><p>إعدادات الغرفة: <b>${roomSettingsLine(pendingRoomSettings)}</b></p><p>رابط الدعوة: <b>${link}</b></p><p>أُرسل الرابط إلى صديقك ليفتحه في متصفحه.</p>`, `<p>Room Code: <b>${code}</b></p><p>Room settings: <b>${roomSettingsLine(pendingRoomSettings)}</b></p><p>Invite Link: <b>${link}</b></p><p>Share this link with your friend.</p>`),
      tr('نسخ الرابط مجدداً', 'Copy Link Again'),
      tr('👁️ مشاهدة الغرفة', '👁️ Watch Room'),
    );
    if (copy === true) {
      try { await navigator.clipboard.writeText(link); showToast(tr('تم نسخ رابط الدعوة', 'Invite link copied')); } catch (error) { /* clipboard unavailable */ }
    } else if (copy === 'secondary') {
      startSpectatorMode(code);
    }
    return;
  }
  const client = await getSupabaseClient();
  if (!client) {
    showOfflineRequiredMessage();
    return;
  }
  const signedIn = await ensureSupabaseSignedIn('room');
  if (!signedIn) { showToast(tr('سجّل الدخول بـ Google أولاً لإنشاء غرفة أو الانضمام إليها', 'Sign in with Google first to create or join a room')); return; }
  const created = await sbCreateRoom('friend', pendingRoomSettings);
  if (!created.ok) { openModal(tr('🚪 تعذّر إنشاء الغرفة', '🚪 Room Creation Failed'), `<p>${created.reason || tr('حاول مجدداً', 'Try again')}</p>`, 'info'); return; }
  const code = created.room.code;
  const link = buildRoomInviteLink(code);
  try { await navigator.clipboard.writeText(link); } catch (error) { /* clipboard unavailable */ }
  const copy = await openConfirm(
    tr('✅ تم إنشاء الغرفة', '✅ Room Created'),
    tr(`<p>رمز الغرفة: <b>${code}</b></p><p>إعدادات الغرفة: <b>${roomSettingsLine(roomRaceSettings(created.room))}</b></p><p>رابط الدعوة: <b>${link}</b></p><p>${isNativeCapacitorApp() ? 'أرسل الرابط إلى صديقك — سيفتح التطبيق ويدخله الغرفة مباشرة. ستبدأ المباراة فور انضمامه (بانتظار حتى دقيقتين).' : 'أُرسل الرابط إلى صديقك. ستبدأ المباراة فور انضمامه (بانتظار حتى دقيقتين).'}</p>`, `<p>Room Code: <b>${code}</b></p><p>Room settings: <b>${roomSettingsLine(roomRaceSettings(created.room))}</b></p><p>Invite Link: <b>${link}</b></p><p>${isNativeCapacitorApp() ? 'Share the link with your friend — it opens the app and joins the room directly. The race starts once they join (waiting up to 2 minutes).' : 'Share the link with your friend. The race starts once they join (waiting up to 2 minutes).'}</p>`),
    tr('نسخ الرابط مجدداً', 'Copy Link Again'),
    tr('إغلاق', 'Close'),
  );
  if (copy === true) {
    try { await navigator.clipboard.writeText(link); showToast(tr('تم نسخ رابط الدعوة', 'Invite link copied')); } catch (error) { /* clipboard unavailable */ }
  }
  // 247 (v1.5.17): the live wait is tracked — closing its modal
  // minimises it to the floating window, and the room is closed on
  // timeout (246) instead of staying 'waiting' forever.
  startLiveWait(created.room);
}
let roomJoinInFlight = null;
async function joinRoomByCode(code) {
  code = (code || '').trim().toUpperCase();
  if (!code) return;
  if (roomJoinInFlight === code) return;
  roomJoinInFlight = code;
  try { await joinRoomByCodeInner(code); } finally { roomJoinInFlight = null; }
}
async function joinRoomByCodeInner(code) {
  if (!code) return;
  if (state.mode === 'online' && state.screen === 'race') return;
  if (!isAppOnline()) {
    showOfflineRequiredMessage();
    return;
  }
  if (!SUPABASE_CONFIGURED) {
    const rooms = JSON.parse(localStorage.getItem(ROOMS_KEY) || '[]');
    const found = rooms.find((room) => room.code === code);
    if (found) openModal(tr('🚪 الغرفة موجودة', '🚪 Room Found'), tr(`<p>وجدنا الغرفة <b>${code}</b> على هذا الجهاز. الانضمام الفعلي للاعبين عبر الإنترنت يحتاج بيانات مشروع Supabase.</p><p>إعدادات الغرفة: ${roomSettingsLine(roomRaceSettings(found))}</p>`, `<p>Found room <b>${code}</b> on this device. Online multiplayer requires Supabase project configuration.</p><p>Room settings: ${roomSettingsLine(roomRaceSettings(found))}</p>`), 'info');
    else openModal(tr('🚪 الرمز غير موجود', '🚪 Room Not Found'), tr(`<p>لم نعثر على غرفة بالرمز <b>${code}</b> على هذا الجهاز. تأكد من الرمز وحاول مجدداً.</p>`, `<p>No room found with code <b>${code}</b> on this device. Please check the code.</p>`), 'info');
    return;
  }
  const client = await getSupabaseClient();
  if (!client) {
    showOfflineRequiredMessage();
    return;
  }
  const signedIn = await ensureSupabaseSignedIn(`join:${code}`);
  if (!signedIn) { showToast(tr('سجّل الدخول بـ Google أولاً للانضمام إلى غرفة', 'Sign in with Google first to join a room')); return; }
  // 363 (v1.5.18): expire abandoned live matches before joining.
  sbExpireStaleLiveMatches();
  const res = await sbJoinRoom(code);
  if (!res.ok) { openModal(tr('🚪 تعذّر الانضمام', '🚪 Join Failed'), `<p>${res.reason || tr('تأكد من الرمز وحاول مجدداً', 'Check the code and try again')}</p>`, 'info'); return; }
  if (res.room.mode === 'async') { await joinAsyncRoom(res.room); return; }
  const joinSettings = roomRaceSettings(res.room);
  showToast(tr(`🚪 انضممت إلى غرفة ${code} — ${roomSettingsLine(joinSettings)}`, `🚪 Joined room ${code} — ${roomSettingsLine(joinSettings)}`));
  const matchRes = await sbCreateMatch(res.room, res.room.host_id, 'friend');
  if (!matchRes.ok) { openModal(tr('🚪 تعذّر بدء المباراة', '🚪 Match Failed to Start'), `<p>${matchRes.reason || tr('حاول مجدداً', 'Try again')}</p>`, 'info'); return; }
  const hostName = await sbDisplayName(res.room.host_id);
  closeModal();
  startOnlineRace(res.room, matchRes.match, hostName, false);
}
// 367 (v1.5.18): permanent friends / recent opponents. Every online
// or async race records the opponent's display name in the local race
// history (see finishRace + maybeCountAsyncMatchLocally); this list
// groups it per opponent so a rematch is one tap — no new code to
// share from scratch. The challenge itself is a fresh async challenge
// with default settings; the invite link is copied automatically.
let lastFriendsList = [];
function recentOpponents() {
  const seen = new Map();
  for (const h of loadHistory()) {
    if (!h || !h.opponentName) continue;
    const name = String(h.opponentName).trim();
    if (!name || name === 'سراج') continue;
    const prev = seen.get(name) || { name, games: 0, wins: 0, lastScore: 0, lastDate: '' };
    prev.games += 1;
    prev.wins += h.won ? 1 : 0;
    prev.lastScore = h.score || 0;
    prev.lastDate = h.date || prev.lastDate;
    seen.set(name, prev);
  }
  return [...seen.values()].sort((a, b) => String(b.lastDate).localeCompare(String(a.lastDate)));
}
async function openFriendsScreen() {
  const friends = recentOpponents();
  lastFriendsList = friends;
  const rows = friends.length
    ? friends.map((f, i) => `<div class="source-item"><strong>${escapeHtml(f.name)}</strong><span>${f.games} ${tr('مباراة', 'matches')} · ${f.wins} ${tr('فوزاً', 'wins')} · ${tr('آخر نتيجة', 'last score')} ${f.lastScore}</span><button type="button" class="primary-button" data-action="challenge-friend" data-friend-idx="${i}">⚔️ ${tr('تحدَّ', 'Challenge')}</button></div>`).join('')
    : `<div class="empty-state">${tr('لا خصوم بعد — العب سباقاً عبر الإنترنت أو مباراة غير متزامنة وسيظهر خصمك هنا.', 'No opponents yet — play an online race or an async match and your opponent will appear here.')}</div>`;
  openModal(
    tr('👥 أصدقائي / آخر الخصوم', '👥 Friends / Recent Opponents'),
    `<div class="source-list">${rows}</div><p>${tr('زر «تحدَّ» ينشئ تحدياً غير متزامن جديداً بالإعدادات الافتراضية وينسخ رابط الدعوة — أرسله إلى صديقك.', '“Challenge” creates a new async challenge with default settings and copies the invite link — send it to your friend.')}</p>`,
    'info',
  );
}
async function challengeFriend(idx) {
  const f = (lastFriendsList || [])[Number(idx)];
  if (!f) return;
  if (!isAppOnline()) { showOfflineRequiredMessage(); return; }
  const signedIn = await ensureSupabaseSignedIn('challenge-friend');
  if (!signedIn) { showToast(tr('سجّل الدخول بـ Google أولاً لتحدي صديق', 'Sign in with Google first to challenge a friend')); return; }
  closeModal();
  const created = await sbCreateRoom('async', { ...DEFAULT_ROOM_SETTINGS, totalSeconds: null });
  if (!created.ok) { openModal(tr('🚪 تعذّر إنشاء التحدي', '🚪 Challenge Creation Failed'), `<p>${escapeHtml(created.reason || '')}</p>`, 'info'); return; }
  const matchRes = await sbCreateAsyncMatch(created.room);
  if (!matchRes.ok) { await sbCloseRoom(created.room); openModal(tr('🚪 تعذّر إنشاء التحدي', '🚪 Challenge Creation Failed'), `<p>${escapeHtml(matchRes.reason || '')}</p>`, 'info'); return; }
  const link = buildRoomInviteLink(created.room.code);
  try { await navigator.clipboard.writeText(link); } catch (error) { /* clipboard unavailable */ }
  showToast(tr(`تم إنشاء تحدٍّ لـ ${f.name} — أُرسل الرابط إليه (الرمز ${created.room.code})`, `Challenge created for ${f.name} — send them the link (code ${created.room.code})`));
  openAsyncMatchScreen(matchRes.match, created.room);
}

async function openLeaderboard() {
  const medalFor = (pos) => (pos === 1 ? '🥇' : pos === 2 ? '🥈' : pos === 3 ? '🥉' : `${pos}.`);
  const localRows = () => {
    const history = loadHistory()
      .filter((h) => !isExcludedPlayerName(h.playerName || h.name))
      .sort((a, b) => b.score - a.score)
      .slice(0, 5);
    return history.length
      ? history.map((h, i) => `<div class="source-item"><strong>${medalFor(i + 1)} ${h.score} ${tr('نقطة', 'pts')}</strong><span>${escapeHtml(h.mode || '')} · ${h.correct || 0} ${tr('إجابة صحيحة', 'correct')}</span></div>`).join('')
      : `<div class="empty-state">${tr('لا نتائج بعد — العب سباقاً لتظهر نتيجتك هنا.', 'No results yet — play a race to appear here.')}</div>`;
  };
  if (!isAppOnline() || !SUPABASE_CONFIGURED || !supabaseUser || supabaseUser.is_anonymous) {
    openModal(
      tr('🏆 لوحة الصدارة (محلية)', '🏆 Leaderboard (Local)'),
      `<div class="source-list">${localRows()}</div><p>${tr('لوحة الصدارة العالمية عبر Supabase تظهر عند الاتصال بالإنترنت وبعد ربط حساب Gmail.', 'Global leaderboard via Supabase is available online after linking a Gmail account.')}</p>`,
      'info',
    );
    return;
  }
  openModal(
    tr('🏆 لوحة الصدارة', '🏆 Leaderboard'),
    `<div class="modal-loading"><span class="modal-spinner" aria-hidden="true"></span><p>${tr('جارٍ تحميل الصدارة العالمية…', 'Loading global leaderboard…')}</p></div>`,
    'info',
  );
  const res = await sbFetchLeaderboard();
  if (!res.ok) {
    openModal(tr('🏆 لوحة الصدارة (محلية)', '🏆 Leaderboard (Local)'), `<div class="source-list">${localRows()}</div><p>${tr('تعذّر تحميل الصدارة العالمية:', 'Could not load global leaderboard:')} ${escapeHtml(res.reason || '')}</p>`, 'info');
    return;
  }
  const rows = res.rows.length
    ? res.rows.map((r, idx) => `<div class="source-item"><strong>${medalFor(r.rank_position || idx + 1)} ${escapeHtml(r.display_name || r.username || tr('لاعب', 'Player'))}</strong><span>${r.total_score || 0} ${tr('نقطة', 'pts')} · ${r.games_won || 0} ${tr('فوزاً', 'wins')} · ${tr('أفضل سلسلة', 'best streak')} ${r.best_streak || 0}${typeof r.rating === 'number' ? ` · Elo ${r.rating}` : ''}</span></div>`).join('')
    : `<div class="empty-state">${tr('لا لاعبين بعد في الصدارة العالمية — كُن أولهم!', 'No players on the global leaderboard yet — be the first!')}</div>`;
  try {
    localStorage.setItem(DISCOVER_LB_CACHE_KEY, JSON.stringify((res.rows || []).slice(0, 5)));
    renderDiscoverSection();
  } catch (error) { /* ignore */ }
  openModal(tr('🏆 لوحة الصدارة العالمية', '🏆 Global Leaderboard'), `<div class="source-list">${rows}</div><p>${tr('مرتبة حسب النقاط والانتصارات من جدول profiles عبر Supabase.', 'Ranked by score and wins via Supabase.')}</p>`, 'info');
}
/* يفتح معرض تطبيقاتنا في المتصفح الخارجي، لا داخل WebView، حتى تعمل أزرار فتح التطبيقات في المعرض. */ function openOurApps() { window.open('https://apps-showcase.pages.dev', '_blank', 'noopener,noreferrer'); }
function openProfile() {
  const title = displayTitle(titleFor(profile.xp));
  const level = Math.floor(profile.xp / 250) + 1;
  const leagueInfo = getLeagueStatus();
  const achievements = (profile.achievements || []);
  const linked = isLinkedGoogleAccount();
  const linkedEmail = (profile.google && profile.google.email) || (supabaseUser && !supabaseUser.is_anonymous ? supabaseUser.email : '') || '';
  const enCount = countEnglishQuestions();
  const totalCount = QUESTION_BANK.length;
  const statusBadge = linked
    ? `<span class="account-status-badge linked">${tr(`✓ حساب Gmail مرتبط (${linkedEmail})`, `✓ Gmail Linked (${linkedEmail})`)}</span>`
    : `<span class="account-status-badge guest">${tr('👤 حساب ضيف · التقدّم محفوظ محلياً', '👤 Guest Account · Saved Locally')}</span>`;
  const accountBtn = linked
    ? `<button class="ghost-button" data-action="google-signin">${tr('إدارة حساب Google', 'Manage Google Account')}</button>`
    : `<button class="primary-button" id="linkGmailBtn" data-action="link-gmail">${tr('اربط حساب Gmail', 'Link Gmail Account')}</button>`;
  const enCounterBox = `
    <div class="en-counter-box">
      <span>🌐 ${tr(`عدد الأسئلة المتاحة بالإنجليزية: <strong>${enCount} من ${totalCount}</strong>`, `Questions available in English: <strong>${enCount} of ${totalCount}</strong>`)}</span>
      <div class="lang-switch" role="group" aria-label="${tr('تبديل اللغة', 'Switch language')}">
        <button type="button" class="lang-btn ${currentLang === 'ar' ? 'active' : ''}" data-action="set-lang" data-lang="ar">AR</button>
        <button type="button" class="lang-btn ${currentLang === 'en' ? 'active' : ''}" data-action="set-lang" data-lang="en">EN</button>
      </div>
    </div>
  `;
  const leagueBox = `
    <div class="profile-league-box">
      <div class="profile-league-head">
        <strong>${leagueInfo.league.icon} ${tr(`دوري ${leagueInfo.league.name} (${leagueInfo.league.en})`, `${leagueInfo.league.en} League`)}</strong>
        <span class="league-zone-chip ${leagueInfo.zone}">${leagueInfo.zoneLabel}</span>
      </div>
      <div class="xp-row"><div><span>${tr('تقدّم الدوري', 'League Progress')}</span><b>${leagueInfo.nextText}</b></div><div class="progress-track league-track"><span style="width: ${leagueInfo.progressPct}%"></span></div></div>
      <button type="button" class="ghost-button" data-action="open-leagues">${tr('🏅 عرض الدوريات الـ 8 وتقييم الموسم', '🏅 View 8 Leagues & Season Settlement')}</button>
    </div>
  `;
  const initial = displayProfileName().trim().charAt(0).toUpperCase() || tr('ض', 'G');
  const avatarPicker = `
    <div class="customizer-box">
      <strong class="customizer-title">🎨 ${tr('اختر الأفاتار (8 رموز وألوان)', 'Choose Avatar (8 icons & colors)')}</strong>
      <div class="avatar-grid">${AVATARS.map((av) => `
        <button type="button" class="avatar-option ${(profile.avatarId || 'default') === av.id ? 'active' : ''}" data-action="select-avatar" data-avatar-id="${av.id}">
          <span class="avatar-dot" style="background: ${av.bg}">${av.icon || initial}</span>
          <span>${tr(av.ar, av.en)}</span>
        </button>
      `).join('')}</div>
    </div>
  `;
  const companionPicker = `
    <div class="customizer-box">
      <strong class="customizer-title">🤝 ${tr('شخصية الرفيق المشجّع', 'Encouraging Companion')}</strong>
      <div class="companion-grid">${COMPANIONS.map((c) => `
        <button type="button" class="companion-option ${(profile.companionId || 'siraj') === c.id ? 'active' : ''}" data-action="select-companion" data-companion-id="${c.id}">
          <span>${c.icon}</span>
          <span>${tr(c.ar, c.en)}</span>
        </button>
      `).join('')}</div>
    </div>
  `;
  const ach = ACHIEVEMENTS.map((a) => {
    const unlocked = achievements.includes(a.id);
    const achTitle = isEn() && ACH_EN[a.id] ? ACH_EN[a.id].title : a.title;
    const achDesc = isEn() && ACH_EN[a.id] ? ACH_EN[a.id].desc : a.desc;
    return `<div class="ach-item ${unlocked ? 'unlocked' : 'locked'}"><span>${a.icon}</span><div><strong>${achTitle}</strong><small>${achDesc}</small></div><b>${unlocked ? '✓' : '🔒'}</b></div>`;
  }).join('');
  const kpiGrid = `
    <div class="profile-kpi-grid">
      <div class="profile-kpi-card"><strong>${profile.xp}</strong><span>${tr('نقاط الخبرة', 'XP')}</span></div>
      <div class="profile-kpi-card"><strong>${profile.games}</strong><span>${tr('السباقات', 'Races')}</span></div>
      <div class="profile-kpi-card"><strong>${profile.wins}</strong><span>${tr('الانتصارات', 'Wins')}</span></div>
      <div class="profile-kpi-card"><strong>${profile.bestStreak}</strong><span>${tr('أفضل سلسلة', 'Best Streak')}</span></div>
      <div class="profile-kpi-card"><strong>${profile.bestSurvivalStreak || 0}</strong><span>${tr('أطول سلسلة بقاء', 'Longest Survival Streak')}</span></div>
      <div class="profile-kpi-card"><strong id="profileEloValue">—</strong><span>${tr('تقييم Elo', 'Elo Rating')}</span></div>
    </div>
  `;
  openModal(
    tr('👤 ملف اللاعب واللغة', '👤 Player Profile & Settings'),
    `<div class="profile-sheet">${statusBadge}<p><b>${escapeHtml(displayProfileName())}</b> · ${tr('اللقب', 'Title')}: ${title} · ${tr('المستوى', 'Level')} ${level}</p>${kpiGrid}${enCounterBox}${avatarPicker}${companionPicker}${leagueBox}<div class="ach-grid">${ach}</div><div class="update-section" id="updateSection"><h3>${tr('🔄 التحديثات', '🔄 Updates')}</h3><p>${tr('الإصدار الحالي', 'Current version')}: <b>v1.5.22</b></p><p class="update-status" id="updateStatus"></p><button type="button" class="ghost-button" data-action="check-update">${tr('التحقق من وجود تحديث', 'Check for updates')}</button></div><div class="profile-actions">${accountBtn}<button type="button" class="ghost-button" data-action="edit-name">${tr('تعديل الاسم', 'Edit Name')}</button><button type="button" class="ghost-button" data-action="toggle-sound-fx">${profile.soundFx === false ? tr('🔇 المؤثرات: مكتومة', '🔇 Sound FX: muted') : tr('🔊 المؤثرات: مفعّلة', '🔊 Sound FX: on')}</button><button type="button" class="ghost-button" data-action="toggle-music">${profile.music === true ? tr('🎵 الموسيقى: مفعّلة', '🎵 Music: on') : tr('🎵 الموسيقى: متوقفة', '🎵 Music: off')}</button><button type="button" class="ghost-button" data-action="enable-notifications">${tr('تفعيل الإشعارات', 'Enable Notifications')}</button><button type="button" class="ghost-button" data-action="open-our-apps">${tr('📱 تطبيقاتنا', '📱 Our Apps')}</button></div><p class="app-version-footer"><small>${tr('الإصدار v1.5.22', 'Version v1.5.22')}</small></p></div>`,
    'info',
  );
  // 242 (v1.5.17): Elo rating is server-side (profiles.rating) — fetch
  // it when linked; guests have no server rating, so the card stays «—».
  if (supabaseUser && !supabaseUser.is_anonymous) {
    sbFetchMyRating().then((rating) => {
      const el = document.getElementById('profileEloValue');
      if (el && typeof rating === 'number') el.textContent = String(rating);
    });
  }
}

function playAsGuest() {
  if (!isLinkedGoogleAccount()) {
    profile.isGuest = true;
    if (!profile.name) profile.name = 'ضيف';
    saveProfile();
    updateHomeStats();
  }
  showToast(tr('بدأت اللعب كضيف — تقدّمك محفوظ محلياً على جهازك', 'Playing as Guest — progress saved locally on your device'));
  startRace();
  trySupabaseAnonymousSignIn();
}

async function linkGmailAccount() {
  if (!isAppOnline()) {
    showOfflineRequiredMessage();
    return;
  }
  try {
    localStorage.setItem(GUEST_LINK_KEY, JSON.stringify({
      xp: profile.xp || 0,
      wins: profile.wins || 0,
      games: profile.games || 0,
      totalAnswered: profile.totalAnswered || 0,
      totalCorrect: profile.totalCorrect || 0,
      bestStreak: profile.bestStreak || 0,
      achievements: profile.achievements || [],
      campaign: campaignState,
      league: leagueState,
      name: profile.name || 'ضيف',
    }));
  } catch (error) { /* ignore */ }

  if (SUPABASE_CONFIGURED) {
    const client = await getSupabaseClient();
    if (!client) {
      showOfflineRequiredMessage();
      return;
    }
    try { sessionStorage.setItem('sibaq-pending-action', 'link-gmail'); } catch (error) { /* ignore */ }
    const redirectTo = getSupabaseRedirectUrl();
    if (supabaseUser && supabaseUser.is_anonymous && client.auth && typeof client.auth.linkIdentity === 'function') {
      try {
        const { data, error } = await client.auth.linkIdentity({
          provider: 'google',
          options: { redirectTo, skipBrowserRedirect: true },
        });
        if (!error && data && data.url) {
          await openOAuthUrl(data.url);
          return;
        }
      } catch (error) { /* fall back to standard OAuth signIn */ }
    }
    const res = await signInWithGoogleSupabase();
    if (!res.ok) openModal(tr('ربط حساب Gmail', 'Link Gmail Account'), `<p>${tr('تعذّر بدء الربط:', 'Could not start linking:')} ${res.reason || ''}</p>`, 'info');
    return;
  }
  openGoogleSignIn();
}

function loadGsi() {
  return new Promise((resolve, reject) => {
    if (window.google && window.google.accounts) return resolve();
    const script = document.createElement('script');
    script.src = 'https://accounts.google.com/gsi/client';
    script.async = true;
    script.onload = resolve;
    script.onerror = reject;
    document.head.appendChild(script);
  });
}

function handleGoogleCredential(response) {
  try {
    const payload = JSON.parse(atob(response.credential.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')));
    if (payload.name) profile.name = payload.name;
    profile.isGuest = false;
    profile.google = { email: payload.email || '', name: payload.name || '' };
    try { localStorage.removeItem(GUEST_LINK_KEY); } catch (error) { /* ignore */ }
    saveProfile();
    closeModal();
    updateHomeStats();
    showToast(tr(`أهلاً ${payload.name || 'بك'}! تم ربط حساب Gmail وحفظ تقدّمك`, `Welcome ${payload.name || ''}! Gmail linked & progress saved`));
  } catch (error) {
    showToast(tr('تعذّر إكمال تسجيل الدخول', 'Could not complete sign-in'));
  }
}

async function openGoogleSignIn() {
  if (!isAppOnline()) {
    showOfflineRequiredMessage();
    return;
  }
  if (SUPABASE_CONFIGURED) {
    if (supabaseUser && !supabaseUser.is_anonymous) {
      const out = await openConfirm(
        tr('تسجيل الدخول بـ Google', 'Google Sign-In'),
        tr(`<p>أنت مسجّل الدخول بحساب <b>${supabaseUser.email || ''}</b> عبر Supabase.</p>`, `<p>Signed in as <b>${supabaseUser.email || ''}</b> via Supabase.</p>`),
        tr('تسجيل الخروج', 'Sign Out'),
        tr('إغلاق', 'Close'),
      );
      if (out === true) {
        const client = await getSupabaseClient();
        if (client) await client.auth.signOut();
        supabaseUser = null;
        profile.isGuest = true;
        profile.google = null;
        saveProfile();
        showToast(tr('تم تسجيل الخروج', 'Signed out'));
        updateHomeStats();
      }
      return;
    }
    const res = await signInWithGoogleSupabase();
    if (!res.ok) openModal(tr('تسجيل الدخول بـ Google', 'Google Sign-In'), `<p>${tr('تعذّر بدء تسجيل الدخول:', 'Could not start sign-in:')} ${res.reason || ''}</p>`, 'info');
    return;
  }
  if (!GOOGLE_CONFIGURED) {
    openModal(tr('تسجيل الدخول بـ Google', 'Google Sign-In'), tr('<p>الدخول بـ Google (Gmail فقط، لا دخول برقم هاتف) غير مفعّل بعد — أضف بيانات Supabase في config.js أولاً.</p>', '<p>Google Sign-In (Gmail only) is not configured yet — add Supabase keys to config.js first.</p>'), 'info');
    return;
  }
  openModal(tr('تسجيل الدخول بـ Google', 'Google Sign-In'), `<p>${tr('سجّل الدخول بحساب Google الخاص بك:', 'Sign in with your Google account:')}</p><div id="gsiButton"></div>`, 'info');
  loadGsi().then(() => {
    window.google.accounts.id.initialize({ client_id: SIBAQ_CONFIG.GOOGLE_CLIENT_ID, callback: handleGoogleCredential });
    window.google.accounts.id.renderButton(document.getElementById('gsiButton'), { theme: 'outline', size: 'large', width: 280 });
  }).catch(() => showToast(tr('تعذّر تحميل خدمة Google', 'Could not load Google Sign-In')));
}
function createConfetti() {
  const layer = document.querySelector('#confettiLayer');
  if (!layer) return;
  layer.innerHTML = '';
  const colors = ['#d9a441', '#0d9f74', '#f4d47c', '#7dd8b8', '#ffffff'];
  for (let i = 0; i < 90; i++) {
    const piece = document.createElement('i');
    piece.style.setProperty('--x', `${Math.random() * 100}%`);
    piece.style.setProperty('--r', `${Math.random() * 360}deg`);
    piece.style.setProperty('--d', `${(Math.random() * 0.8).toFixed(2)}s`);
    piece.style.background = colors[i % colors.length];
    layer.appendChild(piece);
  }
}

function burstSparkles() {
  const card = ui.card;
  if (!card || prefersReducedMotion()) return;
  for (let i = 0; i < 12; i++) {
    const spark = document.createElement('span');
    spark.className = i % 2 === 1 ? 'burst-spark is-emerald' : 'burst-spark';
    const angle = (Math.PI * 2 * i) / 12 + (Math.random() - 0.5) * 0.35;
    const dist = 68 + Math.random() * 68;
    spark.style.setProperty('--bx', `${Math.cos(angle) * dist}px`);
    spark.style.setProperty('--by', `${Math.sin(angle) * dist - 22}px`);
    card.appendChild(spark);
    window.setTimeout(() => spark.remove(), 900);
  }
}

function toggleTheme() {
  const next = ui.shell.dataset.theme === 'light' ? 'dark' : 'light';
  ui.shell.dataset.theme = next;
  document.documentElement.dataset.theme = next;
  localStorage.setItem('sibaq-theme', next);
  showToast(next === 'light' ? tr('تم تفعيل الوضع الفاتح', 'Light mode enabled') : tr('تم تفعيل الوضع الليلي', 'Dark mode enabled'));
}

function bindEvents() {
  document.addEventListener('click', (event) => {
    const actionTarget = event.target.closest('[data-action]');
    if (actionTarget) {
      const action = actionTarget.dataset.action;
      if (action === 'set-lang') {
        const reopenProfile = !ui.modal.hidden && actionTarget.closest('#modalBody');
        setLanguage(actionTarget.dataset.lang);
        if (reopenProfile) openProfile();
      } else if (action === 'start-race') startRace();
      else if (action === 'start-survival') startRace('سراج', 'survival');
      else if (action === 'start-timetrial') startTimeTrial(Number(actionTarget.dataset.seconds) || 120);
      else if (action === 'open-friends') openFriendsScreen();
      else if (action === 'challenge-friend') challengeFriend(actionTarget.dataset.friendIdx);
      else if (action === 'toggle-sound-fx') { profile.soundFx = profile.soundFx === false; saveProfile(); if (profile.soundFx) playSoundEffect('click'); openProfile(); }
      // N19 (v1.5.19): the toggle used to start the music immediately
      // from anywhere (even the profile sheet outside any race). Music
      // starts in startRace only; the toggle just flips the preference
      // (and stops the music when turning it off).
      else if (action === 'toggle-music') { profile.music = profile.music !== true; saveProfile(); if (!profile.music) stopBackgroundMusic(); openProfile(); }
      else if (action === 'play-guest') playAsGuest();
      else if (action === 'open-campaign') openCampaign();
      else if (action === 'play-next-campaign') startCampaignLevel(campaignState.unlockedLevel);
      else if (action === 'play-campaign-level') startCampaignLevel(Number(actionTarget.dataset.level));
      else if (action === 'next-campaign-level') startCampaignLevel(Math.min(CAMPAIGN_TOTAL_LEVELS, (state.campaignLevel || campaignState.unlockedLevel) + 1));
      else if (action === 'replay-campaign-level') startCampaignLevel(state.campaignLevel || campaignState.unlockedLevel);
      else if (action === 'open-hifz') openHifz();
      else if (action === 'start-hifz') startHifzPractice(actionTarget.dataset.hifzType || 'all');
      else if (action === 'replay-hifz') startHifzPractice(state.hifzType || 'all');
      else if (action === 'toggle-hifz-surah') toggleHifzSurah(actionTarget.dataset.surahId);
      else if (action === 'toggle-kids') toggleKidsMode();
      else if (action === 'open-quests') openQuestsModal();
      else if (action === 'claim-quest') claimQuest(actionTarget.dataset.questId);
      else if (action === 'open-wheel') openSpinWheelModal();
      else if (action === 'spin-wheel') spinDailyWheel();
      else if (action === 'select-avatar') selectAvatar(actionTarget.dataset.avatarId);
      else if (action === 'select-companion') selectCompanion(actionTarget.dataset.companionId);
      else if (action === 'open-teams') openTeamsModal();
      else if (action === 'pick-team-avatar') {
        selectedTeamAvatarId = actionTarget.dataset.avatarId || 'shield';
        openTeamsModal();
      } else if (action === 'create-team') {
        const nameEl = document.getElementById('teamNameInput');
        createTeam(nameEl ? nameEl.value : '', selectedTeamAvatarId);
      } else if (action === 'join-team') {
        const codeEl = document.getElementById('teamCodeInput');
        joinTeamByCode(codeEl ? codeEl.value : '');
      } else if (action === 'add-team-member') {
        openPrompt(
          tr('➕ إضافة عضو للفريق', '➕ Add Team Member'),
          tr('اسم العضو الجديد في الفريق:', 'New teammate name:'),
          '',
          tr('اسم العضو', 'Member name'),
          tr('إضافة', 'Add'),
        ).then((mName) => {
          if (mName && mName.trim()) addLocalTeamMember(mName.trim());
        });
      } else if (action === 'copy-team-code' && teamState) {
        try { navigator.clipboard.writeText(teamState.code); } catch (e) { /* ignore */ }
        showToast(tr(`تم نسخ رمز الفريق: ${teamState.code}`, `Copied team code: ${teamState.code}`));
      } else if (action === 'leave-team') leaveTeam();
      else if (action === 'start-team-battle' || action === 'replay-team-battle') startTeamBattle();
      else if (action === 'play-category') startRace('سراج', 'training', null, actionTarget.dataset.category);
      else if (action === 'open-teacher') openTeacherScreen();
      else if (action === 'teacher-role') switchTeacherRole(actionTarget.dataset.role);
      else if (action === 'create-teacher-session') createTeacherSession();
      else if (action === 'next-teacher-question') nextTeacherQuestion();
      else if (action === 'copy-teacher-code' && teacherState.hostCode) {
        try { navigator.clipboard.writeText(teacherState.hostCode); } catch (e) { /* ignore */ }
        showToast(tr(`تم نسخ رمز المعلم: ${teacherState.hostCode}`, `Copied code: ${teacherState.hostCode}`));
      } else if (action === 'join-teacher-session') {
        const cEl = document.getElementById('teacherJoinCodeInput');
        const nEl = document.getElementById('teacherStudentNameInput');
        joinTeacherSession(cEl ? cEl.value : '', nEl ? nEl.value : '');
      } else if (action === 'answer-teacher-question') {
        submitStudentAnswer(Number(actionTarget.dataset.answerIndex));
      } else if (action === 'spectate-room') openSpectatorModal();
      else if (action === 'room-set-count') {
        pendingRoomSettings.count = Number(actionTarget.dataset.value) || 10;
        // مباراة طويلة (100 سؤال فأكثر) لا يمكن أن تنتهي داخل سقف وقت المباراة الكلي (5 دقائق كحد أقصى) — يعود الوقت الكلي إلى «بلا حد» تلقائياً.
        if (pendingRoomSettings.count >= ROOM_QUESTION_COUNT_LARGE && pendingRoomSettings.totalSeconds !== null) pendingRoomSettings.totalSeconds = null;
        refreshRoomSettingsChips();
      }
      else if (action === 'room-set-seconds') { pendingRoomSettings.seconds = Number(actionTarget.dataset.value) || 15; refreshRoomSettingsChips(); }
      else if (action === 'room-set-total') { pendingRoomSettings.totalSeconds = actionTarget.dataset.value === 'none' ? null : (Number(actionTarget.dataset.value) || null); refreshRoomSettingsChips(); }
      // 438 (v1.5.19): group size for async challenges (2 = duel).
      else if (action === 'room-set-players') { pendingRoomSettings.maxPlayers = Number(actionTarget.dataset.value) || 2; refreshRoomSettingsChips(); }
      else if (action === 'open-leagues') openLeaguesModal();
      else if (action === 'settle-season') { closeModal(); evaluateSeasonSettlement(true); }
      else if (action === 'start-online') openOnlineQuick();
      else if (action === 'start-room') openRoom();
      else if (action === 'start-async') openAsync();
      else if (action === 'open-async-matches') openAsyncMatches();
      else if (action === 'play-async-match') playAsyncMatchById(actionTarget.dataset.matchId);
      else if (action === 'open-async-match') openAsyncMatchById(actionTarget.dataset.matchId);
      else if (action === 'async-remind') copyAsyncRemind();
      else if (action === 'async-copy-link') copyAsyncInviteLink(actionTarget.dataset.roomCode);
      else if (action === 'async-compare') openAsyncCompareScreen();
      else if (action === 'async-list-more') {
        // 398 (v1.5.19): fetch the next page of «مبارياتي» and append it
        // to the open list; hide the button when the last page arrives.
        if (asyncListState.loading || !asyncListState.hasMore) return;
        asyncListState.loading = true;
        actionTarget.disabled = true;
        (async () => {
          try {
            const res = await sbFetchMyAsyncMatches({ offset: asyncListState.offset });
            if (!res.ok || !res.matches.length) {
              asyncListState.hasMore = false;
              if (actionTarget) actionTarget.hidden = true;
              return;
            }
            const expiredRes = await sbExpireStaleAsyncMatches(res.matches);
            const pageEntries = expiredRes.entries || res.matches;
            for (const entry of pageEntries) {
              if (entry.myResult && entry.match.status === 'playing') {
                const fin = await sbFinalizeAsyncMatchIfComplete(entry.match, entry.myResult, entry.room);
                if (fin.finalized) entry.match = fin.finalized;
              }
            }
            asyncListState.offset += pageEntries.length;
            asyncListState.hasMore = res.hasMore === true;
            await appendAsyncListEntries(pageEntries);
            if (!asyncListState.hasMore) {
              if (actionTarget) actionTarget.hidden = true;
            } else if (actionTarget) {
              actionTarget.textContent = `${tr('عرض مباريات أقدم', 'Show older matches')} (${tr('عرضت', 'showing')} ${asyncListState.offset})`;
            }
          } catch (error) {
            if (actionTarget) actionTarget.disabled = false;
          } finally {
            asyncListState.loading = false;
            if (actionTarget && asyncListState.hasMore) actionTarget.disabled = false;
          }
        })();
      }
      else if (action === 'async-done-more') {
        // 212 (v1.5.15): reveal the next hidden batch of 5 finished
        // matches; hide the button when nothing is left hidden.
        const modal = ui.modal;
        const batches = modal ? [...modal.querySelectorAll('.async-done-batch[hidden]')] : [];
        if (batches.length) batches[0].hidden = false;
        const rowsLeft = modal ? modal.querySelectorAll('.async-done-batch[hidden] .async-match-row').length : 0;
        if (rowsLeft <= 0) actionTarget.hidden = true;
        else actionTarget.textContent = `${tr('عرض المزيد', 'Show more')} (${rowsLeft})`;
      }
      else if (action === 'async-cancel-match') {
        // 211 (v1.5.15): creator-only cancel, confirmed, by flag.
        // (The click dispatch is sync — promise chain, no await.)
        const from = actionTarget.dataset.from || 'list';
        const resolveCtx = (from === 'waiting' && asyncModalContext && asyncModalContext.match)
          ? Promise.resolve({ match: asyncModalContext.match, room: asyncModalContext.room })
          : actionTarget.dataset.matchId
            ? findMyAsyncEntry(actionTarget.dataset.matchId).then((entry) => (entry ? { match: entry.match, room: entry.room } : null))
            : Promise.resolve(null);
        resolveCtx.then((ctx) => {
          if (!ctx || !ctx.match) { showToast(tr('لم نعثر على المباراة', 'Match not found')); return; }
          openConfirm(
            tr('🗑 إلغاء التحدي', '🗑 Cancel Challenge'),
            tr('<p>سيختفي هذا التحدي من «مبارياتي» ولن يستطيع أحد الانضمام إليه بعد الآن. لا يمكن التراجع عن الإلغاء من التطبيق.</p>', '<p>This challenge will disappear from “My Matches” and nobody will be able to join it afterwards. Cancelling cannot be undone from the app.</p>'),
            tr('إلغاء التحدي', 'Cancel Challenge'),
            tr('تراجع', 'Keep It'),
          ).then((go) => {
            if (go !== true) return;
            sbCancelAsyncMatch(ctx.match, ctx.room).then((res) => {
              if (!res.ok) {
                openModal(tr('🗑 تعذّر الإلغاء', '🗑 Could Not Cancel'), `<p>${escapeHtml(res.reason || '')}</p>`, 'info');
              } else {
                showToast(tr('تم إلغاء التحدي', 'Challenge cancelled'));
                if (from === 'list') { closeModal(); openAsyncMatches(); }
                else { closeModal(); showScreen('home'); }
              }
            });
          });
        });
      }
      else if (action === 'async-new-challenge') { closeModal(); startRematch(asyncModalContext); }
      else if (action === 'async-series-next') { closeModal(); startRematch(asyncModalContext); }
      else if (action === 'async-series-reset') {
        const ctx = asyncModalContext;
        if (ctx && ctx.match) clearAsyncSeries(asyncSeriesOpponentId(ctx.match));
        if (ctx) openAsyncFinalScreen(ctx.match, ctx.room, ctx.myResult, ctx.oppResult);
      }
      else if (action === 'async-ghost-link') {
        const ctx = asyncModalContext;
        if (!ctx || !ctx.myResult) return;
        const link = buildGhostLink(ctx.match, ctx.room, ctx.myResult, ctx.oppName);
        if (!link) { showToast(tr('رابط الشبح متاح للمباريات حتى 30 سؤالاً', 'Ghost links are available for matches of up to 30 questions')); return; }
        try {
          navigator.clipboard.writeText(link).then(
            () => showToast(tr('تم نسخ رابط الشبح — شاركه مع أصدقائك', 'Ghost link copied — share it with your friends')),
            () => openModal(tr('👻 رابط الشبح', '👻 Ghost Link'), `<p>${escapeHtml(link)}</p>`, 'info'),
          );
        } catch (error) { openModal(tr('👻 رابط الشبح', '👻 Ghost Link'), `<p>${escapeHtml(link)}</p>`, 'info'); }
      }
      else if (action === 'async-rematch-wrong') {
        const ctx = asyncModalContext;
        const ids = (ctx && ctx.wrongQuestionIds) || [];
        if (!ctx || !ids.length) return;
        closeModal();
        startRematch(ctx, { questionIds: ids });
      }
      else if (action === 'wait-mini-cancel') {
        const st = waitMiniState;
        if (!st) { hideWaitMini(); return; }
        // 247: closing the mini window cancels the wait — the live room
        // is closed, the async challenge is cancelled.
        if (st.kind === 'live') { cancelLiveWait(); return; }
        const match = st.match; const room = st.room;
        hideWaitMini();
        if (match) {
          sbCancelAsyncMatch(match, room).then((res) => {
            showToast(res.ok ? tr('تم إلغاء التحدي', 'Challenge cancelled') : (res.reason || tr('تعذّر الإلغاء', 'Could not cancel')));
          });
        }
      }
      else if (action === 'wait-mini-expand') {
        const st = waitMiniState;
        if (!st) return;
        if (st.kind === 'live') {
          hideWaitMini();
          if (liveWait && liveWait.phase === 'waiting') openModal(tr('🚪 بانتظار صديقك…', '🚪 Waiting for Friend…'), liveWaitModalHtml(liveWait.room), 'info');
        } else {
          const match = st.match; const room = st.room;
          hideWaitMini();
          // F1 (v1.5.18, independent N1): same router rule as the poll —
          // the stored match may predate the opponent's round.
          if (match) openAsyncMatchScreen(match, room);
        }
      }
      else if (action === 'async-home') {
        // 247: leaving the waiting screen while nobody joined minimises
        // it to the floating window instead of dropping the wait.
        const ctx = asyncModalContext;
        if (ctx && ctx.match && !ctx.match.player2_id && document.getElementById('asyncWaitingNoOpp')) {
          closeModal();
          showScreen('home');
          showWaitMini('async', ctx.room, ctx.match, ctx.myResult);
        } else { closeModal(); showScreen('home'); }
      }
      else if (action === 'async-play-round') {
        const ctx = asyncModalContext;
        if (ctx && ctx.match) { closeModal(); startAsyncRace(ctx.room, ctx.match, ctx.oppName || tr('صديق', 'Friend'), ctx.match.player1_id === supabaseUser.id); }
      }
      else if (action === 'async-ready-now') finishAsyncReady(true);
      else if (action === 'async-ready-cancel') finishAsyncReady(false);
      else if (action === 'start-tournament') startTournament();
      else if (action === 'start-daily') startDaily();
      else if (action === 'home') { clearRoundTimers(); showScreen('home'); }
      else if (action === 'theme') toggleTheme();
      else if (action === 'how-to-play') openHowToPlay();
      else if (action === 'open-sources') openSources(); else if (action === 'open-our-apps') openOurApps();
      else if (action === 'show-question-source') showQuestionSource();
      else if (action === 'report-question') openQuestionReport();
      else if (action === 'close-modal') closeModalOrMinimizeWait();
      else if (action === 'confirm-primary') closeModal(true);
      else if (action === 'confirm-secondary') closeModal('secondary');
      else if (action === 'quit-race') {
        if (state.mode === 'async' && !state.gameOver && state.screen === 'race') {
          quitAsyncRace();
        } else {
          clearRoundTimers();
          state.spectating = false;
          if (ui.race) ui.race.classList.remove('is-spectating');
          if (ui.spectatorBanner) ui.spectatorBanner.hidden = true;
          showScreen(state.mode === 'campaign' ? 'campaign' : state.mode === 'hifz' ? 'hifz' : 'home');
        }
      }
      else if (action === 'locked-mode') showToast(tr('هذا النمط جزء من المرحلة الثانية — جرّب نمط التدريب الآن', 'This mode unlocks soon — try Practice now'));
      else if (action === 'open-leaderboard') openLeaderboard();
      else if (action === 'open-profile') openProfile();
      else if (action === 'google-signin') openGoogleSignIn();
      else if (action === 'link-gmail') linkGmailAccount();
      else if (action === 'enable-notifications') enableNotifications();
      else if (action === 'edit-name') {
        openPrompt(
          tr('✏️ تعديل اسم اللاعب', '✏️ Edit Player Name'),
          tr('ما اسمك؟', 'What is your name?'),
          displayProfileName(),
          tr('أدخل اسمك', 'Enter your name'),
          tr('حفظ', 'Save'),
        ).then((name) => {
          if (name && name.trim()) {
            profile.name = name.trim();
            clearDisplayNameCache(supabaseUser && supabaseUser.id);
            saveProfile();
            updateHomeStats();
            openProfile();
          }
        });
      } else if (action === 'use-power-skip') usePower('skip');
      else if (action === 'use-power-freeze') usePower('freeze');
      else if (action === 'use-power-double') usePower('double');
      else if (action === 'next-question') advanceQuestion();
      else if (action === 'confirm-order') answerOrder();
    }
    const answer = event.target.closest('.answer-button');
    if (answer && !answer.dataset.action) {
      if (answer.classList.contains('order-button')) pickOrder(Number(answer.dataset.answerIndex), answer);
      else handleAnswer(Number(answer.dataset.answerIndex));
    }
  });
  ui.modal.addEventListener('click', (event) => {
    if (event.target === ui.modal) closeModalOrMinimizeWait();
  });
  document.addEventListener('keydown', (event) => {
    if (event.key === 'Escape' && !ui.modal.hidden) closeModalOrMinimizeWait();
    if ((event.key === 'Enter' || event.key === ' ') && event.target && event.target.matches('[role="button"][data-action]')) {
      event.preventDefault();
      event.target.click();
    }
  });
  if (teacherBroadcast) {
    teacherBroadcast.onmessage = (event) => {
      if (event && event.data && event.data.type === 'teacher-session' && event.data.session) {
        saveTeacherSessionRecord(event.data.session);
        if (state.screen === 'teacher') renderTeacherScreen();
      }
    };
  }
  window.addEventListener('storage', (event) => {
    if (event && event.key === TEACHER_SESSIONS_KEY && state.screen === 'teacher') {
      renderTeacherScreen();
    }
  });
  window.addEventListener('online', () => {
    updateConnectionStatus();
    mergeRemoteQuestions();
    flushPendingQuestionReports();
    // Fix round (N15): a reconnect also retries any queued profiles
    // totals push (365) — previously this only happened on a
    // foreground return, a match count, or a live finish.
    flushProfileTotalsQueue();
    flushEloRetryQueue();
    showToast(tr('عاد الاتصال بالإنترنت ✓', 'Back online ✓'));
  });
  window.addEventListener('offline', () => {
    updateConnectionStatus();
    showToast(tr('أنت الآن في وضع عدم الاتصال — الحملة والتدريب والتحدي اليومي متاحة', 'You are offline — Campaign, Practice & Daily Challenge remain ready'));
  });
  // 218 (v1.5.16): the «دورك» badge used to refresh only on home render /
  // after finishing / when «مبارياتي» opened — never when the app came
  // back to the foreground, never while it sat open. Refresh on
  // visibilitychange, plus a light poll while the home screen is shown.
  // refreshAsyncTurnBadge already throttles to one DB fetch per 60s, so
  // neither path hammers the DB. No FCM.
  document.addEventListener('visibilitychange', () => {
    // N7 (v1.5.17): the same home-screen gate the poll owns — a
    // foreground return on any other screen must not fetch.
    if (!document.hidden && state.screen === 'home') refreshAsyncTurnBadge();
    // 365 (v1.5.18): a foreground return also retries any queued
    // profiles totals push, on any screen.
    if (!document.hidden) { flushProfileTotalsQueue(); flushEloRetryQueue(); }
  });
  // O1 (v1.5.17): the poll is owned by showScreen() now (starts on
  // entering home, stops on leaving) — no timer is created here.
  startAsyncBadgePoll();
}

function boot() {
  purgeExcludedUserData();
  loadCachedRemoteQuestions();
  validateQuestionBank();
  checkSeasonRolloverOnBoot();
  if (typeof window !== 'undefined' && window.location && (window.location.hash || window.location.search)) {
    handleIncomingAuthTokens(window.location.href);
  }
  const capApp = typeof window !== 'undefined' && window.Capacitor && window.Capacitor.Plugins && window.Capacitor.Plugins.App;
  if (capApp && typeof capApp.getLaunchUrl === 'function') {
    capApp.getLaunchUrl()
      .then((launch) => {
        if (launch && launch.url) { handleIncomingAuthTokens(launch.url); handleIncomingRoomLink(launch.url); }
      })
      .catch(() => { /* ignore */ });
  }
  refreshSupabaseSession();
  mergeRemoteQuestions();
  flushPendingQuestionReports();
  const savedTheme = localStorage.getItem('sibaq-theme');
  const initialTheme = savedTheme === 'light' ? 'light' : 'dark';
  ui.shell.dataset.theme = initialTheme;
  document.documentElement.dataset.theme = initialTheme;
  applyKidsMode();
  applyLanguageToDOM();
  bindEvents();
  showScreen('home');
  const params = new URLSearchParams(location.search);
  const roomCode = params.get('room');
  if (roomCode) {
    window.setTimeout(() => {
      showToast(tr(`وصلتك دعوة غرفة: ${roomCode}`, `Room invite received: ${roomCode}`));
      joinRoomByCode(roomCode.toUpperCase());
    }, 600);
  }
  // 241 (v1.5.17): ghost-challenge link (?ghost=…) — the same questions,
  // against a ghost of the friend's recorded answers and times.
  const ghostParam = params.get('ghost');
  if (ghostParam) {
    const ghost = parseGhostLink(ghostParam);
    if (ghost) window.setTimeout(() => { startGhostRace(ghost); }, 600);
    else showToast(tr('رابط الشبح غير صالح', 'This ghost link is invalid'));
  }
  console.info(`سباق المعلومات جاهز — ${QUESTION_BANK.length} سؤالاً (${countEnglishQuestions()} بالإنجليزية). حالة الشبكة: ${networkAdapter.status()}`);
}

window.sibaqDebug = { questionBank: QUESTION_BANK, HIFZ_QUESTIONS, state, campaignState, leagueState, hifzState, questsState, teamState, discoverStats, teacherState, LEAGUES, CAMPAIGN_TOTAL_LEVELS, countEnglishQuestions, setLanguage, toggleKidsMode, openHifz, openQuestsModal, openSpinWheelModal, openTeamsModal, openTeacherScreen, startSpectatorMode, validateQuestionBank, network: networkAdapter };
boot();

// ===== مشاركة النتيجة كصورة (v1.3) =====
// رسم صورة النتيجة لمشاركتها (Canvas 2D فقط — يعمل دون إنترنت وداخل غلاف Capacitor)
function drawResultCanvas() {
  const canvas = document.createElement('canvas');
  canvas.width = 800;
  canvas.height = 1000;
  const ctx = canvas.getContext('2d');
  if (!ctx) return null;
  const playerWon = state.playerProgress > state.opponentProgress || (state.playerProgress === state.opponentProgress && state.playerScore >= state.opponentScore);
  const isTie = state.mode !== 'campaign' && state.playerProgress === state.opponentProgress && state.playerScore === state.opponentScore;
  const title = state.mode === 'campaign'
    ? (playerWon ? tr(`🏆 اجتزت المستوى ${state.campaignLevel}!`, `🏆 Passed Level ${state.campaignLevel}!`) : tr(`🥈 المستوى ${state.campaignLevel} — حاول مجدداً`, `🥈 Level ${state.campaignLevel} — Try Again`))
    : isTie ? tr('🤝 تعادل في سباق المعلومات', '🤝 Draw in Knowledge Race') : playerWon ? tr('🏆 فزت في سباق المعلومات!', '🏆 Won Knowledge Race!') : tr('🥈 خسرت في سباق المعلومات', '🥈 Tough Race in Knowledge Race');
  const bg = ctx.createLinearGradient(0, 0, 800, 1000);
  bg.addColorStop(0, '#0B3D2E');
  bg.addColorStop(1, '#07231B');
  ctx.fillStyle = bg;
  ctx.fillRect(0, 0, 800, 1000);
  ctx.strokeStyle = '#B88918';
  ctx.lineWidth = 10;
  ctx.strokeRect(20, 20, 760, 960);
  ctx.strokeStyle = 'rgba(184, 137, 24, 0.45)';
  ctx.lineWidth = 2;
  ctx.strokeRect(38, 38, 724, 924);
  ctx.font = 'bold 36px Cairo, "Segoe UI", sans-serif';
  ctx.fillStyle = '#FFD700';
  ctx.textAlign = 'center';
  ctx.fillText(tr('✨ سباق المعلومات الإسلامي ✨', '✨ Islamic Knowledge Race ✨'), 400, 110);
  ctx.font = 'bold 44px Cairo, "Segoe UI", sans-serif';
  ctx.fillStyle = '#FFFFFF';
  ctx.fillText(title, 400, 190);
  ctx.fillStyle = 'rgba(13, 78, 60, 0.9)';
  ctx.fillRect(70, 230, 660, 480);
  ctx.strokeStyle = '#B88918';
  ctx.lineWidth = 3;
  ctx.strokeRect(70, 230, 660, 480);
  const playerName = displayProfileName() || tr('الباحث', 'Player');
  ctx.fillStyle = '#FFFFFF';
  ctx.font = 'bold 40px Cairo, "Segoe UI", sans-serif';
  ctx.fillText(playerName, 400, 300);
  ctx.fillStyle = '#FFD700';
  ctx.font = 'bold 64px Cairo, "Segoe UI", sans-serif';
  ctx.fillText(state.playerScore + tr(' نقطة', ' pts'), 400, 375);
  ctx.fillStyle = '#FFD700';
  ctx.font = 'bold 30px Cairo, "Segoe UI", sans-serif';
  ctx.fillText(tr('— ضد —', '— vs —'), 400, 435);
  ctx.fillStyle = '#FFFFFF';
  ctx.font = 'bold 40px Cairo, "Segoe UI", sans-serif';
  ctx.fillText(displayOpponent(state.opponentName) || tr('المنافس', 'Opponent'), 400, 500);
  ctx.fillStyle = '#00E5FF';
  ctx.font = 'bold 64px Cairo, "Segoe UI", sans-serif';
  ctx.fillText(state.opponentScore + tr(' نقطة', ' pts'), 400, 575);
  // 453 (v1.5.21): a Time Trial ending with 0 answered has raceTotal 0 —
  // the `|| 10` fallback would print a phantom «10 questions» on the
  // share card (and 0/0 would be NaN accuracy). Other modes never reach 0.
  const raceTotal = state.mode === 'timetrial' ? state.times.length : (state.raceTotal || 10);
  const correct = state.correct || 0;
  const accuracy = raceTotal ? Math.round((correct / raceTotal) * 100) : 0;
  ctx.fillStyle = '#FFFFFF';
  ctx.font = '28px Cairo, "Segoe UI", sans-serif';
  ctx.fillText(tr('عدد الأسئلة: ' + raceTotal + ' | إجابات صحيحة: ' + correct, 'Questions: ' + raceTotal + ' | Correct: ' + correct), 400, 650);
  ctx.fillText(tr('أفضل سلسلة: ' + (profile.bestStreak || 0) + ' | نسبة الدقة: ' + accuracy + '%', 'Best Streak: ' + (profile.bestStreak || 0) + ' | Accuracy: ' + accuracy + '%'), 400, 695);
  ctx.fillStyle = '#FFD700';
  ctx.font = 'bold 30px Cairo, "Segoe UI", sans-serif';
  ctx.fillText(tr('سباق المعلومات الإسلامي', 'Islamic Knowledge Race'), 400, 810);
  ctx.fillStyle = '#CCCCCC';
  ctx.font = '24px Cairo, "Segoe UI", sans-serif';
  ctx.fillText(new Date().toLocaleDateString(tr('ar-SA', 'en-US')), 400, 855);
  return canvas;
}

async function shareResultImage() {
  try {
    const canvas = drawResultCanvas();
    if (!canvas) {
      showToast(tr('تعذر إنشاء صورة النتيجة', 'Could not create result image'));
      return;
    }
    const blob = await new Promise((resolve) => canvas.toBlob(resolve, 'image/png'));
    if (!blob) {
      showToast(tr('تعذر إنشاء صورة النتيجة', 'Could not create result image'));
      return;
    }
    const file = new File([blob], 'sibaq-result.png', { type: 'image/png' });
    const shareData = {
      files: [file],
      title: tr('نتيجة سباق المعلومات الإسلامي', 'Islamic Knowledge Race Result'),
      text: tr('🏆 حققت ' + state.playerScore + ' نقطة في سباق المعلومات الإسلامي', '🏆 I scored ' + state.playerScore + ' points in Knowledge Race!'),
    };
    if (navigator.canShare && navigator.canShare(shareData)) {
      await navigator.share(shareData);
      showToast(tr('تمت مشاركة النتيجة بنجاح', 'Result shared successfully'));
      return;
    }
  } catch (err) {
    if (err.name === 'AbortError') {
      showToast(tr('تم إلغاء المشاركة', 'Share cancelled'));
      return;
    }
    console.warn('Share error:', err);
  }
  try {
    const canvas = drawResultCanvas();
    const url = URL.createObjectURL(await new Promise((resolve) => canvas.toBlob(resolve, 'image/png')));
    const a = document.createElement('a');
    a.href = url;
    a.download = 'sibaq-result.png';
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    showToast(tr('تم تحميل صورة النتيجة (sibaq-result.png)', 'Result image downloaded (sibaq-result.png)'));
  } catch (err) {
    console.error('Share result failed', err);
    showToast(tr('تعذر مشاركة النتيجة، حاول مرة أخرى', 'Could not share result, please try again'));
  }
}

document.addEventListener('click', (e) => {
  const btn = e.target && e.target.closest ? e.target.closest('#shareResultBtn') : null;
  if (btn) shareResultImage();
});
