"""Training-pipeline tests: PaySim mapping, threshold tuning and an end-to-end run on PaySim-format data."""
import json
import sys
from pathlib import Path

import numpy as np
import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "training"))
from features import ALL_FEATURES  # noqa: E402
from paysim import map_paysim  # noqa: E402
from train import paysim_dataset, threshold_for_fpr, train  # noqa: E402


def paysim_rows(n: int, seed: int = 0) -> pd.DataFrame:
    """Random rows in PaySim's raw format; fraud empties the sender's account, as in the real dataset."""
    rng = np.random.default_rng(seed)
    fraud = rng.random(n) < 0.05
    old = rng.lognormal(10, 1, n)
    amount = np.where(fraud, old, old * rng.uniform(0.01, 0.4, n))
    return pd.DataFrame({
        "step": np.sort(rng.integers(1, 200, n)),
        "type": np.where(fraud, rng.choice(["TRANSFER", "CASH_OUT"], n),
                         rng.choice(["PAYMENT", "TRANSFER", "CASH_OUT", "CASH_IN", "DEBIT"], n)),
        "amount": amount.round(2),
        "nameOrig": [f"C{i}" for i in rng.integers(0, n // 3, n)],
        "oldbalanceOrg": old.round(2),
        "nameDest": [f"C{i}" for i in rng.integers(0, n // 2, n)],
        "isFraud": fraud.astype(int),
    })


def test_paysim_mapping_builds_sender_history():
    raw = pd.DataFrame({
        "step": [1, 1, 3, 30],
        "type": ["PAYMENT", "TRANSFER", "TRANSFER", "CASH_IN"],
        "amount": [100.0, 300.0, 1000.0, 50.0],
        "nameOrig": ["C1", "C1", "C1", "C2"],
        "oldbalanceOrg": [1000.0, 900.0, 0.0, 10.0],
        "nameDest": ["M1", "C9", "C9", "C3"],
        "isFraud": [0, 0, 1, 0],
    })
    out = map_paysim(raw)
    assert list(out.columns) == ALL_FEATURES + ["is_fraud", "step"]
    assert len(out) == 3  # CASH_IN (a deposit) is not scored
    first, second, third = out.iloc[0], out.iloc[1], out.iloc[2]
    assert (first["history_count"], first["avg_amount"], first["category"]) == (0, 0.0, "SHOPPING")
    assert (second["history_count"], second["avg_amount"], second["amount_to_avg_ratio"]) == (1, 100.0, 3.0)
    assert second["txn_count_10min"] == 1 and second["new_beneficiary"] == 1
    assert third["avg_amount"] == 200.0 and third["new_beneficiary"] == 0  # second transfer to C9
    assert third["balance_ratio"] == 1.0 and third["hour"] == 3 and third["is_fraud"] == 1


def test_threshold_respects_target_false_positive_rate():
    rng = np.random.default_rng(1)
    y = np.r_[np.zeros(1000), np.ones(50)].astype(int)
    scores = np.r_[rng.random(1000), rng.uniform(0.5, 1, 50)]
    t = threshold_for_fpr(y, scores, np.ones_like(scores), 0.01)
    assert (scores[y == 0] >= t).mean() <= 0.01
    # One notch lower would flag one more legitimate payment and break the target.
    assert (scores[y == 0] >= np.sort(scores[y == 0])[-11]).mean() > 0.01


def test_end_to_end_training_on_paysim_format(tmp_path):
    ds = paysim_dataset(map_paysim(paysim_rows(6000)), "fixture", negative_sample=0.5)
    metrics = train(ds, tmp_path, target_fpr=0.01)
    saved = json.loads((tmp_path / "metrics.json").read_text())
    assert saved["dataset"]["source"] == "paysim" and saved["dataset"]["split"].startswith("time-based")
    assert {r["model"] for r in saved["results"]} == {"logistic_regression", "random_forest", "isolation_forest", "lightgbm"}
    assert saved["baseline"]["threshold"] == 0.5
    best = next(r for r in metrics["results"] if r["model"] == metrics["selected"])
    assert best["recall"] > 0.8  # draining the whole balance is an easy signal in PaySim-style data
    assert (tmp_path / "fraud_model.joblib").exists()
