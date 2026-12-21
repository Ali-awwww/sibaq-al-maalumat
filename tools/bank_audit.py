#!/usr/bin/env python3
"""Audit the bundled question bank: counts, duplicates, option/correct
integrity, category/difficulty/type distribution, source-reference sanity
(ayah numbers within their surah), and near-duplicate question texts.

Usage: python3 tools/bank_audit.py
Exit code 1 when a hard integrity problem is found.
"""
import collections
import json
import re
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from banklib import HIFZ, QUESTIONS, norm, validate_question

# Ayah counts per surah (standard Madina mushaf) for reference checking.
AYAH_COUNTS = [7, 286, 200, 176, 120, 165, 206, 75, 129, 109, 123, 111, 43,
               52, 99, 128, 111, 110, 98, 135, 112, 78, 118, 64, 77, 227, 93,
               88, 69, 60, 34, 30, 73, 54, 45, 83, 182, 88, 75, 85, 54, 53,
               89, 59, 37, 35, 38, 29, 18, 45, 60, 49, 62, 55, 78, 96, 29,
               22, 24, 13, 14, 11, 11, 18, 12, 12, 30, 52, 52, 44, 28, 28,
               20, 56, 40, 31, 50, 40, 46, 42, 29, 19, 36, 25, 22, 17, 19,
               26, 30, 20, 15, 21, 11, 8, 8, 19, 5, 8, 8, 11, 11, 8, 3, 9,
               5, 4, 7, 3, 6, 3, 5, 4, 5, 6]
SURAH_NAMES = (
    "الفاتحة البقرة آل عمران النساء المائدة الأنعام الأعراف الأنفال التوبة "
    "يونس هود يوسف الرعد إبراهيم الحجر النحل الإسراء الكهف مريم طه الأنبياء "
    "الحج المؤمنون النور الفرقان الشعراء النمل القصص العنكبوت الروم لقمان "
    "السجدة الأحزاب سبأ فاطر يس الصافات ص الزمر غافر فصلت الشورى الزخرف "
    "الدخان الجاثية الأحقاف محمد الفتح الحجرات ق الذاريات الطور النجم القمر "
    "الرحمن الواقعة الحديد المجادلة الحشر الممتحنة الصف الجمعة المنافقون "
    "التغابن الطلاق التحريم الملك القلم الحاقة المعارج نوح الجن المزمل المدثر "
    "القيامة الإنسان المرسلات النبأ النازعات عبس التكوير الانفطار المطففين "
    "الانشقاق البروج الطارق الأعلى الغاشية الفجر البلد الشمس الليل الضحى "
    "الشرح التين العلق القدر البينة الزلزلة العاديات القارعة التكاثر العصر "
    "الهمزة الفيل قريش الماعون الكوثر الكافرون النصر المسد الإخلاص الفلق الناس"
).split()
# "آل عمران" is two words; rebuild the list explicitly to stay aligned.
SURAH_NAMES = ["الفاتحة", "البقرة", "آل عمران"] + SURAH_NAMES[4:]
assert len(SURAH_NAMES) == 114
AYAH_COUNT = dict(zip(SURAH_NAMES, AYAH_COUNTS))
AYAH_REF = re.compile(
    r"سورة\s+([^،؛]+)،\s*(?:الآية|الآيتان|الآيات)\s*(\d+)(?:\s*(?:و|[-–])\s*(\d+))?")


def _label(q, index):
    qid = q.get("id") if isinstance(q, dict) else None
    return f"id {qid}" if qid is not None else f"entry #{index}"


def main():
    banks = []
    for path in (QUESTIONS, HIFZ):
        start = time.perf_counter()
        data = json.loads(path.read_text(encoding="utf-8"))
        if not isinstance(data, list):
            print(f"PROBLEMS:\n  - {path.name}: top level must be a JSON array")
            return 1
        banks.append(data)
        print(f"{path.name}: {len(data)} questions, {path.stat().st_size} bytes, "
              f"json parse {(time.perf_counter() - start) * 1000:.0f} ms (host)")

    regular, hifz = banks
    all_questions = regular + hifz
    problems = []

    # Defensive reads throughout: a malformed entry (missing fields, wrong
    # types) is reported as a problem and exit 1, never a KeyError crash.
    ids = [q.get("id") for q in all_questions if isinstance(q, dict)]
    hashable_ids = [i for i in ids if isinstance(i, (int, str)) and not isinstance(i, bool)]
    if len(hashable_ids) != len(set(hashable_ids)):
        problems.append(f"duplicate ids: "
                        f"{[i for i, c in collections.Counter(hashable_ids).items() if c > 1]}")
    seen_texts = {}
    for index, q in enumerate(all_questions):
        if not isinstance(q, dict) or not isinstance(q.get("question"), str):
            continue
        key = norm(q["question"])
        if key in seen_texts:
            problems.append(f"duplicate question text: {seen_texts[key]} and {_label(q, index)}")
        seen_texts[key] = _label(q, index)
    # Full per-question validation (ids/texts checked above, so pass empty sets).
    for index, q in enumerate(all_questions):
        for problem in validate_question(q, set(), set()):
            problems.append(f"{_label(q, index)}: {problem}")

    # Ayah reference sanity: cited ayah numbers must exist in the surah.
    checked = 0
    for index, q in enumerate(all_questions):
        if not isinstance(q, dict) or not isinstance(q.get("source"), str):
            continue
        for match in AYAH_REF.finditer(q["source"]):
            checked += 1
            surah = match.group(1).strip()
            numbers = [int(g) for g in match.groups()[1:] if g]
            if surah not in AYAH_COUNT:
                problems.append(f"{_label(q, index)}: unknown surah in source {q['source']!r}")
            elif max(numbers) > AYAH_COUNT[surah] or min(numbers) < 1:
                problems.append(f"{_label(q, index)}: ayah {numbers} out of range for "
                                f"{surah} ({AYAH_COUNT[surah]} ayahs)")
    print(f"ayah references checked: {checked}")

    for label, bank in (("regular", regular), ("hifz", hifz)):
        dicts = [q for q in bank if isinstance(q, dict)]
        print(f"\n{label}: {len(bank)}")
        for field in ("category", "difficulty", "type"):
            print(f"  {field}: {dict(collections.Counter(str(q.get(field)) for q in dicts))}")
        print(f"  english: {sum(1 for q in dicts if 'en' in q)}/{len(bank)}")
        print(f"  correct position: "
              f"{dict(sorted(collections.Counter(
              q.get('correct') if type(q.get('correct')) is int else str(q.get('correct'))
              for q in dicts).items(), key=lambda kv: str(kv[0])))}")

    # Near-duplicates (token Jaccard >= 0.8): reported, not fatal — some are
    # legitimate parallel questions, some are true repeats to merge.
    tokens = [set(norm(q["question"]).split())
              if isinstance(q, dict) and isinstance(q.get("question"), str) else set()
              for q in all_questions]
    near = []
    for i in range(len(all_questions)):
        for j in range(i + 1, len(all_questions)):
            a, b = tokens[i], tokens[j]
            if a and b and len(a & b) / len(a | b) >= 0.8:
                near.append((_label(all_questions[i], i), _label(all_questions[j], j)))
    print(f"\nnear-duplicate pairs (Jaccard>=0.8): {near}")

    if problems:
        print("\nPROBLEMS:")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print("\nbank integrity: OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
