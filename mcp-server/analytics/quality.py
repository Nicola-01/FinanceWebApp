"""
Search and data-quality helpers: find transactions, spot uncategorised rows, group payees,
and report how complete each wallet's history is. Pure functions, no I/O.
"""

from __future__ import annotations

from collections import Counter
from datetime import date

from analytics.core import (REVIEW_TAGS, UNCATEGORIZED, amount, filter_txs, month_key, month_keys, r2, tag_name,
                            tx_date)


def slim(tx: dict) -> dict:
    return {
        "id": tx.get("id"),
        "name": tx.get("name"),
        "amount": tx.get("amount"),
        "type": tx.get("type"),
        "tag": tag_name(tx),
        "transactionDate": tx.get("transactionDate"),
        "notes": tx.get("notes"),
        "wallet": tx.get("_wallet"),
    }


def _by_date_desc(txs: list[dict]) -> list[dict]:
    return sorted(txs, key=lambda t: tx_date(t) or date.min, reverse=True)


def _is_untagged(tx: dict) -> bool:
    """Missing tag or one of the bank-import placeholder tags."""
    name = tag_name(tx)
    return name == UNCATEGORIZED or name in REVIEW_TAGS


def search_transactions(
        txs: list[dict],
        start: date | None = None,
        end: date | None = None,
        text: str | None = None,
        min_amount: float | None = None,
        max_amount: float | None = None,
        tx_type: str | None = None,
        tags: set[str] | None = None,
        limit: int = 100,
) -> dict:
    matches = filter_txs(txs, start=start, end=end, tags=tags, tx_type=tx_type)
    if text:
        needle = text.lower()
        matches = [t for t in matches
                   if needle in (t.get("name") or "").lower() or needle in (t.get("notes") or "").lower()]
    if min_amount is not None:
        matches = [t for t in matches if amount(t) >= min_amount]
    if max_amount is not None:
        matches = [t for t in matches if amount(t) <= max_amount]
    matches = _by_date_desc(matches)
    return {
        "count": len(matches),
        "sum": r2(sum(amount(t) for t in matches)),
        "items": [slim(t) for t in matches[:limit]],
        "truncated": len(matches) > limit,
    }


def uncategorized_transactions(txs: list[dict]) -> dict:
    rows = _by_date_desc([t for t in txs if _is_untagged(t) or t.get("needsReview")])
    return {
        "count": len(rows),
        "total": r2(sum(amount(t) for t in rows)),
        "items": [slim(t) for t in rows],
    }


def top_payees(txs: list[dict], start: date, end: date, tx_type: str = "EXPENSE", limit: int = 20) -> list[dict]:
    groups: dict[str, list[dict]] = {}
    for tx in filter_txs(txs, start=start, end=end, tx_type=tx_type):
        key = " ".join((tx.get("name") or "").lower().split())
        groups.setdefault(key, []).append(tx)

    payees = []
    for group in groups.values():
        dates = [tx_date(t) for t in group]
        total = sum(amount(t) for t in group)
        spellings = Counter(t.get("name") or "" for t in group)
        payees.append({
            "name": spellings.most_common(1)[0][0],
            "total": r2(total),
            "count": len(group),
            "avgAmount": r2(total / len(group)),
            "firstDate": min(dates).isoformat(),
            "lastDate": max(dates).isoformat(),
            "monthsSeen": len({month_key(d) for d in dates}),
            "tags": sorted({tag_name(t) for t in group}),
        })
    payees.sort(key=lambda p: p["total"], reverse=True)
    return payees[:limit]


def data_coverage(txs: list[dict], today: date) -> dict:
    by_wallet: dict[str, list[dict]] = {}
    for tx in filter_txs(txs):  # drops rows without a usable date
        by_wallet.setdefault(tx.get("_wallet") or "", []).append(tx)

    wallets = []
    for name in sorted(by_wallet):
        group = by_wallet[name]
        dates = [tx_date(t) for t in group]
        first, last = min(dates), max(dates)
        seen = {month_key(d) for d in dates}
        wallets.append({
            "wallet": name,
            "firstDate": first.isoformat(),
            "lastDate": last.isoformat(),
            "transactionCount": len(group),
            "monthsWithoutData": [k for k in month_keys(first, last) if k not in seen],
            "uncategorizedPct": r2(100 * sum(_is_untagged(t) for t in group) / len(group)),
            "needsReviewCount": sum(bool(t.get("needsReview")) for t in group),
            "daysSinceLastTransaction": (today - last).days,
        })
    return {"wallets": wallets}
