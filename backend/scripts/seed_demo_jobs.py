"""Seed demo Jobs + Tasks pointing at bundled local samples.

Each Job has 1 Task (replication=1 — works with single-tester demos; majority
quorum still picks the only submitted hash).  input_ref uses the `local:<id>`
scheme that VylexProviderWorker resolves to a bundled sample bitmap.

Idempotent — running twice does not duplicate beyond the existing pending
queue. Caller can pass --count to top up.

Usage (inside vylex-app-1 container):
    python scripts/seed_demo_jobs.py --count 100

Or one-shot from host:
    docker exec -it vylex-app-1 python scripts/seed_demo_jobs.py --count 100
"""

from __future__ import annotations

import argparse
import asyncio
import sys
import uuid
from decimal import Decimal

from sqlalchemy import func, select

from app.core.database import SessionLocal
from app.models import Job, JobState, LedgerEntry, Task, TaskState, User


SAMPLES = ["retriever", "espresso", "pizza", "sunflower", "tabby"]
TASK_TYPE = "image_classification"
MODEL_REF = "mobilenet_v1_quant"
REWARD = Decimal("0.002")


async def main(count: int) -> None:
    async with SessionLocal() as db:
        # Create or find the synthetic "demo" client user that owns these jobs.
        user = await db.scalar(select(User).where(User.email == "demo@vylexai.example"))
        if user is None:
            print("creating demo client user…")
            user = User(
                email="demo@vylexai.example",
                # Random hash — this user can't be logged into; jobs are for
                # provider-side dispatch only.
                password_hash="!demo!" + uuid.uuid4().hex,
            )
            db.add(user)
            await db.flush()
        else:
            print(f"reusing demo user id={user.id}")

        # Top up: only seed the delta needed to reach `count` pending tasks.
        existing_pending = await db.scalar(
            select(func.count(Task.id)).where(Task.state == TaskState.PENDING)
        )
        existing_pending = int(existing_pending or 0)
        gap = max(0, count - existing_pending)
        print(f"existing pending tasks: {existing_pending} · target: {count} · seeding: {gap}")

        for i in range(gap):
            sample_id = SAMPLES[i % len(SAMPLES)]
            job = Job(
                client_user_id=user.id,
                task_type=TASK_TYPE,
                model_ref=MODEL_REF,
                params={"sample": sample_id, "demo": True},
                replication=1,
                reward_bsai=REWARD,
                state=JobState.PENDING,
            )
            db.add(job)
            await db.flush()

            db.add(
                Task(
                    job_id=job.id,
                    input_ref=f"local:{sample_id}",
                    reward_bsai=REWARD,
                    state=TaskState.PENDING,
                )
            )

            # Demo user pays for it. Negative ledger entry so balance can fund
            # the fan-out reward when tasks accept.
            db.add(
                LedgerEntry(
                    user_id=user.id,
                    amount_bsai=-REWARD,
                    kind="payment",
                    ref_job_id=job.id,
                    note=f"demo:{sample_id}",
                )
            )

        await db.commit()
        print(f"done. seeded {gap} new tasks.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--count", type=int, default=100, help="target pending task count")
    args = parser.parse_args()
    asyncio.run(main(args.count))
