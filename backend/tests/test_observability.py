"""Sentry starts only with SENTRY_DSN set, and then without personal data (VYLEX-34)."""

from __future__ import annotations

import sentry_sdk

from app.core import observability
from app.core.config import settings


def test_no_dsn_is_a_no_op(monkeypatch) -> None:
    monkeypatch.setattr(settings, "sentry_dsn", None)
    assert observability.init_sentry() is False
    monkeypatch.setattr(settings, "sentry_dsn", "")
    assert observability.init_sentry() is False
    assert not sentry_sdk.get_client().is_active()


def test_dsn_starts_sentry_without_pii(monkeypatch) -> None:
    monkeypatch.setattr(settings, "sentry_dsn", "https://public@errors.example.invalid/1")
    monkeypatch.setattr(settings, "env", "prod")
    try:
        assert observability.init_sentry() is True
        opts = sentry_sdk.get_client().options
        assert opts["environment"] == "prod"
        assert opts["send_default_pii"] is False
        assert opts["max_request_body_size"] == "never"
        assert opts["include_local_variables"] is False
    finally:
        sentry_sdk.get_client().close()
        sentry_sdk.init()  # back to a disabled client for the other tests
