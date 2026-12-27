import { describe, expect, it } from 'vitest';
import {
  isAllowedRotationAngle,
  parseOcrLanguages,
  parseSplitRanges,
  validateCompressParams,
  validateMergeParams,
  validateOcrParams,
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

describe('validateCompressParams', () => {
  it('accepts valid content:// URI and optimizeLevel 1..9 with boolean flags', () => {
    const res = validateCompressParams({
      uri: 'content://com.android.providers.downloads/document/42',
      fileName: 'report.pdf',
      optimizeLevel: 7,
      grayscale: true,
      linearize: true,
    });
    expect(res).toEqual({
      ok: true,
      value: {
        uri: 'content://com.android.providers.downloads/document/42',
        fileName: 'report.pdf',
        optimizeLevel: 7,
        grayscale: true,
        linearize: true,
      },
    });
  });

  it('rejects non-content URIs and out-of-range optimizeLevel', () => {
    const nonContent = validateCompressParams({
      uri: 'file:///sdcard/doc.pdf',
      optimizeLevel: 5,
    });
    expect(nonContent.ok).toBe(false);
    if (!nonContent.ok) {
      expect(nonContent.error.code).toBe('INVALID_URI_SCHEME');
    }

    for (const badLevel of [0, 10, 4.5, Number.NaN]) {
      const res = validateCompressParams({
        uri: 'content://doc/1',
        optimizeLevel: badLevel,
      });
      expect(res.ok).toBe(false);
      if (!res.ok) {
        expect(res.error.code).toBe('INVALID_OPTIMIZE_LEVEL');
      }
    }
  });
});

describe('parseOcrLanguages & validateOcrParams', () => {
  it('parses and deduplicates Tesseract language lists from strings and arrays', () => {
    expect(parseOcrLanguages('eng, chi_sim，eng + jpn')).toEqual({
      ok: true,
      value: ['eng', 'chi_sim', 'jpn'],
    });
    expect(parseOcrLanguages(['eng', 'chi_tra'])).toEqual({
      ok: true,
      value: ['eng', 'chi_tra'],
    });
  });

  it('validates OCR parameters and enforces clean when cleanFinal is enabled', () => {
    const res = validateOcrParams({
      uri: 'content://doc/9',
      fileName: 'scan.pdf',
      languages: 'eng, chi_sim',
      ocrType: 'skip-text',
      ocrRenderType: 'hocr',
      sidecar: true,
      clean: false,
      cleanFinal: true,
    });
    expect(res).toEqual({
      ok: true,
      value: {
        uri: 'content://doc/9',
        fileName: 'scan.pdf',
        languages: ['eng', 'chi_sim'],
        ocrType: 'skip-text',
        ocrRenderType: 'hocr',
        sidecar: true,
        deskew: false,
        rotatePages: false,
        clean: true,
        cleanFinal: true,
        removeImagesAfter: false,
      },
    });
  });

  it('rejects missing/invalid languages, non-content URIs, and invalid ocrType/ocrRenderType', () => {
    const emptyLang = validateOcrParams({
      uri: 'content://doc/1',
      languages: '   ',
      ocrType: 'skip-text',
      ocrRenderType: 'hocr',
    });
    expect(emptyLang.ok).toBe(false);
    if (!emptyLang.ok) {
      expect(emptyLang.error.code).toBe('EMPTY_OCR_LANGUAGES');
    }

    const badLang = validateOcrParams({
      uri: 'content://doc/1',
      languages: 'eng, ../bad',
      ocrType: 'skip-text',
      ocrRenderType: 'hocr',
    });
    expect(badLang.ok).toBe(false);
    if (!badLang.ok) {
      expect(badLang.error.code).toBe('INVALID_OCR_LANGUAGE');
    }

    const badType = validateOcrParams({
      uri: 'content://doc/1',
      languages: ['eng'],
      ocrType: 'invalid-mode',
      ocrRenderType: 'hocr',
    });
    expect(badType.ok).toBe(false);
    if (!badType.ok) {
      expect(badType.error.code).toBe('INVALID_OCR_TYPE');
    }

    const badRender = validateOcrParams({
      uri: 'content://doc/1',
      languages: ['eng'],
      ocrType: 'force-ocr',
      ocrRenderType: 'pdfa',
    });
    expect(badRender.ok).toBe(false);
    if (!badRender.ok) {
      expect(badRender.error.code).toBe('INVALID_OCR_RENDER_TYPE');
    }

    const badUri = validateOcrParams({
      uri: 'data:application/pdf;base64,JVBERi0=',
      languages: ['eng'],
      ocrType: 'skip-text',
      ocrRenderType: 'hocr',
    });
    expect(badUri.ok).toBe(false);
    if (!badUri.ok) {
      expect(badUri.error.code).toBe('INVALID_URI_SCHEME');
    }
  });
});
