"""Unit tests for analytics.cashflow. Run: python3 -m unittest test.test_analytics_cashflow"""

from __future__ import annotations

import os
import sys
import unittest
from datetime import date

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..")))

from analytics import cashflow  # noqa: E402


def tx(amount, d, tag="Food", name="shop", t="EXPENSE", inv=False, sub=None):
    return {"name": name, "amount": amount, "transactionDate": d, "type": t,
            "tag": {"name": tag}, "subscriptionId": sub, "_investment": inv}


def sub(name, amount, next_date, freq="MONTHLY", status="ACTIVE", t="EXPENSE", duration="FOREVER", **extra):
    base = {"name": name, "amount": amount, "type": t, "tag": "Home", "status": status,
            "nextExecutionDate": next_date, "frequencyType": freq, "frequencyInterval": 1,
            "duration": duration, "durationTimes": None, "executedTimes": None, "durationUntil": None}
    base.update(extra)
    return base


class FixedVsVariableTest(unittest.TestCase):
    TXS = [
        tx(10, "2026-01-05", "Subscriptions", "Netflix", sub="s1"),
        tx(10, "2026-02-05", "Subscriptions", "Netflix", sub="s1"),
        tx(10, "2026-03-05", "Subscriptions", "Netflix", sub="s1"),
        tx(500, "2026-01-01", "Rent", "Rent"),
        tx(200, "2026-01-10", "Food", "Groceries"),
        tx(150, "2026-02-10", "Food", "Groceries"),
        tx(50, "2026-03-02", "Food", "Groceries"),
        tx(300, "2026-01-03", "ETF", "ETF buy", inv=True),       # investment: excluded
        tx(1000, "2026-01-25", "Work", "Salary", t="INCOME"),    # income: excluded
        tx(500, "2025-12-31", "Rent", "Rent"),                   # before window: excluded
    ]
    START, END = date(2026, 1, 1), date(2026, 3, 31)

    def test_fixed_by_subscription_and_by_tag(self):
        got = cashflow.fixed_vs_variable(self.TXS, self.START, self.END, fixed_tags={"RENT"})
        # Fixed per month: Jan 10+500=510, Feb 10, Mar 10. Variable: Jan 200, Feb 150, Mar 50.
        self.assertEqual(got["fixed"]["mean"], 176.67)
        self.assertEqual((got["fixed"]["median"], got["fixed"]["min"], got["fixed"]["max"]), (10, 10, 510))
        self.assertEqual(got["variable"]["mean"], 133.33)
        self.assertEqual((got["variable"]["median"], got["variable"]["min"], got["variable"]["max"]), (150, 50, 200))
        # 530 fixed out of 930 expense total.
        self.assertEqual(got["fixedShareOfExpensePct"], 56.99)
        self.assertEqual(got["topFixed"], [
            {"name": "Rent", "monthlyAvg": 166.67},
            {"name": "Netflix", "monthlyAvg": 10.0},
        ])

    def test_without_fixed_tags_only_subscriptions_are_fixed(self):
        got = cashflow.fixed_vs_variable(self.TXS, self.START, self.END)
        # Rent is now variable: Jan variable 700, Feb 150, Mar 50 -> 900 total; fixed 30 -> 30/930.
        self.assertEqual(got["fixed"]["mean"], 10.0)
        self.assertEqual(got["variable"]["mean"], 300.0)
        self.assertEqual(got["fixedShareOfExpensePct"], 3.23)

    def test_no_expenses_gives_null_share(self):
        got = cashflow.fixed_vs_variable([], self.START, self.END)
        self.assertIsNone(got["fixedShareOfExpensePct"])
        self.assertEqual(got["topFixed"], [])


class IrregularExpensesTest(unittest.TestCase):
    # Window Jan-Jun 2026 = 6 months.
    START, END = date(2026, 1, 1), date(2026, 6, 30)
    TXS = [
        tx(300, "2026-01-15", "Car", "Car insurance"),
        tx(300, "2026-04-15", "Car", "  Car   Insurance "),   # same group after normalisation
        tx(120, "2026-06-10", "Car", "Car tax"),
        tx(40, "2026-02-14", "Misc", "Gift"),
        tx(250, "2026-01-20", "Pets", "Vet"),
        tx(250, "2026-02-20", "Pets", "Vet"),
        tx(250, "2026-03-20", "Pets", "Vet"),
        tx(250, "2026-04-20", "Pets", "Vet"),
        tx(250, "2026-05-20", "Pets", "Vet"),
        tx(250, "2026-06-20", "Pets", "Vet"),
        *[tx(100, f"2026-{m:02d}-05", "Food", "Groceries") for m in range(1, 7)],
        tx(50, "2026-01-02", "Health", "Gym", sub="sub1"),       # subscription: excluded
        tx(200, "2026-03-03", "Invest", "ETF", inv=True),        # investment: excluded
    ]

    def test_sporadic_tags_without_threshold(self):
        got = cashflow.irregular_expenses(self.TXS, self.START, self.END)
        self.assertEqual(got["months"], 6)
        # Car is in 3 of 6 months (exactly half, so sporadic); Misc in 1; Pets and Food in all 6.
        self.assertEqual(got["groups"], [
            {"tag": "Car", "name": "car insurance", "occurrences": ["2026-01-15", "2026-04-15"],
             "total": 600.0, "avgAmount": 300.0, "annualizedCost": 1200.0, "monthlyAccrual": 100.0},
            {"tag": "Car", "name": "car tax", "occurrences": ["2026-06-10"],
             "total": 120.0, "avgAmount": 120.0, "annualizedCost": 240.0, "monthlyAccrual": 20.0},
            {"tag": "Misc", "name": "gift", "occurrences": ["2026-02-14"],
             "total": 40.0, "avgAmount": 40.0, "annualizedCost": 80.0, "monthlyAccrual": 6.67},
        ])
        self.assertEqual(got["totalMonthlyAccrual"], 126.67)  # 760 / 6

    def test_threshold_adds_big_items_from_any_tag(self):
        got = cashflow.irregular_expenses(self.TXS, self.START, self.END, threshold=150)
        # Vet (250 a month, not sporadic) is kept; Groceries (100) is not; sporadic Car tax (120) stays.
        self.assertEqual([(g["tag"], g["name"], g["total"]) for g in got["groups"]], [
            ("Pets", "vet", 1500.0),
            ("Car", "car insurance", 600.0),
            ("Car", "car tax", 120.0),
            ("Misc", "gift", 40.0),
        ])
        self.assertEqual(got["groups"][0]["monthlyAccrual"], 250.0)
        self.assertEqual(got["totalMonthlyAccrual"], 376.67)  # 2260 / 6

    def test_empty_window(self):
        got = cashflow.irregular_expenses([], self.START, self.END)
        self.assertEqual((got["groups"], got["totalMonthlyAccrual"]), ([], 0.0))


class CashflowProjectionTest(unittest.TestCase):
    def test_monthly_day_31_clamped_to_month_end(self):
        subs = [
            sub("Rent", 500, "2026-01-31"),
            sub("Salary", 1000, "2026-01-20", t="INCOME"),
        ]
        got = cashflow.cashflow_projection(subs, date(2026, 1, 15), months=3, extra_monthly_expense=100)
        rent_dates = [o["date"] for o in got["occurrences"] if o["name"] == "Rent"]
        self.assertEqual(rent_dates, ["2026-01-31", "2026-02-28", "2026-03-31"])  # Apr 1 is past the horizon
        self.assertEqual(got["byMonth"], [
            {"month": "2026-01", "income": 1000.0, "expense": 500.0, "expectedIrregular": 100.0, "net": 400.0},
            {"month": "2026-02", "income": 1000.0, "expense": 500.0, "expectedIrregular": 100.0, "net": 400.0},
            {"month": "2026-03", "income": 1000.0, "expense": 500.0, "expectedIrregular": 100.0, "net": 400.0},
        ])

    def test_monthly_day_31_clamped_in_leap_year(self):
        got = cashflow.cashflow_projection([sub("Rent", 500, "2028-01-31")], date(2028, 1, 1), months=2)
        self.assertEqual([o["date"] for o in got["occurrences"]], ["2028-01-31", "2028-02-29"])

    def test_skips_occurrences_before_today(self):
        got = cashflow.cashflow_projection([sub("Netflix", 10, "2025-12-10")], date(2026, 1, 1), months=2)
        self.assertEqual([o["date"] for o in got["occurrences"]], ["2026-01-10", "2026-02-10"])

    def test_times_limit_uses_remaining_runs(self):
        weekly = sub("Course", 20, "2026-01-05", freq="WEEKLY", duration="TIMES", durationTimes=5, executedTimes=2)
        got = cashflow.cashflow_projection([weekly], date(2026, 1, 1), months=6)
        # 5 - 2 = 3 runs left, from Jan 5 on.
        self.assertEqual([o["date"] for o in got["occurrences"]], ["2026-01-05", "2026-01-12", "2026-01-19"])

    def test_until_limit_is_inclusive(self):
        weekly = sub("Course", 20, "2026-01-05", freq="WEEKLY", duration="UNTIL", durationUntil="2026-01-19")
        got = cashflow.cashflow_projection([weekly], date(2026, 1, 1), months=6)
        self.assertEqual([o["date"] for o in got["occurrences"]], ["2026-01-05", "2026-01-12", "2026-01-19"])

    def test_non_active_subscriptions_are_skipped(self):
        subs = [sub("Paused", 10, "2026-01-10", status="PAUSED"),
                sub("Done", 10, "2026-01-10", status="COMPLETED")]
        got = cashflow.cashflow_projection(subs, date(2026, 1, 1), months=2)
        self.assertEqual(got["occurrences"], [])
        self.assertEqual(got["byMonth"][0]["net"], 0.0)


class InvestmentSummaryTest(unittest.TestCase):
    TXS = [
        tx(200, "2026-01-05", "ETF", "ETF buy", inv=True),
        tx(200, "2026-03-05", "ETF", "ETF buy", inv=True),
        tx(100, "2026-03-10", "Crypto", "BTC buy", inv=True),
        tx(50, "2026-04-02", "ETF", "ETF sale", t="INCOME", inv=True),
        tx(999, "2026-02-03", "Food", "Shop"),                    # not an investment
    ]

    def test_summary_series_and_missed_months(self):
        got = cashflow.investment_summary(self.TXS, date(2026, 1, 1), date(2026, 4, 30))
        self.assertEqual(got["byTag"], [
            {"tag": "ETF", "bought": 400.0, "cashedOut": 50.0, "net": 350.0},
            {"tag": "Crypto", "bought": 100.0, "cashedOut": 0.0, "net": 100.0},
        ])
        self.assertEqual(got["series"], [
            {"month": "2026-01", "bought": 200.0, "cashedOut": 0.0, "net": 200.0},
            {"month": "2026-02", "bought": 0.0, "cashedOut": 0.0, "net": 0.0},
            {"month": "2026-03", "bought": 300.0, "cashedOut": 0.0, "net": 300.0},
            {"month": "2026-04", "bought": 0.0, "cashedOut": 50.0, "net": -50.0},
        ])
        s = got["summary"]
        self.assertEqual((s["bought"], s["cashedOut"], s["net"]), (500.0, 50.0, 450.0))
        self.assertEqual(s["monthsWithContribution"], 2)
        self.assertEqual(s["missedMonths"], ["2026-02", "2026-04"])
        self.assertEqual(s["avgContribution"], 250.0)   # (200 + 300) / 2
        self.assertEqual(s["monthlyBought"]["mean"], 125.0)  # (200 + 0 + 300 + 0) / 4
        self.assertEqual(s["monthlyBought"]["median"], 100.0)

    def test_no_contributions(self):
        got = cashflow.investment_summary([], date(2026, 1, 1), date(2026, 2, 28))
        self.assertEqual(got["summary"]["avgContribution"], 0.0)
        self.assertEqual(got["summary"]["missedMonths"], ["2026-01", "2026-02"])


if __name__ == "__main__":
    unittest.main()
