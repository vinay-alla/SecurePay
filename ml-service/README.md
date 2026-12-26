# SecurePay ML service

Layer 3 of the hybrid fraud engine. The Java backend sends the features of each outgoing transaction to
`POST /predict` and adds up to `ML_MODEL.points` (default 30) to the rule score. If this service is down or
slow (>800 ms), the backend simply scores with rules and behaviour only.

```
training/features.py       feature names shared with the Java RiskEngine
training/paysim.py         maps the public PaySim dataset onto those features
training/generate_data.py  synthetic fallback: imbalanced (2% fraud) with overlapping classes
training/train.py          LR, RF, Isolation Forest and LightGBM; per-model threshold tuning; saves the best
api/main.py                FastAPI app: /predict, /health, /model
api/explain.py             turns SHAP values into readable reasons
datasets/, models/         generated files (git-ignored)
results/metrics.json       the recorded results quoted below; training never touches it
pretrained/                optional: a model committed here is served instead of training during the Docker build
```

## Run

```bash
python -m venv .venv
.venv\Scripts\activate             # macOS/Linux: source .venv/bin/activate
pip install -r requirements-dev.txt
python training/train.py           # PaySim if datasets/paysim.csv exists, else synthetic (generated on demand)
uvicorn api.main:app --port 8000
python -m pytest -q
```

Package versions are pinned exactly in `requirements.txt`, so the same code gives the same model. Training writes the model
and its metrics to `models/`. To make a run the recorded one, copy `models/metrics.json` to `results/metrics.json`.

## Training on PaySim

[PaySim](https://www.kaggle.com/datasets/ealaxi/paysim1) is a public simulation of a month of mobile-money
transactions, built from real logs (6.3 million rows, 0.13% fraud). Download it from Kaggle (a free account is
needed) and save the CSV as `datasets/paysim.csv`; `train.py` picks it up automatically, or force it with
`--source paysim`. The file (about 470 MB) is too large for GitHub, so to put a PaySim model on the live site train it into
`pretrained/` and commit that folder: `python training/train.py --source paysim --models-dir pretrained`. How each column becomes a SecurePay feature is documented at the top of `paysim.py`.

- **Time-based split**: train on the first 60% of hours, tune on the next 20%, test on the last 20%, so the
  model is always judged on transactions that happen after the ones it learnt from.
- **Down-sampling**: only 10% of legitimate rows are kept (`--negative-sample`), and they are re-weighted by 10
  in every metric, so precision and false-positive rate are reported at PaySim's true base rate.
- **Limits**: PaySim has no device, failed-attempt or account-age data, so a PaySim model ignores those
  features and the backend's rules cover them. PaySim fraud almost always empties the sender's balance,
  which makes it easier than real fraud; read high PaySim scores with that in mind.

## Learning from analysts

When an analyst approves or rejects a held payment, or resolves a dispute, that decision labels the payment. Download the
decisions from **ML monitoring → Download decisions**, save the file as `datasets/analyst_feedback.csv` and run
`python training/train.py --feedback datasets/analyst_feedback.csv`.

- The rows join the **training split only**. Analysts see just the payments that already looked suspicious, so tuning the
  threshold or measuring quality on them would misstate the false-positive rate.
- Each decision counts as 20 ordinary rows (`--feedback-weight`); otherwise a handful would vanish among 120,000 others.
- The file holds the model's inputs and the answer, nothing that identifies a person. If a payment was answered for more
  than once, the latest answer counts. "Customer error" and "no action" are left out, because they are not a clear yes or no.
- LightGBM and Random Forest are close, so a few new rows can change which one wins. Only LightGBM gives reasons for each
  payment; training prints a note when another model is chosen.
- Compare `models/metrics.json` with the previous run before serving the new model. On a public demo anybody can act as the
  analyst, so do not train a model you care about on its decisions.

## How a model is chosen

1. Every model is trained on the training split. LightGBM and the forests use class weighting, so the
   2% (or 0.13%) fraud class is not drowned out.
2. Each model's **decision threshold** is tuned on the validation split: the lowest score cut-off that keeps the
   false-positive rate at or below 1% (`--target-fpr`). A bank can only send a small share of honest customers
   to step-up checks, so recall is maximised at that operating point instead of at an arbitrary 0.5.
3. The model with the best validation recall at that point is saved. The test split is used once, for the
   numbers below.
4. Class weighting inflates scores, so an isotonic **calibrator** (fitted on validation) maps the score back
   to an observed fraud rate. `/predict` returns that as `fraud_probability`, plus the raw `score`, the tuned
   `threshold` and `flagged`.

## Explanations

For LightGBM, `/predict` also returns `reasons`: the three features that pushed this prediction most towards
fraud, from exact TreeSHAP values (`pred_contrib=True`, built into LightGBM, so no extra dependency):

```json
"reasons": [
  {"feature": "account_age_days", "label": "Account age", "detail": "30 days old", "shap": 4.583},
  {"feature": "amount_to_avg_ratio", "label": "Amount vs usual spend", "detail": "45.0× the sender's average", "shap": 2.872},
  {"feature": "failed_last_hour", "label": "Recent failures", "detail": "2 failed payments in the last hour", "shap": 2.106}
]
```

SHAP values are in log-odds. The backend shows these next to the rule reasons in the risk panel.

## Results (synthetic data, 40,000 test rows, 2% fraud)

| Model | Threshold | Precision | Recall | F1 | PR-AUC | FPR |
|---|---|---|---|---|---|---|
| *Before: Random Forest @ 0.5* | 0.50 | 0.75 | 0.68 | 0.71 | 0.78 | 0.45% |
| Logistic Regression | tuned | 0.56 | 0.61 | 0.59 | 0.64 | 0.97% |
| Random Forest | tuned | 0.64 | 0.77 | 0.70 | 0.78 | 0.89% |
| Isolation Forest | tuned | 0.47 | 0.39 | 0.43 | 0.42 | 0.91% |
| **LightGBM (in use)** | tuned | 0.64 | **0.78** | 0.71 | **0.79** | 0.88% |

Tuning the threshold for the 1% FPR budget is most of the gain (RF: 0.68 → 0.77 recall); LightGBM adds a bit on
top and is the only one with exact per-prediction explanations. These numbers describe synthetic data only; the
classes overlap on purpose, so they should not be quoted as real-world performance. Retrain on PaySim for numbers
from a public benchmark.
