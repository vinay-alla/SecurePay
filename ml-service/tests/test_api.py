"""API and model sanity tests. Run from ml-service/:  python -m pytest -q   (needs a trained model)."""
import sys
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from api.main import app, load_model  # noqa: E402

client = TestClient(app)

NORMAL = {
    "amount": 1500, "avg_amount": 2000, "amount_to_avg_ratio": 0.75, "history_count": 12, "txn_count_10min": 0,
    "failed_last_hour": 0, "account_age_days": 400, "new_device": 0, "new_beneficiary": 0, "hour": 14,
    "balance_ratio": 0.05, "type": "TRANSFER", "category": "FOOD",
}
TAKEOVER = {
    **NORMAL, "amount": 90000, "amount_to_avg_ratio": 45.0, "txn_count_10min": 3, "failed_last_hour": 2,
    "account_age_days": 30, "new_device": 1, "new_beneficiary": 1, "hour": 2, "balance_ratio": 0.95,
    "category": "TRANSFER",
}

pytestmark = pytest.mark.skipif(load_model() is None, reason="train a model first: python training/train.py")


def test_health_reports_model_loaded():
    assert client.get("/health").json() == {"status": "ok", "model_loaded": True}


def test_model_info_includes_metrics():
    body = client.get("/model").json()
    assert body["version"]
    metrics = body["metrics"]
    assert {r["model"] for r in metrics["results"]} >= {"logistic_regression", "random_forest", "isolation_forest", "lightgbm"}
    assert metrics["target_fpr"] == 0.01 and metrics["baseline"]["threshold"] == 0.5


def test_probability_is_in_range():
    p = client.post("/predict", json=NORMAL).json()["fraud_probability"]
    assert 0.0 <= p <= 1.0


def test_takeover_pattern_scores_far_higher_than_normal_spending():
    normal = client.post("/predict", json=NORMAL).json()["fraud_probability"]
    takeover = client.post("/predict", json=TAKEOVER).json()["fraud_probability"]
    assert takeover > 0.5 > normal


def test_takeover_is_flagged_and_explained_with_top_three_reasons():
    body = client.post("/predict", json=TAKEOVER).json()
    assert body["flagged"] is True and body["score"] >= body["threshold"]
    if load_model().get("explainable"):
        reasons = body["reasons"]
        assert len(reasons) == 3
        assert all(r["shap"] > 0 and r["feature"] in TAKEOVER and r["detail"] for r in reasons)
        assert [r["shap"] for r in reasons] == sorted((r["shap"] for r in reasons), reverse=True)


def test_normal_payment_is_not_flagged():
    assert client.post("/predict", json=NORMAL).json()["flagged"] is False


@pytest.mark.parametrize("field,value", [("amount", -5), ("hour", 30), ("new_device", 2)])
def test_invalid_features_are_rejected(field, value):
    assert client.post("/predict", json={**NORMAL, field: value}).status_code == 422
