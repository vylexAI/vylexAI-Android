"""Error tracking (Sentry SDK; the self-hosted GlitchTip speaks the same protocol).

No-op when the `SENTRY_DSN` env var (`settings.sentry_dsn`) is unset or empty. Called once
from `app/main.py` *before* the FastAPI app is constructed so the SDK can instrument it.

No personal data leaves the server: no IPs, cookies or auth headers (send_default_pii=False),
no request bodies (they carry emails and passwords on /auth/*), and no local variables in
stack frames (a request model's repr would show the same fields).
"""

from __future__ import annotations

import logging

from app.core.config import settings

log = logging.getLogger(__name__)


def init_sentry() -> bool:
    """Start the SDK if a DSN is configured. Returns whether it was started."""
    if not settings.sentry_dsn:
        log.debug("sentry: no DSN, skipping init")
        return False
    try:
        import sentry_sdk
        from sentry_sdk.integrations.fastapi import FastApiIntegration
        from sentry_sdk.integrations.sqlalchemy import SqlalchemyIntegration
        from sentry_sdk.integrations.starlette import StarletteIntegration

        sentry_sdk.init(
            dsn=settings.sentry_dsn,
            environment=settings.env,
            traces_sample_rate=settings.sentry_traces_sample_rate,
            send_default_pii=False,
            max_request_body_size="never",
            include_local_variables=False,
            integrations=[
                StarletteIntegration(transaction_style="endpoint"),
                FastApiIntegration(transaction_style="endpoint"),
                SqlalchemyIntegration(),
            ],
        )
    except Exception as exc:  # never let error tracking stop the coordinator from starting
        log.warning("sentry: init failed: %s", exc)
        return False
    log.info("sentry: initialized for env=%s", settings.env)
    return True
