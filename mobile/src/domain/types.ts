export interface PickedPdfFile {
  uri: string;
  name: string;
  size: number;
}

export type LocalPdfToolId = 'merge' | 'split' | 'rotate';
export type RemoteOnlyToolId = 'compress' | 'ocr';
export type PdfToolId = LocalPdfToolId | RemoteOnlyToolId;

export interface ServerConfig {
  baseUrl: string;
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
      implemented: false;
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

export interface PdfOutputFile {
  id: string;
  name: string;
  path: string;
  size: number;
  pageCount: number;
}

export interface StructuredError {
  code: string;
  message: string;
  field?: string;
}

export type ValidationResult<T> =
  | { ok: true; value: T }
  | { ok: false; error: StructuredError };

export interface TaskResult {
  tool: LocalPdfToolId;
  files: PdfOutputFile[];
  completedAt: string;
}
