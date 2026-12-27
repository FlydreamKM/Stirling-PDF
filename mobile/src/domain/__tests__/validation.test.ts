import { describe, expect, it } from 'vitest';
import {
  isAllowedRotationAngle,
  parseSplitRanges,
  validateMergeParams,
  validateRotateParams,
  validateRotationRules,
  validateSplitParams,
} from '../validation';

describe('validateMergeParams', () => {
  it('rejects fewer than two files', () => {
    const empty = validateMergeParams([]);
    expect(empty.ok).toBe(false);
    if (!empty.ok) {
      expect(empty.error.code).toBe('INSUFFICIENT_FILES');
    }

    const single = validateMergeParams(['content://doc/1']);
    expect(single.ok).toBe(false);
    if (!single.ok) {
      expect(single.error.code).toBe('INSUFFICIENT_FILES');
    }
  });

  it('accepts two or more URIs and normalizes output filename', () => {
    const res = validateMergeParams(
      ['content://doc/1', 'content://doc/2'],
      'combined',
    );
    expect(res).toEqual({
      ok: true,
      value: {
        uris: ['content://doc/1', 'content://doc/2'],
        outputName: 'combined.pdf',
      },
    });
  });

  it('rejects path traversal in output filename', () => {
    const res = validateMergeParams(
      ['content://doc/1', 'content://doc/2'],
      '../evil.pdf',
    );
    expect(res.ok).toBe(false);
    if (!res.ok) {
      expect(res.error.code).toBe('INVALID_OUTPUT_NAME');
    }
  });
});

describe('parseSplitRanges & validateSplitParams', () => {
  it('parses comma-separated ranges including single pages and Chinese commas', () => {
    expect(parseSplitRanges('1-2, 4-5')).toEqual({
      ok: true,
      value: [
        { start: 1, end: 2 },
        { start: 4, end: 5 },
      ],
    });

    expect(parseSplitRanges('1，3-4；5', 5)).toEqual({
      ok: true,
      value: [
        { start: 1, end: 1 },
        { start: 3, end: 4 },
        { start: 5, end: 5 },
      ],
    });
  });

  it('rejects empty, zero, reversed, malformed, and out-of-bounds page ranges', () => {
    expect(parseSplitRanges('   ').ok).toBe(false);

    const zeroPage = parseSplitRanges('0-2');
    expect(zeroPage.ok).toBe(false);
    if (!zeroPage.ok) {
      expect(zeroPage.error.code).toBe('INVALID_PAGE_NUMBER');
    }

    const reversed = parseSplitRanges('5-3');
    expect(reversed.ok).toBe(false);
    if (!reversed.ok) {
      expect(reversed.error.code).toBe('INVALID_PAGE_RANGE_ORDER');
    }

    const malformed = parseSplitRanges('1-2-3');
    expect(malformed.ok).toBe(false);
    if (!malformed.ok) {
      expect(malformed.error.code).toBe('INVALID_PAGE_RANGE_SYNTAX');
    }

    const outOfBounds = parseSplitRanges('1-2, 4-6', 5);
    expect(outOfBounds.ok).toBe(false);
    if (!outOfBounds.ok) {
      expect(outOfBounds.error.code).toBe('PAGE_OUT_OF_BOUNDS');
    }
  });

  it('requires a source URI for split params', () => {
    const missing = validateSplitParams('', '1-2');
    expect(missing.ok).toBe(false);
    if (!missing.ok) {
      expect(missing.error.code).toBe('MISSING_SOURCE_FILE');
    }
  });
});

describe('validateRotationRules & validateRotateParams', () => {
  it('accepts only 90, 180, and 270 degree angles', () => {
    expect(isAllowedRotationAngle(90)).toBe(true);
    expect(isAllowedRotationAngle(180)).toBe(true);
    expect(isAllowedRotationAngle(270)).toBe(true);
    expect(isAllowedRotationAngle(0)).toBe(false);
    expect(isAllowedRotationAngle(45)).toBe(false);
    expect(isAllowedRotationAngle(-90)).toBe(false);
    expect(isAllowedRotationAngle(360)).toBe(false);
  });

  it('validates multi-page rotation rules strictly', () => {
    const valid = validateRotateParams(
      'content://doc/1',
      [
        { page: 1, degrees: 90 },
        { page: 2, degrees: 180 },
      ],
      'turned',
      2,
    );
    expect(valid).toEqual({
      ok: true,
      value: {
        uri: 'content://doc/1',
        rotations: [
          { page: 1, degrees: 90 },
          { page: 2, degrees: 180 },
        ],
        outputName: 'turned.pdf',
      },
    });
  });

  it('rejects invalid page numbers, disallowed angles, duplicates, and out-of-bounds pages', () => {
    const empty = validateRotationRules([]);
    expect(empty.ok).toBe(false);
    if (!empty.ok) {
      expect(empty.error.code).toBe('EMPTY_ROTATIONS');
    }

    const badPage = validateRotationRules([{ page: 0, degrees: 90 }]);
    expect(badPage.ok).toBe(false);
    if (!badPage.ok) {
      expect(badPage.error.code).toBe('INVALID_PAGE_NUMBER');
    }

    const badAngle = validateRotationRules([{ page: 1, degrees: 45 }]);
    expect(badAngle.ok).toBe(false);
    if (!badAngle.ok) {
      expect(badAngle.error.code).toBe('INVALID_ROTATION_ANGLE');
    }

    const duplicate = validateRotationRules([
      { page: 1, degrees: 90 },
      { page: 1, degrees: 180 },
    ]);
    expect(duplicate.ok).toBe(false);
    if (!duplicate.ok) {
      expect(duplicate.error.code).toBe('DUPLICATE_ROTATION_PAGE');
    }

    const oob = validateRotationRules([{ page: 3, degrees: 270 }], 2);
    expect(oob.ok).toBe(false);
    if (!oob.ok) {
      expect(oob.error.code).toBe('PAGE_OUT_OF_BOUNDS');
    }
  });
});
