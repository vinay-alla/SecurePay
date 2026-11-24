"""Feature schema shared by training and the API.

These names must match what the Java RiskEngine sends to POST /predict
(see backend/src/main/java/com/securepay/fraud/RiskEngine.java).
"""

NUMERIC_FEATURES = [
    "amount",
    "avg_amount",
    "amount_to_avg_ratio",
    "history_count",
    "txn_count_10min",
    "failed_last_hour",
    "account_age_days",
    "new_device",
    "new_beneficiary",
    "hour",
    "balance_ratio",
]

CATEGORICAL_FEATURES = ["type", "category"]

ALL_FEATURES = NUMERIC_FEATURES + CATEGORICAL_FEATURES

TYPES = ["TRANSFER", "WITHDRAWAL"]
CATEGORIES = [
    "TRANSFER", "FOOD", "SHOPPING", "EDUCATION", "TRANSPORT", "ENTERTAINMENT",
    "HEALTHCARE", "UTILITIES", "RENT", "SALARY", "OTHER",
]
