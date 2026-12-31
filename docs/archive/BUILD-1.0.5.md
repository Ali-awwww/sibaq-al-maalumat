# BUILD 1.0.5 — Sibaq Al-Maalumat Android (security fix, Konan review)

**App:** `com.sibaqalmaalumat.app`, versionName `1.0.5`, versionCode `38`
(was 1.0.4 / 37). `UpdateCheck.CURRENT_VERSION` = `"1.0.5"`.
**Date:** 2026-12-12. Fix prepared locally by معاذ from Konan's room
report (23:21 +03); push + release publish still pending the parent flow.

## ما الجديد

### تقييد رابط تحديث APK بمصدره الرسمي فقط
كان `UpdateChecker` يقبل `apkUrl` كما جاء من رد `/api/latest` ويُفتح
مباشرة في Custom Tab بلا تحقق — أي رد مخترق/مزوّر يوجّه المستخدم
لتنزيل APK غريب باسم تحديث. الآن `UpdateCheck.isTrustedApkUrl` لا يقبل
إلا `https://github.com/Ali-awwww/sibaq-al-maalumat/releases/download/<tag>/<file>.apk`
(مطابقة بادئة دقيقة: مضيف شبيه، خدعة userinfo، http، مستودع آخر،
query/fragment، مقاطع `..` — كلها مرفوضة). التحقق في ثلاث طبقات:
عند تحليل الرد (`UpdateChecker.parseLatest`)، وعند عرض رابط محفوظ من
إصدار أقدم (`HomeViewModel.applyStoredUpdateInfo`)، وقبل الفتح نفسه
(`NavGraph.onOpenUpdate`).

## Tests — 190 total, 0 failed, 38 skipped (screenshot tests, flag off)

New `Cycle105Test` (2): own release APK URL trusted; foreign and
look-alike URLs rejected (http, github.com.evil.com, github.com@evil.com,
other repo/owner, non-release path, non-apk, query/fragment, `..`,
whitespace, missing tag segment).

Toolchain note: Gradle cache + Robolectric android-all jar were wiped
(VM replacement); truststore rebuilt from the system bundle and the
android-all-instrumented jar restored to /root/.m2 before the green run.

## Honest limits

- Not pushed or published yet: the 7 changed files are listed in
  `push-paths-1.0.5.nul` (local only, not part of the push). Publishing =
  push to main + Release workflow dispatch with publish_release + tag
  v1.0.5 (CI signs and verifies the cert fingerprint).
- Ali's phone test remains the real verification.
