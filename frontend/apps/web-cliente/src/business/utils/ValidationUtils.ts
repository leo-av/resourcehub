export function isValidIsoInterval(startAt: string, endAt: string): boolean {
  if (!startAt || !endAt) {
    return false;
  }
  const startMs = Date.parse(startAt);
  const endMs = Date.parse(endAt);
  return Number.isFinite(startMs) && Number.isFinite(endMs) && startMs < endMs;
}
