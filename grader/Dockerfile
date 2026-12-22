# Python grader. Build from the repository root (it reads contract/ at startup):
#   docker build -f grader/Dockerfile .
FROM python:3.11-slim
ENV PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1
RUN useradd --system --uid 10001 grader
WORKDIR /srv/grader
COPY grader/requirements.txt .
RUN pip install --no-cache-dir --disable-pip-version-check -r requirements.txt
# Same layout as the repository: app/contract.py looks for ../../contract.
COPY contract/ /srv/contract/
COPY grader/app/ app/
USER grader
EXPOSE 10000
# exec so uvicorn receives the stop signal directly.
CMD ["sh", "-c", "exec uvicorn app.main:app --host 0.0.0.0 --port ${PORT:-10000}"]
