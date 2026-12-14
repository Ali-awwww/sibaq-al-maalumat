#!/usr/bin/env python3
"""Compare the local bank with the live Supabase mirror — READ ONLY.

Mu'adh's brief: the local bank (1,030) is the sole source of truth;
Supabase (1,110) is an online mirror only. Nothing is merged from
Supabase over the local bank and nothing is ever written to the
`questions` table from here. This tool only reports the divergence:
counts, duplicate texts on each side, and texts present on one side
only, so a human can decide.

Usage: python3 tools/bank_compare_supabase.py
"""
import json
import re
import sys
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from banklib import ROOT, load_bank, near_duplicate, norm, token_sets


def fetch_remote():
    config = (ROOT / "config.js").read_text(encoding="utf-8")
    url = re.search(r"SUPABASE_URL:\s*'([^']+)'", config).group(1)
    key = re.search(r"SUPABASE_ANON_KEY:\s*'([^']+)'", config).group(1)
    rows, offset = [], 0
    while True:
        request = urllib.request.Request(
            f"{url}/rest/v1/questions?select=category,difficulty,question_text,"
            f"explanation,is_active&is_active=eq.true&order=created_at"
            f"&limit=1000&offset={offset}",
            headers={"apikey": key, "Authorization": f"Bearer {key}"})
        with urllib.request.urlopen(request, timeout=30) as response:
            page = json.loads(response.read())
        rows += page
        if len(page) < 1000:
            return rows
        offset += 1000


def main():
    regular, hifz = load_bank()
    local_texts = {norm(q["question"]) for q in regular + hifz}
    remote = fetch_remote()
    remote_texts = [norm(r["question_text"]) for r in remote]
    print(f"local bank (source of truth): {len(regular)} regular + {len(hifz)} hifz")
    print(f"supabase mirror: {len(remote)} rows, {len(set(remote_texts))} unique texts, "
          f"{len(remote_texts) - len(set(remote_texts))} duplicate-text rows")
    remote_only = [r for r in remote if norm(r["question_text"]) not in local_texts]
    local_tokens = token_sets(regular + hifz)
    near = [r for r in remote_only if near_duplicate(r["question_text"], local_tokens)]
    print(f"remote texts not in local: {len({norm(r['question_text']) for r in remote_only})} "
          f"({len(near)} of them near-duplicates of local questions)")
    local_only = [q for q in regular + hifz
                  if norm(q["question"]) not in set(remote_texts)]
    print(f"local questions not in supabase: {len(local_only)} "
          f"(ids {[q['id'] for q in local_only][:5]}...{ [q['id'] for q in local_only][-3:]})")
    print("no writes performed; local bank remains the source of truth")


if __name__ == "__main__":
    main()
