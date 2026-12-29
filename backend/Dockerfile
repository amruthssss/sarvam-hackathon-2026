# NativeGuide backend for Render (spec 13.4): Python 3.12 slim + uv, uvicorn on $PORT.
#
#   docker build -t nativeguide-backend backend          (from the repo root)
#   docker run --rm -e PORT=8000 -p 8000:8000 nativeguide-backend
#
# The image is KEY_MODE=user by default: it holds no Sarvam key, and each request brings
# the person's own key in X-Sarvam-Key. No .env, tests or caches go in (.dockerignore).
FROM python:3.12-slim

# The uv that wrote uv.lock.
COPY --from=ghcr.io/astral-sh/uv:0.13.10 /uv /uvx /bin/

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    UV_COMPILE_BYTECODE=1 \
    UV_NO_CACHE=1 \
    UV_LINK_MODE=copy \
    UV_PYTHON_DOWNLOADS=never \
    UV_PROJECT_ENVIRONMENT=/app/.venv

WORKDIR /app

# Dependencies first, so that a code change does not reinstall them.
COPY pyproject.toml uv.lock .python-version ./
RUN uv sync --frozen --no-dev --no-install-project

COPY src ./src
RUN uv sync --frozen --no-dev

# Run as an unprivileged user that cannot write to the code.
RUN useradd --create-home --uid 10001 nativeguide
USER nativeguide

ENV PATH="/app/.venv/bin:$PATH" \
    KEY_MODE=user

EXPOSE 8000

# Render sets PORT. One process only: sessions live in memory.
CMD ["sh", "-c", "exec uvicorn nativeguide.api.app:get_app --factory --host 0.0.0.0 --port ${PORT:-8000}"]
