"""Host SQLite sanity check of the exact debug receipt DDL, without an Android runtime."""
import re
import sqlite3
from pathlib import Path

source = (Path(__file__).resolve().parents[2] / "app/src/debug/java/com/studiosubtitle/OwnedFixtureChunks.java").read_text()


def statements(method):
    body = source.split("static void " + method + "(", 1)[1].split("\n    }", 1)[0]
    return re.findall(r'db\.execSQL\("([^"]+)"\);', body)


def columns(db):
    return {col[1] for col in db.execute("PRAGMA table_info(receipt)")}


db = sqlite3.connect(":memory:", isolation_level=None)
for sql in statements("schema"):
    db.execute(sql)
assert db.execute("PRAGMA user_version").fetchone() == (2,)
assert columns(db) == {"k", "identity", "stream", "tag", "prefix", "psum", "phase", "original", "osum"}

# Derive the legacy schema by removing only the two v2 columns. The migration must
# preserve all of the original metadata, except the version, and be rollback-safe.
legacy = sqlite3.connect(":memory:", isolation_level=None)
legacy.execute("CREATE TABLE receipt(k INTEGER PRIMARY KEY CHECK(k=1),identity TEXT NOT NULL,stream TEXT NOT NULL,tag TEXT NOT NULL,prefix INTEGER NOT NULL,psum TEXT NOT NULL,phase INTEGER NOT NULL CHECK(phase IN (1,2)))")
legacy.execute(statements("schema")[1])
legacy.execute("PRAGMA user_version=1")
legacy.execute("INSERT INTO receipt VALUES(1,'id','stream','tag',8193,'sum',1)")
legacy.executemany("INSERT INTO chunk VALUES(?,?,?,?,?)",
                   [(0, "P", "stream", b"a" * 4096, "first"),
                    (4096, "P", "stream", b"b" * 4096, "second"),
                    (8192, "P", "stream", b"c", "third")])
old_rows = legacy.execute("SELECT * FROM chunk ORDER BY pos").fetchall()
migrate = statements("ensureCurrentForAppend")
assert migrate, "missing migration SQL"
legacy.execute("BEGIN")
for sql in migrate:
    legacy.execute(sql)
assert columns(legacy) == columns(db)
assert legacy.execute("SELECT prefix,psum,original,osum FROM receipt").fetchone() == (8193, "sum", 8193, "sum")
assert legacy.execute("PRAGMA user_version").fetchone() == (2,)
legacy.execute("INSERT INTO chunk VALUES(8193,'R','stream',?,'suffix')", (b"d",))
legacy.execute("UPDATE receipt SET prefix=8194,psum='extended'")
legacy.execute("ROLLBACK")
assert columns(legacy) == columns(db) - {"original", "osum"}
assert legacy.execute("PRAGMA user_version").fetchone() == (1,)
assert legacy.execute("SELECT * FROM receipt").fetchone() == (1, "id", "stream", "tag", 8193, "sum", 1)
assert legacy.execute("SELECT * FROM chunk ORDER BY pos").fetchall() == old_rows
legacy.execute("BEGIN")
for sql in migrate:
    legacy.execute(sql)
legacy.execute("INSERT INTO chunk VALUES(8193,'R','stream',?,'suffix')", (b"d",))
legacy.execute("UPDATE receipt SET prefix=8194,psum='extended'")
legacy.execute("COMMIT")
assert legacy.execute("SELECT prefix,psum,original,osum FROM receipt").fetchone() == (8194, "extended", 8193, "sum")
assert legacy.execute("SELECT * FROM chunk ORDER BY pos").fetchall() == old_rows + [(8193,"R","stream",b"d","suffix")]
print("PASS: v2 receipt schema, v1 upgrade metadata and rollback")
