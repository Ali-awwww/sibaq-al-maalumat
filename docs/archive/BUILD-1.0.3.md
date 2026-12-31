# BUILD 1.0.3 — Sibaq Al-Maalumat Android (continuous-improvement cycle)

**App:** `com.sibaqalmaalumat.app`, versionName `1.0.3`, versionCode `36`
(was 1.0.2 / 35). `UpdateCheck.CURRENT_VERSION` = `"1.0.3"`.
**Date:** 2026-12-12. Cycle: MAP → SPEC → BUILD only. Nothing pushed or
published; signed release APK built for the parent to publish.

## Tests — 181 / 181 green, 0 failed, 0 skipped

(was 170 in BUILD-1.0.2; +10 new `Cycle103Test`, +1 screenshot test.)

Toolchain: egress truststore rebuilt again after VM replacement (121
certs from the system bundle, daemon stopped), and the Robolectric
`android-all-instrumented` jar re-downloaded to `/root/.m2` — first run
failed 65 Robolectric tests on the missing jar only, then green.

## ما الجديد

### 1. منع الغش: حد أدنى لزمن الإجابة في السباقات الحية
- إجابة صحيحة أسرع من 400ms بعد ظهور السؤال في السباق السريع أونلاين
  وغرفة الأصدقاء ووضع المعلم تُعلَّم وتخسر مكافأة السرعة فقط: 5 نقاط
  بدل 10 (المضاعفة تبقى)، مع تنبيه صريح في بطاقة التغذية الراجعة:
  «إجابة أسرع مما يمكن قراءته — حُسبت بالنقاط العادية دون مكافأة
  السرعة.»
- الأوضاع دون إنترنت لا تُعلَّم أبداً، والإجابة الخاطئة لا تُعلَّم.
  القاعدة نقية في `AntiCheatRules` ومختبَرة.

### 2. تقرير جلسة المعلم
- عند إنهاء الجلسة يرى المعلم تقريراً: نتيجة كل طالب مرتبة (صحيح من
  مجموع ونسبة)، ونسبة الإجابة الصحيحة لكل سؤال بنصه.
- النقر المتكرر على السؤال نفسه يُحسب مرة واحدة (أول إجابة) فلا
  يُضخَّم التقرير.
- مشاركة التقرير كنص أو كصورة عبر مسار المشاركة الحالي
  (`shareText` / `renderTeacherReportImage` + `shareBitmap`).
- التجميع نقي في `TeacherReportRules` ومختبَر؛ لا تغيير في الخادم.

## Screenshots

38 shots regenerated; new `teacher_report_dark.png` checked by eye
(first render was white-on-white in dark theme — card body text now
explicit dark, re-shot and verified readable).

## Signed APK

- `~/workspace/proactivity/sibaq-al-maalumat-v1.0.3.apk`,
  10,082,848 bytes, SHA-256
  `74f6cfa2c802fb54bc23d337c9b33aea428343ddbf8c599729049ec5d9c5b49d`.
- Verified with `apk_verify.py`: package `com.sibaqalmaalumat.app`,
  versionCode 36, versionName 1.0.3, cert SHA-256
  `62bef1d1…e2d` — same signing key as v1.0.0–v1.0.2.

## Files changed (13, push list `push-paths-1.0.3.nul`, text only)

`app/build.gradle.kts`, `domain/model/Race.kt`,
`domain/usecase/AntiCheatRules.kt` (new),
`domain/usecase/TeacherReportRules.kt` (new),
`domain/usecase/UpdateDiscoverRules.kt`, `ui/race/RaceViewModel.kt`,
`ui/race/RaceScreen.kt`, `ui/teacher/TeacherViewModel.kt`,
`ui/teacher/TeacherScreen.kt`, `ui/share/ShareImage.kt`,
`Cycle103Test.kt` (new), `ScreenshotTest.kt`, `BUILD-1.0.3.md`.

## Honest limits / next queue

- Anti-cheat is client-side: it removes the speed bonus on this device
  and labels it; a modified client could still lie to the server.
  Server-side timing remains part of the unconfirmed live Supabase work.
- Teacher report covers answers the host device polled; a student whose
  answer never reached the session row is not in the report.
- Next queue unchanged: question-bank expansion (1030 → 3000+), image
  questions, share card carrying a room/challenge link.
- Ali's phone test remains the real verification.
