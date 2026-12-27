import type {
  CompressParams,
  OcrParams,
  OcrRenderType,
  OcrType,
  PageRange,
  PageRotation,
  RotationAngle,
  ValidationResult,
} from './types';

export const ALLOWED_ROTATION_ANGLES: readonly RotationAngle[] = [90, 180, 270];
export const MIN_OPTIMIZE_LEVEL = 1;
export const MAX_OPTIMIZE_LEVEL = 9;
export const ALLOWED_OCR_TYPES: readonly OcrType[] = [
  'skip-text',
  'force-ocr',
  'Normal',
];
export const ALLOWED_OCR_RENDER_TYPES: readonly OcrRenderType[] = [
  'hocr',
  'sandwich',
];

const UNSAFE_NAME_PATTERN = /[\\/\0]|\.\./;
const RANGE_TOKEN_PATTERN = /^(\d+)(?:\s*-\s*(\d+))?$/;
const OCR_LANGUAGE_CODE_PATTERN = /^[a-zA-Z0-9_-]{2,20}$/;
const CONTENT_URI_PREFIX = 'content://';

export function isAllowedRotationAngle(value: number): value is RotationAngle {
  return (
    Number.isInteger(value) &&
    (ALLOWED_ROTATION_ANGLES as readonly number[]).includes(value)
  );
}

export function validateFileName(
  raw: string | undefined,
  fallback: string,
  ensurePdfExtension: boolean,
): ValidationResult<string> {
  const trimmed = (raw ?? '').trim();
  if (!trimmed) {
    return { ok: true, value: fallback };
  }
  if (UNSAFE_NAME_PATTERN.test(trimmed)) {
    return {
      ok: false,
      error: {
        code: 'INVALID_OUTPUT_NAME',
        field: 'outputName',
        message: '输出文件名不能包含路径分隔符或相对路径片段。',
      },
    };
  }
  const normalized =
    ensurePdfExtension && !trimmed.toLowerCase().endsWith('.pdf')
      ? `${trimmed}.pdf`
      : trimmed;
  return { ok: true, value: normalized };
}

export function validateMergeParams(
  uris: readonly string[],
  outputName?: string,
): ValidationResult<{ uris: string[]; outputName: string }> {
  const cleanedUris = uris.map((uri) => uri.trim()).filter(Boolean);
  if (cleanedUris.length < 2) {
    return {
      ok: false,
      error: {
        code: 'INSUFFICIENT_FILES',
        field: 'uris',
        message: '合并操作至少需要选择 2 个 PDF 文件。',
      },
    };
  }

  const nameResult = validateFileName(outputName, 'merged.pdf', true);
  if (!nameResult.ok) {
    return nameResult;
  }

  return {
    ok: true,
    value: {
      uris: cleanedUris,
      outputName: nameResult.value,
    },
  };
}

export function parseSplitRanges(
  input: string,
  totalPages?: number,
): ValidationResult<PageRange[]> {
  const trimmed = input.trim();
  if (!trimmed) {
    return {
      ok: false,
      error: {
        code: 'EMPTY_PAGE_RANGES',
        field: 'ranges',
        message: '请输入至少一个页码范围，例如 1-2, 4-5。',
      },
    };
  }

  const tokens = trimmed
    .split(/[,，;；\n]+/)
    .map((part) => part.trim())
    .filter(Boolean);

  if (tokens.length === 0) {
    return {
      ok: false,
      error: {
        code: 'EMPTY_PAGE_RANGES',
        field: 'ranges',
        message: '请输入至少一个有效的页码范围。',
      },
    };
  }

  const ranges: PageRange[] = [];

  for (const token of tokens) {
    const match = RANGE_TOKEN_PATTERN.exec(token);
    if (!match) {
      return {
        ok: false,
        error: {
          code: 'INVALID_PAGE_RANGE_SYNTAX',
          field: 'ranges',
          message: `页码范围格式无效：“${token}”，请使用类似 1-2 或 4 的正整数格式。`,
        },
      };
    }

    const start = Number.parseInt(match[1], 10);
    const end = match[2] ? Number.parseInt(match[2], 10) : start;

    if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start < 1 || end < 1) {
      return {
        ok: false,
        error: {
          code: 'INVALID_PAGE_NUMBER',
          field: 'ranges',
          message: `页码必须为大于等于 1 的整数：“${token}”。`,
        },
      };
    }

    if (start > end) {
      return {
        ok: false,
        error: {
          code: 'INVALID_PAGE_RANGE_ORDER',
          field: 'ranges',
          message: `页码范围起始页不能大于结束页：“${token}”。`,
        },
      };
    }

    if (totalPages !== undefined && end > totalPages) {
      return {
        ok: false,
        error: {
          code: 'PAGE_OUT_OF_BOUNDS',
          field: 'ranges',
          message: `页码 ${end} 超出文档总页数 ${totalPages}。`,
        },
      };
    }

    ranges.push({ start, end });
  }

  return { ok: true, value: ranges };
}

export function validateSplitParams(
  uri: string | null | undefined,
  rangesInput: string,
  outputPrefix?: string,
  totalPages?: number,
): ValidationResult<{ uri: string; ranges: PageRange[]; outputPrefix: string }> {
  const trimmedUri = (uri ?? '').trim();
  if (!trimmedUri) {
    return {
      ok: false,
      error: {
        code: 'MISSING_SOURCE_FILE',
        field: 'uri',
        message: '请先选择 1 个需要拆分的 PDF 文件。',
      },
    };
  }

  const rangesResult = parseSplitRanges(rangesInput, totalPages);
  if (!rangesResult.ok) {
    return rangesResult;
  }

  const prefixResult = validateFileName(outputPrefix, 'split', false);
  if (!prefixResult.ok) {
    return prefixResult;
  }

  return {
    ok: true,
    value: {
      uri: trimmedUri,
      ranges: rangesResult.value,
      outputPrefix: prefixResult.value,
    },
  };
}

export function validateRotationRules(
  rules: ReadonlyArray<{ page: number; degrees: number }>,
  totalPages?: number,
): ValidationResult<PageRotation[]> {
  if (rules.length === 0) {
    return {
      ok: false,
      error: {
        code: 'EMPTY_ROTATIONS',
        field: 'rotations',
        message: '请至少添加一条页面旋转规则。',
      },
    };
  }

  const seenPages = new Set<number>();
  const validated: PageRotation[] = [];

  for (const rule of rules) {
    if (!Number.isInteger(rule.page) || rule.page < 1) {
      return {
        ok: false,
        error: {
          code: 'INVALID_PAGE_NUMBER',
          field: 'rotations',
          message: `旋转页码必须为大于等于 1 的整数，收到：${rule.page}。`,
        },
      };
    }

    if (totalPages !== undefined && rule.page > totalPages) {
      return {
        ok: false,
        error: {
          code: 'PAGE_OUT_OF_BOUNDS',
          field: 'rotations',
          message: `页码 ${rule.page} 超出文档总页数 ${totalPages}。`,
        },
      };
    }

    if (!isAllowedRotationAngle(rule.degrees)) {
      return {
        ok: false,
        error: {
          code: 'INVALID_ROTATION_ANGLE',
          field: 'rotations',
          message: `旋转角度仅支持 90、180 或 270 度，收到：${rule.degrees}。`,
        },
      };
    }

    if (seenPages.has(rule.page)) {
      return {
        ok: false,
        error: {
          code: 'DUPLICATE_ROTATION_PAGE',
          field: 'rotations',
          message: `第 ${rule.page} 页存在重复旋转规则，请合并为单条规则。`,
        },
      };
    }

    seenPages.add(rule.page);
    validated.push({ page: rule.page, degrees: rule.degrees });
  }

  return { ok: true, value: validated };
}

export function validateRotateParams(
  uri: string | null | undefined,
  rules: ReadonlyArray<{ page: number; degrees: number }>,
  outputName?: string,
  totalPages?: number,
): ValidationResult<{
  uri: string;
  rotations: PageRotation[];
  outputName: string;
}> {
  const trimmedUri = (uri ?? '').trim();
  if (!trimmedUri) {
    return {
      ok: false,
      error: {
        code: 'MISSING_SOURCE_FILE',
        field: 'uri',
        message: '请先选择 1 个需要旋转的 PDF 文件。',
      },
    };
  }

  const rulesResult = validateRotationRules(rules, totalPages);
  if (!rulesResult.ok) {
    return rulesResult;
  }

  const nameResult = validateFileName(outputName, 'rotated.pdf', true);
  if (!nameResult.ok) {
    return nameResult;
  }

  return {
    ok: true,
    value: {
      uri: trimmedUri,
      rotations: rulesResult.value,
      outputName: nameResult.value,
    },
  };
}

function validateRemoteContentUri(
  uri: string | null | undefined,
  missingMessage: string,
): ValidationResult<string> {
  const trimmedUri = (uri ?? '').trim();
  if (!trimmedUri) {
    return {
      ok: false,
      error: {
        code: 'MISSING_SOURCE_FILE',
        field: 'uri',
        message: missingMessage,
      },
    };
  }
  if (!trimmedUri.toLowerCase().startsWith(CONTENT_URI_PREFIX)) {
    return {
      ok: false,
      error: {
        code: 'INVALID_URI_SCHEME',
        field: 'uri',
        message: '远程任务仅接受 Android content:// URI，不支持本地路径或二进制数据。',
      },
    };
  }
  return { ok: true, value: trimmedUri };
}

export function validateCompressParams(input: {
  uri: string | null | undefined;
  fileName?: string;
  optimizeLevel: number;
  grayscale?: boolean;
  linearize?: boolean;
}): ValidationResult<CompressParams> {
  const uriCheck = validateRemoteContentUri(
    input.uri,
    '请先选择 1 个需要压缩的 PDF 文件。',
  );
  if (!uriCheck.ok) {
    return uriCheck;
  }

  if (
    !Number.isInteger(input.optimizeLevel) ||
    input.optimizeLevel < MIN_OPTIMIZE_LEVEL ||
    input.optimizeLevel > MAX_OPTIMIZE_LEVEL
  ) {
    return {
      ok: false,
      error: {
        code: 'INVALID_OPTIMIZE_LEVEL',
        field: 'optimizeLevel',
        message: `压缩级别必须为 ${MIN_OPTIMIZE_LEVEL} 到 ${MAX_OPTIMIZE_LEVEL} 之间的整数。`,
      },
    };
  }

  return {
    ok: true,
    value: {
      uri: uriCheck.value,
      fileName: input.fileName?.trim() || undefined,
      optimizeLevel: input.optimizeLevel,
      grayscale: Boolean(input.grayscale),
      linearize: Boolean(input.linearize),
    },
  };
}

export function parseOcrLanguages(
  input: string | readonly string[],
): ValidationResult<string[]> {
  const rawTokens =
    typeof input === 'string'
      ? input.split(/[,，;；+\s]+/)
      : input.flatMap((item) => item.split(/[,，;；+\s]+/));

  const unique: string[] = [];
  const seen = new Set<string>();

  for (const token of rawTokens) {
    const cleaned = token.trim();
    if (!cleaned) continue;
    if (!OCR_LANGUAGE_CODE_PATTERN.test(cleaned)) {
      return {
        ok: false,
        error: {
          code: 'INVALID_OCR_LANGUAGE',
          field: 'languages',
          message: `OCR 语言代码格式无效：“${cleaned}”，请使用 Tesseract 语言代码（如 eng、chi_sim）。`,
        },
      };
    }
    if (!seen.has(cleaned)) {
      seen.add(cleaned);
      unique.push(cleaned);
    }
  }

  if (unique.length === 0) {
    return {
      ok: false,
      error: {
        code: 'EMPTY_OCR_LANGUAGES',
        field: 'languages',
        message: '请至少选择或输入一种 OCR 识别语言（例如 eng 或 chi_sim）。',
      },
    };
  }

  return { ok: true, value: unique };
}

export function validateOcrParams(input: {
  uri: string | null | undefined;
  fileName?: string;
  languages: string | readonly string[];
  ocrType: string;
  ocrRenderType: string;
  sidecar?: boolean;
  deskew?: boolean;
  rotatePages?: boolean;
  clean?: boolean;
  cleanFinal?: boolean;
  removeImagesAfter?: boolean;
}): ValidationResult<OcrParams> {
  const uriCheck = validateRemoteContentUri(
    input.uri,
    '请先选择 1 个需要执行 OCR 的 PDF 文件。',
  );
  if (!uriCheck.ok) {
    return uriCheck;
  }

  const langCheck = parseOcrLanguages(input.languages);
  if (!langCheck.ok) {
    return langCheck;
  }

  if (!(ALLOWED_OCR_TYPES as readonly string[]).includes(input.ocrType)) {
    return {
      ok: false,
      error: {
        code: 'INVALID_OCR_TYPE',
        field: 'ocrType',
        message: `OCR 模式无效：“${input.ocrType}”，仅支持 skip-text、force-ocr 或 Normal。`,
      },
    };
  }

  if (
    !(ALLOWED_OCR_RENDER_TYPES as readonly string[]).includes(
      input.ocrRenderType,
    )
  ) {
    return {
      ok: false,
      error: {
        code: 'INVALID_OCR_RENDER_TYPE',
        field: 'ocrRenderType',
        message: `OCR 渲染类型无效：“${input.ocrRenderType}”，仅支持 hocr 或 sandwich。`,
      },
    };
  }

  return {
    ok: true,
    value: {
      uri: uriCheck.value,
      fileName: input.fileName?.trim() || undefined,
      languages: langCheck.value,
      ocrType: input.ocrType as OcrType,
      ocrRenderType: input.ocrRenderType as OcrRenderType,
      sidecar: Boolean(input.sidecar),
      deskew: Boolean(input.deskew),
      rotatePages: Boolean(input.rotatePages),
      clean: Boolean(input.clean) || Boolean(input.cleanFinal),
      cleanFinal: Boolean(input.cleanFinal),
      removeImagesAfter: Boolean(input.removeImagesAfter),
    },
  };
}
