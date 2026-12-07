"""Standalone Railway worker service entrypoint (shares DATABASE_URL with API)."""

from __future__ import annotations

import logging
import signal
import sys

from app.config import get_settings
from app.database import SessionLocal, wait_for_database
from app.services.job_processor import BackgroundJobRunner, purge_expired_job_items, recover_stuck_jobs


def main() -> None:
    settings = get_settings()
    logging.basicConfig(
        level=getattr(logging, settings.log_level.upper(), logging.INFO),
        format="%(asctime)s %(levelname)s [%(name)s] %(message)s",
    )
    logger = logging.getLogger("whatsapp_utility.worker")

    wait_for_database()
    with SessionLocal() as db:
        recover_stuck_jobs(db)
        purge_expired_job_items(db)

    runner = BackgroundJobRunner(poll_interval=1.5)

    def _handle_signal(signum, _frame):
        logger.info("Received signal %s; shutting down worker gracefully.", signum)
        runner.stop()
        sys.exit(0)

    signal.signal(signal.SIGTERM, _handle_signal)
    signal.signal(signal.SIGINT, _handle_signal)

    logger.info("Standalone worker running (max_concurrent_users=%d).", settings.max_concurrent_users)
    runner.run_forever()


if __name__ == "__main__":
    main()
