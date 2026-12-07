"""Automated backend unit & integration tests (isolated SQLite in-memory DB)."""

from __future__ import annotations

import io
import os
from datetime import datetime, timezone

os.environ["APP_ENV"] = "development"
os.environ["DATABASE_URL"] = "sqlite:///:memory:"
os.environ["RUN_EMBEDDED_WORKER"] = "false"
os.environ["DEFAULT_DAILY_LIMIT"] = "5"

from openpyxl import Workbook

from app.services.limit_service import current_dhaka_date_and_reset
from app.services.phone_utils import (
    build_txt_export,
    build_xlsx_export,
    normalize_phone_token,
    parse_raw_text,
    parse_xlsx_bytes,
    sanitize_excel_cell,
)
from app.services.whatsapp_adapter import OfficialWhatsAppAdapter


def test_phone_normalization_and_deduplication():
    raw = """
    +880 1712-345678
    00880 (1712) 345678
    8801811223344
    01712345678
    12345
    =CMD()
    not_a_number
    """
    report = parse_raw_text(raw)
    assert report.valid_numbers == ["+8801712345678", "+8801811223344"]
    assert report.duplicate_count == 1
    assert len(report.invalid_entries) == 4


def test_normalize_phone_edges():
    assert normalize_phone_token("  +1 (415) 555-2671 ") == ("+14155552671", None)
    assert normalize_phone_token("00919876543210") == ("+919876543210", None)
    assert normalize_phone_token("01711111111")[1] == "missing_country_code"
    assert normalize_phone_token("123456")[1] == "too_short_min_7_digits"
    assert normalize_phone_token("1234567890123456")[1] == "too_long_max_15_digits"


def test_xlsx_parse_all_sheets_and_export():
    wb = Workbook()
    ws1 = wb.active
    ws1.append(["Phone"])
    ws1.append(["+8801712345678"])
    ws1.append([8801811223344])
    ws2 = wb.create_sheet("Sheet2")
    ws2.append(["8801712345678"])  # duplicate across worksheet
    ws2.append(["+919876543210"])
    buf = io.BytesIO()
    wb.save(buf)

    report = parse_xlsx_bytes(buf.getvalue())
    assert report.valid_numbers == ["+8801712345678", "+8801811223344", "+919876543210"]
    assert report.duplicate_count == 1

    txt = build_txt_export([("+8801712345678", "success", "validated_opt_in_contact", "2026-12-07T00:00:00Z")])
    assert b"+8801712345678" in txt

    xlsx = build_xlsx_export([("+8801712345678", "success", "=HYPERLINK(\"bad\")", "2026-12-07T00:00:00Z")])
    assert xlsx.startswith(b"PK\x03\x04")
    assert sanitize_excel_cell("=SUM(A1:A2)").startswith("'")
    assert sanitize_excel_cell("+8801712345678") == "+8801712345678"


def test_asia_dhaka_midnight_reset_boundary():
    # 2026-12-06 18:30 UTC == 2026-12-07 00:30 Asia/Dhaka (UTC+6)
    utc_dt = datetime(2026, 12, 6, 18, 30, 0, tzinfo=timezone.utc)
    usage_date, resets_utc, resets_dhaka, _ = current_dhaka_date_and_reset(utc_dt)
    assert usage_date.isoformat() == "2026-12-07"
    assert resets_utc == datetime(2026, 12, 7, 18, 0, 0, tzinfo=timezone.utc)
    assert "2026-12-08 00:00" in resets_dhaka


def test_official_whatsapp_adapter_honesty():
    adapter = OfficialWhatsAppAdapter()
    methods = {m.method: m.supported for m in adapter.supported_methods()}
    assert methods["official_cloud_api"] is True
    assert methods["qr_code"] is False
    assert methods["phone_pairing"] is False

    res = adapter.verify_and_connect("123456789012")
    assert res.ok is False
    assert res.error_code == "provider_not_configured"
