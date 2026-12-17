"""Reclaim DB space after the asset migration (bt.hub.assets). Run with the app STOPPED.

  docker compose stop && python scripts/vacuum_db.py /path/to/data/bt.sqlite3 && docker compose start

Needs free disk space about equal to the DB size (VACUUM rewrites the file). Refuses while legacy BLOB rows remain.
"""
import sqlite3
import sys
from pathlib import Path

db = Path(sys.argv[1] if len(sys.argv) > 1 else 'data/bt.sqlite3')
con = sqlite3.connect(db, timeout=60)
left = con.execute("SELECT count(*) FROM capturedasset WHERE path = '' AND length(data) > 0").fetchone()[0]
if left and '--force' not in sys.argv:
    sys.exit(f'{left} legacy BLOB rows still in the DB; let the app finish migrating (or pass --force).')
before = db.stat().st_size
con.execute('VACUUM')
con.close()
print(f'{before / 1e9:.2f} GB -> {db.stat().st_size / 1e9:.2f} GB')
