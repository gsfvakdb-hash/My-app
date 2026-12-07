'use strict';

/**
 * Parses human-friendly premium duration expressions such as:
 *   "1m", "30d", "1m 15d", "2h 30s", "1y 2m", "45min", "2w"
 * Convention matching prompt:
 *   y = 365 days, m / mo = 30 days (month), w = 7 days, d = 1 day,
 *   h = 1 hour, min / mi = 1 minute, s = 1 second.
 */
function parseDurationToMs(input) {
  if (!input || typeof input !== 'string') return null;
  const cleaned = input.trim().toLowerCase();
  if (!cleaned) return null;

  const regex = /(\d+)\s*(y|yr|yrs|year|years|mo|mon|month|months|min|mins|minute|minutes|mi|m|w|wk|week|weeks|d|day|days|h|hr|hrs|hour|hours|s|sec|secs|second|seconds)\b/gi;
  let totalMs = 0;
  let matchedAnything = false;
  let consumed = '';

  let match;
  while ((match = regex.exec(cleaned)) !== null) {
    matchedAnything = true;
    consumed += match[0];
    const value = Number.parseInt(match[1], 10);
    const unit = match[2].toLowerCase();
    if (!Number.isFinite(value) || value <= 0) return null;

    if (unit.startsWith('y')) totalMs += value * 365 * 24 * 60 * 60 * 1000;
    else if (unit === 'min' || unit === 'mins' || unit.startsWith('minute') || unit === 'mi') {
      totalMs += value * 60 * 1000;
    } else if (unit.startsWith('m')) totalMs += value * 30 * 24 * 60 * 60 * 1000;
    else if (unit.startsWith('w')) totalMs += value * 7 * 24 * 60 * 60 * 1000;
    else if (unit.startsWith('d')) totalMs += value * 24 * 60 * 60 * 1000;
    else if (unit.startsWith('h')) totalMs += value * 60 * 60 * 1000;
    else if (unit.startsWith('s')) totalMs += value * 1000;
  }

  // Ensure no unparsed junk tokens remain (only whitespace/commas/+ allowed between parts)
  const leftover = cleaned.replace(regex, '').replace(/[\s,+]+/g, '');
  if (!matchedAnything || leftover.length > 0 || totalMs <= 0) {
    return null;
  }

  // Cap at 10 years to guard against overflow
  const maxMs = 10 * 365 * 24 * 60 * 60 * 1000;
  if (totalMs > maxMs) return null;

  return totalMs;
}

module.exports = { parseDurationToMs };
