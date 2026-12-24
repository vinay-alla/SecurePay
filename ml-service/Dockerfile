FROM python:3.12-slim
WORKDIR /app
# LightGBM needs the OpenMP runtime, which the slim image does not include.
RUN apt-get update && apt-get install -y --no-install-recommends libgomp1 && rm -rf /var/lib/apt/lists/*
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY training ./training
COPY api ./api
# The container always has a model: a committed one from pretrained/ (how a PaySim model reaches the live site, because
# the dataset is too large for GitHub), otherwise one trained here, on datasets/paysim.csv if present or synthetic data.
COPY datasets ./datasets
COPY pretrained ./pretrained
RUN if [ -f pretrained/fraud_model.joblib ]; then cp -r pretrained models; else python training/train.py; fi
EXPOSE 8000
# Several workers: one Python process serves one prediction at a time, and 50 concurrent users queued on a
# single worker (see documentation/performance.md). PORT is set by hosts such as Render.
ENV WEB_CONCURRENCY=2
CMD ["sh", "-c", "uvicorn api.main:app --host 0.0.0.0 --port ${PORT:-8000} --workers ${WEB_CONCURRENCY}"]
