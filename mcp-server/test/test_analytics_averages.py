"""Unit tests for analytics.averages. Run: python3 -m unittest test.test_analytics_averages"""

from __future__ import annotations

import os
import sys
import unittest
from datetime import date

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..")))

from analytics import averages  # noqa: E402

Q1 = (date(2026, 1, 1), date(2026, 3, 31))


def tx(amt, d, tag="Food", parent=None, t="EXPENSE", inv=False):
    return {"amount": amt, "transactionDate": d, "type": t,
            "tag": {"name": tag, "parentName": parent}, "_investment": inv}


# Q1 2026 fixture. Hand-computed per month:
#   income   Jan 1000, Feb 0 (investment income excluded), Mar 1000
#   expense  Jan 400,  Feb 0 (ETF excluded),              Mar 200
#   invested Jan 0,    Feb 400 - 50 = 350,                Mar 0
TXS = [
    tx(1000, "2026-01-05", "Salary", t="INCOME"),
    tx(1000, "2026-03-05", "Salary", t="INCOME"),
    tx(300, "2026-01-10", "Food"),
    tx(100, "2026-01-20", "Rent", parent="Home"),
    tx(200, "2026-03-02", "Food"),
    tx(400, "2026-02-15", "ETF", inv=True),
    tx(50, "2026-02-20", "ETF", t="INCOME", inv=True),
    tx(999, "2025-12-31", "Food"),  # outside the window
]


class MonthlyAveragesTest(unittest.TestCase):
    def test_empty_months_count_as_zero_and_investments_are_excluded(self):
        out = averages.monthly_averages(TXS, *Q1)
        self.assertEqual(out["months"], ["2026-01", "2026-02", "2026-03"])
        self.assertEqual(out["series"], [
            {"month": "2026-01", "income": 1000.0, "expense": 400.0, "net": 600.0, "investedNet": 0.0},
            {"month": "2026-02", "income": 0.0, "expense": 0.0, "net": 0.0, "investedNet": 350.0},
            {"month": "2026-03", "income": 1000.0, "expense": 200.0, "net": 800.0, "investedNet": 0.0},
        ])

    def test_stats_over_all_months(self):
        out = averages.monthly_averages(TXS, *Q1)
        self.assertEqual(out["income"]["mean"], 666.67)  # 2000 / 3
        self.assertEqual(out["income"]["stdev"], 471.4)  # sqrt(2/9) * 1000
        self.assertEqual(out["income"]["count"], 3)
        self.assertEqual(out["expense"]["mean"], 200.0)  # 600 / 3
        self.assertEqual(out["expense"]["stdev"], 163.3)  # sqrt(80000 / 3)
        self.assertEqual(out["net"]["median"], 600.0)
        self.assertEqual(out["net"]["max"], 800.0)
        self.assertEqual(out["investedNet"], {"mean": 116.67, "median": 0.0, "min": 0.0,
                                              "max": 350.0, "stdev": 164.99, "count": 3})  # sqrt(350^2 * 2 / 9)


class TagStatsTest(unittest.TestCase):
    def test_single_tag(self):
        out = averages.tag_stats(TXS, {"Food"}, *Q1)
        self.assertEqual(out["tags"], ["Food"])
        self.assertEqual(out["total"], 500.0)
        self.assertEqual(out["transactionCount"], 2)
        self.assertEqual(out["avgPerTransaction"], 250.0)
        self.assertEqual(out["shareOfTypeTotalPct"], 83.33)  # 500 of 600 non-investment expenses
        self.assertEqual(out["series"], [
            {"month": "2026-01", "amount": 300.0},
            {"month": "2026-02", "amount": 0.0},
            {"month": "2026-03", "amount": 200.0},
        ])
        self.assertEqual(out["monthly"]["mean"], 166.67)
        self.assertEqual(out["monthly"]["count"], 3)

    def test_expanded_tag_set_matches_case_insensitively(self):
        out = averages.tag_stats(TXS, {"food", "rent"}, *Q1)
        self.assertEqual(out["tags"], ["food", "rent"])
        self.assertEqual(out["total"], 600.0)
        self.assertEqual(out["transactionCount"], 3)
        self.assertEqual(out["shareOfTypeTotalPct"], 100.0)

    def test_absent_tag_has_zero_and_no_average(self):
        out = averages.tag_stats(TXS, {"Travel"}, *Q1)
        self.assertEqual((out["total"], out["transactionCount"]), (0.0, 0))
        self.assertIsNone(out["avgPerTransaction"])
        self.assertEqual(out["shareOfTypeTotalPct"], 0.0)

    def test_zero_denominator_gives_none_share(self):
        out = averages.tag_stats(TXS, {"Food"}, date(2027, 1, 1), date(2027, 1, 31))
        self.assertIsNone(out["shareOfTypeTotalPct"])
        self.assertEqual(out["total"], 0.0)


class TagAveragesTableTest(unittest.TestCase):
    def test_rows_sorted_by_total_with_trend_over_recent_months(self):
        # recent_months=2 -> Feb and Mar.
        rows = averages.tag_averages_table(TXS, *Q1, recent_months=2)
        self.assertEqual([r["tag"] for r in rows], ["Food", "Rent"])  # no ETF: investments excluded
        food, rent = rows
        self.assertEqual(food["parentName"], None)
        self.assertEqual(food["total"], 500.0)
        self.assertEqual(food["monthlyAvg"], 166.67)  # 500 / 3
        self.assertEqual(food["recentAvg"], 100.0)  # (0 + 200) / 2
        self.assertEqual(food["trendPct"], -40.0)  # 100 / 166.67 - 1
        self.assertEqual(food["months"], {"2026-01": 300.0, "2026-02": 0.0, "2026-03": 200.0})
        self.assertEqual(rent["parentName"], "Home")
        self.assertEqual(rent["monthlyAvg"], 33.33)
        self.assertEqual(rent["recentAvg"], 0.0)
        self.assertEqual(rent["trendPct"], -100.0)

    def test_income_type_selectable(self):
        rows = averages.tag_averages_table(TXS, *Q1, tx_type="INCOME")
        self.assertEqual([(r["tag"], r["total"]) for r in rows], [("Salary", 2000.0)])


class SavingsRateTest(unittest.TestCase):
    def test_monthly_rates_and_liquidity(self):
        out = averages.savings_rate(TXS, *Q1)
        jan, feb, mar = out["series"]
        self.assertEqual((jan["kept"], jan["savingsRatePct"], jan["liquidityLeft"]), (600.0, 60.0, 600.0))
        self.assertEqual(jan["investRatePct"], 0.0)
        # Feb has no income, so the rates are undefined, but liquidity still moves.
        self.assertIsNone(feb["savingsRatePct"])
        self.assertIsNone(feb["investRatePct"])
        self.assertEqual((feb["investedNet"], feb["liquidityLeft"]), (350.0, -350.0))
        self.assertEqual((mar["savingsRatePct"], mar["liquidityLeft"]), (80.0, 800.0))

    def test_summary(self):
        summary = averages.savings_rate(TXS, *Q1)["summary"]
        # Monthly rates 60 and 80 (Feb skipped as None).
        self.assertEqual(summary["savingsRatePct"]["mean"], 70.0)
        self.assertEqual(summary["savingsRatePct"]["count"], 2)
        self.assertEqual(summary["overallSavingsRatePct"], 70.0)  # kept 1400 / income 2000
        self.assertEqual(summary["overallInvestRatePct"], 17.5)  # invested 350 / income 2000

    def test_no_income_gives_none_overall(self):
        out = averages.savings_rate([], date(2026, 1, 1), date(2026, 1, 31))
        self.assertIsNone(out["summary"]["overallSavingsRatePct"])
        self.assertIsNone(out["summary"]["overallInvestRatePct"])
        self.assertEqual(out["summary"]["savingsRatePct"]["count"], 0)


class ComparePeriodsTest(unittest.TestCase):
    TXS = [
        tx(300, "2026-01-10", "Food"),
        tx(100, "2026-01-20", "Rent"),
        tx(150, "2026-02-03", "Food"),
        tx(500, "2026-02-14", "Travel"),
        tx(400, "2026-02-15", "ETF", inv=True),  # excluded
        tx(1000, "2026-02-01", "Salary", t="INCOME"),  # wrong type
    ]

    def test_totals_and_sorted_deltas(self):
        out = averages.compare_periods(self.TXS, date(2026, 1, 1), date(2026, 1, 31),
                                       date(2026, 2, 1), date(2026, 2, 28))
        self.assertEqual(out["periodA"], {"from": "2026-01-01", "until": "2026-01-31", "total": 400.0})
        self.assertEqual(out["periodB"], {"from": "2026-02-01", "until": "2026-02-28", "total": 650.0})
        self.assertEqual(out["byTag"], [
            {"tag": "Travel", "a": 0.0, "b": 500.0, "delta": 500.0, "deltaPct": None},
            {"tag": "Food", "a": 300.0, "b": 150.0, "delta": -150.0, "deltaPct": -50.0},
            {"tag": "Rent", "a": 100.0, "b": 0.0, "delta": -100.0, "deltaPct": -100.0},
        ])


class ShapeTest(unittest.TestCase):
    def test_empty_input_is_all_zero_months(self):
        out = averages.monthly_averages([], date(2026, 1, 15), date(2026, 2, 3))
        self.assertEqual(out["months"], ["2026-01", "2026-02"])
        self.assertEqual(out["expense"]["count"], 2)
        self.assertEqual(out["expense"]["mean"], 0.0)


if __name__ == "__main__":
    unittest.main()
