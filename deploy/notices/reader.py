"""Anonymous read-only feed. No access to credentials, draft storage or the admin HTTP listener."""
from __future__ import annotations

import asyncio
from contextlib import suppress
import json
import logging
import os
from pathlib import Path

from aiohttp import web

from common import CODE, MAX_ACTIVE, PREFIX, ROOT, Limiter, encoded, now_ms, test_path

HEADERS = {
    "Cache-Control": "no-store, no-transform",
    "X-Content-Type-Options": "nosniff",
    "Referrer-Policy": "no-referrer",
    "X-Accel-Buffering": "no",
}


def response(data, status=200):
    return web.Response(body=encoded(data), content_type="application/json", charset="utf-8",
                        status=status, headers=HEADERS)


def load_json(path: Path, max_bytes):
    with path.open("rb") as stream:
        payload = stream.read(max_bytes + 1)
    if len(payload) > max_bytes:
        raise ValueError("snapshot too large")
    return json.loads(payload)


class Reader:
    def __init__(self, public: Path, clock=now_ms):
        self.public = public
        self.clock = clock
        self.limit = Limiter(600, 60)
        self.test_limit = Limiter(15, 60)
        self.connected = 0
        self.snapshot = None
        self.stamp = None
        self.changed = asyncio.Event()

    def refresh(self):
        path = self.public / "feed.json"
        try:
            attrs = path.stat()
            stamp = attrs.st_mtime_ns, attrs.st_size, attrs.st_ino
            if stamp == self.stamp:
                return
            new = load_json(path, 1024 * 1024)
            if new["version"] != 1 or type(new["revision"]) is not int or not isinstance(new["items"], list) \
                    or len(new["items"]) > MAX_ACTIVE:
                raise ValueError("invalid snapshot")
        except (OSError, ValueError, TypeError, KeyError):
            new = stamp = None
        self.snapshot = new
        self.stamp = stamp
        self.changed.set()
        self.changed = asyncio.Event()

    async def lifetime(self, app):
        async def watch():
            while True:
                await asyncio.sleep(1)
                self.refresh()

        self.refresh()
        task = asyncio.create_task(watch())
        yield
        task.cancel()
        with suppress(asyncio.CancelledError):
            await task

    @staticmethod
    def source(request):
        # Only used for transient, per-proxy rate limits. OpenResty must replace this header.
        return hash(request.headers.get("X-Real-IP", request.remote))

    @web.middleware
    async def guard(self, request, handler):
        if request.method != "GET" or request.query_string or request.can_read_body:
            return response({"error": "invalid request"}, 405 if request.method != "GET" else 400)
        if not self.limit.accept(self.source(request)):
            return response({"error": "rate limited"}, 429)
        try:
            return await handler(request)
        except web.HTTPException as err:
            return response({"error": "not found"}, err.status)
        except (OSError, ValueError, KeyError, TypeError):
            return response({"error": "temporarily unavailable"}, 503)

    async def feed(self, request):
        self.refresh()
        if self.snapshot is None:
            return response({"error": "temporarily unavailable"}, 503)
        now = self.clock()
        return response({**self.snapshot, "serverTimeMs": now,
                         "items": [x for x in self.snapshot["items"] if x["expiresAtMs"] > now]})

    async def trial(self, request):
        if not self.test_limit.accept(self.source(request)):
            return response({"error": "rate limited"}, 429)
        auth = request.headers.get("Authorization", "")
        code = auth.removeprefix("Bearer ")
        if not auth.startswith("Bearer ") or not CODE.fullmatch(code):
            return response({"error": "invalid test code"}, 404)
        try:
            item = load_json(test_path(self.public, code), 16384)
        except FileNotFoundError:
            return response({"error": "invalid test code"}, 404)
        now = self.clock()
        if item["id"] >= 0 or item["expiresAtMs"] <= now:
            return response({"error": "invalid test code"}, 404)
        return response({"version": 1, "serverTimeMs": now, "item": item})

    async def events(self, request):
        if self.connected >= 2048 or self.snapshot is None:
            return response({"error": "temporarily unavailable"}, 503)
        stream = web.StreamResponse(headers={**HEADERS, "Content-Type": "text/event-stream; charset=utf-8"})
        self.connected += 1
        try:
            await stream.prepare(request)
            previous = None
            while self.snapshot is not None:
                revision = self.snapshot["revision"]
                event = self.changed
                if previous != revision:
                    await stream.write(f"event: feed\ndata: {revision}\n\n".encode("ascii"))
                    previous = revision
                try:
                    await asyncio.wait_for(event.wait(), 15)
                except asyncio.TimeoutError:
                    await stream.write(b": keep-alive\n\n")
        except (ConnectionError, OSError, RuntimeError):
            pass
        finally:
            self.connected -= 1
        return stream

    def app(self):
        service = web.Application(middlewares=[self.guard], client_max_size=1024)
        service.cleanup_ctx.append(self.lifetime)
        service.router.add_get(PREFIX + "feed", self.feed, allow_head=False)
        service.router.add_get(PREFIX + "test", self.trial, allow_head=False)
        service.router.add_get(PREFIX + "events", self.events, allow_head=False)
        return service


if __name__ == "__main__":
    logging.getLogger("aiohttp").setLevel(logging.CRITICAL)
    web.run_app(Reader(ROOT / "public").app(), host="127.0.0.1", port=int(os.environ.get("NOTICE_FEED_PORT", "18766")),
                access_log=None, print=None, handler_cancellation=True, shutdown_timeout=5)
