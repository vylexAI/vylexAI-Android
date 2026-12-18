"""Shared test setup."""

from __future__ import annotations

import sys

import pytest


@pytest.fixture(autouse=True)
async def _release_db_connections():
    """Each test runs in its own event loop; pooled asyncpg connections must not outlive it."""
    yield
    database = sys.modules.get("app.core.database")
    if database is not None:
        await database.engine.dispose()
