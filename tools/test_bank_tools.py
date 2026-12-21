#!/usr/bin/env python3
"""Regression tests for the four Konan bank-tool defects (2026-12-21):
en-block validation mirroring BankLoader, bool rejected as int, atomic
bank+BANK_VERSION save, and bank_audit reporting instead of crashing.

Run: python3 -m unittest tools.test_bank_tools  (or this file directly)
"""
import copy
import io
import json
import os
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import bank_audit
import banklib
from banklib import validate_question


def valid_question(**overrides):
    q = {
        "id": 999001,
        "category": "القرآن",
        "difficulty": "سهل",
        "type": "mcq",
        "question": "سؤال اختباري فريد؟",
        "options": ["أ", "ب", "ج", "د"],
        "correct": 0,
        "source": "سورة الفاتحة، الآية 1",
        "explanation": "شرح",
    }
    q.update(overrides)
    return q


class EnBlockTest(unittest.TestCase):
    def problems(self, en):
        return validate_question(valid_question(en=en), set(), set())

    def test_valid_en_passes(self):
        self.assertEqual([], self.problems(
            {"question": "Q?", "options": ["a", "b", "c", "d"]}))

    def test_blank_en_option_rejected(self):
        self.assertIn("blank en option", self.problems(
            {"question": "Q?", "options": ["a", " ", "c", "d"]}))

    def test_duplicate_en_options_rejected(self):
        self.assertIn("duplicate en option texts", self.problems(
            {"question": "Q?", "options": ["a", "A", "c", "d"]}))

    def test_en_options_not_a_list_of_strings_rejected(self):
        for bad in ("abcd", ["a", 2, "c", "d"], None, 4):
            with self.subTest(bad=bad):
                self.assertIn("en options must be a list of strings",
                              self.problems({"question": "Q?", "options": bad}))

    def test_en_question_wrong_type_reported_not_raised(self):
        self.assertIn("en block without a question",
                      self.problems({"question": 5, "options": ["a", "b", "c", "d"]}))


class BoolIsNotIntTest(unittest.TestCase):
    def test_bool_id_rejected(self):
        self.assertIn("id must be a positive integer",
                      validate_question(valid_question(id=True), set(), set()))

    def test_bool_correct_rejected(self):
        self.assertIn("correct index missing or out of range",
                      validate_question(valid_question(correct=True), set(), set()))

    def test_bool_in_correct_order_rejected(self):
        q = valid_question(type="order", options=["أ", "ب", "ج"],
                           correctOrder=[True, 0, 2])
        q.pop("correct")
        self.assertIn("correctOrder must be a permutation of option indices",
                      validate_question(q, set(), set()))


class AtomicSaveTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        root = Path(self.dir.name)
        self.questions = root / "questions.json"
        self.loader = root / "BankLoader.kt"
        self.questions.write_text('[{"id":1}]', encoding="utf-8")
        self.loader.write_text("const val BANK_VERSION = 2\n", encoding="utf-8")
        patcher = mock.patch.multiple(
            banklib, QUESTIONS=self.questions, BANK_LOADER=self.loader)
        patcher.start()
        self.addCleanup(patcher.stop)
        self.addCleanup(self.dir.cleanup)

    def test_save_and_bump_together_no_temp_leftovers(self):
        version = banklib.save_questions_and_bump([{"id": 1}, {"id": 2}])
        self.assertEqual(3, version)
        self.assertIn("BANK_VERSION = 3", self.loader.read_text(encoding="utf-8"))
        self.assertEqual([{"id": 1}, {"id": 2}],
                         json.loads(self.questions.read_text(encoding="utf-8")))
        self.assertEqual({"questions.json", "BankLoader.kt"},
                         {p.name for p in Path(self.dir.name).iterdir()})

    def test_questions_replace_failure_rolls_version_back(self):
        real_replace = os.replace
        state = {"failed": False}

        def flaky_replace(src, dst):
            if Path(dst) == self.questions and not state["failed"]:
                state["failed"] = True
                raise OSError("simulated crash window")
            return real_replace(src, dst)

        with mock.patch.object(banklib.os, "replace", flaky_replace):
            with self.assertRaises(OSError):
                banklib.save_questions_and_bump([{"id": 1}, {"id": 2}])
        # Never a new bank with an old version, and no half state either:
        # the version bump was rolled back and the old bank is intact.
        self.assertIn("BANK_VERSION = 2", self.loader.read_text(encoding="utf-8"))
        self.assertEqual([{"id": 1}],
                         json.loads(self.questions.read_text(encoding="utf-8")))
        self.assertEqual({"questions.json", "BankLoader.kt"},
                         {p.name for p in Path(self.dir.name).iterdir()})


class AuditDefensiveTest(unittest.TestCase):
    def test_missing_fields_reported_exit_1_not_keyerror(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            questions = root / "questions.json"
            hifz = root / "hifz_questions.json"
            # One entry missing almost every field, one not even an object.
            questions.write_text(json.dumps([{"id": 7}, "junk", {}]),
                                 encoding="utf-8")
            hifz.write_text("[]", encoding="utf-8")
            out = io.StringIO()
            with mock.patch.multiple(bank_audit, QUESTIONS=questions, HIFZ=hifz):
                with redirect_stdout(out):
                    code = bank_audit.main()
            self.assertEqual(1, code)
            self.assertIn("PROBLEMS:", out.getvalue())
            self.assertIn("id 7:", out.getvalue())


class BankAddEntrypointTest(unittest.TestCase):
    def test_dry_run_actually_runs(self):
        # bank_add.py shipped without a __main__ guard: running it did
        # nothing and exited 0. The dry run must print its verdict.
        import subprocess
        with tempfile.TemporaryDirectory() as tmp:
            incoming = Path(tmp) / "new.json"
            q = valid_question()
            q.pop("id")
            q["question"] = "سؤال مدخل فريد لا يشبه شيئا في البنك إطلاقا؟"
            incoming.write_text(json.dumps([q], ensure_ascii=False),
                                encoding="utf-8")
            result = subprocess.run(
                [sys.executable, str(Path(__file__).parent / "bank_add.py"),
                 "--dry-run", str(incoming)],
                capture_output=True, text=True)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertIn("dry run", result.stdout)


if __name__ == "__main__":
    unittest.main()
