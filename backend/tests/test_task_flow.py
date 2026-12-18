"""Integration test for task distribution + calibration feeder (VYLEX-26/27).

Needs a throwaway Postgres; skipped unless TEST_DATABASE_URL is set, e.g.
    docker run -d --rm -p 55432:5432 -e POSTGRES_USER=vylex -e POSTGRES_PASSWORD=vylex postgres:16-alpine
    TEST_DATABASE_URL=postgresql+asyncpg://vylex:vylex@localhost:55432/vylex pytest tests/test_task_flow.py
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


@pytest.mark.asyncio
async def test_task_flow() -> None:
    await asyncio.to_thread(subprocess.run, [sys.executable, "-m", "alembic", "upgrade", "head"], check=True)

    import httpx
    from sqlalchemy import func, select, text, update

    from app.core.config import settings
    from app.core.database import SessionLocal
    from app.main import app
    from app.models import Job, LedgerEntry, Task
    from app.ops import feed_calibration as feeder

    async with SessionLocal() as db:
        await db.execute(text("TRUNCATE ledger_entries, tasks, jobs, devices, users CASCADE"))
        await db.commit()

    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://t") as c:

        async def user(email: str) -> dict[str, str]:
            r = await c.post("/auth/register", json={"email": email, "password": "password123"})
            assert r.status_code == 201, r.text
            return {"Authorization": f"Bearer {r.json()['access_token']}"}

        async def nxt(h: dict[str, str], dev: str):
            r = await c.get("/tasks/next", params={"device_id": dev}, headers=h)
            assert r.status_code == 200, r.text
            return r.json()

        async def submit(h, task_id, result_hash):
            return await c.post(
                "/tasks/result", json={"task_id": task_id, "result_hash": result_hash, "exec_time_ms": 60}, headers=h
            )

        async def balance(email: str) -> Decimal:
            async with SessionLocal() as db:
                from app.models import User

                uid = await db.scalar(select(User.id).where(User.email == email))
                return Decimal(
                    await db.scalar(
                        select(func.coalesce(func.sum(LedgerEntry.amount_bsai), 0)).where(LedgerEntry.user_id == uid)
                    )
                )

        a, b = await user("a@example.com"), await user("b@example.com")

        # Feeder: nothing before funding; funding is one-time; budget caps creation.
        await feeder.top_up(dry_run=False)
        await feeder.fund(Decimal("0.01"), "test budget")
        await feeder.fund(Decimal("5"), "second funding must be ignored")
        assert await balance(feeder.ACCOUNT_EMAIL) == Decimal("0.01")
        await feeder.top_up(dry_run=False)  # target 10, budget room 5
        async with SessionLocal() as db:
            assert await db.scalar(select(func.count(Task.id))) == 5
            params = (await db.scalars(select(Job.params))).all()
            assert all(p["calibration"] and p["expected_hash"].startswith("s:df83c0c4 ") for p in params)

        # Known answer: right label is paid at once, wrong label is rejected.
        t = await nxt(a, "device-a1")
        assert t and t["deadline"] and t["input_ref"].startswith("local:")
        sample = t["input_ref"].split(":", 1)[1]
        assert (await submit(a, t["task_id"], feeder.SAMPLES[sample])).status_code == 200
        assert await balance("a@example.com") == Decimal("0.002")
        t2 = await nxt(a, "device-a1")
        assert (await submit(a, t2["task_id"], "s:df83c0c4 wrong")).status_code == 200
        assert await balance("a@example.com") == Decimal("0.002")
        async with SessionLocal() as db:
            states = dict((await db.execute(select(Task.id, Task.state))).all())
            assert str(states[__import__("uuid").UUID(t["task_id"])]) == "accepted"
            assert str(states[__import__("uuid").UUID(t2["task_id"])]) == "rejected"

        # Lease: an expired claim goes back to the queue and to another phone.
        t3 = await nxt(a, "device-a1")
        async with SessionLocal() as db:
            await db.execute(
                update(Task).where(Task.id == __import__("uuid").UUID(t3["task_id"])).values(
                    deadline=datetime.now(UTC) - timedelta(minutes=1)
                )
            )
            await db.commit()
        tb = await nxt(b, "device-b1")
        assert tb["task_id"] == t3["task_id"]
        assert (await submit(a, t3["task_id"], "x")).status_code == 403

        # One replica per device per job: a 3-replica job goes to 3 different phones.
        async with SessionLocal() as db:
            from app.models import User

            owner = await db.scalar(select(User.id).where(User.email == "b@example.com"))
            job = Job(client_user_id=owner, task_type="image_classification", model_ref="m", params={},
                      replication=3, reward_bsai=Decimal("0.002"), state="pending")
            db.add(job)
            await db.flush()
            for _ in range(3):
                db.add(Task(job_id=job.id, input_ref="local:pizza", reward_bsai=Decimal("0.002"), state="pending",
                            created_at=datetime(2000, 1, 1, tzinfo=UTC)))
            await db.commit()
            rep_job = job.id
        got = [await nxt(a, "device-a2"), await nxt(a, "device-a2")]
        assert got[0]["job_id"] == str(rep_job) and got[1]["job_id"] != str(rep_job)
        r2, r3 = await nxt(b, "device-b2"), await nxt(b, "device-b3")
        assert r2["job_id"] == r3["job_id"] == str(rep_job)
        # Majority quorum still works for normal jobs: 2 of 3 agree.
        await submit(a, got[0]["task_id"], "pizza")
        await submit(b, r2["task_id"], "pizza")
        await submit(b, r3["task_id"], "pineapple")
        async with SessionLocal() as db:
            rows = (await db.execute(select(Task.state).where(Task.job_id == rep_job))).scalars().all()
            assert sorted(map(str, rows)) == ["accepted", "accepted", "rejected"]
            assert str(await db.scalar(select(Job.state).where(Job.id == rep_job))) == "done"

        # Fair share cap: a1 has 2 submissions in the last 24 h (its third claim was taken over).
        old = settings.task_daily_cap_per_device
        settings.task_daily_cap_per_device = 2
        try:
            assert await nxt(a, "device-a1") is None
        finally:
            settings.task_daily_cap_per_device = old

        # Claim race: many phones at once never get the same task.
        await feeder.fund(Decimal("1"), "ignored")  # still one-time
        async with SessionLocal() as db:
            from app.models import User

            calib = await db.scalar(select(User.id).where(User.email == feeder.ACCOUNT_EMAIL))
            db.add(LedgerEntry(user_id=calib, amount_bsai=Decimal("1"), kind="payment_test_topup", note="test"))
            await db.commit()
        await feeder.top_up(dry_run=False)
        results = await asyncio.gather(*[nxt(b, f"race-device-{i}") for i in range(12)])
        ids = [r["task_id"] for r in results if r]
        assert ids and len(ids) == len(set(ids))

        # Daily issuance cap.
        async with SessionLocal() as db:
            spent = -Decimal(await db.scalar(select(func.sum(LedgerEntry.amount_bsai)).where(
                LedgerEntry.user_id == calib, LedgerEntry.kind == "payment")))
            assert spent <= feeder.DAILY_CAP

        # Public stats do not count system accounts as users. Accepted: the calibration task on a1,
        # and the two majority replicas on a2 and b2 (VYLEX-36).
        s = (await c.get("/network/stats")).json()
        assert s["users_total"] == 2, s
        assert s["users_with_verified_task"] == 2, s
        assert s["devices_earned_24h"] == 3, s
        assert (s["tasks_completed"], s["tasks_completed_calibration"]) == (3, 1), s
