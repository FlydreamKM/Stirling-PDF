import { useState, type FormEvent } from 'react';
import { normalizeServerUrl } from '../domain/routing';
import type { ServerConfig } from '../domain/types';

interface ServerSettingsPanelProps {
  serverConfig: ServerConfig | null;
  onSaveConfig: (config: ServerConfig | null) => void;
  onClose: () => void;
}

export function ServerSettingsPanel({
  serverConfig,
  onSaveConfig,
  onClose,
}: ServerSettingsPanelProps) {
  const [urlInput, setUrlInput] = useState(serverConfig?.baseUrl ?? '');
  const [validationMsg, setValidationMsg] = useState<string | null>(null);

  function handleSave(event: FormEvent) {
    event.preventDefault();
    const trimmed = urlInput.trim();
    if (!trimmed) {
      onSaveConfig(null);
      setValidationMsg(null);
      onClose();
      return;
    }

    const normalized = normalizeServerUrl(trimmed);
    if (!normalized) {
      setValidationMsg('请输入有效的 http:// 或 https:// 服务器地址。');
      return;
    }

    onSaveConfig({ baseUrl: normalized });
    setValidationMsg(null);
    onClose();
  }

  return (
    <section className="card card-server" aria-label="服务器设置占位">
      <div className="section-header">
        <div className="section-title-row">
          <h2 className="section-title">服务器设置（占位）</h2>
          <span className="badge-pill badge-warn">阶段二接入</span>
        </div>
        <button type="button" className="icon-btn" onClick={onClose} aria-label="关闭">
          ×
        </button>
      </div>

      <p className="form-hint">
        第一阶段仅提供本地离线 PDF 引擎（合并 / 拆分 / 旋转）。压缩、OCR 等远程任务及 Stirling-PDF
        服务端通信将在后续阶段实现，此处仅保留地址占位与路由验证。
      </p>

      <form className="form-stack" onSubmit={handleSave}>
        <label className="field">
          <span className="field-label">Stirling-PDF 服务器地址（可选）</span>
          <input
            type="url"
            className="input mono"
            value={urlInput}
            onChange={(e) => setUrlInput(e.target.value)}
            placeholder="https://pdf.example.com"
          />
          {validationMsg && <span className="error-inline">{validationMsg}</span>}
        </label>

        <div className="action-group action-group-end">
          <button
            type="button"
            className="btn btn-ghost btn-sm"
            onClick={() => {
              setUrlInput('');
              onSaveConfig(null);
              setValidationMsg(null);
            }}
          >
            清除地址
          </button>
          <button type="submit" className="btn btn-secondary btn-sm">
            保存占位配置
          </button>
        </div>
      </form>
    </section>
  );
}
