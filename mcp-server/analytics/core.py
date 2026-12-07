"""
Shared building blocks for the analytics tools.

Transactions are the backend's TransactionResponse dicts, enriched by the loader with
``_investment`` (bool, resolved per wallet) and ``_wallet`` (wallet name).
"""

from __future__ import annotations

import statistics
from datetime import date, timedelta

UNCATEGORIZED = "Uncategorized"
# Placeholder tag the bank import uses for rows nobody has categorised yet (backend BankSyncService).
REVIEW_TAGS = {"To categorise", "To categorize"}


def r2(x: float) -> float:
    return round(x, 2)


def tag_name(tx: dict) -> str:
    tag = tx.get("tag")
    return (tag.get("name") if isinstance(tag, dict) else tag) or UNCATEGORIZED


def investment_tag_names(tags: list[dict]) -> set[str]:
    """Names of tags that are investments: flagged themselves or under a flagged ancestor."""
    by_name = {t.get("name"): t for t in tags}
    names: set[str] = set()
    for tag in tags:
        seen: set[str] = set()
        cur = tag
        # Walk up the parent chain; `seen` stops the walk on a corrupt cycle.
        while cur is not None and cur.get("name") not in seen:
            seen.add(cur.get("name"))
            if cur.get("investment"):
                names.add(tag.get("name"))
                break
            cur = by_name.get(cur.get("parentName"))
    return names


def subtree(tags: list[dict], names: list[str]) -> set[str]:
    """The given tag names (case-insensitive) plus all their descendants, as stored names."""
    wanted = {n.lower() for n in names}
    result = {t["name"] for t in tags if t.get("name", "").lower() in wanted}
    # Unknown names still match transactions by exact name (case-insensitive below).
    result |= {n for n in names if n.lower() not in {r.lower() for r in result}}
    grew = True
    while grew:
        children = {t["name"] for t in tags if t.get("parentName") in result} - result
        result |= children
        grew = bool(children)
    return result


def filter_txs(
        txs: list[dict],
        *,
        start: date | None = None,
        end: date | None = None,
        tags: set[str] | None = None,
        tx_type: str | None = None,
        exclude_investments: bool = False,
        only_investments: bool = False,
) -> list[dict]:
    lower_tags = {t.lower() for t in tags} if tags is not None else None
    out = []
    for tx in txs:
        d = tx_date(tx)
        if d is None or (start and d < start) or (end and d > end):
            continue
        if lower_tags is not None and tag_name(tx).lower() not in lower_tags:
            continue
        if tx_type and tx.get("type") != tx_type:
            continue
        if exclude_investments and tx.get("_investment"):
            continue
        if only_investments and not tx.get("_investment"):
            continue
        out.append(tx)
    return out


def tx_date(tx: dict) -> date | None:
    raw = tx.get("transactionDate")
    return date.fromisoformat(str(raw)[:10]) if raw else None


def amount(tx: dict) -> float:
    return float(tx.get("amount") or 0.0)


def month_key(d: date) -> str:
    return d.strftime("%Y-%m")


def month_start(d: date) -> date:
    return d.replace(day=1)


def month_end(d: date) -> date:
    return (d.replace(day=28) + timedelta(days=4)).replace(day=1) - timedelta(days=1)


def add_months(d: date, n: int) -> date:
    """First day of the month ``n`` months after ``d``'s month (n may be negative)."""
    idx = d.year * 12 + d.month - 1 + n
    return date(idx // 12, idx % 12 + 1, 1)


def month_keys(start: date, end: date) -> list[str]:
    """Every month touched by [start, end], including months with no transactions."""
    keys, cur = [], month_start(start)
    while cur <= end:
        keys.append(month_key(cur))
        cur = add_months(cur, 1)
    return keys


def resolve_range(
        date_from: str | None,
        date_until: str | None,
        *,
        today: date,
        default_months: int = 12,
        exclude_partial_period: bool = True,
) -> tuple[date, date, bool]:
    """
    Resolve the analysis window. Without ``date_until`` the window ends today; with
    ``exclude_partial_period`` a still-running current month is dropped so it can't drag
    averages down. Without ``date_from`` it covers ``default_months`` whole months.
    Returns (start, end, partial_dropped).
    """
    end = date.fromisoformat(date_until) if date_until else today
    dropped = False
    if exclude_partial_period and end >= month_start(today) and end < month_end(today) + timedelta(days=1):
        end = month_start(today) - timedelta(days=1)
        dropped = True
    start = date.fromisoformat(date_from) if date_from else add_months(end, -(default_months - 1))
    return start, end, dropped


def monthly_totals(txs: list[dict], keys: list[str]) -> dict[str, float]:
    """Sum of amounts per month, with an explicit 0 for every month in ``keys``."""
    totals = {k: 0.0 for k in keys}
    for tx in txs:
        k = month_key(tx_date(tx))
        if k in totals:
            totals[k] += amount(tx)
    return totals


def stats(values: list[float]) -> dict:
    if not values:
        return {"mean": 0.0, "median": 0.0, "min": 0.0, "max": 0.0, "stdev": 0.0, "count": 0}
    return {
        "mean": r2(statistics.fmean(values)),
        "median": r2(statistics.median(values)),
        "min": r2(min(values)),
        "max": r2(max(values)),
        "stdev": r2(statistics.pstdev(values)),
        "count": len(values),
    }
