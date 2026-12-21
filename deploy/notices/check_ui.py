"""Playwright verification with an isolated, disposable local admin. Never calls a deployment."""
from __future__ import annotations

import argparse
from http.client import HTTPConnection
from pathlib import Path
import secrets
import tempfile
import threading

from playwright.sync_api import sync_playwright, expect
from waitress import create_server

from admin import Admin, BASE, set_password
from catalog import Catalog
from common import now_ms

ORIGIN = "https://console.example.invalid"


def verify(output: Path):
    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as directory:
        store = Catalog(Path(directory))
        password = secrets.token_urlsafe(30)
        set_password(store, password)
        for title, body in [("关于课表颜色设置的说明", "合成数据，仅用于内部界面检查。"),
                            ("新版功能体验邀请", "合成数据，用于测试草稿切换和历史筛选。")]:
            store.save({"id": secrets.token_hex(16), "revision": 0, "title": title, "body": body,
                        "expiresAtMs": now_ms()+86400000})
        server = create_server(Admin(store, ORIGIN), host="127.0.0.1", port=0, threads=4)
        worker = threading.Thread(target=server.run, daemon=True)
        worker.start()
        failures = []
        requests = []

        def relay(route):
            # Only this synthetic origin is accepted. Forward to a random loopback port, without system proxies.
            req = route.request
            if not req.url.startswith(ORIGIN + BASE):
                failures.append("unexpected request outside the fixture")
                route.abort()
                return
            path = req.url.removeprefix(ORIGIN)
            headers = {k:v for k,v in req.all_headers().items() if k in (
                "cookie", "content-type", "x-notice-csrf", "origin", "sec-fetch-site")}
            headers["Host"] = ORIGIN[8:]
            conn = HTTPConnection("127.0.0.1", server.effective_port, timeout=5)
            try:
                conn.request(req.method, path, req.post_data_buffer, headers)
                r = conn.getresponse()
                requests.append((req.method,path,r.status))
                route.fulfill(status=r.status, headers={k:v for k,v in r.getheaders()
                              if k.lower() not in ("transfer-encoding","connection","content-length")}, body=r.read())
            finally:
                conn.close()

        try:
            with sync_playwright() as p:
                browser = p.chromium.launch(headless=True, args=["--disable-background-networking"])
                context = browser.new_context(viewport={"width":1440, "height":960}, locale="zh-CN",
                                              timezone_id="America/New_York", reduced_motion="reduce")
                context.route("**/*", relay)
                page = context.new_page()
                page.on("pageerror", lambda exc: failures.append(type(exc).__name__))
                page.set_default_timeout(5000)

                def shot(name):
                    expect(page.locator("body[aria-busy]")).to_have_count(0)
                    expect(page.locator("#status")).to_be_hidden(timeout=8000)
                    assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), name
                    page.screenshot(path=output / f"admin-{name}.png", full_page=name != "compact-dark",
                                    animations="disabled")

                page.goto(ORIGIN + BASE)
                expect(page.locator("#login")).to_be_visible()
                shot("login")
                page.locator("#password").fill(password)
                page.locator("#password").press("Enter")
                expect(page.locator("#workspace")).to_be_visible()
                title = "课表已支持手动添加课程"
                page.locator("#title").fill(title)
                page.locator("#body").fill("进入「课表」，点右上角的加号，添加本周的实验课或讲座。"
                                          "\n\n请核对上课周次、节次和教室，避免与其他课程冲突。"
                                          "\n\n手动添加的日程只保存在本机，不影响教务课表。")
                page.locator("#url").fill("https://blog.nyqking.top/")
                page.locator("#save").click()
                expect(page.locator("#editor-title")).to_have_text("编辑草稿")
                expect(page.locator("#sample-title")).to_have_text(title)
                shot("compose")
                page.locator("#trial").click()
                expect(page.locator("#test")).to_be_visible()
                assert len(page.locator("#test-code").inner_text()) == 24
                page.locator("#test .close").click()
                page.locator("#publish").click()
                expect(page.locator("#review")).to_be_visible()
                expect(page.locator("#commit")).to_be_disabled()
                shot("review")
                page.keyboard.press("Escape")
                assert not any(path.endswith("/publish") for _,path,_ in requests)
                page.locator("#publish").click()
                page.locator("#ack").check()
                page.locator("#commit").click()
                expect(page.locator("#withdraw")).to_be_visible()
                expect(page.locator("#title")).to_be_disabled()
                expect(page.locator("#status")).to_have_text("通知已发布")
                page.locator("[data-filter=published]").click()
                expect(page.locator(".record")).to_have_count(1)
                shot("published")
                page.locator("#withdraw").click()
                expect(page.locator("#commit")).to_be_disabled()
                page.locator("#ack").check()
                page.locator("#commit").click()
                expect(page.locator("#save-state")).to_contain_text("已撤回")
                page.locator("[data-filter=ended]").click()
                expect(page.locator(".record")).to_have_count(1)
                page.locator("#clone").click()
                page.locator("#body").fill("<img src=x onerror=alert(1)>")
                assert page.locator("#sample-body img").count() == 0
                expect(page.locator("#sample-body")).to_have_text("<img src=x onerror=alert(1)>")
                page.locator("#body").fill("这是一条仅用于检查移动布局的合成通知。\n\n正式发布前请核对接收范围和到期时间。")
                page.locator("#title").fill("移动端通知预览")
                page.locator("#url").fill("https://proj.knie.dev/")
                page.set_viewport_size({"width":390, "height":844})
                page.locator("#save").click()
                expect(page.locator("#editor-title")).to_have_text("编辑草稿")
                shot("mobile")
                page.emulate_media(color_scheme="dark")
                page.locator("#toggle-history").click()
                page.locator("[data-filter=all]").click()
                expect(page.locator(".record")).to_have_count(4)
                shot("history-dark")
                page.locator("#search").fill("移动")
                expect(page.locator(".record")).to_have_count(1)
                page.locator(".record").first.click()
                page.set_viewport_size({"width":320, "height":568})
                shot("compact-dark")
                page.locator("#logout").click()
                expect(page.locator("#login")).to_be_visible()
                page.reload()
                expect(page.locator("#login")).to_be_visible()
                browser.close()
            assert not failures, failures
            assert sum(1 for _,path,status in requests if path.endswith("/publish") and status == 200) == 1
            assert all(code == 200 or ("/state?" in path and code == 401) for _,path,code in requests)
            print(f"PASS {len(requests)} local browser requests, 7 renders, 1 isolated publish and withdrawal, "
                  "no external traffic")
        finally:
            server.task_dispatcher.shutdown()
            server.close()
            worker.join(2)


if __name__ == "__main__":
    args = argparse.ArgumentParser()
    args.add_argument("--screens", type=Path, required=True)
    verify(args.parse_args().screens)
