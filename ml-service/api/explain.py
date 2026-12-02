"""Turn per-feature SHAP contributions into short reasons an analyst can read next to the rule reasons."""


def _money(v: float) -> str:
    return f"₹{v:,.0f}"


def _plural(n: int, word: str) -> str:
    return f"{n} {word}{'' if n == 1 else 's'}"


# feature -> (label, how to describe the value)
_DESCRIBE = {
    "amount": ("Amount", lambda v, f: _money(v)),
    "avg_amount": ("Usual spend", lambda v, f: f"average {_money(v)}" if v > 0 else "no spending history"),
    "amount_to_avg_ratio": ("Amount vs usual spend",
                            lambda v, f: f"{v:.1f}× the sender's average" if v > 0 else "no average to compare with"),
    "history_count": ("Payment history", lambda v, f: _plural(int(v), "earlier payment")),
    "txn_count_10min": ("Velocity", lambda v, f: f"{_plural(int(v), 'other payment')} in the last 10 minutes"),
    "failed_last_hour": ("Recent failures", lambda v, f: f"{_plural(int(v), 'failed payment')} in the last hour"),
    "account_age_days": ("Account age", lambda v, f: f"{_plural(int(v), 'day')} old"),
    "new_device": ("Device", lambda v, f: "device not seen before" if v else "known device"),
    "new_beneficiary": ("Recipient", lambda v, f: "first payment to this recipient" if v else "paid before"),
    "hour": ("Time of day", lambda v, f: f"{int(v):02d}:00"),
    "balance_ratio": ("Balance used", lambda v, f: f"{v * 100:.0f}% of the available balance"),
    "type": ("Transaction type", lambda v, f: str(v).lower()),
    "category": ("Category", lambda v, f: str(v).lower()),
}


def top_reasons(contributions: dict[str, float], features: dict, limit: int = 3) -> list[dict]:
    """The features that pushed this prediction most towards fraud (positive SHAP values only)."""
    ranked = sorted(((f, c) for f, c in contributions.items() if c > 0), key=lambda fc: fc[1], reverse=True)
    reasons = []
    for feature, contribution in ranked[:limit]:
        label, describe = _DESCRIBE.get(feature, (feature, lambda v, f: str(v)))
        reasons.append({
            "feature": feature,
            "label": label,
            "detail": describe(features[feature], features),
            "shap": round(float(contribution), 3),
        })
    return reasons
