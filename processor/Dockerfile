# Attune processor image for a Tinfoil confidential CPU container.
# Models are baked in at build time and pinned by sha256, so the attested image contains everything it runs
# and nothing is downloaded at runtime. Base image and Python packages are pinned too (requirements.lock has
# hashes), so a rebuild of the same commit produces the same software.
#
# Build from the processor/ folder:  docker build -t attune-processor .

ARG PYTHON_IMAGE=python:3.12-slim@sha256:d348349087e79cfc52b4a3eda389c62ff9cee8f71f01cafb9e0f4e3e7eb70c14

FROM ${PYTHON_IMAGE} AS models
COPY scripts/download_models.py /tmp/download_models.py
RUN python /tmp/download_models.py /models

FROM ${PYTHON_IMAGE}
ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1 \
    HF_HUB_OFFLINE=1 \
    MODELS_DIR=/models \
    DATA_DIR=/data \
    WHISPER_MODEL=whisper-large-v3-turbo
# Also read at runtime: WEB_BASE, CPU_THREADS (default: all cores), PROCESSOR_TOKEN (a Tinfoil secret).

WORKDIR /app
COPY requirements.lock .
RUN pip install --require-hashes --no-deps -r requirements.lock

RUN groupadd --system --gid 10001 attune \
 && useradd --system --uid 10001 --gid attune --no-create-home --shell /usr/sbin/nologin attune \
 && mkdir -p /data \
 && chown attune:attune /data

COPY --from=models /models /models
COPY attune_processor ./attune_processor

USER 10001:10001
EXPOSE 8080
CMD ["python", "-m", "attune_processor.app"]
