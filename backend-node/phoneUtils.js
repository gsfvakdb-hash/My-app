'use strict';

const ExcelJS = require('exceljs');

const SPLIT_REGEX = /[\r\n,;\t|]+/;

function normalizePhoneToken(raw) {
  if (raw === null || raw === undefined) return { normalized: null, reason: null };
  const trimmed = String(raw).trim();
  if (!trimmed) return { normalized: null, reason: null };
  if (trimmed.startsWith('=') || trimmed.startsWith('@')) {
    return { normalized: null, reason: 'invalid_characters' };
  }
  if (!/\d/.test(trimmed)) {
    return { normalized: null, reason: 'no_digits' };
  }
  let digits = trimmed.replace(/\D+/g, '');
  if (digits.startsWith('00')) {
    digits = digits.slice(2);
  }
  if (digits.length < 7) return { normalized: null, reason: 'too_short_min_7_digits' };
  if (digits.length > 15) return { normalized: null, reason: 'too_long_max_15_digits' };
  if (digits.startsWith('0')) return { normalized: null, reason: 'missing_country_code' };
  return { normalized: `+${digits}`, reason: null };
}

function parseTokens(tokens) {
  const seen = new Set();
  const valid = [];
  const invalid = [];
  let duplicates = 0;

  for (const raw of tokens) {
    const trimmed = String(raw ?? '').trim();
    if (!trimmed) continue;
    const { normalized, reason } = normalizePhoneToken(trimmed);
    if (reason) {
      if (invalid.length < 500) {
        invalid.push({ raw: trimmed.slice(0, 48), reason });
      }
    } else if (normalized) {
      if (seen.has(normalized)) {
        duplicates += 1;
      } else {
        seen.add(normalized);
        valid.push(normalized);
      }
    }
  }

  return { valid, invalid, duplicates };
}

function parseTextNumbers(rawText) {
  if (!rawText || typeof rawText !== 'string') {
    return { valid: [], invalid: [], duplicates: 0 };
  }
  return parseTokens(rawText.split(SPLIT_REGEX));
}

async function parseUploadedFile(buffer, originalName) {
  const lower = (originalName || '').toLowerCase();
  if (lower.endsWith('.txt') || lower.endsWith('.csv')) {
    const text = buffer.toString('utf8');
    return {
      sourceType: lower.endsWith('.csv') ? 'csv' : 'txt',
      ...parseTextNumbers(text),
    };
  }
  if (lower.endsWith('.xlsx')) {
    const workbook = new ExcelJS.Workbook();
    await workbook.xlsx.load(buffer);
    const tokens = [];
    workbook.eachSheet((worksheet) => {
      worksheet.eachRow({ includeEmpty: false }, (row) => {
        row.eachCell({ includeEmpty: false }, (cell) => {
          const val = cell.value;
          if (typeof val === 'number') {
            tokens.push(String(Math.trunc(val)));
          } else if (typeof val === 'string') {
            tokens.push(...val.split(SPLIT_REGEX));
          } else if (val && typeof val === 'object' && typeof val.text === 'string') {
            tokens.push(...val.text.split(SPLIT_REGEX));
          } else if (val && typeof val === 'object' && Array.isArray(val.richText)) {
            const joined = val.richText.map((r) => r.text || '').join('');
            tokens.push(...joined.split(SPLIT_REGEX));
          }
        });
      });
    });
    return {
      sourceType: 'xlsx',
      ...parseTokens(tokens),
    };
  }
  throw new Error('UNSUPPORTED_FILE_TYPE');
}

module.exports = {
  normalizePhoneToken,
  parseTextNumbers,
  parseUploadedFile,
};
