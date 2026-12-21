#!/usr/bin/env python3
"""Add new, sourced questions to the bundled bank — the growth path.

Usage:
    python3 tools/bank_add.py new_questions.json

Input: a JSON array of questions WITHOUT ids, e.g.
    [{"category": "القرآن", "difficulty": "سهل", "type": "mcq",
      "question": "...", "options": ["...", "...", "...", "..."],
      "correct": 0, "source": "سورة البقرة، الآية 255",
      "explanation": "..."}]

Every question is validated against the whole bank (duplicate ids/texts,
option shape, correct index/order, mandatory citable source). Valid
questions get the next free ids, are appended to
app/src/main/assets/questions.json, and BankLoader.BANK_VERSION is bumped
so installed apps re-seed. The local bank is the sole source of truth
(Mu'adh's brief): this tool never writes to Supabase, whose `questions`
table is an online mirror only.

After adding: run BankValidationTest and update its expected count.
See BANK.md for the full workflow and the source rules.
"""
import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from banklib import (canonical, load_bank, near_duplicate, next_id, norm, save_questions_and_bump,
                     token_sets, validate_question)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", help="JSON array of new questions (no ids)")
    parser.add_argument("--dry-run", action="store_true", help="validate only")
    args = parser.parse_args()

    new_questions = json.loads(Path(args.input).read_text(encoding="utf-8"))
    if not isinstance(new_questions, list) or not new_questions:
        raise SystemExit("input must be a non-empty JSON array")

    regular, hifz = load_bank()
    existing_ids = {q["id"] for q in regular + hifz}
    existing_texts = {norm(q["question"]) for q in regular + hifz}

    accepted, rejected = [], []
    existing_tokens = token_sets(regular + hifz)
    for q in new_questions:
        problems = validate_question(q, existing_ids, existing_texts)
        if not problems and near_duplicate(q["question"], existing_tokens):
            problems = ["near-duplicate of a question already in the bank"]
        if problems:
            rejected.append((q.get("question", "?")[:60], problems))
        else:
            accepted.append(q)
            existing_texts.add(norm(q["question"]))
            existing_tokens.append(set(norm(q["question"]).split()))
    for title, problems in rejected:
        print(f"REJECTED: {title}\n  - " + "\n  - ".join(problems))
    if rejected:
        raise SystemExit(f"{len(rejected)} question(s) rejected; nothing was added")
    if args.dry_run:
        print(f"OK: {len(accepted)} question(s) valid (dry run, nothing written)")
        return

    start = next_id(regular, hifz)
    for offset, q in enumerate(accepted):
        q = dict(q)
        q["id"] = start + offset
        if q["type"] == "order":
            q.pop("correct", None)
        regular.append(canonical(q))
    # Atomic pair: BANK_VERSION lands before questions.json (see banklib).
    version = save_questions_and_bump(regular)
    print(f"added {len(accepted)} question(s), ids {start}..{start + len(accepted) - 1}; "
          f"bank now {len(regular)} regular + {len(hifz)} hifz; BANK_VERSION={version}")


if __name__ == "__main__":
    main()
