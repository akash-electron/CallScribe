"""Summary providers (Ollama by default, optional cloud providers)."""

from __future__ import annotations

from dataclasses import dataclass
import json
import os
from typing import Any
from urllib import error, request

from .config import Config
from .cloud import OpenAICompatibleClient
from .transcription import chunk_transcript


SUMMARY_SECTIONS = (
    "Short summary",
    "What I was asked to do",
    "Action items with owner and deadline",
    "Decisions",
    "Important names, numbers, dates, amounts",
    "Open questions and follow-ups",
)

SUMMARY_INSTRUCTION = """You are making private call notes. Use only information present in the transcript.
Never invent, omit, or merge away details. Keep names, numbers, dates, amounts, and deadlines exact.
Answer in the language used by the transcript, including natural Hindi/Hinglish when that is how people spoke.
Return Markdown with exactly these sections:
## Short summary
## What I was asked to do
## Action items with owner and deadline
## Decisions
## Important names, numbers, dates, amounts
## Open questions and follow-ups
If a section has no evidence, write "None mentioned.".
"""


@dataclass(frozen=True, slots=True)
class SummaryResult:
    text: str
    ready: bool
    error: str | None = None


class OllamaClient:
    def __init__(self, base_url: str, model: str, timeout: float = 120.0, opener: Any = None) -> None:
        self.base_url = base_url.rstrip("/")
        self.model = model
        self.timeout = timeout
        self.opener = opener or request.urlopen

    def complete(self, prompt: str) -> str:
        payload = json.dumps({"model": self.model, "prompt": prompt, "stream": False}).encode()
        req = request.Request(
            self.base_url + "/api/generate",
            data=payload,
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        with self.opener(req, timeout=self.timeout) as response:
            data = json.loads(response.read().decode("utf-8"))
        text = data.get("response")
        if not isinstance(text, str):
            raise RuntimeError("Ollama returned no response text")
        return text.strip()


class ClaudeClient:
    def __init__(self, model: str, api_key: str | None = None, client: Any = None) -> None:
        self.model = model
        self.api_key = api_key or os.environ.get("ANTHROPIC_API_KEY")
        self.client = client

    def complete(self, prompt: str) -> str:
        if not self.api_key and self.client is None:
            raise RuntimeError("ANTHROPIC_API_KEY is not set")
        client = self.client
        if client is None:
            try:
                import anthropic
            except ImportError as exc:
                raise RuntimeError("Install the optional anthropic package") from exc
            client = anthropic.Anthropic(api_key=self.api_key)
        result = client.messages.create(
            model=self.model,
            max_tokens=4096,
            messages=[{"role": "user", "content": prompt}],
        )
        parts = getattr(result, "content", [])
        text = "".join(getattr(part, "text", "") for part in parts)
        if not text:
            raise RuntimeError("Claude returned no response text")
        return text.strip()


def _prompt(transcript: str, instruction: str = SUMMARY_INSTRUCTION) -> str:
    return f"{instruction}\n\nTRANSCRIPT:\n---\n{transcript}\n---"


class SummaryGenerator:
    def __init__(self, config: Config, client: Any = None) -> None:
        self.config = config
        self.client = client or self._make_client()

    def _make_client(self) -> Any:
        if self.config.summary_provider == "claude":
            return ClaudeClient(self.config.claude_model)
        if self.config.summary_provider == "openai_compatible":
            return OpenAICompatibleClient(self.config.openai_base_url, self.config.openai_model)
        return OllamaClient(self.config.ollama_url, self.config.ollama_model)

    def generate(self, transcript: str) -> SummaryResult:
        if not transcript.strip():
            return SummaryResult("_No speech detected._", True)
        if self.config.summary_provider == "none":
            return SummaryResult("_Transcript only. Enable summaries in Settings whenever you want._", False)
        chunks = chunk_transcript(transcript, self.config.chunk_chars)
        try:
            notes = [self.client.complete(_prompt(chunk)) for chunk in chunks]
            if len(notes) == 1:
                return SummaryResult(notes[0], True)
            combined = "\n\n---\n\n".join(notes)
            merge_instruction = SUMMARY_INSTRUCTION + "\nCombine the following chunk notes into one accurate note."
            return SummaryResult(self.client.complete(_prompt(combined, merge_instruction)), True)
        except Exception as exc:
            # A transcript is always valuable even when the local model is off.
            return SummaryResult(
                "_Summary pending: start Ollama (or configure the selected provider) and reprocess this note._",
                False,
                "Summary unavailable. Start your summary provider and check the selected model in Settings.",
            )


__all__ = ["ClaudeClient", "OllamaClient", "OpenAICompatibleClient", "SummaryGenerator", "SummaryResult", "SUMMARY_SECTIONS"]
