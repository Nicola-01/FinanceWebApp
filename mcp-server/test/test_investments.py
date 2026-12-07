"""
Unit tests for the investment flag in the MCP server.

Covers the ``investment_tag_names`` resolver (subtree inheritance, cycle
safety), the statistics split (invested / cashed out / liquidity left) and the
timeseries buckets, plus the ``investment`` field on the tag tools.

Written with the stdlib ``unittest`` framework. Run with:

    python3 -m unittest test.test_investments
"""

from __future__ import annotations

import asyncio
import json
import os
import sys
import unittest
from types import SimpleNamespace
from unittest.mock import patch

# Make the parent directory (containing mcp_server.py) importable.
sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..")))

import mcp_server  # noqa: E402

CTX = SimpleNamespace()


def _tag(name, parent=None, investment=None):
    tag = {"name": name, "parentName": parent}
    if investment is not None:
        tag["investment"] = investment
    return tag


def _tx(tx_type, amount, tag_name, date="2026-03-10"):
    return {
        "type": tx_type,
        "amount": amount,
        "transactionDate": date,
        "tag": {"name": tag_name, "parentName": None},
    }


def _fake_backend(routes):
    """Return an async stand-in for ``_backend_request`` keyed by request path."""

    async def fake(ctx, *, method, path, body=None):
        return routes[path]

    return fake


# Sample wallet: "Stocks" is an investment, "ETF" is a child of it (inherits),
# "Salary" and "Groceries" are ordinary categories.
TAGS = [
    _tag("Stocks", investment=True),
    _tag("ETF", parent="Stocks"),
    _tag("Salary"),
    _tag("Groceries"),
]

TXS = [
    _tx("INCOME", 2000.0, "Salary"),
    _tx("INCOME", 400.0, "Salary", date="2026-03-20"),
    _tx("INCOME", 200.0, "ETF"),  # cashed out
    _tx("EXPENSE", 1000.0, "Groceries"),
    _tx("EXPENSE", 380.0, "Groceries", date="2026-03-22"),
    _tx("EXPENSE", 300.0, "Stocks"),  # invested
    _tx("EXPENSE", 200.0, "ETF"),  # invested
]


class InvestmentTagNamesTest(unittest.TestCase):
    def test_subtree_flagged(self):
        tags = [_tag("Stocks", investment=True), _tag("ETF", parent="Stocks"), _tag("Child", parent="ETF")]
        self.assertEqual(mcp_server.investment_tag_names(tags), {"Stocks", "ETF", "Child"})

    def test_child_flagged_parent_not(self):
        tags = [_tag("Savings"), _tag("Crypto", parent="Savings", investment=True)]
        self.assertEqual(mcp_server.investment_tag_names(tags), {"Crypto"})

    def test_cycle_terminates(self):
        tags = [_tag("A", parent="B"), _tag("B", parent="A"), _tag("C", parent="A", investment=True)]
        # A and B form a cycle with no flag; only C (flagged) is an investment.
        self.assertEqual(mcp_server.investment_tag_names(tags), {"C"})

    def test_cycle_with_flag_marks_whole_cycle(self):
        tags = [_tag("A", parent="B", investment=True), _tag("B", parent="A")]
        self.assertEqual(mcp_server.investment_tag_names(tags), {"A", "B"})

    def test_no_flags_empty(self):
        self.assertEqual(mcp_server.investment_tag_names([_tag("A"), _tag("B", parent="A")]), set())


class StatisticsSplitTest(unittest.TestCase):
    def _stats(self):
        routes = {
            "/api/transactions/w1": TXS,
            "/api/tags/w1": TAGS,
        }
        with patch.object(mcp_server, "_backend_request", _fake_backend(routes)):
            raw = asyncio.run(
                mcp_server.get_wallet_statistics(wallet_id="w1", ctx=CTX, date_from=None, date_until=None)
            )
        return json.loads(raw)

    def test_summary_splits_investments(self):
        summary = self._stats()["summary"]
        self.assertEqual(summary["totalIncome"], 2400)
        self.assertEqual(summary["totalExpense"], 1380)
        self.assertEqual(summary["invested"], 500)
        self.assertEqual(summary["cashedOut"], 200)
        self.assertEqual(summary["investedNet"], 300)
        self.assertEqual(summary["liquidityLeft"], 720)
        self.assertEqual(summary["difference"], 1020)

    def test_categories_exclude_investments(self):
        result = self._stats()
        income_parents = {c["parentName"] for c in result["incomeByCategory"]}
        expense_parents = {c["parentName"] for c in result["expenseByCategory"]}
        self.assertEqual(income_parents, {"Salary"})
        self.assertEqual(expense_parents, {"Groceries"})


class TimeseriesSplitTest(unittest.TestCase):
    def test_buckets_gain_invested_and_cashed_out(self):
        routes = {
            "/api/transactions/w1": TXS,
            "/api/tags/w1": TAGS,
        }
        with patch.object(mcp_server, "_backend_request", _fake_backend(routes)):
            raw = asyncio.run(
                mcp_server.get_financial_timeseries(
                    wallet_id="w1",
                    ctx=CTX,
                    date_from="2026-03-01",
                    date_until="2026-03-31",
                    granularity="MONTHLY",
                    include_subscriptions=False,
                )
            )
        (bucket,) = json.loads(raw)["timeseries"]
        self.assertEqual(bucket["period"], "2026-03")
        self.assertEqual(bucket["income"], 2400)
        self.assertEqual(bucket["expense"], 1380)
        self.assertEqual(bucket["invested"], 500)
        self.assertEqual(bucket["cashedOut"], 200)
        self.assertEqual(bucket["net"], 1020)


class TimeseriesBalanceTest(unittest.TestCase):
    """Cumulative balance must reflect every transaction, investments included."""

    def test_cumulative_balance_and_summary_include_investments(self):
        txs = [
            _tx("INCOME", 1000.0, "Salary"),
            _tx("EXPENSE", 200.0, "Groceries"),
            _tx("EXPENSE", 300.0, "Stocks"),  # invested
            _tx("INCOME", 50.0, "Stocks"),  # cashed out
        ]
        routes = {"/api/transactions/w1": txs, "/api/tags/w1": TAGS}
        with patch.object(mcp_server, "_backend_request", _fake_backend(routes)):
            raw = asyncio.run(
                mcp_server.get_financial_timeseries(
                    wallet_id="w1",
                    ctx=CTX,
                    date_from="2026-03-01",
                    date_until="2026-03-31",
                    granularity="MONTHLY",
                    include_subscriptions=False,
                )
            )
        data = json.loads(raw)
        (bucket,) = data["timeseries"]
        self.assertEqual(bucket["cumulativeBalance"], 550)
        summary = data["summary"]
        self.assertEqual(summary["invested"], 300)
        self.assertEqual(summary["cashedOut"], 50)
        self.assertEqual(summary["investedNet"], 250)
        self.assertEqual(summary["liquidityLeft"], 550)


class TagToolsInvestmentFieldTest(unittest.TestCase):
    def _run_tool(self, coro_fn, **kwargs):
        captured = {}

        async def fake(ctx, *, method, path, body=None):
            captured["method"] = method
            captured["path"] = path
            captured["body"] = body
            return {"ok": True}

        with patch.object(mcp_server, "_backend_request", fake):
            asyncio.run(coro_fn(**kwargs))
        return captured

    def test_create_tag_sends_investment_when_set(self):
        sent = self._run_tool(
            mcp_server.create_tag, wallet_id="w1", name="Stocks", ctx=CTX, investment=True
        )
        self.assertIs(sent["body"]["investment"], True)

    def test_create_tag_omits_investment_when_none(self):
        sent = self._run_tool(mcp_server.create_tag, wallet_id="w1", name="Food", ctx=CTX)
        self.assertNotIn("investment", sent["body"])

    def test_update_tag_sends_investment_when_set(self):
        sent = self._run_tool(
            mcp_server.update_tag,
            wallet_id="w1",
            tag_name="Stocks",
            new_name="Stocks",
            ctx=CTX,
            investment=False,
        )
        self.assertIs(sent["body"]["investment"], False)

    def test_update_tag_omits_investment_when_none(self):
        sent = self._run_tool(
            mcp_server.update_tag, wallet_id="w1", tag_name="Food", new_name="Food", ctx=CTX
        )
        self.assertNotIn("investment", sent["body"])

    def test_get_tags_returns_investment_flag(self):
        routes = {"/api/tags/w1": [{"name": "Stocks", "icon": "", "colorHex": "", "parentName": None,
                                    "investment": True, "placeholder": False}]}
        with patch.object(mcp_server, "_backend_request", _fake_backend(routes)):
            raw = asyncio.run(mcp_server.get_tags(wallet_id="w1", ctx=CTX))
        (tag,) = json.loads(raw)
        self.assertIs(tag["investment"], True)
        self.assertNotIn("placeholder", tag)


if __name__ == "__main__":
    unittest.main()
