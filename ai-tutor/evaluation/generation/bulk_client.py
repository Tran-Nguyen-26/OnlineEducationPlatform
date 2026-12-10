"""DeepSeek bulk transport with a fresh authorization and reservation gate per attempt."""
from __future__ import annotations

import logging
import os

import httpx

from .bulk_scenarios import require
from .deepseek_client import DeepSeekClient


class AuthorizedBulkDeepSeekClient(DeepSeekClient):
    def __init__(self, state, gate, *, transport=None):
        require(state.mode == 'live' and state.limiter.mode == 'live', 'Live checkpoint and ledger required')
        super().__init__(state.builder.config)
        self.mode = 'live'
        self.state = state
        self.gate = gate
        self._transport = transport

    def build_request(self, package):
        # RunState renders this while holding its checkpoint transaction.
        # Reopening that checkpoint here would deadlock. The gate is checked
        # after reservation and immediately before every HTTP attempt.
        return super().build_request(package)

    def generate(self, package):
        # RetryCoordinator reserves and persists one attempt before this call.
        # The guard rechecks authorization and the exact pending reservation.
        self.gate.check(package)
        if self._http is None:
            key = os.environ.get('DEEPSEEK_API_KEY', '').strip()
            require(key, 'DEEPSEEK_API_KEY missing')
            for name in ('httpx', 'httpcore'):
                logging.getLogger(name).setLevel(logging.CRITICAL)
            self._api_key = key
            self._http = httpx.Client(transport=self._transport, trust_env=False, follow_redirects=False)
        return super().generate(package)

    def close(self):
        if self._http is not None:
            self._http.close()
            self._http = None
