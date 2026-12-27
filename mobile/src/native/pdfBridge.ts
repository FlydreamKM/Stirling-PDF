import { Capacitor, registerPlugin } from '@capacitor/core';
import type {
  OutputMimeType,
  PageRange,
  PageRotation,
  PdfOutputFile,
  PickedPdfFile,
  StructuredError,
} from '../domain/types';

/**
 * Contract for the native Android PdfTools Capacitor plugin.
 * PDF payloads are never passed as bytes or base64 over the JS bridge;
 * only Android content URIs and app-cache output paths cross this boundary.
 */
export interface PdfToolsPlugin {
  pickPdfs(): Promise<{ files: PickedPdfFile[] }>;
  mergePdfs(options: {
    uris: string[];
    outputName: string;
  }): Promise<{ files: PdfOutputFile[] }>;
  splitPdf(options: {
    uri: string;
    ranges: PageRange[];
    outputPrefix: string;
  }): Promise<{ files: PdfOutputFile[] }>;
  rotatePdf(options: {
    uri: string;
    rotations: PageRotation[];
    outputName: string;
  }): Promise<{ files: PdfOutputFile[] }>;
  saveToDownloads(options: {
    path: string;
    displayName?: string;
    mimeType?: OutputMimeType;
  }): Promise<{ savedUri: string; displayName: string }>;
  shareResult(options: {
    path: string;
    title?: string;
    mimeType?: OutputMimeType;
  }): Promise<void>;
}

const PdfTools = registerPlugin<PdfToolsPlugin>('PdfTools');

export function isNativeAndroidAvailable(): boolean {
  return Capacitor.isNativePlatform();
}

function assertNativeAvailable(): void {
  if (!isNativeAndroidAvailable()) {
    const error = new Error(
      '当前运行在浏览器预览环境，离线原生 PDF 插件需在 Android 应用内运行。',
    ) as Error & { code: string };
    error.code = 'NATIVE_PLUGIN_UNAVAILABLE';
    throw error;
  }
}

export function extractStructuredError(err: unknown): StructuredError {
  if (typeof err === 'object' && err !== null) {
    const record = err as {
      code?: unknown;
      message?: unknown;
      data?: { httpStatus?: unknown };
      httpStatus?: unknown;
    };
    const code =
      typeof record.code === 'string' && record.code.trim()
        ? record.code
        : 'UNKNOWN_ERROR';
    const message =
      typeof record.message === 'string' && record.message.trim()
        ? record.message
        : '执行失败，请检查输入参数后重试。';
    const rawStatus = record.httpStatus ?? record.data?.httpStatus;
    const httpStatus = typeof rawStatus === 'number' ? rawStatus : undefined;
    return httpStatus !== undefined ? { code, message, httpStatus } : { code, message };
  }
  return {
    code: 'UNKNOWN_ERROR',
    message: typeof err === 'string' ? err : '发生未知错误。',
  };
}

export const pdfBridge = {
  async pickPdfs(): Promise<PickedPdfFile[]> {
    assertNativeAvailable();
    const res = await PdfTools.pickPdfs();
    return res.files ?? [];
  },

  async mergePdfs(
    uris: string[],
    outputName: string,
  ): Promise<PdfOutputFile[]> {
    assertNativeAvailable();
    const res = await PdfTools.mergePdfs({ uris, outputName });
    return res.files ?? [];
  },

  async splitPdf(
    uri: string,
    ranges: PageRange[],
    outputPrefix: string,
  ): Promise<PdfOutputFile[]> {
    assertNativeAvailable();
    const res = await PdfTools.splitPdf({ uri, ranges, outputPrefix });
    return res.files ?? [];
  },

  async rotatePdf(
    uri: string,
    rotations: PageRotation[],
    outputName: string,
  ): Promise<PdfOutputFile[]> {
    assertNativeAvailable();
    const res = await PdfTools.rotatePdf({ uri, rotations, outputName });
    return res.files ?? [];
  },

  async saveToDownloads(
    path: string,
    displayName?: string,
    mimeType?: OutputMimeType,
  ): Promise<{ savedUri: string; displayName: string }> {
    assertNativeAvailable();
    return PdfTools.saveToDownloads({ path, displayName, mimeType });
  },

  async shareResult(
    path: string,
    title?: string,
    mimeType?: OutputMimeType,
  ): Promise<void> {
    assertNativeAvailable();
    await PdfTools.shareResult({ path, title, mimeType });
  },
};
