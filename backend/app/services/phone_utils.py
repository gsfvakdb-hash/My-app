"""Phone normalization, safe TXT/XLSX parsing, and formula-safe export helpers."""

from __future__ import annotations

import io
import re
from dataclasses import dataclass, field
from typing import Iterable

from openpyxl import Workbook, load_workbook

_SPLIT_PATTERN = re.compile(r"[\r\n,;|\t]+")
_NON_DIGIT = re.compile(r"\D+")
_SAFE_E164 = re.compile(r"^\+\d{7,15}$")
_DANGEROUS_PREFIXES = ("=", "+", "-", "@", "\t", "\r")

ALLOWED_EXTENSIONS = {".txt", ".xlsx"}
ALLOWED_MIME_TYPES = {
    "text/plain",
    "text/csv",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/octet-stream",
    "",
}


@dataclass
class ParseReport:
    valid_numbers: list[str] = field(default_factory=list)
    duplicate_count: int = 0
    invalid_entries: list[tuple[str, str]] = field(default_factory=list)
    total_tokens_seen: int = 0


def normalize_phone_token(raw: str) -> tuple[str | None, str | None]:
    """Normalize a single phone string into E.164 digits-with-plus format (+8801...).

    Strips spaces, dashes, plus signs, parentheses, and converts leading 00 to +.
    Enforces international length 7..15 digits with country code (rejects leading 0 local numbers).
    """
    trimmed = (raw or "").strip()
    if not trimmed:
        return None, None
    # Reject Excel/CSV formula injection attempts before digit check
    if trimmed[0] in ("=", "@"):
        return None, "invalid_characters"

    # Skip obvious header labels like "phone", "number", "mobile"
    if not any(ch.isdigit() for ch in trimmed):
        return None, "no_digits"

    digits = _NON_DIGIT.sub("", trimmed)
    if digits.startswith("00"):
        digits = digits[2:]

    if len(digits) < 7:
        return None, "too_short_min_7_digits"
    if len(digits) > 15:
        return None, "too_long_max_15_digits"
    if digits.startswith("0"):
        return None, "missing_country_code"

    return f"+{digits}", None


def parse_phone_tokens(tokens: Iterable[str], max_invalid_samples: int = 50) -> ParseReport:
    report = ParseReport()
    seen: set[str] = set()

    for raw in tokens:
        text = (raw or "").strip()
        if not text:
            continue
        report.total_tokens_seen += 1
        normalized, err = normalize_phone_token(text)
        if err is not None:
            report.invalid_entries.append((text[:48], err))
            continue
        if normalized is None:
            continue
        if normalized in seen:
            report.duplicate_count += 1
            continue
        seen.add(normalized)
        report.valid_numbers.append(normalized)

    return report


def parse_raw_text(raw_text: str) -> ParseReport:
    lines = _SPLIT_PATTERN.split(raw_text or "")
    return parse_phone_tokens(lines)


def parse_txt_bytes(data: bytes) -> ParseReport:
    text = data.decode("utf-8", errors="ignore")
    return parse_raw_text(text)


def parse_xlsx_bytes(data: bytes, max_cells_scan: int = 100_000) -> ParseReport:
    """Safely read all worksheets using read_only=True and data_only=True (never evaluates formulas)."""
    tokens: list[str] = []
    wb = load_workbook(io.BytesIO(data), read_only=True, data_only=True)
    try:
        scanned = 0
        for sheet in wb.worksheets:
            for row in sheet.iter_rows(values_only=True):
                for cell_val in row:
                    scanned += 1
                    if scanned > max_cells_scan:
                        break
                    if cell_val is None:
                        continue
                    if isinstance(cell_val, float) and cell_val.is_integer():
                        tokens.append(str(int(cell_val)))
                    else:
                        tokens.append(str(cell_val).strip())
                if scanned > max_cells_scan:
                    break
            if scanned > max_cells_scan:
                break
    finally:
        wb.close()
    return parse_phone_tokens(tokens)


def sanitize_excel_cell(value: str) -> str:
    """Prevent spreadsheet formula injection on exported strings."""
    if not value:
        return ""
    if _SAFE_E164.match(value):
        # Prefix apostrophe only? Wait: openpyxl writes data_type='s' strings cleanly;
        # prepending "'" guarantees Excel treats "+880..." as plain text, not formula.
        return value
    if value[0] in _DANGEROUS_PREFIXES:
        return "'" + value
    return value


def build_txt_export(rows: list[tuple[str, str, str, str]]) -> bytes:
    """Build clean UTF-8 TXT export: phone | status | result_code | processed_at."""
    lines = [
        "# WhatsApp Utility Export",
        "# Columns: phone_number | status | result_code | processed_at_utc",
    ]
    for phone, status_str, code, processed_at in rows:
        lines.append(f"{phone} | {status_str} | {code or '-'} | {processed_at or '-'}")
    return ("\n".join(lines) + "\n").encode("utf-8")


def build_xlsx_export(rows: list[tuple[str, str, str, str]]) -> bytes:
    """Build formula-safe XLSX export using openpyxl."""
    wb = Workbook()
    ws = wb.active
    ws.title = "Results"
    ws.append(["Phone Number", "Status", "Result Code", "Processed At (UTC)"])
    for phone, status_str, code, processed_at in rows:
        safe_phone = sanitize_excel_cell(phone)
        row_idx = ws.max_row + 1
        c_phone = ws.cell(row=row_idx, column=1, value=safe_phone)
        c_phone.number_format = "@"
        c_phone.data_type = "s"
        ws.cell(row=row_idx, column=2, value=sanitize_excel_cell(status_str))
        ws.cell(row=row_idx, column=3, value=sanitize_excel_cell(code or "-"))
        ws.cell(row=row_idx, column=4, value=sanitize_excel_cell(processed_at or "-"))

    ws.column_dimensions["A"].width = 22
    ws.column_dimensions["B"].width = 16
    ws.column_dimensions["C"].width = 28
    ws.column_dimensions["D"].width = 26

    buf = io.BytesIO()
    wb.save(buf)
    buf.seek(0)
    return buf.read()


def mask_phone(phone: str) -> str:
    digits = _NON_DIGIT.sub("", phone or "")
    if len(digits) <= 6:
        return f"+{digits}"
    return f"+{digits[:3]}****{digits[-4:]}"
