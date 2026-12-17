"""Network-calibration task feeder (VYLEX-27).

Keeps a small, budget-capped queue of known-answer image classifications so every
active phone gets work. Each job is replication 1 on a bundled sample (`local:<id>`,
the only input the released app can run) and carries the expected result hash, so
it is paid only when the phone returns the right label (see app/api/tasks.py).

Budget: jobs are paid from the "network-calibration" system account, which is funded
once with an explicit adjustment (`--fund`). The feeder stops when that balance, or
today's issuance cap, runs out.

Run inside the app container:
    python -m app.ops.feed_calibration --fund 20 --note "calibration budget, approved by Ash, 2026-12-17"
    python -m app.ops.feed_calibration            # one top-up run (cron, every 30 min)
    python -m app.ops.feed_calibration --dry-run  # print what it would do
Kill switch: remove /etc/cron.d/vylex-calibration-feeder on the host.
"""

from __future__ import annotations

import argparse
import asyncio
import uuid
from datetime import UTC, datetime, timedelta
from decimal import Decimal

from sqlalchemy import func, select

from app.core.database import SessionLocal
from app.models import Device, Job, JobState, LedgerEntry, Task, TaskState, User

ACCOUNT_EMAIL = "network-calibration@vylexai.invalid"
TASK_TYPE = "image_classification"
MODEL_REF = "mobilenet_v1_quant"
REWARD = Decimal("0.002")
DAILY_CAP = Decimal("0.6")  # BSAI issued per UTC day, at most (300 tasks)
PER_ACTIVE_DEVICE, MIN_PENDING, MAX_PENDING = 6, 10, 60
# Bundled sample -> the label MobileNet returns for it on every device seen so far.
# Only clear, high-confidence images; "sunflower" (-> daisy) and "tabby" (-> grey fox)
# are left out because low-confidence labels may differ between chipsets.
SAMPLES = {
    "espresso": "s:df83c0c4 espresso",
    "pizza": "s:df83c0c4 pizza",
    "retriever": "s:df83c0c4 golden retriever",
}


async def _account(db) -> User:
    user = await db.scalar(select(User).where(User.email == ACCOUNT_EMAIL))
    if user is None:
        user = User(email=ACCOUNT_EMAIL, password_hash="!system!" + uuid.uuid4().hex)  # cannot log in
        db.add(user)
        await db.flush()
    return user


async def fund(amount: Decimal, note: str) -> None:
    async with SessionLocal() as db:
        user = await _account(db)
        already = await db.scalar(
            select(func.count(LedgerEntry.id)).where(
                LedgerEntry.user_id == user.id, LedgerEntry.kind == "adjustment"
            )
        )
        if already:
            print(f"already funded ({already} adjustment entries); nothing done")
            return
        db.add(LedgerEntry(user_id=user.id, amount_bsai=amount, kind="adjustment", note=note[:255]))
        await db.commit()
        print(f"funded {ACCOUNT_EMAIL} with {amount} BSAI ({note})")


async def top_up(dry_run: bool) -> None:
    now = datetime.now(UTC)
    day_start = now.replace(hour=0, minute=0, second=0, microsecond=0)
    async with SessionLocal() as db:
        user = await db.scalar(select(User).where(User.email == ACCOUNT_EMAIL))
        if user is None:
            print("no calibration account yet; run with --fund first")
            return
        balance = Decimal(
            await db.scalar(
                select(func.coalesce(func.sum(LedgerEntry.amount_bsai), 0)).where(LedgerEntry.user_id == user.id)
            )
        )
        spent_today = -Decimal(
            await db.scalar(
                select(func.coalesce(func.sum(LedgerEntry.amount_bsai), 0)).where(
                    LedgerEntry.user_id == user.id,
                    LedgerEntry.kind == "payment",
                    LedgerEntry.created_at >= day_start,
                )
            )
        )
        active = await db.scalar(
            select(func.count(Device.id)).where(Device.last_heartbeat_at >= now - timedelta(hours=24))
        ) or 0
        pending = await db.scalar(
            select(func.count(Task.id))
            .join(Job, Job.id == Task.job_id)
            .where(Job.client_user_id == user.id, Task.state == TaskState.PENDING)
        ) or 0
        target = max(MIN_PENDING, min(MAX_PENDING, active * PER_ACTIVE_DEVICE))
        room_budget = int(balance // REWARD)
        room_today = int(max(Decimal(0), DAILY_CAP - spent_today) // REWARD)
        n = max(0, min(target - pending, room_budget, room_today))
        print(
            f"{now:%Y-%m-%d %H:%M}Z balance={balance} spent_today={spent_today} active={active} "
            f"pending={pending} target={target} -> create {n}{' (dry run)' if dry_run else ''}"
        )
        if dry_run or n == 0:
            return

        done_total = await db.scalar(select(func.count(Job.id)).where(Job.client_user_id == user.id)) or 0
        names = list(SAMPLES)
        for i in range(n):
            sample = names[(done_total + i) % len(names)]
            job = Job(
                client_user_id=user.id,
                task_type=TASK_TYPE,
                model_ref=MODEL_REF,
                params={"calibration": True, "sample": sample, "expected_hash": SAMPLES[sample]},
                replication=1,
                reward_bsai=REWARD,
                state=JobState.PENDING,
            )
            db.add(job)
            await db.flush()
            db.add(Task(job_id=job.id, input_ref=f"local:{sample}", reward_bsai=REWARD, state=TaskState.PENDING))
            db.add(
                LedgerEntry(
                    user_id=user.id,
                    amount_bsai=-REWARD,
                    kind="payment",
                    ref_job_id=job.id,
                    note=f"calibration:{sample}",
                )
            )
        await db.commit()


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--fund", type=Decimal, help="one-time budget credit for the calibration account")
    ap.add_argument("--note", default="calibration budget")
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args()
    asyncio.run(fund(a.fund, a.note) if a.fund else top_up(a.dry_run))


if __name__ == "__main__":
    main()
