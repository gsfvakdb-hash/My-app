"""Sequential per-user job worker with stuck-job recovery and retention cleanup."""

from __future__ import annotations

import logging
import threading
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from typing import Optional

from sqlalchemy import delete, select
from sqlalchemy.orm import Session

from app.config import get_settings
from app.database import SessionLocal
from app.models.entities import Job, JobItem, WhatsAppConnection
from app.security.auth import decrypt_phone
from app.services.whatsapp_adapter import OfficialWhatsAppAdapter

logger = logging.getLogger(__name__)


def recover_stuck_jobs(db: Session) -> int:
    """Re-queue jobs stuck in 'processing' after a Railway deploy or worker crash."""
    settings = get_settings()
    cutoff = datetime.now(timezone.utc) - timedelta(minutes=settings.stuck_job_timeout_minutes)
    stuck = db.scalars(
        select(Job).where(
            Job.job_status == "processing",
            (Job.heartbeat_at.is_(None)) | (Job.heartbeat_at < cutoff),
        )
    ).all()
    for job in stuck:
        job.job_status = "queued"
        job.heartbeat_at = None
        logger.info("Recovered stuck job %s back to queued state.", job.id)
    if stuck:
        db.commit()
    return len(stuck)


def purge_expired_job_items(db: Session) -> int:
    """Delete encrypted phone records past the configured retention window."""
    now = datetime.now(timezone.utc)
    result = db.execute(delete(JobItem).where(JobItem.expires_at.is_not(None), JobItem.expires_at < now))
    deleted = int(result.rowcount or 0)
    if deleted > 0:
        db.commit()
        logger.info("Purged %d expired job items per retention policy.", deleted)
    return deleted


def claim_next_queued_job(db: Session) -> Optional[uuid.UUID]:
    """Claim the oldest queued job whose user has NO currently processing job (FIFO per user)."""
    busy_users = set(
        db.scalars(select(Job.user_id).where(Job.job_status == "processing")).all()
    )
    stmt = select(Job).where(Job.job_status == "queued").order_by(Job.created_at.asc())
    if busy_users:
        stmt = stmt.where(Job.user_id.not_in(busy_users))

    dialect_name = db.bind.dialect.name if db.bind is not None else ""
    if dialect_name == "postgresql":
        stmt = stmt.with_for_update(skip_locked=True)

    candidate = db.scalars(stmt.limit(1)).first()
    if candidate is None:
        return None

    now = datetime.now(timezone.utc)
    candidate.job_status = "processing"
    if candidate.started_at is None:
        candidate.started_at = now
    candidate.heartbeat_at = now
    db.commit()
    return candidate.id


def process_single_job(job_id: uuid.UUID) -> None:
    """Process pending JobItems sequentially with cancellation checks and heartbeat updates."""
    settings = get_settings()
    adapter = OfficialWhatsAppAdapter()

    with SessionLocal() as db:
        job = db.get(Job, job_id)
        if job is None or job.job_status != "processing":
            return

        conn = db.scalar(select(WhatsAppConnection).where(WhatsAppConnection.user_id == job.user_id))
        provider_ref = (
            conn.provider_reference
            if conn and conn.connection_status == "connected"
            else None
        )

        pending_ids = list(
            db.scalars(
                select(JobItem.id)
                .where(JobItem.job_id == job_id, JobItem.processing_status == "pending")
                .order_by(JobItem.created_at.asc())
            ).all()
        )

        for idx, item_id in enumerate(pending_ids):
            db.refresh(job)
            if job.job_status == "cancelled":
                logger.info("Job %s cancelled mid-run at %d/%d.", job.id, job.processed_count, job.input_count)
                return

            item = db.get(JobItem, item_id)
            if item is None or item.processing_status != "pending":
                continue

            phone = decrypt_phone(item.phone_number_encrypted)
            outcome = adapter.process_permitted_contact(phone, provider_ref)
            now = datetime.now(timezone.utc)
            item.processing_status = outcome.processing_status
            item.result_code = outcome.result_code
            item.result_detail = outcome.result_detail[:255]
            item.processed_at = now

            job.processed_count += 1
            if outcome.processing_status == "success":
                job.success_count += 1
            elif outcome.processing_status == "failed":
                job.failed_count += 1
            else:
                job.error_count += 1
            job.heartbeat_at = now
            db.commit()

            if idx < len(pending_ids) - 1 and settings.job_item_delay_seconds > 0:
                time.sleep(settings.job_item_delay_seconds)

        db.refresh(job)
        if job.job_status == "processing":
            job.job_status = "completed"
            job.completed_at = datetime.now(timezone.utc)
            job.heartbeat_at = job.completed_at
            db.commit()
            logger.info(
                "Completed job %s (total=%d, success=%d, failed=%d, error=%d).",
                job.id,
                job.input_count,
                job.success_count,
                job.failed_count,
                job.error_count,
            )


class BackgroundJobRunner:
    """Managed worker loop suitable for standalone Railway worker or embedded API thread."""

    def __init__(self, poll_interval: float = 1.5) -> None:
        self.poll_interval = poll_interval
        self._stop_event = threading.Event()
        self._thread: Optional[threading.Thread] = None
        self._last_maintenance = 0.0

    def start(self) -> None:
        if self._thread and self._thread.is_alive():
            return
        self._stop_event.clear()
        self._thread = threading.Thread(target=self.run_forever, name="wa-utility-worker", daemon=True)
        self._thread.start()
        logger.info("Background job runner started.")

    def stop(self) -> None:
        self._stop_event.set()
        if self._thread:
            self._thread.join(timeout=5.0)
            logger.info("Background job runner stopped.")

    def run_forever(self) -> None:
        settings = get_settings()
        with ThreadPoolExecutor(max_workers=settings.max_concurrent_users, thread_name_prefix="job") as pool:
            active_futures: set = set()
            while not self._stop_event.is_set():
                try:
                    done = {f for f in active_futures if f.done()}
                    for f in done:
                        exc = f.exception()
                        if exc is not None:
                            logger.error("Worker job task error: %s", type(exc).__name__)
                    active_futures -= done

                    now_mono = time.monotonic()
                    if now_mono - self._last_maintenance > 300:
                        with SessionLocal() as db:
                            recover_stuck_jobs(db)
                            purge_expired_job_items(db)
                        self._last_maintenance = now_mono

                    while len(active_futures) < settings.max_concurrent_users:
                        with SessionLocal() as db:
                            next_id = claim_next_queued_job(db)
                        if next_id is None:
                            break
                        active_futures.add(pool.submit(process_single_job, next_id))
                except Exception as exc:
                    logger.error("Worker poll loop error: %s", type(exc).__name__)

                self._stop_event.wait(self.poll_interval)
