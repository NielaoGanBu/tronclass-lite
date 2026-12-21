"""The delivery process needs only this module and reader.py, never the admin database."""
from __future__ import annotations

from collections import deque
import hashlib
import json
import os
from pathlib import Path
import re
import threading
import time
from urllib.parse import urlsplit

ROOT = Path(os.environ.get("NOTICE_DATA_DIR", "/var/lib/usst-notices"))
PREFIX = "/usst-notices/v1/"
MAX_ACTIVE = 50
MAX_DAYS = 30
ALLOWED_HOSTS = frozenset(("blog.nyqking.top", "proj.knie.dev", "bksy.usst.edu.cn"))
CODE = re.compile("[0-9a-f]{24}")


def now_ms():
    return time.time_ns() // 1_000_000


def encoded(obj):
    return json.dumps(obj, ensure_ascii=False, separators=(",", ":"), allow_nan=False).encode("utf-8")


def test_path(public, code):
    return public / ("trial-" + hashlib.sha256(code.encode("ascii")).hexdigest() + ".json")


class Problem(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status = status


def require(ok, message="参数有误", status=400):
    if not ok:
        raise Problem(status, message)


def clean_text(value, label, limit, *, multi=False):
    require(type(value) is str, label + "格式不正确")
    text = value.replace("\r\n", "\n").strip()
    require(text and len(text) <= limit, f"{label}请填写 1 至 {limit} 个字符")
    require(not re.search(r"[\x00-\x09\x0b-\x1f\x7f\ud800-\udfff\u202a-\u202e\u2066-\u2069]", text)
            and (multi or "\n" not in text), label + "含不支持的控制字符")
    return text


def trusted_url(value):
    if value == "":
        return ""
    url = clean_text(value, "链接", 512)
    try:
        parts = urlsplit(url)
    except ValueError:
        raise Problem(400, "链接格式不正确") from None
    require(url.startswith("https://") and parts.netloc in ALLOWED_HOSTS
            and not re.search(r'[\s\\<>"\x7f{}|^]|\x60|%(?![0-9a-f]{2})|%(?:0a|0d|00|5c)', url, re.I),
            "仅支持指定站点的 HTTPS 链接")
    return url


class Limiter:
    """Sliding windows with a hard memory cap. Keys stay in RAM and are never logged."""

    def __init__(self, count, seconds, max_keys=4096):
        self.count = count
        self.seconds = seconds
        self.max_keys = max_keys
        self.events = {}
        self.lock = threading.Lock()

    def accept(self, key="global"):
        now = time.monotonic()
        cutoff = now - self.seconds
        with self.lock:
            if key not in self.events and len(self.events) >= self.max_keys:
                self.events = {k: q for k, q in self.events.items() if q and q[-1] > cutoff}
                if len(self.events) >= self.max_keys:
                    return False
            window = self.events.setdefault(key, deque())
            while window and window[0] <= cutoff:
                window.popleft()
            if len(window) >= self.count:
                return False
            window.append(now)
            return True
