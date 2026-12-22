"""A small on-disk list of calls whose notes are not finished yet."""

from __future__ import annotations

import json
import logging
import threading
from typing import Any

from .config import Config
from .notes import write_text_atomic

logger = logging.getLogger(__name__)


class PendingCalls:
    """Lets the next launch resume calls interrupted by quitting or a crash."""

    def __init__(self, config: Config) -> None:
        self.config = config
        self._lock = threading.Lock()

    def all(self) -> dict[str, dict[str, Any]]:
        try:
            value = json.loads((self.config.working_dir / "pending.json").read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return {}
        return {key: item for key, item in value.items() if isinstance(item, dict)} if isinstance(value, dict) else {}

    def _change(self, note_id: str, entry: dict[str, Any] | None) -> None:
        with self._lock:
            entries = self.all()
            if entry is None:
                if note_id not in entries:
                    return
                del entries[note_id]
            else:
                entries[note_id] = entry
            try:
                write_text_atomic(self.config.working_dir / "pending.json", json.dumps(entries, ensure_ascii=False) + "\n")
            except OSError:
                # Losing crash recovery must not stop this call from being processed.
                logger.exception("Could not update the unfinished call list")

    def add(self, note_id: str, entry: dict[str, Any]) -> None:
        self._change(note_id, entry)

    def remove(self, note_id: str) -> None:
        self._change(note_id, None)
