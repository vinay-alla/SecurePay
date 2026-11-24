"""Generate a synthetic, labelled transaction dataset with the same features the backend produces.

Fraud is rare (about 2%) and the two classes overlap on purpose, so accuracy alone is misleading
and the model has to be judged on precision, recall and PR-AUC.

Later, replace or complement this with PaySim (https://www.kaggle.com/datasets/ealaxi/paysim1)
by mapping its columns onto features.py.

Usage:  python training/generate_data.py --rows 60000 --out datasets/synthetic_transactions.csv
"""
import argparse
from pathlib import Path

import numpy as np
import pandas as pd

from features import CATEGORIES, TYPES


def generate(rows: int, fraud_rate: float, seed: int) -> pd.DataFrame:
    rng = np.random.default_rng(seed)
    is_fraud = rng.random(rows) < fraud_rate
    n = rows

    avg_amount = rng.lognormal(mean=7.6, sigma=0.6, size=n)  # typical spend around Rs 2,000
    history_count = np.where(rng.random(n) < 0.08, rng.integers(0, 3, n), rng.integers(3, 21, n))

    # How far this amount is from the customer's normal spending.
    # Some legitimate payments are big (rent, a laptop) and some fraud is deliberately small and "normal-looking".
    ratio_legit = np.where(rng.random(n) < 0.05, rng.lognormal(1.6, 0.6, n), rng.lognormal(0.0, 0.55, n))
    ratio_fraud = np.where(rng.random(n) < 0.35, rng.lognormal(0.3, 0.7, n), rng.lognormal(1.8, 1.0, n))
    ratio = np.where(is_fraud, ratio_fraud, ratio_legit)
    amount = np.round(avg_amount * ratio, 2)

    new_device = np.where(is_fraud, rng.random(n) < 0.5, rng.random(n) < 0.12).astype(int)
    new_beneficiary = np.where(is_fraud, rng.random(n) < 0.6, rng.random(n) < 0.3).astype(int)

    hour_legit = np.where(rng.random(n) < 0.04, rng.integers(0, 5, n), np.clip(rng.normal(14, 4, n), 0, 23))
    hour_fraud = np.where(rng.random(n) < 0.3, rng.integers(0, 5, n), np.clip(rng.normal(15, 5, n), 0, 23))
    hour = np.where(is_fraud, hour_fraud, hour_legit).astype(int)

    txn_count_10min = np.where(is_fraud, rng.poisson(0.9, n), rng.poisson(0.35, n))
    failed_last_hour = np.where(is_fraud, rng.poisson(0.5, n), rng.poisson(0.08, n))
    account_age_days = np.where(is_fraud, rng.integers(1, 900, n), rng.integers(10, 2000, n))
    balance_ratio = np.where(is_fraud, rng.beta(3, 3, n),
                             np.where(rng.random(n) < 0.06, rng.beta(5, 2, n), rng.beta(1.5, 8, n)))

    txn_type = np.where(rng.random(n) < (np.where(is_fraud, 0.25, 0.1)), "WITHDRAWAL", "TRANSFER")
    category = rng.choice(CATEGORIES[:-2], size=n)
    category = np.where(txn_type == "WITHDRAWAL", "OTHER", category)

    df = pd.DataFrame({
        "amount": amount,
        "avg_amount": np.where(history_count == 0, 0.0, np.round(avg_amount, 2)),
        "amount_to_avg_ratio": np.where(history_count == 0, 0.0, np.round(ratio, 4)),
        "history_count": history_count,
        "txn_count_10min": txn_count_10min,
        "failed_last_hour": failed_last_hour,
        "account_age_days": account_age_days,
        "new_device": new_device,
        "new_beneficiary": new_beneficiary,
        "hour": hour,
        "balance_ratio": np.round(np.clip(balance_ratio, 0, 1), 4),
        "type": txn_type,
        "category": category,
        "is_fraud": is_fraud.astype(int),
    })
    assert set(df["type"]).issubset(TYPES)
    return df


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--rows", type=int, default=60000)
    parser.add_argument("--fraud-rate", type=float, default=0.02)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--out", default="datasets/synthetic_transactions.csv")
    args = parser.parse_args()

    df = generate(args.rows, args.fraud_rate, args.seed)
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    df.to_csv(out, index=False)
    print(f"Wrote {len(df):,} rows ({df['is_fraud'].mean():.2%} fraud) to {out}")


if __name__ == "__main__":
    main()
