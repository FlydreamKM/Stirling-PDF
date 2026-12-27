import { registerPlugin } from '@capacitor/core';
import type {
  CompressParams,
  OcrParams,
  PdfOutputFile,
  ServerConfig,
  ServerStatusResult,
} from '../domain/types';
import { isNativeAndroidAvailable } from './pdfBridge';

interface NativeServerConfigResponse {
  configured: boolean;
  baseUrl?: string;
  allowCleartextLocalHttp?: boolean;
  hasApiKey?: boolean;
}

export interface SaveServerConfigOptions {
  baseUrl: string;
  allowCleartextLocalHttp: boolean;
  apiKey?: string;
  clearApiKey?: boolean;
  noAuth?: boolean;
}

export interface TestConnectionOptions {
  baseUrl?: string;
  allowCleartextLocalHttp?: boolean;
  apiKey?: string;
  noAuth?: boolean;
  useSavedApiKey?: boolean;
}

/**
 * Contract for the native Android RemoteTools Capacitor plugin.
 * Only Android content:// URIs and scalar options cross this boundary;
 * streaming uploads/downloads and Keystore-encrypted API key storage stay native.
 */
export interface RemoteToolsPlugin {
  getServerConfig(): Promise<NativeServerConfigResponse>;
  saveServerConfig(
    options: SaveServerConfigOptions,
  ): Promise<NativeServerConfigResponse>;
  clearServerConfig(): Promise<{ configured: false }>;
  clearApiKey(): Promise<NativeServerConfigResponse>;
  testConnection(options?: TestConnectionOptions): Promise<ServerStatusResult>;
  compressPdf(options: CompressParams): Promise<{ files: PdfOutputFile[] }>;
  ocrPdf(options: OcrParams): Promise<{ files: PdfOutputFile[] }>;
}

const RemoteTools = registerPlugin<RemoteToolsPlugin>('RemoteTools');

function assertNativeRemoteAvailable(): void {
  if (!isNativeAndroidAvailable()) {
    const error = new Error(
      '当前运行在浏览器预览环境，远程 OkHttp 通道与 Android Keystore 存储需在 Android 应用内运行。',
    ) as Error & { code: string };
    error.code = 'NATIVE_PLUGIN_UNAVAILABLE';
    throw error;
  }
}

function toServerConfig(
  response: NativeServerConfigResponse,
): ServerConfig | null {
  if (!response.configured || !response.baseUrl) {
    return null;
  }
  return {
    baseUrl: response.baseUrl,
    allowCleartextLocalHttp: Boolean(response.allowCleartextLocalHttp),
    hasApiKey: Boolean(response.hasApiKey),
  };
}

export const remoteBridge = {
  async getServerConfig(): Promise<ServerConfig | null> {
    assertNativeRemoteAvailable();
    const res = await RemoteTools.getServerConfig();
    return toServerConfig(res);
  },

  async saveServerConfig(
    options: SaveServerConfigOptions,
  ): Promise<ServerConfig> {
    assertNativeRemoteAvailable();
    const res = await RemoteTools.saveServerConfig(options);
    const config = toServerConfig(res);
    if (!config) {
      const error = new Error('服务器配置保存后未能读取到有效地址。') as Error & {
        code: string;
      };
      error.code = 'IO_ERROR';
      throw error;
    }
    return config;
  },

  async clearServerConfig(): Promise<void> {
    assertNativeRemoteAvailable();
    await RemoteTools.clearServerConfig();
  },

  async clearApiKey(): Promise<ServerConfig | null> {
    assertNativeRemoteAvailable();
    const res = await RemoteTools.clearApiKey();
    return toServerConfig(res);
  },

  async testConnection(
    options?: TestConnectionOptions,
  ): Promise<ServerStatusResult> {
    assertNativeRemoteAvailable();
    return RemoteTools.testConnection(options ?? {});
  },

  async compressPdf(options: CompressParams): Promise<PdfOutputFile[]> {
    assertNativeRemoteAvailable();
    const res = await RemoteTools.compressPdf(options);
    return res.files ?? [];
  },

  async ocrPdf(options: OcrParams): Promise<PdfOutputFile[]> {
    assertNativeRemoteAvailable();
    const res = await RemoteTools.ocrPdf(options);
    return res.files ?? [];
  },
};
