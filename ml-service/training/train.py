"""Train and compare fraud models, tune the decision threshold, and save the best one for the API.

Data (--source):
  * paysim     - the public PaySim dataset (datasets/paysim.csv), mapped by paysim.py; time-based split
  * synthetic  - datasets/synthetic_transactions.csv from generate_data.py; stratified random split
  * auto       - PaySim when the file is present, otherwise synthetic (the default, and what Docker uses)

Models compared:
  * Logistic Regression  - simple, explainable baseline
  * Random Forest        - captures non-linear combinations of signals
  * Isolation Forest     - unsupervised anomaly detection (ignores the labels while training)
  * LightGBM             - gradient-boosted trees with class weighting; exact TreeSHAP explanations

Every model gets its own decision threshold, tuned on the validation split for the highest recall
with at most --target-fpr false positives (1% by default). The test split is touched only once, at the end.
The model with the best validation recall at that operating point is saved (ties broken by PR-AUC),
with an isotonic calibrator so its score can be read as a probability despite the class weighting.

Usage:  python training/train.py                       (auto)
        python training/train.py --source paysim --negative-sample 0.1
        python training/train.py --feedback datasets/analyst_feedback.csv   (learn from analysts' decisions too)
"""
import argparse
import json
from dataclasses import dataclass, replace
from datetime import datetime, timezone
from pathlib import Path

import joblib
import numpy as np
import pandas as pd
from lightgbm import LGBMClassifier
from sklearn.compose import ColumnTransformer
from sklearn.ensemble import IsolationForest, RandomForestClassifier
from sklearn.isotonic import IsotonicRegression
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import average_precision_score, roc_auc_score
from sklearn.model_selection import train_test_split
from sklearn.pipeline import Pipeline
from sklearn.preprocessing import OneHotEncoder, StandardScaler

from features import ALL_FEATURES, CATEGORICAL_FEATURES, NUMERIC_FEATURES

DEFAULT_THRESHOLD = 0.5
BASELINE_MODEL = "random_forest"  # what was in production before threshold tuning (at 0.5)
ML_DIR = Path(__file__).resolve().parent.parent


@dataclass
class Split:
    X: pd.DataFrame
    y: np.ndarray
    w: np.ndarray  # sample weights: undo negative down-sampling so FPR/precision reflect the real base rate


@dataclass
class Dataset:
    source: str
    path: str
    train: Split
    val: Split
    test: Split
    split: str
    rows: int
    fraud_rate: float
    negative_sample: float
    feedback: dict | None = None


# ---------------------------------------------------------------- data

def _weights(y: np.ndarray, negative_sample: float) -> np.ndarray:
    return np.where(y == 1, 1.0, 1.0 / negative_sample)


def _sample_negatives(df: pd.DataFrame, rate: float, seed: int) -> pd.DataFrame:
    if rate >= 1:
        return df
    keep = (df["is_fraud"] == 1) | (np.random.default_rng(seed).random(len(df)) < rate)
    return df[keep]


def load_dataset(source: str, data: str | None, negative_sample: float, seed: int = 42) -> Dataset:
    paysim_path = Path(data) if data and source == "paysim" else ML_DIR / "datasets" / "paysim.csv"
    if source == "auto":
        source = "paysim" if paysim_path.exists() else "synthetic"

    if source == "paysim":
        from paysim import load_paysim
        print(f"Loading PaySim from {paysim_path} ...")
        df = load_paysim(paysim_path)
        return paysim_dataset(df, str(paysim_path), negative_sample, seed)

    path = Path(data) if data else ML_DIR / "datasets" / "synthetic_transactions.csv"
    if not path.exists():
        from generate_data import generate
        print(f"{path} not found, generating synthetic data")
        path.parent.mkdir(parents=True, exist_ok=True)
        generate(200000, 0.02, 42).to_csv(path, index=False)
    df = pd.read_csv(path)
    X, y = df[ALL_FEATURES], df["is_fraud"].to_numpy()
    X_tmp, X_test, y_tmp, y_test = train_test_split(X, y, test_size=0.2, stratify=y, random_state=seed)
    X_train, X_val, y_train, y_val = train_test_split(X_tmp, y_tmp, test_size=0.25, stratify=y_tmp, random_state=seed)
    ones = lambda a: np.ones(len(a))  # noqa: E731
    return Dataset("synthetic", str(path), Split(X_train, y_train, ones(y_train)), Split(X_val, y_val, ones(y_val)),
                   Split(X_test, y_test, ones(y_test)), "stratified random 60/20/20", len(df), float(y.mean()), 1.0)


def paysim_dataset(df: pd.DataFrame, path: str, negative_sample: float, seed: int = 42) -> Dataset:
    """Time-based split (train on the past, test on the future), then down-sample legitimate rows to save memory.
    Weights of 1/negative_sample on legitimate rows keep every reported rate true to the full dataset."""
    rows, fraud_rate = len(df), float(df["is_fraud"].mean())
    t1, t2 = df["step"].quantile([0.6, 0.8]).to_numpy()
    parts = [df[df["step"] <= t1], df[(df["step"] > t1) & (df["step"] <= t2)], df[df["step"] > t2]]
    splits = []
    for i, part in enumerate(parts):
        part = _sample_negatives(part, negative_sample, seed + i)
        y = part["is_fraud"].to_numpy()
        splits.append(Split(part[ALL_FEATURES], y, _weights(y, negative_sample)))
    return Dataset("paysim", path, *splits, split=f"time-based by step: <= {t1:.0f} / <= {t2:.0f} / later",
                   rows=rows, fraud_rate=fraud_rate, negative_sample=negative_sample)


def add_feedback(ds: Dataset, path: Path, weight: float) -> Dataset:
    """Adds payments that analysts answered for (downloaded from the ML monitoring page) to the training rows.

    Validation and test stay as they are: analysts only see payments that already looked suspicious, so tuning or
    measuring on their answers would misstate the false-positive rate. Each row counts `weight` times, because a few
    real decisions would vanish among a hundred thousand generated ones.
    """
    df = pd.read_csv(path)
    missing = [c for c in ALL_FEATURES + ["is_fraud"] if c not in df.columns]
    if missing:
        raise SystemExit(f"{path}: columns missing from the feedback: {', '.join(missing)}")
    if df.empty:
        raise SystemExit(f"{path}: no reviewed payments in it yet")
    numbers = df[NUMERIC_FEATURES].apply(pd.to_numeric, errors="coerce")
    if not np.isfinite(numbers).all(axis=None) or df[CATEGORICAL_FEATURES].isna().any(axis=None) or not df["is_fraud"].isin([0, 1]).all():
        raise SystemExit(f"{path}: the feedback has an empty or invalid value")
    df[NUMERIC_FEATURES] = numbers
    y = df["is_fraud"].to_numpy(dtype=int)
    train = Split(pd.concat([ds.train.X, df[ALL_FEATURES]], ignore_index=True), np.r_[ds.train.y, y],
                  np.r_[ds.train.w, np.full(len(y), float(weight))])
    return replace(ds, train=train, feedback={"rows": len(y), "fraud": int(y.sum()), "weight": weight})


# ---------------------------------------------------------------- models

def scaled_preprocessor() -> ColumnTransformer:
    return ColumnTransformer([
        ("num", StandardScaler(), NUMERIC_FEATURES),
        ("cat", OneHotEncoder(handle_unknown="ignore"), CATEGORICAL_FEATURES),
    ])


def tree_preprocessor() -> ColumnTransformer:
    # Trees do not need scaling; raw values keep SHAP contributions tied to readable numbers.
    return ColumnTransformer([
        ("num", "passthrough", NUMERIC_FEATURES),
        ("cat", OneHotEncoder(handle_unknown="ignore", sparse_output=False), CATEGORICAL_FEATURES),
    ], verbose_feature_names_out=False)


class IsolationForestScorer:
    """Wraps an Isolation Forest so it exposes predict_proba-like scores in [0, 1]."""

    def __init__(self, contamination: float):
        self.pipeline = Pipeline([
            ("prep", scaled_preprocessor()),
            ("iso", IsolationForest(n_estimators=200, contamination=contamination, random_state=42)),
        ])
        self.low, self.high = 0.0, 1.0

    def fit(self, X: pd.DataFrame, y=None, **_):
        self.pipeline.fit(X)
        raw = -self.pipeline.score_samples(X)  # higher = more anomalous
        self.low, self.high = np.percentile(raw, 1), np.percentile(raw, 99.9)
        return self

    def predict_proba(self, X: pd.DataFrame) -> np.ndarray:
        p = np.clip((-self.pipeline.score_samples(X) - self.low) / (self.high - self.low), 0, 1)
        return np.column_stack([1 - p, p])


def candidates(fraud_rate: float) -> dict:
    return {
        "logistic_regression": Pipeline([
            ("prep", scaled_preprocessor()),
            ("clf", LogisticRegression(max_iter=2000, class_weight="balanced")),
        ]),
        "random_forest": Pipeline([
            ("prep", scaled_preprocessor()),
            ("clf", RandomForestClassifier(n_estimators=300, min_samples_leaf=3, class_weight="balanced_subsample",
                                           n_jobs=-1, random_state=42)),
        ]),
        "isolation_forest": IsolationForestScorer(contamination=max(min(fraud_rate, 0.5), 0.001)),
        "lightgbm": Pipeline([
            ("prep", tree_preprocessor()),
            ("clf", LGBMClassifier(n_estimators=400, learning_rate=0.05, num_leaves=31, min_child_samples=20,
                                   subsample=0.8, subsample_freq=1, colsample_bytree=0.8, reg_lambda=1.0,
                                   class_weight="balanced", random_state=42, n_jobs=-1, verbose=-1)),
        ]),
    }


def fit(name: str, model, split: Split):
    if name == "isolation_forest":
        return model.fit(split.X)
    return model.fit(split.X, split.y, clf__sample_weight=split.w)


# ---------------------------------------------------------------- threshold + metrics

def threshold_for_fpr(y: np.ndarray, scores: np.ndarray, w: np.ndarray, target_fpr: float) -> float:
    """Lowest threshold (so highest recall) whose weighted false-positive rate on (y, scores) is <= target_fpr."""
    neg_scores, neg_w = scores[y == 0], w[y == 0]
    order = np.argsort(-neg_scores, kind="stable")
    s, cum = neg_scores[order], np.cumsum(neg_w[order]) / neg_w.sum()
    allowed = np.searchsorted(cum, target_fpr, side="right")  # negatives we may flag
    if allowed >= len(s):
        return float(np.min(scores))
    # Flag everything strictly above the first negative we may not flag (ties stay unflagged).
    return float(np.nextafter(s[allowed], np.inf))


def evaluate(name: str, split: Split, scores: np.ndarray, threshold: float) -> dict:
    y, w = split.y, split.w
    pred = scores >= threshold
    tp, fp = w[(y == 1) & pred].sum(), w[(y == 0) & pred].sum()
    fn, tn = w[(y == 1) & ~pred].sum(), w[(y == 0) & ~pred].sum()
    precision = tp / (tp + fp) if tp + fp else 0.0
    recall = tp / (tp + fn) if tp + fn else 0.0
    return {
        "model": name,
        "threshold": round(float(threshold), 6),
        "accuracy": round((tp + tn) / (tp + tn + fp + fn), 4),
        "precision": round(precision, 4),
        "recall": round(recall, 4),
        "f1": round(2 * precision * recall / (precision + recall), 4) if precision + recall else 0.0,
        "pr_auc": round(average_precision_score(y, scores, sample_weight=w), 4),
        "roc_auc": round(roc_auc_score(y, scores, sample_weight=w), 4),
        "false_positive_rate": round(fp / (fp + tn), 4) if fp + tn else 0.0,
        "confusion_matrix": {"tn": int(round(tn)), "fp": int(round(fp)), "fn": int(round(fn)), "tp": int(round(tp))},
    }


# ---------------------------------------------------------------- explanations

def feature_groups(pipeline: Pipeline) -> list[str]:
    """For each column the classifier sees, the original feature it came from (one-hot columns map back)."""
    groups = []
    for col in pipeline.named_steps["prep"].get_feature_names_out():
        groups.append(next((f for f in CATEGORICAL_FEATURES if col.startswith(f + "_")), col))
    return groups


def shap_matrix(pipeline: Pipeline, X: pd.DataFrame, groups: list[str]) -> pd.DataFrame:
    """Exact TreeSHAP values (LightGBM pred_contrib) summed per original feature, in log-odds units."""
    Xt = pipeline.named_steps["prep"].transform(X)
    contrib = pipeline.named_steps["clf"].predict(Xt, pred_contrib=True)[:, :-1]
    return pd.DataFrame(contrib, columns=groups).T.groupby(level=0).sum().T


# ---------------------------------------------------------------- main

def train(ds: Dataset, models_dir: Path, target_fpr: float) -> dict:
    print(f"Source {ds.source}: {ds.rows:,} rows, fraud rate {ds.fraud_rate:.3%}, split {ds.split}")
    print(f"Train {len(ds.train.y):,} / validation {len(ds.val.y):,} / test {len(ds.test.y):,} rows"
          + (f" (legitimate rows sampled at {ds.negative_sample:g})" if ds.negative_sample < 1 else "") + "\n")

    results, fitted, val_scores, baseline = [], {}, {}, None
    for name, model in candidates(ds.fraud_rate).items():
        model = fit(name, model, ds.train)
        fitted[name] = model
        val_scores[name] = model.predict_proba(ds.val.X)[:, 1]
        threshold = threshold_for_fpr(ds.val.y, val_scores[name], ds.val.w, target_fpr)
        test_scores = model.predict_proba(ds.test.X)[:, 1]
        result = evaluate(name, ds.test, test_scores, threshold)
        result["validation_recall"] = evaluate(name, ds.val, val_scores[name], threshold)["recall"]
        at_default = evaluate(name, ds.test, test_scores, DEFAULT_THRESHOLD)
        result["at_default_threshold"] = {k: at_default[k] for k in
                                          ("threshold", "precision", "recall", "false_positive_rate", "confusion_matrix")}
        if name == BASELINE_MODEL:
            baseline = {**at_default, "model": f"{name} @ {DEFAULT_THRESHOLD}"}
        results.append(result)

    header = f"{'model':<22}{'threshold':>10}{'precision':>10}{'recall':>8}{'f1':>8}{'pr_auc':>8}{'fpr':>8}"
    print(header + "\n" + "-" * len(header))
    for r in [baseline] + results:
        print(f"{r['model']:<22}{r['threshold']:>10.4g}{r['precision']:>10}{r['recall']:>8}{r['f1']:>8}"
              f"{r['pr_auc']:>8}{r['false_positive_rate']:>8}")

    supervised = [r for r in results if r["model"] != "isolation_forest"]
    best = max(supervised, key=lambda r: (r["validation_recall"], r["pr_auc"]))
    name, pipeline = best["model"], fitted[best["model"]]
    version = f"{name}-{datetime.now(timezone.utc):%Y%m%d%H%M}"
    print(f"\nBest validation recall at <= {target_fpr:.0%} FPR: {name}  ->  saving as {version}")

    # Class weighting inflates scores; map them back to observed fraud rates (fitted on validation only).
    calibrator = IsotonicRegression(out_of_bounds="clip", y_min=0, y_max=1)
    calibrator.fit(val_scores[name], ds.val.y, sample_weight=ds.val.w)

    explainable = name == "lightgbm"
    if not explainable:
        print("Note: only LightGBM explains its predictions; with this model payments show no model reasons.")
    groups = feature_groups(pipeline) if explainable else None
    importance = None
    if explainable:
        sample = ds.test.X.sample(min(5000, len(ds.test.X)), random_state=42)
        importance = shap_matrix(pipeline, sample, groups).abs().mean().sort_values(ascending=False)
        importance = [{"feature": f, "mean_abs_shap": round(float(v), 4)} for f, v in importance.items()]

    models_dir.mkdir(parents=True, exist_ok=True)
    joblib.dump({"pipeline": pipeline, "version": version, "features": ALL_FEATURES, "threshold": best["threshold"],
                 "calibrator": calibrator, "explainable": explainable, "feature_groups": groups},
                models_dir / "fraud_model.joblib")
    metrics = {
        "selected": name,
        "version": version,
        "threshold": best["threshold"],
        "target_fpr": target_fpr,
        "selection": f"highest validation recall at <= {target_fpr:.0%} false-positive rate, ties by PR-AUC",
        "dataset": {"source": ds.source, "rows": ds.rows, "fraud_rate": round(ds.fraud_rate, 5), "split": ds.split,
                    "negative_sample": ds.negative_sample, "analyst_feedback": ds.feedback},
        "trained_at": datetime.now(timezone.utc).isoformat(),
        "test_rows": int(len(ds.test.y)),
        "baseline": baseline,
        "results": results,
        "explainability": "exact TreeSHAP (LightGBM pred_contrib), top 3 per prediction" if explainable else None,
        "global_importance": importance,
    }
    (models_dir / "metrics.json").write_text(json.dumps(metrics, indent=2))
    print(f"Saved {models_dir / 'fraud_model.joblib'} and {models_dir / 'metrics.json'}")
    return metrics


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", choices=["auto", "paysim", "synthetic"], default="auto")
    parser.add_argument("--data", help="CSV path (defaults: datasets/paysim.csv or datasets/synthetic_transactions.csv)")
    parser.add_argument("--negative-sample", type=float, default=0.1,
                        help="PaySim only: fraction of legitimate rows kept (metrics are re-weighted)")
    parser.add_argument("--feedback", type=Path, help="CSV of analysts' decisions, downloaded from the ML monitoring page")
    parser.add_argument("--feedback-weight", type=float, default=20, help="how many ordinary rows one decision counts for")
    parser.add_argument("--target-fpr", type=float, default=0.01)
    parser.add_argument("--models-dir", default=str(ML_DIR / "models"))
    args = parser.parse_args()
    ds = load_dataset(args.source, args.data, args.negative_sample)
    if args.feedback:
        ds = add_feedback(ds, args.feedback, args.feedback_weight)
        print(f"Learning from {ds.feedback['rows']} analyst decisions ({ds.feedback['fraud']} fraud) as well")
    train(ds, Path(args.models_dir), args.target_fpr)


if __name__ == "__main__":
    main()
