export interface PickedPdfFile {
  uri: string;
  name: string;
  size: number;
}

export type LocalPdfToolId = 'merge' | 'split' | 'rotate';
export type RemoteOnlyToolId = 'compress' | 'ocr';
export type PdfToolId = LocalPdfToolId | RemoteOnlyToolId;

export type OutputMimeType =
  | 'application/pdf'
  | 'application/zip'
  | 'text/plain';

export interface ServerConfig {
  baseUrl: string;
  allowCleartextLocalHttp: boolean;
  hasApiKey: boolean;
}

export interface ServerStatusResult {
  status: string;
  version: string | null;
  latencyMs: number;
}

export type RouteDecision =
  | {
      mode: 'local';
      tool: LocalPdfToolId;
      reason: string;
    }
  | {
      mode: 'remote';
      tool: RemoteOnlyToolId;
      serverUrl: string;
      reason: string;
    }
  | {
      mode: 'requires_server';
      tool: RemoteOnlyToolId;
      reason: string;
    };

export interface PageRange {
  start: number;
  end: number;
}

export type RotationAngle = 90 | 180 | 270;

export interface PageRotation {
  page: number;
  degrees: RotationAngle;
}

export type OcrType = 'skip-text' | 'force-ocr' | 'Normal';
export type OcrRenderType = 'hocr' | 'sandwich';

export interface CompressParams {
  uri: string;
  fileName?: string;
  optimizeLevel: number;
  grayscale: boolean;
  linearize: boolean;
}

export interface OcrParams {
  uri: string;
  fileName?: string;
  languages: string[];
  ocrType: OcrType;
  ocrRenderType: OcrRenderType;
  sidecar: boolean;
  deskew?: boolean;
  rotatePages?: boolean;
  clean?: boolean;
  cleanFinal?: boolean;
  removeImagesAfter?: boolean;
}

export interface PdfOutputFile {
  id: string;
  name: string;
  path: string;
  size: number;
  mimeType?: OutputMimeType;
  pageCount?: number | null;
}

export interface StructuredError {
  code: string;
  message: string;
  field?: string;
  httpStatus?: number;
}

export type ValidationResult<T> =
  | { ok: true; value: T }
  | { ok: false; error: StructuredError };

export interface TaskResult {
  tool: PdfToolId;
  source: 'local' | 'remote';
  files: PdfOutputFile[];
  completedAt: string;
}
