import type {
  LocalPdfToolId,
  PdfToolId,
  RemoteOnlyToolId,
  RouteDecision,
  ServerConfig,
  ValidationResult,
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

function parseIpv4Octets(host: string): [number, number, number, number] | null {
  const parts = host.split('.');
  if (parts.length !== 4) {
    return null;
  }
  const octets: number[] = [];
  for (const part of parts) {
    if (!/^\d{1,3}$/.test(part)) {
      return null;
    }
    const value = Number.parseInt(part, 10);
    if (value < 0 || value > 255) {
      return null;
    }
    octets.push(value);
  }
  return [octets[0], octets[1], octets[2], octets[3]];
}

function isPrivateOrLoopbackIpv4(octets: [number, number, number, number]): boolean {
  const [a, b] = octets;
  if (a === 127) return true; // 127.0.0.0/8 loopback
  if (a === 10) return true; // 10.0.0.0/8 RFC 1918
  if (a === 172 && b >= 16 && b <= 31) return true; // 172.16.0.0/12 RFC 1918
  if (a === 192 && b === 168) return true; // 192.168.0.0/16 RFC 1918
  return false;
}

function isPrivateOrLoopbackIpv6(host: string): boolean {
  const normalized = host.toLowerCase();
  if (normalized === '::1' || normalized === '0:0:0:0:0:0:0:1') {
    return true;
  }
  // IPv4-mapped IPv6 e.g. ::ffff:192.168.1.10 or ::ffff:c0a8:10a
  const mappedDotted = /^::ffff:(\d+\.\d+\.\d+\.\d+)$/.exec(normalized);
  if (mappedDotted) {
    const octets = parseIpv4Octets(mappedDotted[1]);
    return octets !== null && isPrivateOrLoopbackIpv4(octets);
  }
  const mappedHex = /^::ffff:([0-9a-f]{1,4}):([0-9a-f]{1,4})$/.exec(normalized);
  if (mappedHex) {
    const hi = Number.parseInt(mappedHex[1], 16);
    const lo = Number.parseInt(mappedHex[2], 16);
    return isPrivateOrLoopbackIpv4([
      (hi >> 8) & 0xff,
      hi & 0xff,
      (lo >> 8) & 0xff,
      lo & 0xff,
    ]);
  }
  const firstSegment = normalized.split(':')[0];
  if (!firstSegment || !/^[0-9a-f]{1,4}$/.test(firstSegment)) {
    return false;
  }
  const firstWord = Number.parseInt(firstSegment, 16);
  // fc00::/7 Unique Local Address (fc00..fdff)
  if ((firstWord & 0xfe00) === 0xfc00) {
    return true;
  }
  // fe80::/10 Link-Local Address (fe80..febf)
  if ((firstWord & 0xffc0) === 0xfe80) {
    return true;
  }
  return false;
}

export function isPrivateLanOrLocalHost(rawHost: string): boolean {
  const host = rawHost
    .trim()
    .replace(/^\[/, '')
    .replace(/\]$/, '')
    .replace(/\.+$/, '')
    .toLowerCase();

  if (!host) {
    return false;
  }
  if (host === 'localhost') {
    return true;
  }
  if (host.endsWith('.local')) {
    const prefix = host.slice(0, -'.local'.length);
    return (
      prefix.length > 0 &&
      !prefix.startsWith('.') &&
      !prefix.endsWith('.') &&
      !prefix.includes('..')
    );
  }

  const ipv4 = parseIpv4Octets(host);
  if (ipv4) {
    return isPrivateOrLoopbackIpv4(ipv4);
  }

  if (host.includes(':')) {
    return isPrivateOrLoopbackIpv6(host);
  }

  return false;
}

export function validateServerUrl(
  raw: string | null | undefined,
  allowCleartextLocalHttp = false,
): ValidationResult<{
  normalizedUrl: string;
  scheme: 'http' | 'https';
  host: string;
  isPrivateLocalHost: boolean;
}> {
  const trimmed = (raw ?? '').trim();
  if (!trimmed) {
    return {
      ok: false,
      error: {
        code: 'INVALID_SERVER_URL',
        field: 'baseUrl',
        message: '请输入有效的 Stirling-PDF 服务器地址。',
      },
    };
  }
  if (/[\s\u0000-\u001f\u007f]/.test(trimmed)) {
    return {
      ok: false,
      error: {
        code: 'INVALID_SERVER_URL',
        field: 'baseUrl',
        message: '服务器地址不能包含空白或控制字符。',
      },
    };
  }

  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    return {
      ok: false,
      error: {
        code: 'INVALID_SERVER_URL',
        field: 'baseUrl',
        message: '服务器地址格式无效，仅支持 https:// 或局域网 http:// 地址。',
      },
    };
  }

  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    return {
      ok: false,
      error: {
        code: 'INVALID_SERVER_URL',
        field: 'baseUrl',
        message: '仅支持 https:// 或受限局域网 http:// 协议。',
      },
    };
  }

  if (!parsed.hostname) {
    return {
      ok: false,
      error: {
        code: 'INVALID_SERVER_URL',
        field: 'baseUrl',
        message: '服务器地址缺少有效主机名。',
      },
    };
  }

  if (parsed.username || parsed.password) {
    return {
      ok: false,
      error: {
        code: 'INVALID_SERVER_URL',
        field: 'baseUrl',
        message: '服务器地址不能内嵌用户名或密码，请改用 X-API-KEY 配置。',
      },
    };
  }

  if (parsed.search || parsed.hash) {
    return {
      ok: false,
      error: {
        code: 'INVALID_SERVER_URL',
        field: 'baseUrl',
        message: '服务器基础地址不能包含查询参数或锚点。',
      },
    };
  }

  const normalizedUrl = parsed.toString().replace(/\/+$/, '');
  const isPrivateLocal = isPrivateLanOrLocalHost(parsed.hostname);

  if (parsed.protocol === 'https:') {
    return {
      ok: true,
      value: {
        normalizedUrl,
        scheme: 'https',
        host: parsed.hostname,
        isPrivateLocalHost: isPrivateLocal,
      },
    };
  }

  if (!isPrivateLocal) {
    return {
      ok: false,
      error: {
        code: 'CLEARTEXT_HTTP_PUBLIC_FORBIDDEN',
        field: 'baseUrl',
        message: '公网地址禁止使用明文 HTTP，请改用 HTTPS。',
      },
    };
  }

  if (!allowCleartextLocalHttp) {
    return {
      ok: false,
      error: {
        code: 'CLEARTEXT_HTTP_DISABLED',
        field: 'allowCleartextLocalHttp',
        message: '当前地址为局域网/本地 HTTP，请先明确开启“允许局域网/本地 HTTP”。',
      },
    };
  }

  return {
    ok: true,
    value: {
      normalizedUrl,
      scheme: 'http',
      host: parsed.hostname,
      isPrivateLocalHost: true,
    },
  };
}

export function normalizeServerUrl(
  raw: string | null | undefined,
  allowCleartextLocalHttp = false,
): string | null {
  const result = validateServerUrl(raw, allowCleartextLocalHttp);
  return result.ok ? result.value.normalizedUrl : null;
}

export function resolveTaskRoute(
  tool: PdfToolId,
  serverConfig?: Pick<ServerConfig, 'baseUrl' | 'allowCleartextLocalHttp'> | null,
): RouteDecision {
  if (isLocalPdfTool(tool)) {
    return {
      mode: 'local',
      tool,
      reason: '使用设备本地离线 PDF 引擎执行，无需连接服务器。',
    };
  }

  const urlCheck = validateServerUrl(
    serverConfig?.baseUrl,
    serverConfig?.allowCleartextLocalHttp ?? false,
  );
  if (!urlCheck.ok) {
    return {
      mode: 'requires_server',
      tool,
      reason: serverConfig?.baseUrl?.trim()
        ? urlCheck.error.message
        : '该工具需要连接远程 Stirling-PDF 服务器，当前未配置服务器地址。',
    };
  }

  return {
    mode: 'remote',
    tool,
    serverUrl: urlCheck.value.normalizedUrl,
    reason: '将通过原生 OkHttp 流式通道提交至远程 Stirling-PDF 服务器执行。',
  };
}
