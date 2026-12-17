"""Task distribution + result collection with N-way redundancy.

Flow:
  provider GET /tasks/next  → atomically claim the highest-priority pending Task for this device
  provider POST /tasks/result → submit result hash; if the job has enough submissions, run quorum.

Quorum rule: majority of result_hashes wins. Matching providers get paid (ledger credit),
losing providers are rejected (no payment, no slash in MVP).

Known-answer jobs (job.params["expected_hash"], used by network-calibration jobs):
each submission is settled on its own: equal to the expected hash -> accepted and paid,
anything else -> rejected. No majority needed, so a lone phone still gets paid.

Distribution rules (VYLEX-26):
  - lease: a claimed task carries deadline = now + task_lease_minutes; expired (or legacy
    deadline-less) assigned tasks go back to pending at the start of every /tasks/next.
  - fair share: a device gets at most task_daily_cap_per_device tasks per rolling 24 h.
  - one replica per device per job, so replication > 1 really means different phones.
  - the claim is one UPDATE ... WHERE id = (SELECT ... FOR UPDATE SKIP LOCKED) RETURNING.
"""

from __future__ import annotations

import uuid
from collections import Counter
from datetime import UTC, datetime, timedelta

from fastapi import APIRouter, HTTPException, Query
from sqlalchemy import func, or_, select, update
from sqlalchemy.orm import aliased

from app.core.config import settings
from app.deps import CurrentUser, DbSession
from app.models import Device, Job, JobState, LedgerEntry, Task, TaskState
from app.schemas import TaskOut, TaskResultIn

router = APIRouter(prefix="/tasks", tags=["tasks"])


@router.get("/next", response_model=TaskOut | None)
async def next_task(
    db: DbSession,
    user: CurrentUser,
    device_id: str = Query(min_length=8),
) -> TaskOut | None:
    device = await db.scalar(
        select(Device).where(Device.user_id == user.id, Device.device_id == device_id)
    )
    if device is None:
        # Lazy auto-register on first /tasks/next call so the worker can bootstrap
        # without a separate /device/profile round-trip. Mirrors /worker/heartbeat.
        device = Device(user_id=user.id, device_id=device_id)
        db.add(device)
        await db.flush()

    now = datetime.now(UTC)

    # Lease: give expired (or legacy deadline-less) claims back to the queue.
    await db.execute(
        update(Task)
        .where(
            Task.state == TaskState.ASSIGNED,
            or_(Task.deadline.is_(None), Task.deadline < now),
        )
        .values(state=TaskState.PENDING, device_id=None, deadline=None)
    )

    # Fair share: open claims plus everything this device submitted in the last 24 h.
    taken_24h = await db.scalar(
        select(func.count(Task.id)).where(
            Task.device_id == device.id,
            or_(
                Task.state == TaskState.ASSIGNED,
                Task.submitted_at >= now - timedelta(hours=24),
            ),
        )
    )
    if (taken_24h or 0) >= settings.task_daily_cap_per_device:
        await db.commit()
        return None

    # Claim the oldest pending task of a job this device has not worked on yet.
    candidate, mine = aliased(Task), aliased(Task)
    candidate_id = (
        select(candidate.id)
        .where(
            candidate.state == TaskState.PENDING,
            candidate.job_id.not_in(select(mine.job_id).where(mine.device_id == device.id)),
        )
        .order_by(candidate.created_at)
        .limit(1)
        .with_for_update(skip_locked=True)
        .scalar_subquery()
    )
    claimed_id = await db.scalar(
        update(Task)
        .where(Task.id == candidate_id, Task.state == TaskState.PENDING)
        .values(
            state=TaskState.ASSIGNED,
            device_id=device.id,
            deadline=now + timedelta(minutes=settings.task_lease_minutes),
        )
        .returning(Task.id)
    )
    if claimed_id is None:
        # Nothing to claim (or lost a race). Persist auto-register + lease reclaim.
        await db.commit()
        return None

    task = await db.get(Task, claimed_id, populate_existing=True)
    job = await db.get(Job, task.job_id)
    if job is None:
        raise HTTPException(status_code=500, detail="orphan_task")
    await db.commit()

    return TaskOut(
        task_id=task.id,
        job_id=task.job_id,
        task_type=job.task_type,
        model_ref=job.model_ref,
        input_ref=task.input_ref,
        deadline=task.deadline,
        reward_bsai=task.reward_bsai,
    )


def _credit(db, task: Task, device: Device | None) -> None:
    if device is not None:
        db.add(
            LedgerEntry(
                user_id=device.user_id,
                amount_bsai=task.reward_bsai,
                kind="reward",
                ref_task_id=task.id,
                ref_job_id=task.job_id,
                note="task accepted",
            )
        )


async def _maybe_finalize_job(db, job_id: uuid.UUID) -> None:
    """Settle submissions: known-answer jobs one by one, others by majority once all are in."""
    job = await db.get(Job, job_id)
    tasks = (
        await db.scalars(select(Task).where(Task.job_id == job_id))
    ).all()
    if job is None or not tasks:
        return
    open_tasks = any(t.state in (TaskState.PENDING, TaskState.ASSIGNED) for t in tasks)

    expected = (job.params or {}).get("expected_hash")
    if expected:
        for task in tasks:
            if task.state != TaskState.SUBMITTED:
                continue
            if task.result_hash == expected:
                task.state = TaskState.ACCEPTED
                _credit(db, task, await db.get(Device, task.device_id) if task.device_id else None)
            else:
                task.state = TaskState.REJECTED
        if not open_tasks:
            job.state = JobState.DONE
            job.completed_at = datetime.now(UTC)
        return

    if open_tasks:
        return  # still waiting

    hashes = [t.result_hash for t in tasks if t.result_hash]
    if not hashes:
        return
    winner, _ = Counter(hashes).most_common(1)[0]

    for task in tasks:
        if task.result_hash == winner:
            task.state = TaskState.ACCEPTED
            _credit(db, task, await db.get(Device, task.device_id) if task.device_id else None)
        elif task.state == TaskState.SUBMITTED:
            task.state = TaskState.REJECTED

    job.state = JobState.DONE
    job.completed_at = datetime.now(UTC)


@router.post("/result")
async def submit_result(body: TaskResultIn, db: DbSession, user: CurrentUser) -> dict[str, str]:
    task = await db.get(Task, body.task_id)
    if task is None:
        raise HTTPException(status_code=404, detail="task_not_found")
    if task.state != TaskState.ASSIGNED:
        raise HTTPException(status_code=409, detail="task_not_assigned")

    # ownership check: the device on the task must belong to this user
    device = await db.get(Device, task.device_id) if task.device_id else None
    if device is None or device.user_id != user.id:
        raise HTTPException(status_code=403, detail="not_your_task")

    task.output_ref = body.output_ref
    task.result_hash = body.result_hash
    task.exec_time_ms = body.exec_time_ms
    task.state = TaskState.SUBMITTED
    task.submitted_at = datetime.now(UTC)

    await _maybe_finalize_job(db, task.job_id)
    await db.commit()
    return {"status": "accepted"}
