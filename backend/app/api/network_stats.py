"""Public-readable aggregate network counters.

Surface: GET /network/stats, read by vylexai.com and a daily report cron. Returns counts
only, no per-user data, safe for unauthenticated reads.

Existing keys keep their meaning (callers depend on them); new keys are only added.

  users_total                  accounts of people (system accounts excluded)
  devices_total                device rows owned by people
  devices_active_24h           ... with a heartbeat in the last 24 h
  devices_active_7d            ... with a heartbeat in the last 7 days
  devices_earned_24h           ... with an accepted task submitted in the last 24 h
  users_with_verified_task     people owning a device with at least one accepted task
  jobs_pending / jobs_done     jobs in that state
  tasks_completed              all accepted tasks, calibration included
  tasks_completed_calibration  accepted tasks of network-calibration jobs (params.calibration = true)
  bsai_paid_to_providers       sum of all reward ledger entries
  as_of                        server time of the snapshot (UTC, ISO 8601)

System accounts (demo seed `@vylexai.example`, network calibration `@vylexai.invalid`) are
not people: they and their devices are left out of every user and device count.

A device row is one app install, not one physical phone. App versions before VYLEX-33 could
register the same phone twice on first start (two random install IDs; 5 of 25 rows on
2026-12-17). Nothing stored per row identifies the hardware (the app never sends a model or
fingerprint, and Play Integrity tokens are not kept), so such twins cannot be told apart
from a second phone on the same account and are counted as rows.
"""

from __future__ import annotations

from datetime import UTC, datetime, timedelta

from fastapi import APIRouter
from sqlalchemy import and_, distinct, func, select

from app.deps import DbSession
from app.models import Device, Job, JobState, LedgerEntry, Task, TaskState, User

router = APIRouter(prefix="/network", tags=["network"])

SYSTEM_EMAIL_PATTERNS = ("%@vylexai.example", "%@vylexai.invalid")


def _is_person():
    return and_(*(User.email.not_like(p) for p in SYSTEM_EMAIL_PATTERNS))


def _accepted_by_people(count):
    """`count` over accepted tasks done on devices that belong to people."""
    return (
        select(count)
        .select_from(Task)
        .join(Device, Device.id == Task.device_id)
        .join(User, User.id == Device.user_id)
        .where(Task.state == TaskState.ACCEPTED, _is_person())
    )


@router.get("/stats")
async def network_stats(db: DbSession) -> dict:
    now = datetime.now(UTC)
    last_24h, last_7d = now - timedelta(hours=24), now - timedelta(days=7)

    users_total = await db.scalar(select(func.count(User.id)).where(_is_person())) or 0

    devices_total, devices_active_24h, devices_active_7d = (
        await db.execute(
            select(
                func.count(Device.id),
                func.count(Device.id).filter(Device.last_heartbeat_at >= last_24h),
                func.count(Device.id).filter(Device.last_heartbeat_at >= last_7d),
            )
            .join(User, User.id == Device.user_id)
            .where(_is_person())
        )
    ).one()

    devices_earned_24h = await db.scalar(
        _accepted_by_people(func.count(distinct(Task.device_id))).where(Task.submitted_at >= last_24h)
    ) or 0
    users_with_verified_task = await db.scalar(_accepted_by_people(func.count(distinct(Device.user_id)))) or 0

    jobs_pending = await db.scalar(select(func.count(Job.id)).where(Job.state == JobState.PENDING)) or 0
    jobs_done = await db.scalar(select(func.count(Job.id)).where(Job.state == JobState.DONE)) or 0
    tasks_completed = await db.scalar(select(func.count(Task.id)).where(Task.state == TaskState.ACCEPTED)) or 0
    tasks_completed_calibration = await db.scalar(
        select(func.count(Task.id))
        .join(Job, Job.id == Task.job_id)
        .where(Task.state == TaskState.ACCEPTED, Job.params.contains({"calibration": True}))
    ) or 0
    bsai_paid_to_providers = await db.scalar(
        select(func.coalesce(func.sum(LedgerEntry.amount_bsai), 0)).where(LedgerEntry.kind == "reward")
    ) or 0

    return {
        "users_total": int(users_total),
        "devices_total": int(devices_total),
        "devices_active_24h": int(devices_active_24h),
        "devices_active_7d": int(devices_active_7d),
        "devices_earned_24h": int(devices_earned_24h),
        "users_with_verified_task": int(users_with_verified_task),
        "jobs_pending": int(jobs_pending),
        "jobs_done": int(jobs_done),
        "tasks_completed": int(tasks_completed),
        "tasks_completed_calibration": int(tasks_completed_calibration),
        "bsai_paid_to_providers": float(bsai_paid_to_providers),
        "as_of": now.isoformat(),
    }
