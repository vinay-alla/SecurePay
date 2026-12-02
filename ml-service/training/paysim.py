"""Map the public PaySim dataset onto SecurePay's feature schema (features.py).

PaySim (Lopez-Rojas et al., 2016) simulates a month of mobile-money transactions from real logs:
https://www.kaggle.com/datasets/ealaxi/paysim1  (download it and save it as datasets/paysim.csv)

Columns: step (hour of the month), type, amount, nameOrig, oldbalanceOrg, newbalanceOrig,
         nameDest, oldbalanceDest, newbalanceDest, isFraud, isFlaggedFraud

How each SecurePay feature is derived:
  amount               amount
  history_count        earlier transactions by the same sender (nameOrig), capped at 20 like the backend
  avg_amount           mean of those earlier amounts (0 with no history)
  amount_to_avg_ratio  amount / avg_amount (0 with no history)
  txn_count_10min      earlier transactions by the sender in the same step (PaySim's finest time unit is 1 hour)
  new_beneficiary      1 for the sender's first TRANSFER to that recipient
  hour                 step % 24
  balance_ratio        amount / oldbalanceOrg, clipped to [0, 1] (1 when the balance is 0)
  type                 TRANSFER, PAYMENT -> TRANSFER;  CASH_OUT, DEBIT -> WITHDRAWAL;  CASH_IN dropped (not scored)
  category             TRANSFER -> TRANSFER, PAYMENT -> SHOPPING, otherwise OTHER
  failed_last_hour, new_device, account_age_days
                       not in PaySim: set to constants, so a model trained here ignores them and the
                       backend's rules (RECENT_FAILURES, NEW_DEVICE, ...) cover those signals instead.
"""
from pathlib import Path

import numpy as np
import pandas as pd

from features import ALL_FEATURES

PAYSIM_COLUMNS = ["step", "type", "amount", "nameOrig", "oldbalanceOrg", "nameDest", "isFraud"]
HISTORY_CAP = 20
UNKNOWN_ACCOUNT_AGE_DAYS = 365

_TYPE = {"TRANSFER": "TRANSFER", "PAYMENT": "TRANSFER", "CASH_OUT": "WITHDRAWAL", "DEBIT": "WITHDRAWAL"}
_CATEGORY = {"TRANSFER": "TRANSFER", "PAYMENT": "SHOPPING"}


def map_paysim(raw: pd.DataFrame) -> pd.DataFrame:
    """Turn raw PaySim rows into SecurePay features plus `is_fraud` and `step` (kept for the time-based split)."""
    df = raw[raw["type"].isin(_TYPE.keys())].copy()
    # Stable sort keeps PaySim's original order inside a step, so "earlier" means earlier in the file.
    df = df.reset_index(drop=True).sort_values(["nameOrig", "step"], kind="stable")

    by_sender = df.groupby("nameOrig", sort=False)
    prior_count = by_sender.cumcount()
    prior_sum = by_sender["amount"].cumsum() - df["amount"]
    avg = np.where(prior_count > 0, prior_sum / prior_count.clip(lower=1), 0.0)
    ratio = np.where(avg > 0, df["amount"] / np.where(avg > 0, avg, 1), 0.0)

    is_transfer = df["type"] == "TRANSFER"
    first_to_recipient = df.groupby(["nameOrig", "nameDest"], sort=False).cumcount() == 0
    old_balance = df["oldbalanceOrg"].to_numpy()
    balance_ratio = np.where(old_balance > 0, df["amount"] / np.where(old_balance > 0, old_balance, 1), 1.0)

    out = pd.DataFrame({
        "amount": df["amount"].round(2),
        "avg_amount": np.round(avg, 2),
        "amount_to_avg_ratio": np.round(ratio, 4),
        "history_count": prior_count.clip(upper=HISTORY_CAP).astype(int),
        "txn_count_10min": df.groupby(["nameOrig", "step"], sort=False).cumcount().astype(int),
        "failed_last_hour": 0,
        "account_age_days": UNKNOWN_ACCOUNT_AGE_DAYS,
        "new_device": 0,
        "new_beneficiary": (is_transfer & first_to_recipient).astype(int),
        "hour": (df["step"] % 24).astype(int),
        "balance_ratio": np.round(np.clip(balance_ratio, 0, 1), 4),
        "type": df["type"].map(_TYPE),
        "category": df["type"].map(_CATEGORY).fillna("OTHER"),
        "is_fraud": df["isFraud"].astype(int),
        "step": df["step"].astype(int),
    }, index=df.index)
    out = out[out["amount"] > 0]  # the API (and the backend) only ever scores positive amounts
    return out.sort_index()[ALL_FEATURES + ["is_fraud", "step"]]


def load_paysim(path: str | Path) -> pd.DataFrame:
    raw = pd.read_csv(path, usecols=PAYSIM_COLUMNS,
                      dtype={"step": "int32", "type": "category", "amount": "float64", "oldbalanceOrg": "float64",
                             "isFraud": "int8"})
    raw["type"] = raw["type"].astype(str)
    return map_paysim(raw)
