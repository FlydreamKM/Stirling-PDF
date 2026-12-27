import { describe, expect, it } from 'vitest';
import {
  isPrivateLanOrLocalHost,
  normalizeServerUrl,
  resolveTaskRoute,
  validateServerUrl,
} from '../routing';

describe('isPrivateLanOrLocalHost & validateServerUrl', () => {
  it('allows HTTPS by default for public and local hosts', () => {
    expect(validateServerUrl(' https://pdf.example.com/stirling/// ')).toEqual({
      ok: true,
      value: {
        normalizedUrl: 'https://pdf.example.com/stirling',
        scheme: 'https',
        host: 'pdf.example.com',
        isPrivateLocalHost: false,
      },
    });
    expect(validateServerUrl('https://192.168.1.10:8443/')).toMatchObject({
      ok: true,
      value: {
        normalizedUrl: 'https://192.168.1.10:8443',
        scheme: 'https',
        isPrivateLocalHost: true,
      },
    });
  });

  it('unconditionally forbids cleartext HTTP for public domains and public IPs', () => {
    const forbidden = [
      'http://pdf.example.com',
      'http://evil.local.example.com:8080',
      'http://8.8.8.8:8080',
      'http://172.15.0.1:8080',
      'http://172.32.0.1:8080',
      'http://192.167.1.10:8080',
      'http://0.0.0.0:8080',
    ];
    for (const url of forbidden) {
      const res = validateServerUrl(url, true);
      expect(res.ok).toBe(false);
      if (!res.ok) {
        expect(res.error.code).toBe('CLEARTEXT_HTTP_PUBLIC_FORBIDDEN');
      }
    }
  });

  it('requires explicit opt-in for localhost, *.local, and RFC 1918 LAN HTTP', () => {
    const localHttp = [
      'http://localhost:8080',
      'http://127.0.0.1:8080',
      'http://[::1]:8080',
      'http://stirling.local:8080',
      'http://nas.home.local/app/',
      'http://10.0.0.5:8080',
      'http://172.16.0.1:8080',
      'http://172.31.255.254:8080',
      'http://192.168.1.10:8080',
      'http://[fd12:3456::1]:8080',
    ];

    for (const url of localHttp) {
      const blocked = validateServerUrl(url, false);
      expect(blocked.ok).toBe(false);
      if (!blocked.ok) {
        expect(blocked.error.code).toBe('CLEARTEXT_HTTP_DISABLED');
      }

      const allowed = validateServerUrl(url, true);
      expect(allowed.ok).toBe(true);
      if (allowed.ok) {
        expect(allowed.value.scheme).toBe('http');
        expect(allowed.value.isPrivateLocalHost).toBe(true);
      }
    }
  });

  it('rejects invalid schemes, embedded credentials, and query strings', () => {
    expect(isPrivateLanOrLocalHost('localhost')).toBe(true);
    expect(isPrivateLanOrLocalHost('example.com')).toBe(false);
    expect(normalizeServerUrl('')).toBeNull();
    expect(normalizeServerUrl('javascript:alert(1)')).toBeNull();
    expect(normalizeServerUrl('ftp://example.com')).toBeNull();
    expect(normalizeServerUrl('https://user:pass@pdf.example.com')).toBeNull();
    expect(normalizeServerUrl('https://pdf.example.com?x=1')).toBeNull();
  });
});

describe('resolveTaskRoute', () => {
  it('routes merge, split, and rotate locally even without a server', () => {
    for (const tool of ['merge', 'split', 'rotate'] as const) {
      expect(resolveTaskRoute(tool, null)).toMatchObject({
        mode: 'local',
        tool,
      });
      expect(resolveTaskRoute(tool, undefined)).toMatchObject({
        mode: 'local',
        tool,
      });
      expect(
        resolveTaskRoute(tool, {
          baseUrl: '   ',
          allowCleartextLocalHttp: false,
        }),
      ).toMatchObject({
        mode: 'local',
        tool,
      });
    }
  });

  it('returns requires_server for compress and ocr when server is missing or violates HTTP policy', () => {
    for (const tool of ['compress', 'ocr'] as const) {
      expect(resolveTaskRoute(tool, null).mode).toBe('requires_server');
      expect(
        resolveTaskRoute(tool, {
          baseUrl: 'http://192.168.1.10:8080',
          allowCleartextLocalHttp: false,
        }).mode,
      ).toBe('requires_server');
      expect(
        resolveTaskRoute(tool, {
          baseUrl: 'http://public.example.com',
          allowCleartextLocalHttp: true,
        }).mode,
      ).toBe('requires_server');
    }
  });

  it('keeps offline tools local and routes compress and ocr to remote when HTTPS or opted-in LAN HTTP is configured', () => {
    const httpsServer = {
      baseUrl: 'https://pdf.example.com///',
      allowCleartextLocalHttp: false,
    };

    expect(resolveTaskRoute('merge', httpsServer).mode).toBe('local');
    expect(resolveTaskRoute('split', httpsServer).mode).toBe('local');
    expect(resolveTaskRoute('rotate', httpsServer).mode).toBe('local');

    expect(resolveTaskRoute('compress', httpsServer)).toEqual({
      mode: 'remote',
      tool: 'compress',
      serverUrl: 'https://pdf.example.com',
      reason: '将通过原生 OkHttp 流式通道提交至远程 Stirling-PDF 服务器执行。',
    });

    const lanHttpServer = {
      baseUrl: 'http://192.168.1.20:8080/stirling/',
      allowCleartextLocalHttp: true,
    };
    expect(resolveTaskRoute('ocr', lanHttpServer)).toMatchObject({
      mode: 'remote',
      tool: 'ocr',
      serverUrl: 'http://192.168.1.20:8080/stirling',
    });
  });
});
