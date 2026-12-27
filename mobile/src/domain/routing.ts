import type {
  LocalPdfToolId,
  PdfToolId,
  RemoteOnlyToolId,
  RouteDecision,
  ServerConfig,
} from './types';

export const LOCAL_PDF_TOOLS: readonly LocalPdfToolId[] = [
  'merge',
  'split',
  'rotate',
];

export const REMOTE_ONLY_PDF_TOOLS: readonly RemoteOnlyToolId[] = [
  'compress',
  'ocr',
];

export function isLocalPdfTool(tool: PdfToolId): tool is LocalPdfToolId {
  return (LOCAL_PDF_TOOLS as readonly string[]).includes(tool);
}

export function normalizeServerUrl(raw: string | null | undefined): string | null {
  if (!raw) {
    return null;
  }
  const trimmed = raw.trim();
  if (!trimmed) {
    return null;
  }
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
      return null;
    }
    if (!parsed.hostname) {
      return null;
    }
    return parsed.toString().replace(/\/+$/, '');
  } catch {
    return null;
  }
}

export function resolveTaskRoute(
  tool: PdfToolId,
  serverConfig?: ServerConfig | null,
): RouteDecision {
  if (isLocalPdfTool(tool)) {
    return {
      mode: 'local',
      tool,
      reason: '使用设备本地离线 PDF 引擎执行，无需连接服务器。',
    };
  }

  const normalizedUrl = normalizeServerUrl(serverConfig?.baseUrl);
  if (!normalizedUrl) {
    return {
      mode: 'requires_server',
      tool,
      reason: '该工具需要连接远程 Stirling-PDF 服务器，当前未配置服务器地址。',
    };
  }

  return {
    mode: 'remote',
    tool,
    serverUrl: normalizedUrl,
    implemented: false,
    reason: '已识别为远程任务，远程执行通道将在后续阶段接入。',
  };
}
