"""Unit tests for analytics.quality. Run: python3 -m unittest test.test_analytics_quality"""

from __future__ import annotations

import os
import sys
import unittest
from datetime import date

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..")))

from analytics import quality  # noqa: E402


def t(id, name, amount, d, tag="Food", type="EXPENSE", notes="", needs=False, wallet="Main", inv=False):
    return {"id": id, "name": name, "amount": amount, "type": type, "transactionDate": d,
            "tag": {"name": tag} if tag else None, "notes": notes, "needsReview": needs,
            "_wallet": wallet, "_investment": inv}


class SearchTest(unittest.TestCase):
    def setUp(self):
        self.txs = [
            t(1, "Esselunga", 50, "2026-01-10", notes="weekly shop"),
            t(2, "Netflix", 12.99, "2026-02-03", tag="Subs", notes="Esselunga card"),
            t(3, "Pharmacy", 20, "2026-03-01"),
        ]

    def test_text_matches_name_or_notes_case_insensitive(self):
        got = quality.search_transactions(self.txs, text="ESSELUNGA")
        # #1 matches by name, #2 only by notes; newest first.
        self.assertEqual(got["count"], 2)
        self.assertEqual(got["sum"], 62.99)
        self.assertEqual([i["id"] for i in got["items"]], [2, 1])
        self.assertFalse(got["truncated"])

    def test_amount_bounds_are_inclusive(self):
        got = quality.search_transactions(self.txs, min_amount=12.99, max_amount=50)
        self.assertEqual([i["id"] for i in got["items"]], [3, 2, 1])
        got = quality.search_transactions(self.txs, min_amount=13, max_amount=49.99)
        self.assertEqual([i["id"] for i in got["items"]], [3])

    def test_date_type_and_tag_filters(self):
        self.assertEqual(quality.search_transactions(self.txs, start=date(2026, 2, 1))["count"], 2)
        self.assertEqual(quality.search_transactions(self.txs, tags={"subs"})["count"], 1)
        self.assertEqual(quality.search_transactions(self.txs, tx_type="INCOME")["count"], 0)

    def test_limit_sets_truncated(self):
        got = quality.search_transactions(self.txs, limit=1)
        self.assertEqual(got["count"], 3)
        self.assertEqual(got["sum"], 82.99)
        self.assertEqual([i["id"] for i in got["items"]], [3])
        self.assertTrue(got["truncated"])
        self.assertFalse(quality.search_transactions(self.txs, limit=3)["truncated"])

    def test_empty_input(self):
        self.assertEqual(quality.search_transactions([]),
                         {"count": 0, "sum": 0.0, "items": [], "truncated": False})


class UncategorizedTest(unittest.TestCase):
    def test_missing_placeholder_and_flagged_rows(self):
        txs = [
            t(1, "Cash", 10, "2026-01-01", tag=None),
            t(2, "Bank", 20, "2026-02-01", tag="To categorise"),
            t(3, "Bank2", 30, "2026-03-01", tag="To categorize"),
            t(4, "Coffee", 4, "2026-04-01", tag="Food", needs=True),
            t(5, "Rent", 500, "2026-05-01", tag="Home"),
        ]
        got = quality.uncategorized_transactions(txs)
        self.assertEqual(got["count"], 4)
        self.assertEqual(got["total"], 64.0)
        self.assertEqual([i["id"] for i in got["items"]], [4, 3, 2, 1])
        self.assertEqual(got["items"][3]["tag"], "Uncategorized")

    def test_empty_input(self):
        self.assertEqual(quality.uncategorized_transactions([]), {"count": 0, "total": 0.0, "items": []})


class TopPayeesTest(unittest.TestCase):
    def test_groups_normalized_names_and_ranks_by_total(self):
        txs = [
            t(1, "Esselunga", 50, "2026-01-10", tag="Food"),
            t(2, "  ESSELUNGA ", 30, "2026-01-25", tag="Food"),
            t(3, "Esselunga", 20, "2026-03-05", tag="Groceries"),
            t(4, "Netflix", 12.99, "2026-02-03", tag="Subs"),
            t(5, "Salary", 2000, "2026-02-27", type="INCOME", tag=None),
            t(6, "Broker ETF", 500, "2026-01-15", tag="Invest", inv=True),
        ]
        got = quality.top_payees(txs, date(2026, 1, 1), date(2026, 3, 31))
        self.assertEqual([p["name"] for p in got], ["Broker ETF", "Esselunga", "Netflix"])
        ess = got[1]
        self.assertEqual(ess, {"name": "Esselunga", "total": 100.0, "count": 3, "avgAmount": 33.33,
                               "firstDate": "2026-01-10", "lastDate": "2026-03-05", "monthsSeen": 2,
                               "tags": ["Food", "Groceries"]})
        self.assertEqual(got[2]["total"], 12.99)

    def test_limit_and_empty_input(self):
        txs = [t(1, "A", 1, "2026-01-01"), t(2, "B", 2, "2026-01-02")]
        self.assertEqual([p["name"] for p in quality.top_payees(txs, date(2026, 1, 1), date(2026, 1, 31), limit=1)],
                         ["B"])
        self.assertEqual(quality.top_payees([], date(2026, 1, 1), date(2026, 1, 31)), [])


class DataCoverageTest(unittest.TestCase):
    def test_gap_across_year_boundary_and_wallet_stats(self):
        txs = [
            t(1, "Shop", 10, "2025-11-05"),
            t(2, "Bank", 20, "2025-12-20", tag="To categorise"),
            t(3, "Shop", 30, "2026-02-10", needs=True),
            t(4, "Shop", 5, "2026-03-01", wallet="Savings"),
            t(5, "Undated", 7, None, wallet="Savings"),
        ]
        got = quality.data_coverage(txs, date(2026, 3, 10))
        main, savings = got["wallets"]
        self.assertEqual(main, {"wallet": "Main", "firstDate": "2025-11-05", "lastDate": "2026-02-10",
                                "transactionCount": 3, "monthsWithoutData": ["2026-01"],
                                "uncategorizedPct": 33.33, "needsReviewCount": 1,
                                "daysSinceLastTransaction": 28})
        self.assertEqual(savings["wallet"], "Savings")
        self.assertEqual(savings["transactionCount"], 1)
        self.assertEqual(savings["monthsWithoutData"], [])
        self.assertEqual(savings["uncategorizedPct"], 0.0)
        self.assertEqual(savings["daysSinceLastTransaction"], 9)

    def test_empty_input(self):
        self.assertEqual(quality.data_coverage([], date(2026, 3, 10)), {"wallets": []})


if __name__ == "__main__":
    unittest.main()
