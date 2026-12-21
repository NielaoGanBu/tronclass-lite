"""End-to-end checks use isolated random ports and disposable synthetic data only."""
import asyncio
import json
from pathlib import Path
import secrets
import tempfile
import threading
import unittest

from aiohttp import ClientSession, CookieJar
from aiohttp.test_utils import TestServer
from waitress import create_server

from admin import Admin, BASE, set_password
from catalog import Catalog
from common import PREFIX, Limiter, Problem, trusted_url
from reader import Reader

ORIGIN = "https://console.example.invalid"


class RulesTest(unittest.TestCase):
    def test_links_are_explicitly_scoped(self):
        for url in ("", "https://blog.nyqking.top/", "https://proj.knie.dev/作品", "https://bksy.usst.edu.cn/notice.htm"):
            self.assertEqual(trusted_url(url), url)
        for url in ("javascript:alert(1)", "http://blog.nyqking.top", "https://blog.nyqking.top@invalid.example",
                    "https://blog.nyqking.top.invalid/", "https://proj.knie.dev:8080", "https://proj.knie.dev/%0d",
                    "https://proj.knie.dev/a\\b", "https://proj.knie.dev/bad path", "https://proj.knie.dev/%", None):
            with self.assertRaises(Problem):
                trusted_url(url)

    def test_rate_limit_bounded_across_distinct_sources(self):
        limit = Limiter(2, 60, 2)
        self.assertTrue(limit.accept("one"))
        self.assertTrue(limit.accept("one"))
        self.assertFalse(limit.accept("one"))
        self.assertTrue(limit.accept("two"))
        self.assertFalse(limit.accept("three"))


class ServiceTest(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.clock = 1797833400000
        self.catalog = Catalog(Path(self.dir.name), lambda: self.clock)
        self.secret = secrets.token_urlsafe(24)
        set_password(self.catalog, self.secret)
        self.admin = Admin(self.catalog, ORIGIN)
        self.http = create_server(self.admin, host="127.0.0.1", port=0, threads=2)
        self.worker = threading.Thread(target=self.http.run, daemon=True)
        self.worker.start()
        self.origin = f"http://127.0.0.1:{self.http.effective_port}"
        self.reader = Reader(self.catalog.public, lambda: self.clock)
        self.public = TestServer(self.reader.app())
        await self.public.start_server()
        self.session = ClientSession(cookie_jar=CookieJar())
        self.headers = {"Host": ORIGIN[8:], "Origin": ORIGIN}
        self.data = {"id": secrets.token_hex(16), "revision": 0, "title": "功能内测", "body": "第一行\n第二行",
                     "url": "https://proj.knie.dev/", "expiresAtMs": self.clock + 3600000}

    async def asyncTearDown(self):
        await self.session.close()
        await self.public.close()
        self.http.task_dispatcher.shutdown()
        self.http.close()
        self.worker.join(2)
        self.dir.cleanup()

    async def admin_call(self, op, data=None, expected=200, **headers):
        args = {"headers": {**self.headers, **headers}}
        if data is not None:
            args["json"] = data
        async with self.session.request("GET" if data is None else "POST", self.origin + BASE + "api/" + op,
                                        **args) as result:
            self.assertEqual(expected, result.status, op)
            self.assertIn("no-store", result.headers["Cache-Control"])
            body = await result.json()
            if op == "login" and expected == 200:
                token = result.headers["Set-Cookie"]
                for flag in ("Secure", "HttpOnly", "SameSite=Strict"):
                    self.assertIn(flag, token)
                self.headers["Cookie"] = token.split(";")[0]
                self.headers["X-Notice-CSRF"] = body["csrf"]
            return body

    async def login(self):
        await self.admin_call("login", {"password": self.secret})

    async def fetch(self, route="feed", expected=200, **headers):
        async with self.session.get(self.public.make_url(PREFIX + route), headers=headers) as result:
            self.assertEqual(expected, result.status, route)
            self.assertNotIn("Set-Cookie", result.headers)
            self.assertIn("no-store", result.headers["Cache-Control"])
            return await result.json()

    async def prepare(self, row, action="publish"):
        target = {"id": row["id"], "revision": row["revision"]}
        answer = await self.admin_call("prepare", {**target, "action": action})
        self.assertEqual(row["title"], answer["row"]["title"])
        return {**target, "confirmation": answer["confirmation"], "confirmed": True}

    async def test_auth_origin_csrf_limiter_and_logout(self):
        await self.admin_call("state", expected=401)
        await self.admin_call("login", {"password": self.secret}, 403, Origin="https://different.invalid")
        await self.admin_call("login", {"password": self.secret}, 403, Host="different.invalid")
        await self.admin_call("login", {"password": "mismatch"}, 401)
        await self.login()
        await self.admin_call("save", self.data, 403, **{"X-Notice-CSRF": ""})
        await self.admin_call("save", self.data, 403, Origin="https://different.invalid")
        self.assertEqual([], (await self.admin_call("state"))["rows"])
        await self.admin_call("logout", {})
        await self.admin_call("state", expected=401)
        await self.admin_call("save", self.data, 401)
        self.admin.logins = Limiter(1, 60)
        await self.login()
        await self.admin_call("login", {"password": self.secret}, 429)

    async def test_real_stream_atomic_publish_retry_withdrawal_and_history(self):
        await self.login()
        row = (await self.admin_call("save", self.data))["row"]
        self.assertEqual(row, (await self.admin_call("save", self.data))["row"])
        self.assertEqual([], (await self.fetch())["items"])
        await self.admin_call("publish", row, 409)
        confirmation = await self.prepare(row)
        await self.admin_call("publish", {**confirmation, "confirmed": False}, 409)
        stream = await self.session.get(self.public.make_url(PREFIX + "events"))
        self.assertEqual(stream.headers["X-Accel-Buffering"], "no")
        try:
            async def revision():
                self.assertEqual(await asyncio.wait_for(stream.content.readline(), 4), b"event: feed\n")
                line = await asyncio.wait_for(stream.content.readline(), 4)
                await stream.content.readline()
                return int(line.split(b": ")[1])
            self.assertEqual(await revision(), 0)
            result = await self.admin_call("publish", confirmation)
            self.assertEqual(1, await revision())
            self.assertEqual(result, await self.admin_call("publish", confirmation))
            live = await self.fetch()
            self.assertEqual(1, len(live["items"]))
            self.assertEqual(1, live["revision"])
            self.assertEqual(set(live["items"][0]), {"id", "title", "body", "url", "publishedAtMs", "expiresAtMs"})
            self.assertNotIn(row["id"], json.dumps(live))
            await self.admin_call("save", self.data, 409)
            proof = await self.prepare(result["row"], "withdraw")
            await self.admin_call("withdraw", proof)
            self.assertEqual(2, await revision())
            await self.admin_call("withdraw", proof)
            self.assertEqual([], (await self.fetch())["items"])
            self.assertEqual("withdrawn", (await self.admin_call("state"))["rows"][0]["status"])
        finally:
            stream.close()

    async def test_revision_and_session_bound_confirmation(self):
        await self.login()
        row = (await self.admin_call("save", self.data))["row"]
        proof = await self.prepare(row)
        updated = (await self.admin_call("save", {**row, "body": "校对后的文字"}))["row"]
        await self.admin_call("publish", proof, 409)
        await self.admin_call("save", {**row, "body": "旧版本"}, 409)
        new_proof = await self.prepare(updated)
        await self.login()
        await self.admin_call("publish", new_proof, 409)
        self.assertEqual([], (await self.fetch())["items"])

    async def test_private_trial_never_enters_the_feed_and_expires(self):
        await self.login()
        row = (await self.admin_call("save", self.data))["row"]
        test = await self.admin_call("test", row)
        code = test["code"]
        auth = {"Authorization": "Bearer " + code}
        await self.fetch("test", 404)
        await self.fetch("test", 404, Authorization="Bearer " + "0" * 24)
        await self.fetch("test?code=rejected", 400)
        trial = (await self.fetch("test", **auth))["item"]
        self.assertLess(trial["id"], 0)
        self.assertEqual(trial["title"], self.data["title"])
        self.assertEqual([], (await self.fetch())["items"])
        self.assertEqual(0, (await self.fetch())["revision"])
        self.assertEqual("draft", (await self.admin_call("state"))["rows"][0]["status"])
        for path in self.catalog.public.iterdir():
            self.assertNotIn(code, path.name)
            self.assertNotIn(code, path.read_text(encoding="utf-8"))
        self.clock += 600000
        await self.fetch("test", 404, **auth)

    async def test_reader_get_only_and_bad_input_cannot_create_a_notice(self):
        async with self.session.post(self.public.make_url(PREFIX + "feed"), json={}) as r:
            self.assertEqual(405, r.status)
        async with self.session.get(self.public.make_url(BASE + "api/state")) as r:
            self.assertEqual(404, r.status)
        await self.login()
        for values in ({"title": ""}, {"body": " "}, {"url": "javascript:alert(1)"}, {"body": "x" * 1801},
                       {"body": "a\u202eb"}, {"title": "a\nb"}, {"expiresAtMs": self.clock},
                       {"expiresAtMs": self.clock + 31*86400000}, {"revision": False}):
            await self.admin_call("save", {**self.data, **values}, 400)
        self.assertEqual([], (await self.admin_call("state"))["rows"])

    async def test_expiry_and_restart_preserve_only_active_messages(self):
        await self.login()
        row = (await self.admin_call("save", self.data))["row"]
        await self.admin_call("publish", await self.prepare(row))
        self.assertEqual(1, len((await self.fetch())["items"]))
        self.clock = self.data["expiresAtMs"]
        self.assertEqual([], (await self.fetch())["items"])
        self.assertEqual("expired", (await self.admin_call("state"))["rows"][0]["status"])
        restored = Catalog(Path(self.dir.name), lambda: self.clock)
        self.assertEqual(1, restored.history()["total"])
        self.assertEqual(1, (await self.fetch())["revision"])
        self.catalog.public.joinpath("feed.json").unlink()
        await self.fetch(expected=503)


if __name__ == "__main__":
    unittest.main()
