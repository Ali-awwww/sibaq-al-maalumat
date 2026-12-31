# BUILD 1.0.4 — Sibaq Al-Maalumat Android (security cycle, Konan review)

**App:** `com.sibaqalmaalumat.app`, versionName `1.0.4`, versionCode `37`
(was 1.0.3 / 36). `UpdateCheck.CURRENT_VERSION` = `"1.0.4"`.
**Date:** 2026-12-12. Nothing pushed or published; signed APK built for
the parent to publish. SQL migrations NOT applied live.

## Tests — 188 total, 0 failed, 38 skipped (screenshot tests, flag off)

New `Cycle104Test` (7): forged callback rejected, wrong state rejected
and consumes flow, valid flow saves server user id + replay rejected,
getUser failure rejected, stale flow rejected, tokens pass through
cipher with nothing token-shaped in plain settings, legacy plaintext
migrates and is deleted. `Slice6ClientTest` now injects a fake cipher
(Robolectric has no AndroidKeyStore).

Toolchain: egress truststore rebuilt again (CA rotation), Robolectric
android-all jar restored to /root/.m2.

## ما الجديد

### 1. ربط رابط تسجيل الدخول بتدفق بدأه التطبيق
`beginOAuthFlow()` يولّد nonce لمرة واحدة، يحفظ SHA-256 فقط مع وقت
البدء، ويرسله `state` في رابط الرجوع. `handleAuthCallback` يرفض أي
رابط لا يجيب تدفقاً معلّقاً حديثاً (10 دقائق، يُستهلك مرة واحدة)، أو
state غير مطابق، ثم يتحقق عبر `GET /auth/v1/user` ويحفظ معرّف
المستخدم من الخادم (مع مطابقة JWT sub). رابط مُصطنع لا يحقن جلسة.

### 2. تشفير رموز الجلسة واستبعادها من النسخ الاحتياطي
الرموز في مخزن منفصل `sibaq_tokens` مشفرة AES-256-GCM بمفتاح
Android Keystore غير قابل للتصدير (`TokenCipher.kt`)، ومستبعدة من
`backup_rules.xml` + `data_extraction_rules.xml` (نسخ سحابي ونقل
جهاز). جلسة نصية قديمة في `sibaq_prefs` تُرحَّل مشفرة ثم تُحذف.

### 3. CI أندرويد أصلي
`.github/workflows/release.yml` جديد يحل محل Capacitor: تشغيل يدوي،
اختبارات + assembleRelease، توقيع عند وجود الأسرار مع التحقق من
بصمة الشهادة، نشر Release اختياري لكل تشغيل.

### 4. ترحيلات SQL (ملفات فقط، لم تُطبق حياً)
- `supabase/migration-v104-rooms-close-pin.sql`: إغلاق الغرفة يثبّت
  كل الأعمدة إلا status/finished_at؛ `claimed_by` مربوط بـ
  auth.uid() عند المطالبة.
- `supabase/migration-v104-async-bump-guard.sql`:
  `bump_async_submitted` مربوط بمقعد المستدعي وقيمة نتيجته المرسلة
  وسقف question_count×20 والعدّاد من عدد النتائج الفعلي؛ حارس
  المطالبة يشمل player1/2_question_index.

## Signed APK

- `~/workspace/proactivity/sibaq-al-maalumat-v1.0.4.apk`,
  10,083,660 bytes, SHA-256
  `b7a160f056968ff5d4dcce1fa4338f6dc5733e1dd3aff7db12de59136462f133`.
- `apk_verify.py`: package `com.sibaqalmaalumat.app`, versionCode 37,
  versionName 1.0.4, cert SHA-256 `62bef1d1…e2d` — same key as before.

## Honest limits

- Google sign-in still hidden (`GOOGLE_SIGN_IN_ENABLED=false`); the
  bound flow is ready but unexercised live. The callback carries state
  in `redirect_to` query — Supabase redirect allowlist must accept it
  when Ali enables Google.
- Keystore encryption is device-bound: restoring a backup on a new
  phone cannot decrypt tokens (by design; user signs in again /
  anonymous session re-created).
- SQL migrations need Ali/parent to apply in Supabase SQL Editor and
  re-run confirm scripts; not verified live.
- Ali's phone test remains the real verification.
