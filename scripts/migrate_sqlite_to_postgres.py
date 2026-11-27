#!/usr/bin/env python3
"""Export the legacy SQLite data as SQL that can be loaded into PostgreSQL.

The application creates its PostgreSQL schema via Hibernate, so this script
only exports the data for the tables that are part of the current JPA model.
"""

from __future__ import annotations

import argparse
import sqlite3
import sys
from datetime import datetime, timezone
from decimal import Decimal, InvalidOperation
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parents[1]
DEFAULT_SQLITE = PROJECT_ROOT / "e-commerce.db"

# Only columns mapped by the current JPA entities are exported. The legacy
# product_images table and products.discount_price column are not mapped.
TABLE_COLUMNS = {
    "categories": ("id", "name"),
    "products": ("id", "name", "description", "price", "stock", "category_id", "created_at"),
    "users": ("id", "email", "password_hash", "role", "created_at"),
}
TIMESTAMP_COLUMNS = {"created_at"}
DECIMAL_COLUMNS = {"price"}


def format_timestamp(value: object) -> str:
    """Hibernate stored timestamps in SQLite as epoch milliseconds."""
    millis: float
    if isinstance(value, (int, float)):
        millis = float(value)
    elif isinstance(value, str):
        try:
            millis = float(value)
        except ValueError:
            return value  # Already a SQL timestamp literal.
    else:
        return str(value)

    moment = datetime.fromtimestamp(millis / 1000.0, tz=timezone.utc)
    return moment.strftime("%Y-%m-%d %H:%M:%S.%f")


def sql_literal(value: object, column: str) -> str:
    if value is None:
        return "NULL"

    if column in TIMESTAMP_COLUMNS:
        return "'" + format_timestamp(value).replace("'", "''") + "'"

    if column in DECIMAL_COLUMNS:
        try:
            return format(Decimal(str(value)), "f")
        except InvalidOperation:
            pass

    if isinstance(value, (int, float, Decimal)):
        return str(value)

    return "'" + str(value).replace("'", "''") + "'"


def table_exists(connection: sqlite3.Connection, table: str) -> bool:
    row = connection.execute(
        "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", (table,)
    ).fetchone()
    return row is not None


def export(connection: sqlite3.Connection, source: Path) -> str:
    lines = [
        f"-- Exported from {source.name} by scripts/migrate_sqlite_to_postgres.py",
        "-- Run against an empty PostgreSQL database created by the application.",
        "BEGIN;",
    ]

    for table, columns in TABLE_COLUMNS.items():
        if not table_exists(connection, table):
            continue

        column_list = ", ".join(columns)
        rows = connection.execute(
            f"SELECT {column_list} FROM {table} ORDER BY id"
        ).fetchall()
        if not rows:
            continue

        lines.append(f"-- {table} ({len(rows)} rows)")
        for row in rows:
            values = ", ".join(
                sql_literal(value, column) for value, column in zip(row, columns)
            )
            lines.append(f"INSERT INTO {table} ({column_list}) VALUES ({values});")

        # Explicit ids do not advance PostgreSQL identity sequences.
        lines.append(
            f"SELECT setval(pg_get_serial_sequence('{table}', 'id'), "
            f"(SELECT MAX(id) FROM {table}));"
        )

    lines.append("COMMIT;")
    return "\n".join(lines) + "\n"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--sqlite",
        type=Path,
        default=DEFAULT_SQLITE,
        help=f"Legacy SQLite database (default: {DEFAULT_SQLITE})",
    )
    parser.add_argument(
        "--output",
        type=Path,
        help="Write SQL to this file instead of stdout",
    )
    args = parser.parse_args()

    sqlite_path = args.sqlite.expanduser().resolve()
    if not sqlite_path.is_file():
        parser.error(f"SQLite database not found: {sqlite_path}")

    connection = sqlite3.connect(sqlite_path.as_uri() + "?mode=ro", uri=True)
    try:
        sql = export(connection, sqlite_path)
    finally:
        connection.close()

    if args.output:
        output_path = args.output.expanduser()
        output_path.parent.mkdir(parents=True, exist_ok=True)
        output_path.write_text(sql, encoding="utf-8")
        print(f"Wrote {output_path}", file=sys.stderr)
    else:
        print(sql, end="")


if __name__ == "__main__":
    main()
