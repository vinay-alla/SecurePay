"""Training-pipeline tests: PaySim mapping, threshold tuning and an end-to-end run on PaySim-format data."""
import json
import sys
from pathlib import Path

import joblib
import numpy as np
import pandas as pd
import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "training"))
from features import ALL_FEATURES  # noqa: E402
from paysim import map_paysim  # noqa: E402
from train import add_feedback, paysim_dataset, threshold_for_fpr, train  # noqa: E402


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


def feedback_csv(path: Path, labels: list[int], **changes) -> Path:
    """Reviewed payments in the format the backend's /api/admin/ml/training-data returns."""
    row = {"amount": 60000.0, "avg_amount": 0.0, "amount_to_avg_ratio": 0.0, "history_count": 0, "txn_count_10min": 0,
           "failed_last_hour": 0, "account_age_days": 3, "new_device": 1, "new_beneficiary": 1, "hour": 12,
           "balance_ratio": 0.6, "type": "TRANSFER", "category": "TRANSFER", **changes}
    pd.DataFrame([{**row, "is_fraud": y} for y in labels]).to_csv(path, index=False)
    return path


def test_analyst_feedback_joins_the_training_rows_only(tmp_path):
    ds = paysim_dataset(map_paysim(paysim_rows(6000)), "fixture", negative_sample=0.5)
    rows, val, test = len(ds.train.y), ds.val, ds.test
    ds = add_feedback(ds, feedback_csv(tmp_path / "feedback.csv", [1, 0, 1]), weight=20)
    assert len(ds.train.X) == len(ds.train.y) == len(ds.train.w) == rows + 3
    assert ds.train.y[-3:].tolist() == [1, 0, 1] and ds.train.w[-3:].tolist() == [20, 20, 20]
    # Analysts only see suspicious payments, so their answers must not shape the threshold or the reported numbers.
    assert ds.val is val and ds.test is test

    metrics = train(ds, tmp_path, target_fpr=0.01)
    assert metrics["dataset"]["analyst_feedback"] == {"rows": 3, "fraud": 2, "weight": 20}


def test_feedback_changes_what_the_model_says_about_such_payments(tmp_path):
    base = map_paysim(paysim_rows(6000))
    case = pd.read_csv(feedback_csv(tmp_path / "one.csv", [1]))[ALL_FEATURES]

    def score(labels: list[int]) -> float:
        ds = add_feedback(paysim_dataset(base, "fixture", negative_sample=0.5),
                          feedback_csv(tmp_path / "feedback.csv", labels), weight=20)
        train(ds, tmp_path, target_fpr=0.01)
        return joblib.load(tmp_path / "fraud_model.joblib")["pipeline"].predict_proba(case)[0, 1]

    assert score([1] * 30) > 0.9
    assert score([0] * 30) < 0.1


@pytest.mark.parametrize("content, message", [
    ("amount,is_fraud\n5,1\n", "missing"),
    (",".join(ALL_FEATURES) + ",is_fraud\n", "no reviewed payments"),
])
def test_unusable_feedback_is_refused(tmp_path, content, message):
    path = tmp_path / "feedback.csv"
    path.write_text(content)
    ds = paysim_dataset(map_paysim(paysim_rows(500)), "fixture", negative_sample=0.5)
    with pytest.raises(SystemExit, match=message):
        add_feedback(ds, path, weight=20)


def test_feedback_with_a_broken_label_or_number_is_refused(tmp_path):
    ds = paysim_dataset(map_paysim(paysim_rows(500)), "fixture", negative_sample=0.5)
    for path in (feedback_csv(tmp_path / "label.csv", [1, 2]), feedback_csv(tmp_path / "number.csv", [1], amount="")):
        with pytest.raises(SystemExit, match="feedback"):
            add_feedback(ds, path, weight=20)
