#!/usr/bin/env python3
"""Shared validation for the Sibaq question bank (assets + growth tools).

The rules here mirror BankLoader.parseOne in the Android app: a question
that passes this module passes the app, and vice versa. Ali's rule stands
above all: no religious question without a citable source — an ayah with
its surah/ayah reference, a hadith with its collection (and grade when it
is not in the Sahihayn), a fiqh/history claim with its book.
"""
import json
import os
import re
import tempfile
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


def _is_int(value):
    """True only for a real int — JSON true/false parse to Python bool,
    which is an int subclass and must never pass as an id/index."""
    return type(value) is int


def _write_temp(path, text):
    """Write `text` to a temp file beside `path` (same filesystem, so the
    later os.replace is atomic) and fsync it. Returns the temp path."""
    fd, tmp = tempfile.mkstemp(dir=path.parent, prefix=path.name + ".", suffix=".tmp")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            fh.write(text)
            fh.flush()
            os.fsync(fh.fileno())
    except BaseException:
        os.unlink(tmp)
        raise
    return Path(tmp)


def atomic_write_text(path, text):
    tmp = _write_temp(path, text)
    try:
        os.replace(tmp, path)
    except BaseException:
        tmp.unlink(missing_ok=True)
        raise


def save_questions(regular):
    atomic_write_text(
        QUESTIONS,
        json.dumps(regular, ensure_ascii=False, separators=(",", ":")))


def validate_question(q, existing_ids, existing_texts):
    """Return a list of problems (empty = valid). `q` may omit `id`
    (the add tool assigns it); everything else is required."""
    if not isinstance(q, dict):
        return ["question must be a JSON object"]
    problems = []
    qid = q.get("id")
    if qid is not None:
        if not _is_int(qid) or qid <= 0:
            problems.append("id must be a positive integer")
        elif qid in existing_ids:
            problems.append(f"duplicate id {qid}")
    if not isinstance(q.get("category"), str) or q.get("category") not in CATEGORIES:
        problems.append(f"category must be one of {sorted(CATEGORIES)}")
    if not isinstance(q.get("difficulty"), str) or q.get("difficulty") not in DIFFICULTIES:
        problems.append("difficulty must be سهل/متوسط/صعب")
    qtype = q.get("type")
    if not isinstance(qtype, str) or qtype not in TYPES:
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
        if (not isinstance(order, list)
                or not all(_is_int(i) for i in order)
                or sorted(order) != list(range(len(options)))):
            problems.append("correctOrder must be a permutation of option indices")
    elif isinstance(qtype, str) and qtype in TYPES:
        correct = q.get("correct")
        if not _is_int(correct) or not (0 <= correct < len(options)):
            problems.append("correct index missing or out of range")
        if q.get("correctOrder") is not None:
            problems.append(f"{qtype} must not carry correctOrder")
    if q.get("hifzType") is not None and (
            not isinstance(q["hifzType"], str) or q["hifzType"] not in HIFZ_TYPES):
        problems.append(f"unknown hifzType {q['hifzType']!r}")
    en = q.get("en")
    if en is not None:
        # Mirror BankLoader.parseOne's en checks exactly: a block the app
        # rejects (blank/duplicate/non-string en options, non-parallel
        # length) must be reported here, never accepted or raised on.
        if not isinstance(en, dict):
            problems.append("en block must be an object")
        else:
            en_question = en.get("question")
            if not isinstance(en_question, str) or not en_question.strip():
                problems.append("en block without a question")
            en_options = en.get("options")
            if not isinstance(en_options, list) or not all(
                    isinstance(o, str) for o in en_options):
                problems.append("en options must be a list of strings")
            else:
                if len(en_options) != len(options):
                    problems.append("en options not parallel to options")
                if any(not o.strip() for o in en_options):
                    problems.append("blank en option")
                if len({o.strip().lower() for o in en_options}) != len(en_options):
                    problems.append("duplicate en option texts")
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


def _bumped_loader_text():
    text = BANK_LOADER.read_text(encoding="utf-8")
    match = re.search(r"const val BANK_VERSION = (\d+)", text)
    if not match:
        raise SystemExit("BANK_VERSION not found in BankLoader.kt")
    new = int(match.group(1)) + 1
    return text, text[:match.start(1)] + str(new) + text[match.end(1):], new


def bump_bank_version():
    """Increment BankLoader.BANK_VERSION so installed apps re-seed."""
    _, bumped, new = _bumped_loader_text()
    atomic_write_text(BANK_LOADER, bumped)
    return new


def save_questions_and_bump(regular):
    """Persist a grown bank and its BANK_VERSION bump as one unit.

    Both new contents are written to temp files first; then BANK_VERSION
    is replaced BEFORE questions.json, so no crash/failure window leaves
    a new bank paired with the old version (installed apps would never
    re-seed it). If the questions replace fails after the version landed,
    the original BankLoader.kt is restored atomically."""
    original_loader, bumped_loader, new = _bumped_loader_text()
    questions_text = json.dumps(regular, ensure_ascii=False, separators=(",", ":"))
    loader_tmp = _write_temp(BANK_LOADER, bumped_loader)
    try:
        questions_tmp = _write_temp(QUESTIONS, questions_text)
    except BaseException:
        loader_tmp.unlink(missing_ok=True)
        raise
    try:
        os.replace(loader_tmp, BANK_LOADER)
        try:
            os.replace(questions_tmp, QUESTIONS)
        except BaseException:
            atomic_write_text(BANK_LOADER, original_loader)
            raise
    finally:
        loader_tmp.unlink(missing_ok=True)
        questions_tmp.unlink(missing_ok=True)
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
