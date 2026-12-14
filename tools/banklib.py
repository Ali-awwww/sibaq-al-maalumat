#!/usr/bin/env python3
"""Shared validation for the Sibaq question bank (assets + growth tools).

The rules here mirror BankLoader.parseOne in the Android app: a question
that passes this module passes the app, and vice versa. Ali's rule stands
above all: no religious question without a citable source — an ayah with
its surah/ayah reference, a hadith with its collection (and grade when it
is not in the Sahihayn), a fiqh/history claim with its book.
"""
import json
import re
import unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app" / "src" / "main" / "assets"
QUESTIONS = ASSETS / "questions.json"
HIFZ = ASSETS / "hifz_questions.json"
BANK_LOADER = (
    ROOT / "app" / "src" / "main" / "java" / "com" / "sibaqalmaalumat"
    / "app" / "data" / "local" / "BankLoader.kt"
)

CATEGORIES = {"القرآن", "الحديث", "الفقه", "السيرة", "العقيدة", "التاريخ"}
DIFFICULTIES = {"سهل", "متوسط", "صعب"}
TYPES = {"mcq", "boolean", "order", "complete"}
HIFZ_TYPES = {"complete-ayah", "order-ayat", "mutashabihat", "identify-surah"}


def norm(text):
    """Arabic-insensitive normalisation for duplicate detection."""
    s = unicodedata.normalize("NFKC", text or "")
    s = re.sub(r"[\u064b-\u0652\u0670\u0640]", "", s)
    s = s.translate(str.maketrans(
        {"إ": "ا", "أ": "ا", "آ": "ا", "ى": "ي", "ة": "ه", "ؤ": "و", "ئ": "ي"}))
    return re.sub(r"\s+", " ", re.sub(r"[^\w\u0600-\u06FF]+", " ", s.lower())).strip()


def load_bank():
    regular = json.loads(QUESTIONS.read_text(encoding="utf-8"))
    hifz = json.loads(HIFZ.read_text(encoding="utf-8"))
    return regular, hifz


def save_questions(regular):
    QUESTIONS.write_text(
        json.dumps(regular, ensure_ascii=False, separators=(",", ":")),
        encoding="utf-8")


def validate_question(q, existing_ids, existing_texts):
    """Return a list of problems (empty = valid). `q` may omit `id`
    (the add tool assigns it); everything else is required."""
    problems = []
    qid = q.get("id")
    if qid is not None:
        if not isinstance(qid, int) or qid <= 0:
            problems.append("id must be a positive integer")
        elif qid in existing_ids:
            problems.append(f"duplicate id {qid}")
    if q.get("category") not in CATEGORIES:
        problems.append(f"category must be one of {sorted(CATEGORIES)}")
    if q.get("difficulty") not in DIFFICULTIES:
        problems.append("difficulty must be سهل/متوسط/صعب")
    qtype = q.get("type")
    if qtype not in TYPES:
        problems.append("type must be mcq/boolean/order/complete")
    for field in ("question", "explanation", "source"):
        if not isinstance(q.get(field), str) or not q[field].strip():
            problems.append(f"missing {field}" + (
                " (every question needs a citable source)" if field == "source" else ""))
    if isinstance(q.get("question"), str) and norm(q["question"]) in existing_texts:
        problems.append("duplicate question text (already in the bank)")
    options = q.get("options")
    if not isinstance(options, list) or not options:
        problems.append("missing options")
        options = []
    if any(not isinstance(o, str) or not o.strip() for o in options):
        problems.append("blank option")
    if len({norm(o) for o in options if isinstance(o, str)}) != len(options):
        problems.append("duplicate option texts")
    if qtype == "boolean" and len(options) != 2:
        problems.append("boolean must have exactly 2 options")
    if qtype in ("mcq", "complete") and len(options) != 4:
        problems.append(f"{qtype} must have exactly 4 options")
    if qtype == "order":
        if len(options) < 3:
            problems.append("order must have at least 3 options")
        order = q.get("correctOrder")
        if not isinstance(order, list) or sorted(order) != list(range(len(options))):
            problems.append("correctOrder must be a permutation of option indices")
    elif qtype in TYPES:
        correct = q.get("correct")
        if not isinstance(correct, int) or not (0 <= correct < len(options)):
            problems.append("correct index missing or out of range")
        if q.get("correctOrder") is not None:
            problems.append(f"{qtype} must not carry correctOrder")
    if q.get("hifzType") is not None and q["hifzType"] not in HIFZ_TYPES:
        problems.append(f"unknown hifzType {q['hifzType']!r}")
    en = q.get("en")
    if en is not None:
        if not isinstance(en, dict) or not (en.get("question") or "").strip():
            problems.append("en block without a question")
        elif len(en.get("options") or []) != len(options):
            problems.append("en options not parallel to options")
    return problems


def near_duplicate(question_text, existing_token_sets, threshold=0.8):
    """True when a question is a near-repeat of one already in the bank
    (token Jaccard). Exact-text dedup alone lets through rewordings of the
    same fact ("ما آخر سورة في المصحف؟" vs "ما آخر سورة في ترتيب المصحف؟")."""
    tokens = set(norm(question_text).split())
    if not tokens:
        return False
    return any(other and len(tokens & other) / len(tokens | other) >= threshold
               for other in existing_token_sets)


def token_sets(questions):
    return [set(norm(q["question"]).split()) for q in questions]


def next_id(regular, hifz):
    """Next free regular id. Hifz ids live in the 9000s; regular ids grow
    upward from the current maximum and are never reused."""
    return max(q["id"] for q in regular) + 1


def bump_bank_version():
    """Increment BankLoader.BANK_VERSION so installed apps re-seed."""
    text = BANK_LOADER.read_text(encoding="utf-8")
    match = re.search(r"const val BANK_VERSION = (\d+)", text)
    if not match:
        raise SystemExit("BANK_VERSION not found in BankLoader.kt")
    new = int(match.group(1)) + 1
    BANK_LOADER.write_text(
        text[:match.start(1)] + str(new) + text[match.end(1):], encoding="utf-8")
    return new


def canonical(q):
    """Reorder keys to the bank's canonical layout."""
    out = {}
    for key in ("id", "category", "difficulty", "type", "question", "options",
                "correct", "correctOrder", "source", "explanation",
                "hifzType", "isRamadan", "en"):
        if key in q and q[key] is not None:
            out[key] = q[key]
    for key, value in q.items():
        if key not in out and value is not None:
            out[key] = value
    return out
