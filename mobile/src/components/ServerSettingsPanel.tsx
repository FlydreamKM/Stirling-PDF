import { useEffect, useState, type FormEvent } from 'react';
import { validateServerUrl } from '../domain/routing';
import type {
  ServerConfig,
  ServerStatusResult,
  StructuredError,
} from '../domain/types';
import {
  extractStructuredError,
  isNativeAndroidAvailable,
} from '../native/pdfBridge';
import { remoteBridge } from '../native/remoteBridge';

interface ServerSettingsPanelProps {
  serverConfig: ServerConfig | null;
  onConfigChange: (config: ServerConfig | null) => void;
  onNotice: (message: string) => void;
  onClose: () => void;
}

export function ServerSettingsPanel({
  serverConfig,
  onConfigChange,
  onNotice,
  onClose,
}: ServerSettingsPanelProps) {
  const [urlInput, setUrlInput] = useState(serverConfig?.baseUrl ?? '');
  const [allowLocalHttp, setAllowLocalHttp] = useState(
    serverConfig?.allowCleartextLocalHttp ?? false,
  );
  const [noAuthMode, setNoAuthMode] = useState(
    serverConfig ? !serverConfig.hasApiKey : true,
  );
  const [apiKeyInput, setApiKeyInput] = useState('');

  const [working, setWorking] = useState(false);
  const [probeResult, setProbeResult] = useState<ServerStatusResult | null>(
    null,
  );
  const [panelError, setPanelError] = useState<StructuredError | null>(null);

  const nativeAvailable = isNativeAndroidAvailable();

  useEffect(() => {
    setUrlInput(serverConfig?.baseUrl ?? '');
    setAllowLocalHttp(serverConfig?.allowCleartextLocalHttp ?? false);
    setNoAuthMode(serverConfig ? !serverConfig.hasApiKey : true);
    setApiKeyInput('');
  }, [serverConfig]);

  function validateCurrentUrl() {
    const check = validateServerUrl(urlInput, allowLocalHttp);
    if (!check.ok) {
      setPanelError(check.error);
      return null;
    }
    return check.value;
  }

  async function handleTestConnection() {
    setPanelError(null);
    setProbeResult(null);
    const validated = validateCurrentUrl();
    if (!validated) {
      return;
    }
    setWorking(true);
    try {
      const status = await remoteBridge.testConnection({
        baseUrl: validated.normalizedUrl,
        allowCleartextLocalHttp: allowLocalHttp,
        apiKey: noAuthMode ? undefined : apiKeyInput.trim() || undefined,
        noAuth: noAuthMode,
        useSavedApiKey: !noAuthMode && !apiKeyInput.trim(),
      });
      setProbeResult(status);
    } catch (err) {
      setPanelError(extractStructuredError(err));
    } finally {
      setWorking(false);
    }
  }

  async function handleSave(event: FormEvent) {
    event.preventDefault();
    setPanelError(null);
    setProbeResult(null);

    const validated = validateCurrentUrl();
    if (!validated) {
      return;
    }

    if (!noAuthMode && !apiKeyInput.trim() && !serverConfig?.hasApiKey) {
      setPanelError({
        code: 'INVALID_ARGUMENT',
        field: 'apiKey',
        message: '请输入 X-API-KEY，或切换为“无鉴权服务器模式”。',
      });
      return;
    }

    if (!nativeAvailable) {
      onConfigChange({
        baseUrl: validated.normalizedUrl,
        allowCleartextLocalHttp: allowLocalHttp,
        hasApiKey: !noAuthMode && (Boolean(apiKeyInput.trim()) || Boolean(serverConfig?.hasApiKey)),
      });
      setApiKeyInput('');
      onNotice('Web 预览模式：已仅在内存中更新服务器地址用于路由预览（实际加密存储与网络请求需在 Android 端运行）。');
      onClose();
      return;
    }

    setWorking(true);
    try {
      const saved = await remoteBridge.saveServerConfig({
        baseUrl: validated.normalizedUrl,
        allowCleartextLocalHttp: allowLocalHttp,
        apiKey: noAuthMode ? undefined : apiKeyInput.trim() || undefined,
        noAuth: noAuthMode,
      });
      setApiKeyInput('');
      onConfigChange(saved);
      onNotice(
        saved.hasApiKey
          ? '已保存服务器配置，API Key 已通过 Android Keystore 加密存储。'
          : '已保存服务器配置（无鉴权模式）。',
      );
      onClose();
    } catch (err) {
      setPanelError(extractStructuredError(err));
    } finally {
      setWorking(false);
    }
  }

  async function handleClearApiKey() {
    setPanelError(null);
    setProbeResult(null);
    if (!nativeAvailable) {
      setNoAuthMode(true);
      setApiKeyInput('');
      if (serverConfig) {
        onConfigChange({ ...serverConfig, hasApiKey: false });
      }
      return;
    }
    setWorking(true);
    try {
      const updated = await remoteBridge.clearApiKey();
      setApiKeyInput('');
      setNoAuthMode(true);
      onConfigChange(updated);
      onNotice('已清除已保存的 X-API-KEY，当前为无鉴权模式。');
    } catch (err) {
      setPanelError(extractStructuredError(err));
    } finally {
      setWorking(false);
    }
  }

  async function handleClearAll() {
    setPanelError(null);
    setProbeResult(null);
    if (!nativeAvailable) {
      setUrlInput('');
      setAllowLocalHttp(false);
      setNoAuthMode(true);
      setApiKeyInput('');
      onConfigChange(null);
      onNotice('已清除服务器配置。');
      return;
    }
    setWorking(true);
    try {
      await remoteBridge.clearServerConfig();
      setUrlInput('');
      setAllowLocalHttp(false);
      setNoAuthMode(true);
      setApiKeyInput('');
      onConfigChange(null);
      onNotice('已清除服务器地址与加密保存的 API Key。');
    } catch (err) {
      setPanelError(extractStructuredError(err));
    } finally {
      setWorking(false);
    }
  }

  return (
    <section className="card card-server" aria-label="远程服务器配置">
      <div className="section-header">
        <div className="section-title-row">
          <h2 className="section-title">Stirling-PDF 远程服务器</h2>
          <span
            className={`badge-pill ${serverConfig ? 'badge-remote' : 'badge-warn'}`}
          >
            {serverConfig ? '已配置' : '未配置'}
          </span>
        </div>
        <button
          type="button"
          className="icon-btn"
          onClick={onClose}
          aria-label="关闭"
        >
          ×
        </button>
      </div>

      <p className="form-hint">
        远程压缩与 OCR 通过原生 OkHttp 流式 multipart 传输，仅信任系统 CA 证书。默认要求
        HTTPS，局域网 / localhost / .local 明文 HTTP 需下方明确开启。
      </p>

      {panelError && (
        <div className="banner banner-error" role="alert">
          <div className="banner-content">
            <span className="error-code mono">{panelError.code}</span>
            <span>{panelError.message}</span>
          </div>
        </div>
      )}

      {probeResult && (
        <div className="banner banner-info" role="status">
          <span>
            连接正常 · 状态 <strong className="mono">{probeResult.status}</strong>
            {probeResult.version ? ` · 版本 ${probeResult.version}` : ''} · 延迟{' '}
            <span className="mono">{probeResult.latencyMs} ms</span>
          </span>
        </div>
      )}

      <form className="form-stack" onSubmit={handleSave}>
        <label className="field">
          <span className="field-label">服务器基础地址</span>
          <input
            type="url"
            className="input mono"
            value={urlInput}
            onChange={(e) => {
              setUrlInput(e.target.value);
              setPanelError(null);
            }}
            placeholder="https://pdf.example.com 或 http://192.168.1.10:8080"
            disabled={working}
            autoComplete="off"
            spellCheck={false}
          />
        </label>

        <label className="checkbox-row">
          <input
            type="checkbox"
            checked={allowLocalHttp}
            onChange={(e) => {
              setAllowLocalHttp(e.target.checked);
              setPanelError(null);
            }}
            disabled={working}
          />
          <span>
            允许局域网/本地 HTTP（仅限 <code className="mono">localhost</code> /{' '}
            <code className="mono">*.local</code> / 私有局域网 IP，公网仍强制 HTTPS）
          </span>
        </label>

        <div className="field">
          <span className="field-label">鉴权方式</span>
          <div className="segment-group" role="group" aria-label="服务器鉴权方式">
            <button
              type="button"
              className={`segment-btn ${noAuthMode ? 'segment-btn-active' : ''}`}
              onClick={() => {
                setNoAuthMode(true);
                setPanelError(null);
              }}
              disabled={working}
            >
              无鉴权服务器模式
            </button>
            <button
              type="button"
              className={`segment-btn ${!noAuthMode ? 'segment-btn-active' : ''}`}
              onClick={() => {
                setNoAuthMode(false);
                setPanelError(null);
              }}
              disabled={working}
            >
              使用 X-API-KEY
            </button>
          </div>
        </div>

        {!noAuthMode && (
          <label className="field">
            <div className="field-row-header">
              <span className="field-label">X-API-KEY（Android Keystore 加密存储）</span>
              {serverConfig?.hasApiKey && (
                <button
                  type="button"
                  className="link-btn"
                  onClick={handleClearApiKey}
                  disabled={working}
                >
                  清除已存 Key
                </button>
              )}
            </div>
            <input
              type="password"
              className="input mono"
              value={apiKeyInput}
              onChange={(e) => {
                setApiKeyInput(e.target.value);
                setPanelError(null);
              }}
              placeholder={
                serverConfig?.hasApiKey
                  ? '已加密保存（留空保持不变，输入新值可覆盖）'
                  : '输入 Stirling-PDF API Key'
              }
              disabled={working}
              autoComplete="off"
              spellCheck={false}
            />
            <span className="field-note">
              API Key 仅在原生层通过 Android Keystore AES-256-GCM 加密持久化，不会明文写盘或回传前端。
            </span>
          </label>
        )}

        <div className="action-row-wrap">
          <button
            type="button"
            className="btn btn-secondary btn-sm"
            onClick={handleTestConnection}
            disabled={working || !urlInput.trim()}
          >
            {working ? '探测中…' : '探活测试'}
          </button>

          <div className="action-group">
            {serverConfig && (
              <button
                type="button"
                className="btn btn-ghost btn-sm"
                onClick={handleClearAll}
                disabled={working}
              >
                清除配置
              </button>
            )}
            <button
              type="submit"
              className="btn btn-primary btn-sm"
              disabled={working || !urlInput.trim()}
            >
              {working ? '保存中…' : '保存配置'}
            </button>
          </div>
        </div>
      </form>
    </section>
  );
}
