"""
Wiring tests for the analytics MCP tools and the fixes to the existing ones, against a fake
backend. Run: python3 -m unittest test.test_analytics_tools
"""

from __future__ import annotations

import asyncio
import json
import os
import sys
import unittest
from types import SimpleNamespace
from unittest.mock import patch

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..")))

import mcp_server  # noqa: E402

CTX = SimpleNamespace()

WALLETS = [{"id": "w1", "name": "Main", "currency": "EUR"}, {"id": "w2", "name": "Savings", "currency": "EUR"}]
TAGS = [
    {"name": "Home", "parentName": None},
    {"name": "Rent", "parentName": "Home"},
    {"name": "Food", "parentName": None},
    {"name": "ETF", "parentName": None, "investment": True},
]


def tx(t, amount, tag, d):
    return {"id": f"{tag}-{d}", "name": tag, "type": t, "amount": amount, "transactionDate": d,
            "tag": {"name": tag, "parentName": None} if tag else None}


ROUTES = {
    "/api/wallets": WALLETS,
    "/api/tags/w1": TAGS,
    "/api/tags/w2": [],
    "/api/transactions/w1": [
        tx("INCOME", 2000, "Salary", "2026-01-05"),
        tx("EXPENSE", 800, "Rent", "2026-01-06"),
        tx("EXPENSE", 100, "Food", "2026-03-10"),
        tx("EXPENSE", 300, "ETF", "2026-03-11"),
        tx("EXPENSE", 50, None, "2026-03-12"),
    ],
    "/api/transactions/w2": [tx("INCOME", 1000, "Gift", "2026-02-01")],
    "/api/subscription/w1": [{"name": "Rent", "amount": 800, "type": "EXPENSE", "status": "ACTIVE",
                              "nextExecutionDate": "2099-01-06", "frequencyType": "MONTHLY",
                              "frequencyInterval": 1, "duration": "FOREVER", "tag": {"name": "Rent"}}],
    "/api/subscription/w2": [],
    "/api/budgets/w1": [{"id": "b1", "name": "Food", "spent": 100, "status": "OK", "internal": "x"}],
}


def run(tool, **kwargs):
    async def fake(ctx, *, method, path, body=None):
        return ROUTES[path]

    with patch.object(mcp_server, "_backend_request", fake):
        return json.loads(asyncio.run(tool(ctx=CTX, **kwargs)))


class ExistingToolFixesTest(unittest.TestCase):
    def test_get_transactions_tag_filter_includes_subtags(self):
        got = run(mcp_server.get_transactions, wallet_id="w1", tags=["home"])
        self.assertEqual([t["tag"] for t in got], ["Rent"])

    def test_statistics_has_uncategorized_bucket(self):
        got = run(mcp_server.get_wallet_statistics, wallet_id="w1")
        names = {c["parentName"] for c in got["expenseByCategory"]}
        self.assertIn("Uncategorized", names)
        self.assertEqual(sum(c["percentageOfTotal"] for c in got["expenseByCategory"]), 100)

    def test_timeseries_averages_count_empty_months_and_top_tags_are_expenses(self):
        got = run(mcp_server.get_financial_timeseries, wallet_id="w1", date_from="2026-01-01",
                  date_until="2026-03-31", include_subscriptions=False)
        self.assertEqual([p["period"] for p in got["timeseries"]], ["2026-01", "2026-02", "2026-03"])
        self.assertEqual(got["summary"]["avgExpensePerPeriod"], round(950 / 3, 2))
        jan_tags = {t["name"] for t in got["timeseries"][0]["topTags"]}
        self.assertEqual(jan_tags, {"Rent"})


class NewToolsTest(unittest.TestCase):
    def test_balance_per_wallet_and_total(self):
        got = run(mcp_server.get_balance, at_date="2026-12-31")
        self.assertEqual({w["wallet"]: w["balance"] for w in got["wallets"]}, {"Main": 750, "Savings": 1000})
        self.assertEqual(got["total"], 1750)

    def test_balance_only_requested_wallet(self):
        got = run(mcp_server.get_balance, wallet_ids=["w2"], at_date="2026-12-31")
        self.assertEqual(got["total"], 1000)

    def test_unknown_wallet_is_an_error(self):
        with self.assertRaises(RuntimeError):
            run(mcp_server.get_balance, wallet_ids=["nope"])

    def test_monthly_averages_across_wallets(self):
        got = run(mcp_server.get_monthly_averages, date_from="2026-01-01", date_until="2026-03-31")
        self.assertEqual(got["result"]["income"]["mean"], 1000)  # (2000 + 1000 + 0) / 3
        self.assertEqual(got["result"]["investedNet"]["mean"], 100)
        self.assertFalse(got["window"]["currentMonthExcluded"])

    def test_tag_stats_expands_subtags(self):
        got = run(mcp_server.get_tag_stats, tags=["Home"], date_from="2026-01-01", date_until="2026-03-31")
        self.assertEqual(got["result"]["total"], 800)

    def test_budgets_are_slimmed(self):
        got = run(mcp_server.get_budgets, wallet_id="w1")
        self.assertEqual(got, [{"id": "b1", "name": "Food", "spent": 100, "status": "OK"}])

    def test_search_and_uncategorized(self):
        got = run(mcp_server.search_transactions, text="foo", wallet_ids=["w1"])
        self.assertEqual(got["count"], 1)
        got = run(mcp_server.get_uncategorized_transactions, wallet_ids=["w1"])
        self.assertEqual(got["count"], 1)

    def test_every_new_tool_runs(self):
        for tool, kwargs in [
            (mcp_server.get_tag_averages_table, {}),
            (mcp_server.get_savings_rate, {}),
            (mcp_server.get_fixed_vs_variable, {"fixed_tags": ["Home"]}),
            (mcp_server.get_irregular_expenses, {}),
            (mcp_server.get_investment_summary, {}),
            (mcp_server.get_top_payees, {}),
            (mcp_server.get_cashflow_projection, {}),
            (mcp_server.get_data_coverage, {}),
            (mcp_server.compare_periods, {"period_a_from": "2026-01-01", "period_a_until": "2026-01-31",
                                          "period_b_from": "2026-03-01", "period_b_until": "2026-03-31"}),
        ]:
            with self.subTest(tool=tool.__name__):
                self.assertIsInstance(run(tool, **kwargs), (dict, list))


if __name__ == "__main__":
    unittest.main()
