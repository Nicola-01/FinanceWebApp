"""
Averages and comparisons over a date window: monthly income/expense/savings, per-tag
averages and period-over-period deltas. Built on analytics.core, no I/O.
"""

from __future__ import annotations

from datetime import date

from .core import amount, filter_txs, month_keys, monthly_totals, r2, stats, tag_name


def _div(a: float | None, b: float | None) -> float | None:
    return a / b if a is not None and b else None


def _pct(part: float, whole: float) -> float | None:
    return r2(part / whole * 100) if whole else None


def _r2n(x: float | None) -> float | None:
    return None if x is None else r2(x)


def _parent(tx: dict) -> str | None:
    tag = tx.get("tag")
    return tag.get("parentName") if isinstance(tag, dict) else None


def _month_map(txs: list[dict], start: date, end: date, tx_type: str, invested: bool = False) -> dict[str, float]:
    """Per-month sums of one type, over non-investment txs (or only investment ones if invested)."""
    window = filter_txs(txs, start=start, end=end, tx_type=tx_type,
                        exclude_investments=not invested, only_investments=invested)
    return monthly_totals(window, month_keys(start, end))


def _invested_net(txs: list[dict], start: date, end: date) -> dict[str, float]:
    """Per-month investment expense minus investment income: cash put in, net of cash taken out."""
    spent = _month_map(txs, start, end, "EXPENSE", invested=True)
    back = _month_map(txs, start, end, "INCOME", invested=True)
    return {k: r2(spent[k] - back[k]) for k in spent}


def monthly_averages(txs: list[dict], start: date, end: date) -> dict:
    keys = month_keys(start, end)
    income = _month_map(txs, start, end, "INCOME")
    expense = _month_map(txs, start, end, "EXPENSE")
    invested = _invested_net(txs, start, end)
    # Empty months are in the series as 0, so they count in the averages.
    series = [{"month": k, "income": r2(income[k]), "expense": r2(expense[k]),
               "net": r2(income[k] - expense[k]), "investedNet": invested[k]} for k in keys]
    out = {"months": keys, "series": series}
    out.update({f: stats([s[f] for s in series]) for f in ("income", "expense", "net", "investedNet")})
    return out


def tag_stats(txs: list[dict], tag_names: set[str], start: date, end: date, tx_type: str = "EXPENSE") -> dict:
    keys = month_keys(start, end)
    hits = filter_txs(txs, start=start, end=end, tags=tag_names, tx_type=tx_type, exclude_investments=True)
    total = sum(amount(t) for t in hits)
    type_total = sum(amount(t) for t in filter_txs(txs, start=start, end=end, tx_type=tx_type,
                                                   exclude_investments=True))
    monthly = monthly_totals(hits, keys)
    series = [{"month": k, "amount": r2(monthly[k])} for k in keys]
    return {
        "tags": sorted(tag_names),
        "total": r2(total),
        "transactionCount": len(hits),
        "avgPerTransaction": r2(total / len(hits)) if hits else None,
        "monthly": stats([s["amount"] for s in series]),
        "shareOfTypeTotalPct": _pct(total, type_total),
        "series": series,
    }


def tag_averages_table(txs: list[dict], start: date, end: date, tx_type: str = "EXPENSE",
                       recent_months: int = 3) -> list[dict]:
    keys = month_keys(start, end)
    recent = keys[max(0, len(keys) - recent_months):]
    groups: dict[str, list[dict]] = {}
    for tx in filter_txs(txs, start=start, end=end, tx_type=tx_type, exclude_investments=True):
        groups.setdefault(tag_name(tx), []).append(tx)
    rows = []
    for name, group in groups.items():
        months = monthly_totals(group, keys)
        total = sum(amount(t) for t in group)
        monthly_avg = _div(total, len(keys))
        recent_avg = _div(sum(months[k] for k in recent), len(recent))
        ratio = _div(recent_avg, monthly_avg)
        rows.append({
            "tag": name,
            "parentName": _parent(group[0]),
            "total": r2(total),
            "monthlyAvg": _r2n(monthly_avg),
            "recentAvg": _r2n(recent_avg),
            "trendPct": None if ratio is None else r2((ratio - 1) * 100),
            "months": {k: r2(v) for k, v in months.items()},
        })
    rows.sort(key=lambda r: r["total"], reverse=True)
    return rows


def savings_rate(txs: list[dict], start: date, end: date) -> dict:
    series = []
    for s in monthly_averages(txs, start, end)["series"]:
        kept = s["income"] - s["expense"]
        series.append({
            "month": s["month"],
            "income": s["income"],
            "expense": s["expense"],
            "kept": r2(kept),
            "savingsRatePct": _pct(kept, s["income"]),
            "investedNet": s["investedNet"],
            "investRatePct": _pct(s["investedNet"], s["income"]),
            "liquidityLeft": r2(kept - s["investedNet"]),
        })
    income = sum(s["income"] for s in series)
    return {
        "series": series,
        "summary": {
            "savingsRatePct": stats([s["savingsRatePct"] for s in series if s["savingsRatePct"] is not None]),
            "overallSavingsRatePct": _pct(sum(s["kept"] for s in series), income),
            "overallInvestRatePct": _pct(sum(s["investedNet"] for s in series), income),
        },
    }


def _sum_by_tag(txs: list[dict]) -> dict[str, float]:
    out: dict[str, float] = {}
    for tx in txs:
        out[tag_name(tx)] = out.get(tag_name(tx), 0.0) + amount(tx)
    return out


def _period(start: date, end: date, hits: list[dict]) -> dict:
    return {"from": start.isoformat(), "until": end.isoformat(), "total": r2(sum(amount(t) for t in hits))}


def compare_periods(txs: list[dict], a_start: date, a_end: date, b_start: date, b_end: date,
                    tx_type: str = "EXPENSE") -> dict:
    a_hits = filter_txs(txs, start=a_start, end=a_end, tx_type=tx_type, exclude_investments=True)
    b_hits = filter_txs(txs, start=b_start, end=b_end, tx_type=tx_type, exclude_investments=True)
    a_by, b_by = _sum_by_tag(a_hits), _sum_by_tag(b_hits)
    rows = []
    for tag in set(a_by) | set(b_by):
        a, b = a_by.get(tag, 0.0), b_by.get(tag, 0.0)
        rows.append({"tag": tag, "a": r2(a), "b": r2(b), "delta": r2(b - a), "deltaPct": _pct(b - a, a)})
    # Biggest absolute movers first; tag name breaks ties so the order is stable.
    rows.sort(key=lambda r: (-abs(r["delta"]), r["tag"]))
    return {
        "periodA": _period(a_start, a_end, a_hits),
        "periodB": _period(b_start, b_end, b_hits),
        "byTag": rows,
    }
