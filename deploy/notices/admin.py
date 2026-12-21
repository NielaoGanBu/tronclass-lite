"""Loopback-only WSGI administration service. The TLS proxy must enforce the private network ACL."""
from __future__ import annotations

from dataclasses import dataclass, field
import getpass
import hashlib
import hmac
from http.cookies import CookieError, SimpleCookie
import json
import logging
import os
from pathlib import Path
import re
import secrets
import sys
import threading
import time
from urllib.parse import urlsplit

from waitress import serve

from catalog import Catalog, atomic_write, identity
from common import ROOT, Limiter, Problem, encoded, require

BASE = "/notice-admin/"
COOKIE = "__Secure-usst-notice"
STATIC = Path(__file__).parent / "static"
FILES = {
    BASE: ("index.html", "text/html; charset=utf-8"),
    BASE + "app.js": ("app.js", "text/javascript; charset=utf-8"),
    BASE + "style.css": ("style.css", "text/css; charset=utf-8"),
}
HEADERS = [
    ("X-Content-Type-Options", "nosniff"),
    ("Referrer-Policy", "no-referrer"),
    ("X-Frame-Options", "DENY"),
    ("Cache-Control", "private, no-store"),
    ("Permissions-Policy", "camera=(), microphone=(), geolocation=()"),
    ("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'; script-src 'self'; "
     "style-src 'self'; img-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'self'"),
]


def derive(password, salt):
    return hashlib.scrypt(password.encode(), salt=salt, n=32768, r=8, p=1, maxmem=64 * 1024**2, dklen=32)


def set_password(catalog, password):
    """Called only by the interactive CLI or isolated fixtures. No password in arguments or logs."""
    if not 14 <= len(password) <= 256:
        raise ValueError("管理口令须为 14 至 256 个字符")
    salt = secrets.token_bytes(16)
    atomic_write(catalog.private / "admin.auth", salt + derive(password, salt), mode=0o600)


@dataclass
class Session:
    csrf: str = field(default_factory=lambda: secrets.token_urlsafe(32))
    created: float = field(default_factory=time.monotonic)
    last: float = field(default_factory=time.monotonic)
    pending: dict = field(default_factory=dict)

    def expired(self, now):
        return now - self.last > 1800 or now - self.created > 8 * 3600


def token_eq(a, b):
    return type(a) is str and a.isascii() and hmac.compare_digest(a, b)


def cookie(value, ttl):
    return ("Set-Cookie", f"{COOKIE}={value}; Path={BASE}; Max-Age={ttl}; HttpOnly; Secure; SameSite=Strict")


def json_body(env):
    require(env["CONTENT_TYPE"].split(";")[0].strip().lower() == "application/json", "请提交 JSON", 415)
    length = env.get("CONTENT_LENGTH", "")
    require(length.isdecimal() and 0 < int(length) <= 16_384, "请求过大或为空", 413)
    try:
        data = json.loads(env["wsgi.input"].read(int(length)).decode("utf-8"))
    except (ValueError, RecursionError):
        raise Problem(400, "无法读取内容") from None
    require(type(data) is dict)
    return data


class Admin:
    def __init__(self, catalog, origin):
        parsed = urlsplit(origin)
        if not re.fullmatch(r"https://[a-z0-9][a-z0-9.-]*(?::[0-9]{1,5})?", origin) or not parsed.hostname:
            raise ValueError("请设置完整的 HTTPS 管理域 NOTICE_ADMIN_ORIGIN，不含末尾斜线")
        self.catalog = catalog
        self.origin = origin
        self.authority = parsed.netloc
        self.sessions = {}
        self.lock = threading.RLock()
        self.logins = Limiter(8, 300)
        self.writes = Limiter(90, 60)
        self.requests = Limiter(600, 60)
        self.tests = Limiter(10, 60)
        self.secret = (catalog.private / "admin.auth").read_bytes()
        if len(self.secret) != 48:
            raise ValueError("请重新初始化管理口令")

    def __call__(self, env, start_response):
        headers = list(HEADERS)
        media = "application/json; charset=utf-8"
        try:
            result = self.dispatch(env, headers)
            if type(result) is tuple:
                payload, media = result
            else:
                payload = encoded(result)
            status = 200
        except Problem as exc:
            status, payload = exc.status, encoded({"error": str(exc)})
        except Exception:
            status, payload = 500, encoded({"error": "操作未完成，请检查服务状态后重试。"})
        from http import HTTPStatus
        headers.extend([("Content-Type", media), ("Content-Length", str(len(payload)))])
        if status == 429:
            headers.append(("Retry-After", "60"))
        start_response(f"{status} {HTTPStatus(status).phrase}", headers)
        return [payload]

    def dispatch(self, env, headers):
        method = env["REQUEST_METHOD"]
        path = env.get("PATH_INFO", "")
        require(env.get("HTTP_HOST") == self.authority, "不支持的访问地址", 403)
        require(self.requests.accept(), "请求过于频繁，请稍后再试", 429)
        if method == "GET" and path in FILES:
            file, media = FILES[path]
            return (STATIC / file).read_bytes(), media
        require(path.startswith(BASE + "api/"), "未找到此页面", 404)
        op = path.removeprefix(BASE + "api/")
        require(op in {"state", "login", "logout", "save", "prepare", "publish", "withdraw", "test"},
                "未知操作", 404)
        require(method == ("GET" if op == "state" else "POST"), "请求方法不正确", 405)
        if method == "POST":
            require(env.get("HTTP_ORIGIN") == self.origin
                    and env.get("HTTP_SEC_FETCH_SITE", "same-origin") == "same-origin",
                    "来源校验未通过，请从管理首页打开", 403)
            data = json_body(env)
        now = time.monotonic()
        if op == "login":
            require(self.logins.accept(), "尝试次数过多，请五分钟后重试", 429)
            password = data.get("password")
            require(type(password) is str and len(password) <= 256 and
                    not re.search(r"[\ud800-\udfff]", password) and
                    hmac.compare_digest(derive(password, self.secret[:16]), self.secret[16:]),
                    "管理口令有误", 401)
            session_id = secrets.token_urlsafe(32)
            with self.lock:
                self.sessions = {k: s for k, s in self.sessions.items() if not s.expired(now)}
                if len(self.sessions) >= 16:
                    del self.sessions[next(iter(self.sessions))]
                session = self.sessions[session_id] = Session()
            headers.append(cookie(session_id, 8 * 3600))
            return {"csrf": session.csrf}
        jar = SimpleCookie()
        try:
            jar.load(env.get("HTTP_COOKIE", ""))
        except CookieError:
            raise Problem(401, "请先登录") from None
        sid = jar[COOKIE].value if COOKIE in jar else ""
        with self.lock:
            session = self.sessions.get(sid)
            if session is None or session.expired(now):
                self.sessions.pop(sid, None)
                raise Problem(401, "登录已过期，请重新登录")
            session.last = now
            if op == "state":
                query = env.get("QUERY_STRING", "")
                require(not query or re.fullmatch(r"offset=\d{1,7}", query))
                offset = int(query[7:]) if query else 0
                return {"csrf": session.csrf, **self.catalog.history(offset)}
            require(token_eq(env.get("HTTP_X_NOTICE_CSRF"), session.csrf),
                    "页面校验已失效，请刷新后重试", 403)
            require(self.writes.accept(), "操作太频繁，请稍后重试", 429)
            if op == "logout":
                del self.sessions[sid]
                headers.append(cookie("", 0))
                return {"ok": True}
            if op == "save":
                return {"row": self.catalog.save(data)}
            if op == "test":
                require(self.tests.accept(), "测试次数过多，请稍后重试", 429)
                return self.catalog.trial(data)
            target = identity(data)
            session.pending = {k: v for k, v in session.pending.items() if v[0] > now}
            if op == "prepare":
                action = data.get("action")
                row = self.catalog.preview(data, action)
                token = secrets.token_urlsafe(32)
                session.pending[token] = (now + 120, action, target)
                return {"confirmation": token, "row": row}
            token = data.get("confirmation")
            proof = session.pending.get(token) if type(token) is str else None
            require(data.get("confirmed") is True and proof and proof[1:] == (op, target),
                    "确认已失效，请重新预览并确认", 409)
            return {"row": self.catalog.change(data, op, token)}


def main():
    os.umask(0o027)
    catalog = Catalog(ROOT)
    if sys.argv[1:] == ["password"]:
        first = getpass.getpass("新管理口令（至少 14 个字符）: ")
        if not first or first != getpass.getpass("再次输入: "):
            raise SystemExit("两次口令不一致，未更改")
        set_password(catalog, first)
        print("口令已更新，请重启管理服务使旧会话失效。")
        return
    if sys.argv[1:]:
        raise SystemExit("usage: python admin.py [password]")
    logging.getLogger("waitress").setLevel(logging.ERROR)
    app = Admin(catalog, os.environ["NOTICE_ADMIN_ORIGIN"])
    serve(app, host="127.0.0.1", port=int(os.environ.get("NOTICE_ADMIN_PORT", "18765")),
          threads=4, max_request_body_size=16384, max_request_header_size=8192,
          channel_timeout=45, expose_tracebacks=False, ident="notice")


if __name__ == "__main__":
    main()
