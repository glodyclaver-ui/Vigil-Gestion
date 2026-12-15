# Connecteur d'annuaire : petit processus Python, sans port ouvert, utilisateur non-root.
FROM python:3.12-slim
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PIP_NO_CACHE_DIR=1 PIP_DISABLE_PIP_VERSION_CHECK=1
WORKDIR /app
RUN useradd --uid 10002 --no-create-home --shell /usr/sbin/nologin connecteur
COPY requirements.txt .
RUN pip install -r requirements.txt
COPY --chown=connecteur:connecteur connecteur ./connecteur
USER connecteur
ENTRYPOINT ["python", "-m", "connecteur.main"]
