FROM python:3.12-slim
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY training ./training
COPY api ./api
# Train on synthetic data at build time so the container always has a model.
RUN python training/generate_data.py && python training/train.py
EXPOSE 8000
CMD ["uvicorn", "api.main:app", "--host", "0.0.0.0", "--port", "8000"]
