import { describe, expect, it } from 'vitest';
import { normalizeServerUrl, resolveTaskRoute } from '../routing';

describe('resolveTaskRoute', () => {
  it('routes merge, split, and rotate locally when no server is configured', () => {
    for (const tool of ['merge', 'split', 'rotate'] as const) {
      expect(resolveTaskRoute(tool, null)).toMatchObject({
        mode: 'local',
        tool,
      });
      expect(resolveTaskRoute(tool, undefined)).toMatchObject({
        mode: 'local',
        tool,
      });
      expect(resolveTaskRoute(tool, { baseUrl: '   ' })).toMatchObject({
        mode: 'local',
        tool,
      });
    }
  });

  it('returns requires_server for compress and ocr when no server is configured', () => {
    for (const tool of ['compress', 'ocr'] as const) {
      const decision = resolveTaskRoute(tool, null);
      expect(decision.mode).toBe('requires_server');
      expect(decision.tool).toBe(tool);
      expect(decision.reason).toContain('服务器');
    }
  });

  it('returns requires_server for compress and ocr when server URL is invalid', () => {
    expect(resolveTaskRoute('compress', { baseUrl: 'not-a-url' }).mode).toBe(
      'requires_server',
    );
    expect(resolveTaskRoute('ocr', { baseUrl: 'ftp://example.com' }).mode).toBe(
      'requires_server',
    );
  });

  it('keeps offline tools local and marks remote tools as unimplemented remote when server is set', () => {
    const server = { baseUrl: 'https://pdf.example.com///' };

    expect(resolveTaskRoute('merge', server).mode).toBe('local');
    expect(resolveTaskRoute('split', server).mode).toBe('local');
    expect(resolveTaskRoute('rotate', server).mode).toBe('local');

    expect(resolveTaskRoute('compress', server)).toEqual({
      mode: 'remote',
      tool: 'compress',
      serverUrl: 'https://pdf.example.com',
      implemented: false,
      reason: '已识别为远程任务，远程执行通道将在后续阶段接入。',
    });

    expect(resolveTaskRoute('ocr', server)).toMatchObject({
      mode: 'remote',
      tool: 'ocr',
      serverUrl: 'https://pdf.example.com',
      implemented: false,
    });
  });

  it('normalizes valid http/https URLs and rejects invalid ones', () => {
    expect(normalizeServerUrl(' https://stirling.local:8080/ ')).toBe(
      'https://stirling.local:8080',
    );
    expect(normalizeServerUrl('http://192.168.1.10:8080/app/')).toBe(
      'http://192.168.1.10:8080/app',
    );
    expect(normalizeServerUrl('')).toBeNull();
    expect(normalizeServerUrl('javascript:alert(1)')).toBeNull();
  });
});
