"""Unit tests for analytics.core. Run: python3 -m unittest test.test_analytics_core"""

from __future__ import annotations

import os
import sys
import unittest
from datetime import date

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..")))

from analytics import core  # noqa: E402

TAGS = [
    {"name": "Home", "parentName": None},
    {"name": "Rent", "parentName": "Home"},
    {"name": "Bills", "parentName": "Home"},
    {"name": "Power", "parentName": "Bills"},
    {"name": "Food", "parentName": None},
]


def tx(amount, d, tag="Food", t="EXPENSE", inv=False):
    return {"amount": amount, "transactionDate": d, "type": t, "tag": {"name": tag}, "_investment": inv}


class CoreTest(unittest.TestCase):
    def test_subtree_includes_all_descendants_case_insensitive(self):
        self.assertEqual(core.subtree(TAGS, ["home"]), {"Home", "Rent", "Bills", "Power"})
        self.assertEqual(core.subtree(TAGS, ["Ghost"]), {"Ghost"})

    def test_month_keys_include_empty_months_and_cross_year(self):
        self.assertEqual(core.month_keys(date(2025, 11, 15), date(2026, 2, 1)),
                         ["2025-11", "2025-12", "2026-01", "2026-02"])

    def test_resolve_range_drops_partial_month_and_survives_feb_29(self):
        start, end, dropped = core.resolve_range(None, None, today=date(2028, 2, 29))
        self.assertEqual((start, end, dropped), (date(2027, 2, 1), date(2028, 1, 31), True))
        start, end, dropped = core.resolve_range(None, None, today=date(2028, 2, 29), exclude_partial_period=False)
        self.assertEqual((start, end, dropped), (date(2027, 3, 1), date(2028, 2, 29), False))

    def test_resolve_range_keeps_explicit_past_end(self):
        _, end, dropped = core.resolve_range("2025-01-01", "2025-06-30", today=date(2026, 3, 5))
        self.assertEqual((end, dropped), (date(2025, 6, 30), False))

    def test_monthly_totals_have_zero_months(self):
        txs = [tx(10, "2026-01-05"), tx(5, "2026-01-20"), tx(7, "2026-03-01")]
        totals = core.monthly_totals(txs, ["2026-01", "2026-02", "2026-03"])
        self.assertEqual(totals, {"2026-01": 15.0, "2026-02": 0.0, "2026-03": 7.0})
        self.assertEqual(core.stats(list(totals.values()))["mean"], 7.33)

    def test_filter_txs(self):
        txs = [tx(1, "2026-01-01", "Rent"), tx(2, "2026-01-02", "ETF", inv=True), tx(3, "2025-12-31", "Rent")]
        got = core.filter_txs(txs, start=date(2026, 1, 1), tags={"rent", "etf"}, exclude_investments=True)
        self.assertEqual([t["amount"] for t in got], [1])

    def test_stats_empty_and_values(self):
        self.assertEqual(core.stats([])["count"], 0)
        s = core.stats([1, 2, 3, 10])
        self.assertEqual((s["mean"], s["median"], s["min"], s["max"]), (4.0, 2.5, 1, 10))


if __name__ == "__main__":
    unittest.main()
