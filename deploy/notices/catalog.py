"""Single writer. Only complete, validated, published snapshots cross the service boundary."""
from __future__ import annotations

from contextlib import closing
import hashlib
import os
from pathlib import Path
import re
import secrets
import sqlite3
import tempfile
import threading

from common import MAX_ACTIVE, MAX_DAYS, Problem, clean_text, encoded, now_ms, require, test_path, trusted_url


SCHEMA = """
CREATE TABLE IF NOT EXISTS notices (
    id TEXT PRIMARY KEY, revision INTEGER NOT NULL,
    title TEXT NOT NULL, body TEXT NOT NULL, url TEXT NOT NULL,
    expiresAtMs INTEGER NOT NULL, savedAtMs INTEGER NOT NULL,
    publishedAtMs INTEGER, withdrawnAtMs INTEGER, number INTEGER UNIQUE,
    receipt TEXT
);
CREATE INDEX IF NOT EXISTS by_update ON notices(savedAtMs DESC);
CREATE TABLE IF NOT EXISTS state (singleton INTEGER PRIMARY KEY CHECK(singleton=1), revision INTEGER NOT NULL);
INSERT OR IGNORE INTO state VALUES(1, 0);
"""


def atomic_write(path: Path, payload: bytes, mode=0o640):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
        tmp = Path(f.name)
        try:
            f.write(payload)
            f.flush()
            os.fsync(f.fileno())
        except BaseException:
            f.close()
            tmp.unlink(missing_ok=True)
            raise
    try:
        tmp.chmod(mode)
        os.replace(tmp, path)
    finally:
        tmp.unlink(missing_ok=True)


def identity(data):
    key, revision = data.get("id"), data.get("revision")
    require(type(key) is str and re.fullmatch("[0-9a-f]{32}", key), "通知标识有误")
    require(type(revision) is int and 0 <= revision < 2**53, "版本号有误")
    return key, revision


def status(row, now):
    if row["withdrawnAtMs"] is not None:
        return "withdrawn"
    if row["publishedAtMs"] is None:
        return "draft"
    return "expired" if row["expiresAtMs"] <= now else "published"


def admin_record(row, now):
    return {**{k: row[k] for k in row.keys() if k != "receipt"}, "status": status(row, now)}


def public_record(row):
    return {"id": row["number"], **{k: row[k] for k in ("title", "body", "url", "publishedAtMs", "expiresAtMs")}}


def valid_expiry(value, now):
    require(type(value) is int and now < value <= now + MAX_DAYS * 86_400_000,
            f"到期时间须晚于当前时间且在 {MAX_DAYS} 天内")
    return value


class Catalog:
    def __init__(self, root: Path, clock=now_ms):
        self.private = root / "private"
        self.public = root / "public"
        self.private.mkdir(parents=True, exist_ok=True, mode=0o700)
        self.public.mkdir(parents=True, exist_ok=True, mode=0o750)
        self.clock = clock
        self.lock = threading.RLock()
        self.pending_export = False
        with closing(self.connect()) as db:
            db.executescript(SCHEMA)
            self.export(db)
        self.prune_trials()

    def connect(self):
        db = sqlite3.connect(self.private / "notices.sqlite", timeout=5)
        db.row_factory = sqlite3.Row
        return db

    def export(self, db):
        rev = db.execute("SELECT revision FROM state").fetchone()[0]
        rows = db.execute("""SELECT * FROM notices WHERE publishedAtMs IS NOT NULL
                             AND withdrawnAtMs IS NULL AND expiresAtMs > ? ORDER BY number DESC""", (self.clock(),))
        message = {"version": 1, "revision": rev, "items": [public_record(row) for row in rows]}
        self.pending_export = True
        try:
            atomic_write(self.public / "feed.json", encoded(message))
        except OSError:
            raise Problem(503, "已保存变更，公开列表暂未同步。请检查磁盘和权限后刷新。") from None
        self.pending_export = False

    def history(self, offset=0):
        with self.lock, closing(self.connect()) as db:
            if self.pending_export:
                self.export(db)
            now = self.clock()
            total = db.execute("SELECT count(*) FROM notices").fetchone()[0]
            rows = db.execute("SELECT * FROM notices ORDER BY savedAtMs DESC, id LIMIT 50 OFFSET ?", (offset,))
            return {"serverTimeMs": now, "total": total, "rows": [admin_record(row, now) for row in rows]}

    def save(self, data):
        key, rev = identity(data)
        now = self.clock()
        fields = {
            "title": clean_text(data.get("title"), "标题", 60),
            "body": clean_text(data.get("body"), "正文", 1800, multi=True),
            "url": trusted_url(data.get("url", "")),
            "expiresAtMs": valid_expiry(data.get("expiresAtMs"), now),
        }
        with self.lock, closing(self.connect()) as db, db:
            db.execute("BEGIN IMMEDIATE")
            old = db.execute("SELECT * FROM notices WHERE id=?", (key,)).fetchone()
            if old is None:
                require(rev == 0, "草稿不存在，请刷新", 409)
                db.execute("""INSERT INTO notices (id,revision,title,body,url,expiresAtMs,savedAtMs)
                              VALUES (?,1,?,?,?,?,?)""", (key, *fields.values(), now))
            else:
                require(status(old, now) == "draft", "已发布的通知不可编辑，请另建草稿", 409)
                if all(old[k] == v for k, v in fields.items()):
                    return admin_record(old, now)
                require(old["revision"] == rev, "草稿已在别处更新，请刷新后核对", 409)
                db.execute("""UPDATE notices SET revision=revision+1,title=?,body=?,url=?,expiresAtMs=?,
                              savedAtMs=? WHERE id=?""", (*fields.values(), now, key))
            return admin_record(db.execute("SELECT * FROM notices WHERE id=?", (key,)).fetchone(), now)

    def check_target(self, db, data, action):
        key, rev = identity(data)
        now = self.clock()
        row = db.execute("SELECT * FROM notices WHERE id=?", (key,)).fetchone()
        require(row is not None and row["revision"] == rev, "内容已更新，请刷新后重新核对", 409)
        expected = "published" if action == "withdraw" else "draft"
        require(status(row, now) == expected, "当前状态不支持此操作，请刷新", 409)
        valid_expiry(row["expiresAtMs"], now)
        return row

    def preview(self, data, action):
        require(action in ("publish", "withdraw"))
        with self.lock, closing(self.connect()) as db:
            return admin_record(self.check_target(db, data, action), self.clock())

    def change(self, data, action, confirmation):
        """The caller has already authenticated the session and the short-lived confirmation."""
        key, _ = identity(data)
        require(action in ("publish", "withdraw"))
        receipt = hashlib.sha256((action + confirmation).encode()).hexdigest()
        with self.lock, closing(self.connect()) as db:
            with db:
                db.execute("BEGIN IMMEDIATE")
                row = db.execute("SELECT * FROM notices WHERE id=?", (key,)).fetchone()
                now = self.clock()
                if row is None or row["receipt"] != receipt:
                    self.check_target(db, data, action)
                    if action == "publish":
                        active = db.execute("""SELECT count(*) FROM notices WHERE publishedAtMs IS NOT NULL
                                               AND withdrawnAtMs IS NULL AND expiresAtMs > ?""", (now,)).fetchone()[0]
                        require(active < MAX_ACTIVE, "当前生效通知已满，请先撤回旧通知", 409)
                    db.execute("UPDATE state SET revision=revision+1")
                    number = db.execute("SELECT revision FROM state").fetchone()[0]
                    if action == "publish":
                        db.execute("""UPDATE notices SET revision=revision+1, publishedAtMs=?, number=?,
                                      savedAtMs=?, receipt=? WHERE id=?""", (now, number, now, receipt, key))
                    else:
                        db.execute("""UPDATE notices SET revision=revision+1, withdrawnAtMs=?, savedAtMs=?,
                                      receipt=? WHERE id=?""", (now, now, receipt, key))
            # A retry after an interrupted export regenerates the same snapshot and never republishes.
            self.export(db)
            return admin_record(db.execute("SELECT * FROM notices WHERE id=?", (key,)).fetchone(), self.clock())

    def prune_trials(self):
        for path in self.public.glob("trial-*.json"):
            if path.stat().st_mtime * 1000 < self.clock() - 600_000:
                path.unlink(missing_ok=True)

    def trial(self, data):
        with self.lock, closing(self.connect()) as db:
            draft = self.check_target(db, data, "test")
            self.prune_trials()
            code = secrets.token_hex(12)
            now = self.clock()
            item = public_record(draft)
            item.update(id=-1-secrets.randbelow(2**52), publishedAtMs=now,
                        expiresAtMs=min(draft["expiresAtMs"], now + 600_000))
            atomic_write(test_path(self.public, code), encoded(item))
            return {"code": code, "expiresAtMs": item["expiresAtMs"]}
