"""Bound outbound chat calls and retry only short-lived provider failures."""

from __future__ import annotations

import time
from contextlib import contextmanager
from collections.abc import Iterator

import httpx


class DeadlineClient(httpx.Client):
    """Apply one monotonic deadline to every HTTP call in a chat turn."""

    def __init__(self, *, deadline: float, **kwargs):
        super().__init__(**kwargs)
        self.deadline = deadline

    def remaining(self) -> float:
        remaining = self.deadline - time.monotonic()
        if remaining <= 0:
            raise httpx.ReadTimeout("AI Tutor request deadline exceeded")
        return remaining

    @contextmanager
    def budget(self, seconds: float) -> Iterator[None]:
        """Bound a provider stage, including retries and streamed chunks."""
        original = self.deadline
        self.deadline = min(original, time.monotonic() + seconds)
        try:
            yield
        finally:
            self.deadline = original

    def request(self, method: str, url: str | httpx.URL, **kwargs) -> httpx.Response:
        timeout = kwargs.get("timeout")
        limit = self.remaining()
        kwargs["timeout"] = min(float(timeout) if isinstance(timeout, (int, float))
                                else 30.0, limit)
        return super().request(method, url, **kwargs)

    @contextmanager
    def stream(self, method: str, url: str | httpx.URL, **kwargs) -> Iterator[httpx.Response]:
        timeout = kwargs.get("timeout")
        kwargs["timeout"] = min(float(timeout) if isinstance(timeout, (int, float))
                                else 30.0, self.remaining())
        with super().stream(method, url, **kwargs) as response:
            yield response


def provider_post(client: httpx.Client, url: str, *, body: dict,
                  headers: dict[str, str]) -> httpx.Response:
    """One bounded retry for transport errors or 5xx; never retry a 429."""
    for attempt in range(2):
        try:
            response = client.post(url, json=body, headers=headers)
        except httpx.TransportError:
            if attempt or not isinstance(client, DeadlineClient):
                raise
        else:
            if response.status_code < 500 or attempt or not isinstance(client, DeadlineClient):
                return response
        # A tiny pause avoids immediately repeating a transient failure.
        remaining = client.remaining()
        if remaining <= 0.5:
            raise httpx.ReadTimeout("AI Tutor request deadline exceeded")
        time.sleep(min(0.25, remaining - 0.25))
    raise AssertionError("unreachable")
