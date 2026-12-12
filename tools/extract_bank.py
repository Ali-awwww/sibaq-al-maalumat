#!/usr/bin/env python3
"""Extract the Sibaq question bank from repo-web JS data files (read-only).

Reads (never executes) the web app's data literals:
  repo-web/questions.js  -> window.EXTRA_QUESTIONS (995) + EN_EXTRA_TRANSLATIONS
  repo-web/app.js        -> BASE_QUESTIONS (35) + EN_BASE_TRANSLATIONS + HIFZ_QUESTIONS (20)

Writes:
  app/src/main/assets/questions.json   (1,030 room-bank questions, EN merged)
  app/src/main/assets/hifz_questions.json (20 hifz questions)
  tools/bank-report.json               (validation counts)

This is data extraction: a small JS-literal parser (strings/numbers/arrays/
objects), no JS execution of any kind.
"""
import json
import re
import sys
from pathlib import Path

CYCLE = Path(__file__).resolve().parent.parent
REPO = CYCLE / "repo-web"
OUT = CYCLE / "app" / "src" / "main" / "assets"


class JsParser:
    """Minimal parser for JS object/array literals with ' or " strings."""

    def __init__(self, text, pos=0):
        self.s = text
        self.i = pos
        self.n = len(text)

    def skip(self):
        while self.i < self.n:
            c = self.s[self.i]
            if c in " \t\r\n":
                self.i += 1
            elif self.s.startswith("//", self.i):
                while self.i < self.n and self.s[self.i] != "\n":
                    self.i += 1
            elif self.s.startswith("/*", self.i):
                j = self.s.find("*/", self.i + 2)
                self.i = self.n if j < 0 else j + 2
            else:
                break

    def peek(self):
        self.skip()
        return self.s[self.i] if self.i < self.n else ""

    def expect(self, ch):
        self.skip()
        assert self.s[self.i] == ch, f"expected {ch!r} at {self.i}: ...{self.s[max(0,self.i-40):self.i+40]!r}"
        self.i += 1

    def parse_string(self):
        q = self.s[self.i]
        assert q in "'\"", f"expected string at {self.i}"
        self.i += 1
        out = []
        while True:
            c = self.s[self.i]
            if c == q:
                self.i += 1
                return "".join(out)
            if c == "\\":
                nxt = self.s[self.i + 1]
                mapping = {"n": "\n", "t": "\t", "r": "\r", "b": "\b", "f": "\f",
                           "'": "'", '"': '"', "\\": "\\", "/": "/"}
                if nxt == "u":
                    out.append(chr(int(self.s[self.i + 2:self.i + 6], 16)))
                    self.i += 6
                elif nxt in mapping:
                    out.append(mapping[nxt])
                    self.i += 2
                else:  # unknown escape: keep the char itself
                    out.append(nxt)
                    self.i += 2
            else:
                out.append(c)
                self.i += 1

    def parse_number(self):
        m = re.match(r"-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?", self.s[self.i:])
        assert m, f"bad number at {self.i}"
        self.i += len(m.group(0))
        txt = m.group(0)
        return float(txt) if ("." in txt or "e" in txt or "E" in txt) else int(txt)

    def parse_value(self):
        self.skip()
        c = self.s[self.i]
        if c in "'\"":
            return self.parse_string()
        if c == "[":
            return self.parse_array()
        if c == "{":
            return self.parse_object()
        if c == "-" or c.isdigit():
            return self.parse_number()
        if self.s.startswith("true", self.i):
            self.i += 4
            return True
        if self.s.startswith("false", self.i):
            self.i += 5
            return False
        if self.s.startswith("null", self.i):
            self.i += 4
            return None
        raise ValueError(f"unexpected char {c!r} at {self.i}")

    def parse_array(self):
        self.expect("[")
        items = []
        while True:
            self.skip()
            if self.s[self.i] == "]":
                self.i += 1
                return items
            items.append(self.parse_value())
            self.skip()
            if self.s[self.i] == ",":
                self.i += 1
            elif self.s[self.i] == "]":
                self.i += 1
                return items
            else:
                raise ValueError(f"bad array sep at {self.i}")

    def parse_object(self):
        self.expect("{")
        obj = {}
        while True:
            self.skip()
            if self.s[self.i] == "}":
                self.i += 1
                return obj
            if self.s[self.i] in "'\"":
                key = self.parse_string()
            else:
                m = re.match(r"[A-Za-z_$][A-Za-z0-9_$]*|-?\d+", self.s[self.i:])
                assert m, f"bad key at {self.i}"
                key = m.group(0)
                self.i += len(key)
                if key.lstrip("-").isdigit():
                    key = int(key)
            self.expect(":")
            obj[key] = self.parse_value()
            self.skip()
            if self.s[self.i] == ",":
                self.i += 1
            elif self.s[self.i] == "}":
                self.i += 1
                return obj
            else:
                raise ValueError(f"bad object sep at {self.i}")


def extract_literal(text, marker):
    """Return the parsed JS literal that follows `marker` in text."""
    idx = text.index(marker)
    p = JsParser(text, idx + len(marker))
    p.skip()
    return p.parse_value()


def main():
    qjs = (REPO / "questions.js").read_text(encoding="utf-8")
    appjs = (REPO / "app.js").read_text(encoding="utf-8")

    extra = extract_literal(qjs, "window.EXTRA_QUESTIONS =")
    en_extra = extract_literal(qjs, "const EN_EXTRA_TRANSLATIONS =")
    base = extract_literal(appjs, "const BASE_QUESTIONS =")
    en_base = extract_literal(appjs, "const EN_BASE_TRANSLATIONS =")
    hifz = extract_literal(appjs, "const HIFZ_QUESTIONS =")

    bank = list(base) + list(extra)
    # merge EN translations (keys are ints in en maps)
    en_map = {}
    for k, v in en_base.items():
        en_map[int(k)] = v
    for k, v in en_extra.items():
        en_map[int(k)] = v
    for q in bank:
        en = en_map.get(q["id"])
        if en:
            q["en"] = en

    # --- validation ---
    report = {}
    ids = [q["id"] for q in bank]
    report["total"] = len(bank)
    report["base_count"] = len(base)
    report["extra_count"] = len(extra)
    report["duplicate_ids"] = sorted({i for i in ids if ids.count(i) > 1})
    report["missing_ids_in_range"] = [i for i in range(1, 1051) if i not in set(ids)]
    report["no_source"] = [q["id"] for q in bank if not q.get("source")]
    report["no_explanation"] = [q["id"] for q in bank if not q.get("explanation")]
    report["bad_correct"] = [
        q["id"] for q in bank
        if q.get("type") in ("mcq", "boolean", "complete")
        and not (isinstance(q.get("correct"), int) and 0 <= q["correct"] < len(q.get("options", [])))
    ]
    report["order_without_correctOrder"] = [
        q["id"] for q in bank if q.get("type") == "order" and not q.get("correctOrder")
    ]
    report["order_bad_correctOrder"] = [
        q["id"] for q in bank
        if q.get("type") == "order" and q.get("correctOrder")
        and sorted(q["correctOrder"]) != list(range(len(q.get("options", []))))
    ]
    report["empty_options"] = [q["id"] for q in bank if not q.get("options")]
    from collections import Counter
    report["by_category"] = dict(Counter(q.get("category") for q in bank))
    report["by_difficulty"] = dict(Counter(q.get("difficulty") for q in bank))
    report["by_type"] = dict(Counter(q.get("type") for q in bank))
    report["english_count"] = sum(1 for q in bank if q.get("en"))
    report["hifz_count"] = len(hifz)
    report["hifz_by_type"] = dict(Counter(q.get("hifzType") for q in hifz))
    report["hifz_duplicate_ids"] = sorted({i for i in [q["id"] for q in hifz] if [q["id"] for q in hifz].count(i) > 1})
    report["hifz_no_source"] = [q["id"] for q in hifz if not q.get("source")]
    report["bank_id_range"] = [min(ids), max(ids)]
    report["ramadan_ids_present"] = None  # Ramadan pack is inside the 1,030; no separate ids

    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "questions.json").write_text(
        json.dumps(bank, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    (OUT / "hifz_questions.json").write_text(
        json.dumps(hifz, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    (CYCLE / "tools").mkdir(exist_ok=True)
    (CYCLE / "tools" / "bank-report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")

    print(json.dumps(report, ensure_ascii=False, indent=2))
    print("WROTE", OUT / "questions.json")
    print("WROTE", OUT / "hifz_questions.json")


if __name__ == "__main__":
    main()
