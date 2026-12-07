"""
Unit tests for the 401 handling in ``mcp_server._backend_request``.

Focus: a PAUSED access token (the backend returns HTTP 401 with body
``{"error": "API token is paused"}``) must surface a distinct, actionable
error, while any other 401 body keeps the generic invalid/expired message.

Written with the stdlib ``unittest`` framework (no third-party test deps
are installed in this environment). It is also plain-``pytest`` discoverable.
Run with either:

    python3 -m unittest test.test_backend_request_paused
    python3 -m pytest test/test_backend_request_paused.py
"""

from __future__ import annotations

import asyncio
import json
import os
import sys
import unittest
from types import SimpleNamespace
from unittest.mock import AsyncMock

# Make the parent directory (containing mcp_server.py) importable.
sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..")))

import mcp_server  # noqa: E402


class _FakeResponse:
    """Minimal stand-in for httpx.Response covering what _backend_request reads."""

    def __init__(self, status_code, json_body=None, text="", raise_on_json=False):
        self.status_code = status_code
        self._json_body = json_body
        self.text = text
        self._raise_on_json = raise_on_json

    def json(self):
        if self._raise_on_json:
            # Mirror how httpx raises on a non-JSON / empty body.
            raise json.JSONDecodeError("Expecting value", "", 0)
        return self._json_body


def _make_ctx(response):
    """Build a fake Context whose shared http client returns ``response``."""
    http = SimpleNamespace(request=AsyncMock(return_value=response))
    lifespan_context = SimpleNamespace(http=http)
    request_context = SimpleNamespace(lifespan_context=lifespan_context)
    return SimpleNamespace(request_context=request_context, info=AsyncMock())


def _call(response):
    """Run _backend_request against a fake response, with a token set."""
    token_reset = mcp_server._oauth_token.set("fin_pat_test")
    try:
        ctx = _make_ctx(response)
        return asyncio.run(
            mcp_server._backend_request(ctx, method="GET", path="/api/wallets")
        )
    finally:
        mcp_server._oauth_token.reset(token_reset)


class BackendRequest401Test(unittest.TestCase):
    def test_paused_token_raises_paused_specific_message(self):
        response = _FakeResponse(
            status_code=401,
            json_body={"error": "API token is paused"},
            text='{"error":"API token is paused"}',
        )
        with self.assertRaises(RuntimeError) as cm:
            _call(response)
        message = str(cm.exception)
        self.assertIn("PAUSED", message)
        self.assertIn("Resume it", message)
        # Must NOT fall through to the generic invalid/expired wording.
        self.assertNotIn("invalid or expired", message)

    def test_invalid_token_raises_generic_message(self):
        response = _FakeResponse(
            status_code=401,
            json_body={"error": "Invalid or expired token"},
            text='{"error":"Invalid or expired token"}',
        )
        with self.assertRaises(RuntimeError) as cm:
            _call(response)
        message = str(cm.exception)
        self.assertIn("invalid or expired", message)
        self.assertNotIn("PAUSED", message)

    def test_non_json_401_body_falls_back_to_text(self):
        # Empty / non-JSON body must not crash; falls back to response.text.
        response = _FakeResponse(status_code=401, raise_on_json=True, text="")
        with self.assertRaises(RuntimeError) as cm:
            _call(response)
        self.assertIn("invalid or expired", str(cm.exception))

    def test_paused_reason_only_in_text_body(self):
        # Backend reason available only via plain-text body (JSON not parseable).
        response = _FakeResponse(
            status_code=401, raise_on_json=True, text="API token is paused"
        )
        with self.assertRaises(RuntimeError) as cm:
            _call(response)
        self.assertIn("PAUSED", str(cm.exception))


if __name__ == "__main__":
    unittest.main()
