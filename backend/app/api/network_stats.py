"""Public-readable aggregate network counters.

Surface: GET /network/stats — used by the dashboard to render a "live network"
panel. Returns counts only, no per-user data, safe for unauthenticated reads.
"""

from __future__ import annotations

from datetime import UTC, datetime, timedelta

from fastapi import APIRouter
from sqlalchemy import func, select

from app.deps import DbSession
from app.models import Device, Job, JobState, LedgerEntry, Task, TaskState, User


router = APIRouter(prefix="/network", tags=["network"])


@router.get("/stats")
async def network_stats(db: DbSession) -> dict:
    last_24h = datetime.now(UTC) - timedelta(hours=24)

    # System accounts (demo seed, network calibration) are not people.
    users_total = await db.scalar(
        select(func.count(User.id)).where(
            User.email.not_like("%@vylexai.example"), User.email.not_like("%@vylexai.invalid")
        )
    ) or 0
    devices_total = await db.scalar(select(func.count(Device.id))) or 0
    devices_active_24h = (
        await db.scalar(
            select(func.count(Device.id)).where(Device.last_heartbeat_at >= last_24h)
        )
    ) or 0
    jobs_pending = (
        await db.scalar(
            select(func.count(Job.id)).where(Job.state == JobState.PENDING)
        )
    ) or 0
    jobs_done = (
        await db.scalar(
            select(func.count(Job.id)).where(Job.state == JobState.DONE)
        )
    ) or 0
    tasks_completed = (
        await db.scalar(
            select(func.count(Task.id)).where(Task.state == TaskState.ACCEPTED)
        )
    ) or 0
    bsai_paid_to_providers = (
        await db.scalar(
            select(func.coalesce(func.sum(LedgerEntry.amount_bsai), 0)).where(
                LedgerEntry.kind == "reward"
            )
        )
    ) or 0

    return {
        "users_total": int(users_total),
        "devices_total": int(devices_total),
        "devices_active_24h": int(devices_active_24h),
        "jobs_pending": int(jobs_pending),
        "jobs_done": int(jobs_done),
        "tasks_completed": int(tasks_completed),
        "bsai_paid_to_providers": float(bsai_paid_to_providers),
        "as_of": datetime.now(UTC).isoformat(),
    }
