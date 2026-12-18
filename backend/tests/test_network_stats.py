"""GET /network/stats against a real Postgres (VYLEX-36).

Skipped unless TEST_DATABASE_URL is set; see tests/test_task_flow.py for a throwaway database.
"""

from __future__ import annotations

import asyncio
import os
import subprocess
import sys
from datetime import UTC, datetime, timedelta
from decimal import Decimal

import pytest

URL = os.environ.get("TEST_DATABASE_URL")
pytestmark = pytest.mark.skipif(not URL, reason="TEST_DATABASE_URL not set")
if URL:
    os.environ["DATABASE_URL"] = URL

EXISTING_KEYS = {
    "users_total", "devices_total", "devices_active_24h", "jobs_pending", "jobs_done",
    "tasks_completed", "bsai_paid_to_providers", "as_of",
}
NEW_KEYS = {"devices_active_7d", "devices_earned_24h", "users_with_verified_task", "tasks_completed_calibration"}


@pytest.mark.asyncio
async def test_network_stats() -> None:
    await asyncio.to_thread(subprocess.run, [sys.executable, "-m", "alembic", "upgrade", "head"], check=True)

    import httpx
    from sqlalchemy import text

    from app.core.database import SessionLocal
    from app.main import app
    from app.models import Device, Job, LedgerEntry, Task, User

    now = datetime.now(UTC)
    reward = Decimal("0.002")

    def ago(delta: timedelta) -> datetime:
        return now - delta

    async with SessionLocal() as db:
        await db.execute(text("TRUNCATE ledger_entries, tasks, jobs, devices, users CASCADE"))

        def person(email: str) -> User:
            u = User(email=email, password_hash="x")
            db.add(u)
            return u

        alice, bob, _carol = person("alice@example.com"), person("bob@example.com"), person("carol@example.com")
        demo, calib = person("demo@vylexai.example"), person("network-calibration@vylexai.invalid")
        await db.flush()

        def device(owner: User, dev_id: str, heartbeat: timedelta | None, created: datetime = now) -> Device:
            d = Device(user_id=owner.id, device_id=dev_id, created_at=created,
                       last_heartbeat_at=ago(heartbeat) if heartbeat is not None else None)
            db.add(d)
            return d

        a_phone = device(alice, "alice-phone", timedelta(hours=1))
        a_old = device(alice, "alice-old-phone", timedelta(days=3))
        # Twin rows from the pre-VYLEX-33 first-start race: same owner, same second, two random
        # install IDs, no model. Nothing tells them apart from a second phone, so both count.
        first_start = ago(timedelta(days=20))
        device(alice, "twin-1", None, first_start)
        device(alice, "twin-2", None, first_start)
        b_phone = device(bob, "bob-phone", timedelta(days=10))
        demo_phone = device(demo, "demo-phone", timedelta(minutes=1))
        calib_phone = device(calib, "calib-phone", timedelta(minutes=1))
        await db.flush()

        def job(owner: User, state: str, params: dict) -> Job:
            j = Job(client_user_id=owner.id, task_type="image_classification", model_ref="m",
                    params=params, replication=1, reward_bsai=reward, state=state)
            db.add(j)
            return j

        calib_params = {"calibration": True, "sample": "pizza", "expected_hash": "s:df83c0c4 pizza"}
        j_calib_alice = job(calib, "done", calib_params)
        j_calib_system = job(calib, "done", calib_params)
        j_normal_old = job(demo, "done", {"sample": "pizza", "demo": True})
        j_not_calib = job(demo, "done", {"calibration": False})
        j_demo_system = job(demo, "done", {"demo": True})
        j_open = job(demo, "pending", {})
        await db.flush()

        def task(j: Job, d: Device | None, state: str, submitted: timedelta | None) -> None:
            t = Task(job_id=j.id, device_id=d.id if d else None, input_ref="local:pizza", reward_bsai=reward,
                     state=state, submitted_at=ago(submitted) if submitted is not None else None)
            db.add(t)
            if state == "accepted":
                db.add(LedgerEntry(user_id=d.user_id, amount_bsai=reward, kind="reward", ref_job_id=j.id))

        task(j_calib_alice, a_phone, "accepted", timedelta(hours=2))
        task(j_normal_old, a_old, "accepted", timedelta(days=3))
        task(j_not_calib, a_phone, "accepted", timedelta(days=2))
        task(j_calib_system, calib_phone, "accepted", timedelta(minutes=5))
        task(j_demo_system, demo_phone, "accepted", timedelta(minutes=5))
        task(j_open, b_phone, "rejected", timedelta(hours=1))
        task(j_open, b_phone, "assigned", None)
        task(j_open, None, "pending", None)
        await db.commit()

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://t") as c:
        r = await c.get("/network/stats")
    assert r.status_code == 200, r.text
    s = r.json()

    assert set(s) == EXISTING_KEYS | NEW_KEYS, s
    assert datetime.fromisoformat(s["as_of"]) >= now
    del s["as_of"]
    assert s == {
        "users_total": 3,  # alice, bob, carol; system accounts are not people
        "devices_total": 5,  # alice 4 (twins count as two), bob 1; system devices left out
        "devices_active_24h": 1,  # alice-phone
        "devices_active_7d": 2,  # + alice-old-phone
        "devices_earned_24h": 1,  # alice-phone; bob's task was rejected, system devices left out
        "users_with_verified_task": 1,  # alice
        "jobs_pending": 1,
        "jobs_done": 5,
        "tasks_completed": 5,  # every accepted task, system devices and calibration included
        "tasks_completed_calibration": 2,  # params.calibration == true only
        "bsai_paid_to_providers": 0.01,
    }
