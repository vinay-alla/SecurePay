"""Train and compare fraud models, then save the best one for the API.

Models compared:
  * Logistic Regression  - simple, explainable baseline
  * Random Forest        - captures non-linear combinations of signals
  * Isolation Forest     - unsupervised anomaly detection (ignores the labels while training)

Metrics: precision, recall, F1, PR-AUC, false-positive rate and the confusion matrix.
Accuracy is printed only to show why it is misleading on imbalanced data.

Usage:  python training/train.py --data datasets/synthetic_transactions.csv
"""
import argparse
import json
from datetime import datetime, timezone
from pathlib import Path

import joblib
import numpy as np
import pandas as pd
from sklearn.compose import ColumnTransformer
from sklearn.ensemble import IsolationForest, RandomForestClassifier
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import (accuracy_score, average_precision_score, confusion_matrix, f1_score,
                             precision_score, recall_score)
from sklearn.model_selection import train_test_split
from sklearn.pipeline import Pipeline
from sklearn.preprocessing import OneHotEncoder, StandardScaler

from features import ALL_FEATURES, CATEGORICAL_FEATURES, NUMERIC_FEATURES

THRESHOLD = 0.5


def preprocessor() -> ColumnTransformer:
    return ColumnTransformer([
        ("num", StandardScaler(), NUMERIC_FEATURES),
        ("cat", OneHotEncoder(handle_unknown="ignore"), CATEGORICAL_FEATURES),
    ])


def evaluate(name: str, y_true: np.ndarray, scores: np.ndarray) -> dict:
    y_pred = (scores >= THRESHOLD).astype(int)
    tn, fp, fn, tp = confusion_matrix(y_true, y_pred, labels=[0, 1]).ravel()
    return {
        "model": name,
        "accuracy": round(accuracy_score(y_true, y_pred), 4),
        "precision": round(precision_score(y_true, y_pred, zero_division=0), 4),
        "recall": round(recall_score(y_true, y_pred, zero_division=0), 4),
        "f1": round(f1_score(y_true, y_pred, zero_division=0), 4),
        "pr_auc": round(average_precision_score(y_true, scores), 4),
        "false_positive_rate": round(fp / (fp + tn), 4) if (fp + tn) else 0.0,
        "confusion_matrix": {"tn": int(tn), "fp": int(fp), "fn": int(fn), "tp": int(tp)},
    }


class IsolationForestScorer:
    """Wraps an Isolation Forest so it exposes predict_proba-like scores in [0, 1]."""

    def __init__(self, contamination: float):
        self.pipeline = Pipeline([
            ("prep", preprocessor()),
            ("iso", IsolationForest(n_estimators=200, contamination=contamination, random_state=42)),
        ])
        self.low = 0.0
        self.high = 1.0

    def fit(self, X: pd.DataFrame):
        self.pipeline.fit(X)
        raw = -self.pipeline.score_samples(X)  # higher = more anomalous
        self.low, self.high = np.percentile(raw, 1), np.percentile(raw, 99.9)
        return self

    def predict_proba(self, X: pd.DataFrame) -> np.ndarray:
        raw = -self.pipeline.score_samples(X)
        p = np.clip((raw - self.low) / (self.high - self.low), 0, 1)
        return np.column_stack([1 - p, p])


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", default="datasets/synthetic_transactions.csv")
    parser.add_argument("--models-dir", default="models")
    args = parser.parse_args()

    df = pd.read_csv(args.data)
    X, y = df[ALL_FEATURES], df["is_fraud"].to_numpy()
    X_train, X_test, y_train, y_test = train_test_split(X, y, test_size=0.25, stratify=y, random_state=42)
    print(f"Train {len(X_train):,} rows, test {len(X_test):,} rows, fraud rate {y.mean():.2%}\n")

    candidates = {
        "logistic_regression": Pipeline([
            ("prep", preprocessor()),
            ("clf", LogisticRegression(max_iter=2000, class_weight="balanced")),
        ]),
        "random_forest": Pipeline([
            ("prep", preprocessor()),
            ("clf", RandomForestClassifier(n_estimators=300, min_samples_leaf=3, class_weight="balanced_subsample",
                                           n_jobs=-1, random_state=42)),
        ]),
    }

    results, fitted = [], {}
    for name, model in candidates.items():
        model.fit(X_train, y_train)
        fitted[name] = model
        results.append(evaluate(name, y_test, model.predict_proba(X_test)[:, 1]))

    iso = IsolationForestScorer(contamination=float(y_train.mean())).fit(X_train)
    results.append(evaluate("isolation_forest", y_test, iso.predict_proba(X_test)[:, 1]))

    header = f"{'model':<22}{'precision':>10}{'recall':>8}{'f1':>8}{'pr_auc':>8}{'fpr':>8}{'accuracy':>10}"
    print(header)
    print("-" * len(header))
    for r in results:
        print(f"{r['model']:<22}{r['precision']:>10}{r['recall']:>8}{r['f1']:>8}{r['pr_auc']:>8}"
              f"{r['false_positive_rate']:>8}{r['accuracy']:>10}")

    supervised = [r for r in results if r["model"] in fitted]
    best = max(supervised, key=lambda r: r["pr_auc"])
    version = f"{best['model']}-{datetime.now(timezone.utc):%Y%m%d%H%M}"
    print(f"\nBest by PR-AUC: {best['model']}  ->  saving as {version}")

    out = Path(args.models_dir)
    out.mkdir(parents=True, exist_ok=True)
    joblib.dump({"pipeline": fitted[best["model"]], "version": version, "features": ALL_FEATURES},
                out / "fraud_model.joblib")
    (out / "metrics.json").write_text(json.dumps({
        "selected": best["model"],
        "version": version,
        "threshold": THRESHOLD,
        "trained_at": datetime.now(timezone.utc).isoformat(),
        "test_rows": int(len(y_test)),
        "results": results,
    }, indent=2))
    print(f"Saved {out / 'fraud_model.joblib'} and {out / 'metrics.json'}")


if __name__ == "__main__":
    main()
