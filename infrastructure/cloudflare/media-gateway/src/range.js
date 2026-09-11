export class MediaRangeError extends Error {}

function parseInteger(value) {
  if (!/^(0|[1-9][0-9]*)$/.test(value)) throw new MediaRangeError('invalid range');
  const number = Number(value);
  if (!Number.isSafeInteger(number)) throw new MediaRangeError('invalid range');
  return number;
}

/** Parse one RFC 9110 byte range. Multi-range responses are intentionally unsupported. */
export function parseMediaRange(value, size) {
  if (value == null || value === '') return null;
  if (!Number.isSafeInteger(size) || size < 0 || typeof value !== 'string') {
    throw new MediaRangeError('invalid range');
  }
  if (value.includes(',')) throw new MediaRangeError('multiple ranges unsupported');
  const match = /^bytes=([0-9]*)-([0-9]*)$/.exec(value.trim());
  if (!match || (match[1] === '' && match[2] === '') || size === 0) {
    throw new MediaRangeError('invalid range');
  }

  let start;
  let end;
  if (match[1] === '') {
    const suffix = parseInteger(match[2]);
    if (suffix === 0) throw new MediaRangeError('invalid suffix range');
    const length = Math.min(suffix, size);
    start = size - length;
    end = size - 1;
  } else {
    start = parseInteger(match[1]);
    if (start >= size) throw new MediaRangeError('unsatisfied range');
    end = match[2] === '' ? size - 1 : Math.min(parseInteger(match[2]), size - 1);
    if (end < start) throw new MediaRangeError('invalid range');
  }
  return { start, end, length: end - start + 1 };
}

export function shouldHonorRange(ifRange, etag) {
  if (!ifRange) return true;
  return !ifRange.startsWith('W/') && ifRange === etag;
}
