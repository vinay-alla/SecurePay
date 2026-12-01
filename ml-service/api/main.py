"""SecurePay ML service.

POST /predict  -> fraud probability for one transaction's features
GET  /health   -> liveness and whether a model is loaded
GET  /model    -> version and evaluation metrics of the loaded model

Run from the ml-service folder:  uvicorn api.main:app --port 8000
"""
import json
import os
from pathlib import Path
from typing import Literal

import joblib
import pandas as pd
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field

MODELS_DIR = Path(os.getenv("MODELS_DIR", Path(__file__).resolve().parent.parent / "models"))

app = FastAPI(title="SecurePay ML service", version="0.1.0")
_model: dict | None = None


def load_model() -> dict | None:
    global _model
    path = MODELS_DIR / "fraud_model.joblib"
    _model = joblib.load(path) if path.exists() else None
    if _model is not None:
        # Training used every core (n_jobs=-1); for one row at a time, spinning up a thread pool per request
        # costs more than the prediction itself, so serve on a single thread.
        clf = _model["pipeline"].named_steps.get("clf")
        if hasattr(clf, "n_jobs"):
            clf.n_jobs = 1
    return _model


load_model()


class Features(BaseModel):
    amount: float = Field(gt=0)
    avg_amount: float = Field(ge=0)
    amount_to_avg_ratio: float = Field(ge=0)
    history_count: int = Field(ge=0)
    txn_count_10min: int = Field(ge=0)
    failed_last_hour: int = Field(ge=0)
    account_age_days: int = Field(ge=0)
    new_device: Literal[0, 1]
    new_beneficiary: Literal[0, 1]
    hour: int = Field(ge=0, le=23)
    balance_ratio: float = Field(ge=0)
    type: str
    category: str


class Prediction(BaseModel):
    fraud_probability: float
    model_version: str


@app.get("/health")
def health() -> dict:
    return {"status": "ok", "model_loaded": _model is not None}


@app.get("/model")
def model_info() -> dict:
    if _model is None:
        raise HTTPException(503, "No model trained yet. Run training/train.py first.")
    metrics_path = MODELS_DIR / "metrics.json"
    metrics = json.loads(metrics_path.read_text()) if metrics_path.exists() else None
    return {"version": _model["version"], "features": _model["features"], "metrics": metrics}


@app.post("/predict", response_model=Prediction)
def predict(features: Features) -> Prediction:
    if _model is None:
        # The Java backend treats this as "ML unavailable" and falls back to rules only.
        raise HTTPException(503, "No model trained yet. Run training/train.py first.")
    row = pd.DataFrame([features.model_dump()])[_model["features"]]
    probability = float(_model["pipeline"].predict_proba(row)[0, 1])
    return Prediction(fraud_probability=round(probability, 4), model_version=_model["version"])
