"""Run loop and the /status state machine."""
import logging
import threading
from datetime import datetime, timezone

from .conversations import format_time
from .pipeline import Metrics, Pipeline
from .webapi import WebApi

log = logging.getLogger(__name__)

PAGE_SIZE = 500  # /pending returns at most this many clips


class Runner:
    def __init__(self, api: WebApi, pipeline: Pipeline):
        self.api = api
        self.pipeline = pipeline
        self.metrics = Metrics()
        self._lock = threading.Lock()
        self._thread: threading.Thread | None = None
        self._status = {"state": "booting", "startedAt": None, "finishedAt": None, "clips": 0, "error": None}

    def status(self) -> dict:
        with self._lock:
            return dict(self._status)

    def start(self) -> bool:
        """Starts a run in the background. Returns False if one is already running."""
        with self._lock:
            if self._status["state"] == "running":
                return False
            self._status.update(state="running", startedAt=_now(), finishedAt=None, clips=0, error=None)
            self._thread = threading.Thread(target=self._run, name="attune-run", daemon=True)
            self._thread.start()
            return True

    def fail(self, message: str) -> None:
        with self._lock:
            self._status.update(state="error", finishedAt=_now(), error=message)

    def join(self, timeout: float | None = None) -> None:
        if self._thread:
            self._thread.join(timeout)

    def _run(self) -> None:
        try:
            self.run_until_empty()
        except Exception as e:
            log.exception("run failed")
            self.fail(f"{type(e).__name__}: {e}")
            return
        with self._lock:
            self._status.update(state="done", finishedAt=_now())

    def run_until_empty(self) -> None:
        failed: set[str] = set()
        while True:
            pending = self.api.pending()
            page_full = len(pending.get("clips", [])) >= PAGE_SIZE
            pending["clips"] = [c for c in pending.get("clips", []) if c["clipId"] not in failed]
            if not pending["clips"]:
                return
            outcome = self.pipeline.process_batch(pending, self.api.blob, hold_last_group=page_full)
            failed |= outcome.failed_clip_ids
            self.metrics.add(outcome.metrics)
            if not outcome.progressed:
                return  # only clips that cannot be opened remain; they stay pending for a later run
            self.api.post_results(outcome.results)
            done = len(outcome.results["processedClipIds"]) + len(outcome.results["discardedClipIds"])
            with self._lock:
                self._status["clips"] += done
            log.info("posted batch: %d clips, %d conversations", done, len(outcome.results["conversations"]))
            if failed:
                log.warning("%d clips could not be opened and stay pending", len(failed))


def _now() -> str:
    return format_time(datetime.now(timezone.utc))
