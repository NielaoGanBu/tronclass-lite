"""Pipe-driven test fixture. Only loopback readers can reach this temporary server."""
import asyncio
import secrets
import sys
import tempfile
from pathlib import Path

from aiohttp.test_utils import TestServer
from catalog import Catalog
from common import now_ms
from reader import Reader


async def main():
    with tempfile.TemporaryDirectory() as tmp:
        db = Catalog(Path(tmp))
        row = db.save({"id": secrets.token_hex(16), "title": "回环测试", "body": "网络恢复后可以查看这条消息。",
                       "revision": 0, "url": "https://proj.knie.dev/", "expiresAtMs": now_ms() + 600_000})
        trial = db.trial(row)
        service = TestServer(Reader(db.public).app(), host="127.0.0.1")
        await service.start_server()
        try:
            print(service.port, trial["code"], flush=True)
            while True:
                command = (await asyncio.to_thread(sys.stdin.readline)).strip()
                if command not in ("publish", "withdraw"):
                    return
                db.preview(row, command)
                row = db.change(row, command, secrets.token_urlsafe(32))
                print("OK", flush=True)
        finally:
            await service.close()


if __name__ == "__main__":
    asyncio.run(main())
