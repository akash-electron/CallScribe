"""Contact matching and per-call consent, independent of audio hardware."""

from __future__ import annotations

from dataclasses import dataclass, field
import re
import time
import unicodedata
import uuid
from typing import Any, Callable

import phonenumbers

from .app_catalog import APP_IDS, DEFAULT_APPS

UNKNOWN_NAMES = {"unknown", "unknown caller", "unknown number", "private", "private caller", "private number",
                 "anonymous", "withheld", "hidden number", "restricted", "restricted number", "no caller id", "unavailable", "अज्ञात"}


def normalize_name(value: str | None) -> str | None:
    normalized = " ".join(unicodedata.normalize("NFKC", value or "").casefold().split())
    return normalized if normalized and normalized not in UNKNOWN_NAMES else None


def normalize_number(value: str | None, default_country_code: str = "+91") -> str | None:
    value = (value or "").strip().removeprefix("tel:")
    if not re.fullmatch(r"[+\d\s()./\-]+", value):
        return None
    if value.startswith("00"):
        value = "+" + value[2:]
    try:
        region = phonenumbers.region_code_for_country_code(int(default_country_code.lstrip("+")))
        number = phonenumbers.parse(value, region)
        if phonenumbers.is_valid_number(number):
            return phonenumbers.format_number(number, phonenumbers.PhoneNumberFormat.E164)
    except (ValueError, phonenumbers.NumberParseException):
        pass
    return None


@dataclass(frozen=True)
class Caller:
    name: str | None = None
    number: str | None = None

    def key(self, country: str = "+91") -> tuple[str | None, str | None]:
        return normalize_name(self.name), normalize_number(self.number, country)

    @property
    def label(self) -> str:
        return self.name if normalize_name(self.name) else (self.number or "Unknown caller")


@dataclass(frozen=True)
class RecordingRules:
    apps: tuple[str, ...] = DEFAULT_APPS
    mode: str = "everyone"
    record_unknown: bool = True
    entries: tuple[dict[str, str], ...] = ()
    default_country_code: str = "+91"
    ask_seconds: int = 10
    ask_default: str = "skip"

    @property
    def needs_caller(self) -> bool:
        return self.mode != "everyone" or not self.record_unknown

    def decide(self, caller: Caller) -> str:
        name, number = caller.key(self.default_country_code)
        if not name and not number and not self.record_unknown:
            return "skip"
        matched = any((name and normalize_name(entry.get("name")) == name) or
                      (number and normalize_number(entry.get("number"), self.default_country_code) == number)
                      for entry in self.entries)
        if self.mode == "everyone":
            return "record"
        if self.mode == "blocklist":
            return "skip" if matched else "record"
        if self.mode == "allowlist":
            return "record" if matched else "skip"
        return "ask"

    def as_dict(self) -> dict[str, Any]:
        return {"apps": list(self.apps), "mode": self.mode, "record_unknown": self.record_unknown,
                "entries": [dict(entry) for entry in self.entries], "default_country_code": self.default_country_code,
                "ask_seconds": self.ask_seconds, "ask_default": self.ask_default}

    @classmethod
    def from_dict(cls, value: Any) -> "RecordingRules":
        defaults = cls().as_dict()
        if not isinstance(value, dict) or value.keys() - defaults.keys():
            raise ValueError("Invalid recording rules fields.")
        data = {**defaults, **value}
        if (not isinstance(data["apps"], list) or any(not isinstance(app, str) or app not in APP_IDS for app in data["apps"])):
            raise ValueError("Choose supported calling apps.")
        if not isinstance(data["mode"], str) or data["mode"] not in {"everyone", "blocklist", "allowlist", "ask"}:
            raise ValueError("Choose everyone, blocklist, allowlist or ask.")
        if type(data["record_unknown"]) is not bool:
            raise ValueError("Unknown callers must be on or off.")
        country = data["default_country_code"]
        if not isinstance(country, str) or not re.fullmatch(r"\+[1-9]\d{0,2}", country) or phonenumbers.region_code_for_country_code(int(country[1:])) == "ZZ":
            raise ValueError("Enter a valid default country code, for example +91.")
        if type(data["ask_seconds"]) is not int or not 1 <= data["ask_seconds"] <= 120:
            raise ValueError("Consent timeout must be between 1 and 120 seconds.")
        if not isinstance(data["ask_default"], str) or data["ask_default"] not in {"record", "skip"}:
            raise ValueError("Choose Record or Skip after the timeout.")
        entries = data["entries"]
        if not isinstance(entries, list) or len(entries) > 1000:
            raise ValueError("Enter up to 1000 contact rules.")
        normalized = []
        for entry in entries:
            if isinstance(entry, str):
                entry = {"number" if re.fullmatch(r"[+\d\s()./\-]+", entry) else "name": entry}
            if not isinstance(entry, dict) or entry.keys() - {"name", "number"} or any(not isinstance(v, str) or len(v) > 200 or any(ord(c) < 32 for c in v) for v in entry.values()):
                raise ValueError("Each contact needs a name or phone number (up to 200 characters).")
            item = {}
            if entry.get("name", "").strip():
                if not normalize_name(entry["name"]):
                    raise ValueError("Enter a known caller name.")
                item["name"] = entry["name"].strip()
            if entry.get("number", "").strip():
                number = normalize_number(entry["number"], country)
                if not number:
                    raise ValueError("Enter a valid phone number with country code or local number.")
                item["number"] = number
            if not item:
                raise ValueError("Each contact needs a name or phone number.")
            if item not in normalized:
                normalized.append(item)
        return cls(tuple(dict.fromkeys(data["apps"])), data["mode"], data["record_unknown"], tuple(normalized),
                   country, data["ask_seconds"], data["ask_default"])


@dataclass(frozen=True)
class DetectedCall:
    app_id: str
    caller: Caller = field(default_factory=Caller)


class ConsentGate:
    """Latch Skip for a call and reject consent from an ended/changed call."""

    def __init__(self, clock: Callable[[], float] = time.monotonic) -> None:
        self.clock = clock
        self.reset()

    def reset(self) -> None:
        self.call: DetectedCall | None = None
        self._key: object = None
        self.id: str | None = None
        self.started_at = 0.0
        self.decision: str | None = None

    def observe(self, call: DetectedCall | None, rules: RecordingRules) -> str:
        if call is None or call.app_id not in rules.apps or call.app_id == "other":
            self.reset()
            return "skip"
        key = (call.app_id, call.caller.key(rules.default_country_code))
        if key != self._key:
            self._key, self.call = key, call
            self.id, self.started_at = uuid.uuid4().hex, self.clock()
            self.decision = rules.decide(call.caller)
        if self.decision == "ask" and self.clock() - self.started_at >= rules.ask_seconds:
            self.decision = rules.ask_default
        return self.decision or "skip"

    def choose(self, call_id: str, decision: str) -> None:
        if not isinstance(decision, str) or decision not in {"record", "skip"}:
            raise ValueError("Choose Record or Skip.")
        if self.id != call_id or self.decision != "ask":
            raise RuntimeError("This call's consent prompt has expired.")
        self.decision = decision

    def pending(self, rules: RecordingRules) -> dict[str, Any] | None:
        if self.decision != "ask" or self.call is None:
            return None
        return {"id": self.id, "app_id": self.call.app_id, "caller": self.call.caller.label,
                "remaining": max(0, rules.ask_seconds - (self.clock() - self.started_at)), "default": rules.ask_default}
