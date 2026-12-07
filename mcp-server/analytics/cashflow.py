"""
Cash-flow analytics: fixed vs variable spending, irregular costs, subscription projection
and the investment (PAC) summary. Built on the helpers in analytics/core.py.
"""

from __future__ import annotations

from collections import defaultdict
from datetime import date, timedelta

from analytics import core
from analytics.core import add_months, amount, month_end, month_key, r2, tag_name, tx_date


def _expenses(txs: list[dict], start: date, end: date) -> list[dict]:
    """Non-investment expenses in the window."""
    return core.filter_txs(txs, start=start, end=end, tx_type="EXPENSE", exclude_investments=True)


def fixed_vs_variable(txs: list[dict], start: date, end: date, fixed_tags: set[str] | None = None) -> dict:
    fixed_lower = {t.lower() for t in fixed_tags or ()}
    fixed, variable = [], []
    for tx in _expenses(txs, start, end):
        is_fixed = bool(tx.get("subscriptionId")) or tag_name(tx).lower() in fixed_lower
        (fixed if is_fixed else variable).append(tx)

    keys = core.month_keys(start, end)
    fixed_m = core.monthly_totals(fixed, keys)
    variable_m = core.monthly_totals(variable, keys)
    fixed_sum, variable_sum = sum(fixed_m.values()), sum(variable_m.values())

    by_name: dict[str, float] = defaultdict(float)
    for tx in fixed:
        by_name[tx.get("name") or ""] += amount(tx)
    # Non-empty `fixed` implies a non-empty window, so `keys` cannot be empty here.
    top = sorted(
        ({"name": name, "monthlyAvg": r2(total / len(keys))} for name, total in by_name.items()),
        key=lambda x: -x["monthlyAvg"],
    )

    total = fixed_sum + variable_sum
    return {
        "fixed": core.stats(list(fixed_m.values())),
        "variable": core.stats(list(variable_m.values())),
        "fixedShareOfExpensePct": r2(100 * fixed_sum / total) if total else None,
        "topFixed": top,
    }


def irregular_expenses(txs: list[dict], start: date, end: date, threshold: float | None = None) -> dict:
    keys = core.month_keys(start, end)
    n = len(keys)
    # Subscriptions are predictable monthly costs, not irregular ones.
    candidates = [tx for tx in _expenses(txs, start, end) if not tx.get("subscriptionId")]

    months_by_tag: dict[str, set[str]] = defaultdict(set)
    for tx in candidates:
        months_by_tag[tag_name(tx)].add(month_key(tx_date(tx)))
    # Sporadic = spending in at most half of the months of the window.
    sporadic = {tag for tag, months in months_by_tag.items() if 2 * len(months) <= n}
    # Interpretation: with a threshold, big transactions are kept from any tag, on top of the sporadic ones.
    kept = [
        tx for tx in candidates
        if tag_name(tx) in sporadic or (threshold is not None and amount(tx) >= threshold)
    ]

    buckets: dict[tuple[str, str], list[dict]] = defaultdict(list)
    for tx in sorted(kept, key=tx_date):
        name = " ".join((tx.get("name") or "").lower().split())
        buckets[(tag_name(tx), name)].append(tx)

    groups = []
    for (tag, name), items in buckets.items():
        total = sum(amount(t) for t in items)
        annualized = total * 12 / n
        groups.append({
            "tag": tag,
            "name": name,
            "occurrences": [tx_date(t).isoformat() for t in items],
            "total": r2(total),
            "avgAmount": r2(total / len(items)),
            "annualizedCost": r2(annualized),
            "monthlyAccrual": r2(annualized / 12),
        })
    groups.sort(key=lambda g: -g["total"])

    # kept is empty when n is 0, so the division is only reached with n > 0.
    total_accrual = sum(amount(t) for t in kept) / n if kept else 0.0
    return {"months": n, "groups": groups, "totalMonthlyAccrual": r2(total_accrual)}


def _step(first: date, k: int, frequency: str, interval: int) -> date:
    """k-th occurrence counting from ``first``; monthly rules keep first's day of month, clamped."""
    if frequency in ("MONTHLY", "YEARLY"):
        # shortcut: monthly working-day/weekday rules are approximated by the nextExecutionDate day; expand them here if projections drift.
        base = add_months(first, k * interval * (12 if frequency == "YEARLY" else 1))
        return base.replace(day=min(first.day, month_end(base).day))
    return first + timedelta(days=k * interval * {"DAILY": 1, "WEEKLY": 7}[frequency])


def _sub_dates(sub: dict, today: date, end: date) -> list[date]:
    """Dates in [today, end) on which an ACTIVE subscription executes."""
    if sub.get("status") != "ACTIVE":
        return []
    first = date.fromisoformat(sub["nextExecutionDate"])
    interval = max(1, int(sub.get("frequencyInterval") or 1))
    duration = sub.get("duration")
    max_runs = None
    if duration == "TIMES":
        max_runs = (sub.get("durationTimes") or 0) - (sub.get("executedTimes") or 0)
    until = date.fromisoformat(sub["durationUntil"]) if duration == "UNTIL" and sub.get("durationUntil") else None

    dates, k = [], 0
    while max_runs is None or k < max_runs:
        d = _step(first, k, sub["frequencyType"], interval)
        if d >= end or (until and d > until):
            break
        if d >= today:
            dates.append(d)
        k += 1
    return dates


def cashflow_projection(subs: list[dict], today: date, months: int = 6, extra_monthly_expense: float = 0.0) -> dict:
    # end is the 1st of the month `months` ahead, so the horizon covers exactly `months` whole months.
    end = add_months(today, months)
    occurrences = []
    for sub in subs:
        for d in _sub_dates(sub, today, end):
            occurrences.append({
                "date": d.isoformat(),
                "name": sub.get("name"),
                "amount": r2(float(sub.get("amount") or 0.0)),
                "type": sub.get("type"),
                "tag": sub.get("tag"),
            })
    occurrences.sort(key=lambda o: o["date"])

    by_month = []
    for key in core.month_keys(today, end - timedelta(days=1)):
        in_month = [o for o in occurrences if o["date"][:7] == key]
        income = sum(o["amount"] for o in in_month if o["type"] == "INCOME")
        expense = sum(o["amount"] for o in in_month if o["type"] == "EXPENSE")
        by_month.append({
            "month": key,
            "income": r2(income),
            "expense": r2(expense),
            "expectedIrregular": r2(extra_monthly_expense),
            "net": r2(income - expense - extra_monthly_expense),
        })
    return {"occurrences": occurrences, "byMonth": by_month}


def investment_summary(txs: list[dict], start: date, end: date) -> dict:
    inv = core.filter_txs(txs, start=start, end=end, only_investments=True)
    keys = core.month_keys(start, end)
    bought_m = core.monthly_totals([t for t in inv if t.get("type") == "EXPENSE"], keys)
    cashed_m = core.monthly_totals([t for t in inv if t.get("type") == "INCOME"], keys)

    by_tag: dict[str, dict[str, float]] = defaultdict(lambda: {"bought": 0.0, "cashedOut": 0.0})
    for tx in inv:
        side = "bought" if tx.get("type") == "EXPENSE" else "cashedOut"
        by_tag[tag_name(tx)][side] += amount(tx)
    tags = [
        {"tag": tag, "bought": r2(v["bought"]), "cashedOut": r2(v["cashedOut"]), "net": r2(v["bought"] - v["cashedOut"])}
        for tag, v in sorted(by_tag.items(), key=lambda kv: -kv[1]["bought"])
    ]

    series = [
        {"month": k, "bought": r2(bought_m[k]), "cashedOut": r2(cashed_m[k]), "net": r2(bought_m[k] - cashed_m[k])}
        for k in keys
    ]

    total_bought, total_cashed = sum(bought_m.values()), sum(cashed_m.values())
    contributed = [v for v in bought_m.values() if v > 0]
    summary = {
        "bought": r2(total_bought),
        "cashedOut": r2(total_cashed),
        "net": r2(total_bought - total_cashed),
        "monthsWithContribution": len(contributed),
        "missedMonths": [k for k in keys if bought_m[k] <= 0],
        "avgContribution": r2(sum(contributed) / len(contributed)) if contributed else 0.0,
        "monthlyBought": core.stats(list(bought_m.values())),
    }
    return {"byTag": tags, "series": series, "summary": summary}
