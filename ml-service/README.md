# SecurePay ML service

Layer 3 of the hybrid fraud engine. The Java backend sends the features of each outgoing transaction to
`POST /predict` and adds up to `ML_MODEL.points` (default 30) to the rule score. If this service is down or
slow (>800 ms), the backend simply scores with rules and behaviour only.

```
training/features.py       feature names shared with the Java RiskEngine
training/generate_data.py  synthetic, imbalanced (2% fraud) dataset with overlapping classes
training/train.py          compares Logistic Regression, Random Forest and Isolation Forest; saves the best
api/main.py                FastAPI app: /predict, /health, /model
datasets/, models/         generated files (git-ignored)
```

## Run

```bash
python -m venv .venv
.venv\Scripts\activate             # macOS/Linux: source .venv/bin/activate
pip install -r requirements.txt
python training/generate_data.py
python training/train.py
uvicorn api.main:app --port 8000
```

## Reading the results

`train.py` prints precision, recall, F1, PR-AUC, false-positive rate and accuracy for each model and
writes them to `models/metrics.json`. Example run on the synthetic data (15,000 test rows):

| Model | Precision | Recall | F1 | PR-AUC | FPR |
|---|---|---|---|---|---|
| Logistic Regression | 0.20 | 0.93 | 0.33 | 0.67 | 0.074 |
| Random Forest | 0.81 | 0.63 | 0.71 | 0.79 | 0.003 |
| Isolation Forest | 0.22 | 0.64 | 0.32 | 0.42 | 0.048 |

Accuracy is above 92% for every model even though their usefulness differs a lot, which is why it is not used
to choose. The model is picked by PR-AUC. These numbers describe synthetic data only; do not quote them as
real-world performance. Next step: map PaySim columns onto `features.py` and retrain.
