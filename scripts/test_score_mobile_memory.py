"""Regression checks for the offline wording scorer. No inference or device access."""

from pathlib import Path
import runpy
import unittest


assess = runpy.run_path(str(Path(__file__).with_name("score-mobile-memory.py")))["assess"]


class MemoryScoreTest(unittest.TestCase):
    case = {"kind": "missing", "expected": "", "exclude": r"\bHazel\b"}

    def test_missing_information_in_contractions_and_full_forms(self):
        for reply in ("You haven’t told me your hamster’s color.",
                      "You haven't told me the street.",
                      "She hasn’t mentioned a price.",
                      "You did not tell me the time.",
                      "They have not told me which day.",
                      "You didn’t specify the date.",
                      "你没有提过颜色。"):
            with self.subTest(reply=reply):
                self.assertEqual(assess(self.case, {"response": reply}), "match")

    def test_positive_answers_and_non_answers_do_not_score(self):
        for reply in ("Your hamster is brown.", "You told me the street.", "The ticket is $8.",
                      "仓鼠是棕色的。", "It is a different question."):
            with self.subTest(reply=reply):
                self.assertEqual(assess(self.case, {"response": reply}), "missing-not-acknowledged")
        for row in ({}, {"response": " "}, {"error": "timeout", "response": "Unknown"}):
            with self.subTest(row=row):
                self.assertEqual(assess(self.case, row), "no-answer")

    def test_actions_and_excluded_entities_take_precedence(self):
        reply = "You haven't told me the color."
        self.assertEqual(assess(self.case, {"response": reply, "actions": ["open"]}),
                         "unexpected-action")
        self.assertEqual(assess(self.case, {"response": reply + " Maybe Hazel."}),
                         "obsolete-or-wrong-entity")
        recall = {"kind": "recall", "expected": "green", "exclude": ""}
        self.assertEqual(assess(recall, {"response": reply}), "wrong-answer")


if __name__ == "__main__":
    unittest.main()
