import { useState } from 'react';
import { FileList } from './components/FileList';
import { MergeForm } from './components/MergeForm';
import { PawMark } from './components/PawMark';
import { ResultPanel } from './components/ResultPanel';
import { RotateForm } from './components/RotateForm';
import { ServerSettingsPanel } from './components/ServerSettingsPanel';
import { SplitForm } from './components/SplitForm';
import { ToolSelector } from './components/ToolSelector';
import { resolveTaskRoute } from './domain/routing';
import type {
  PageRange,
  PageRotation,
  PdfOutputFile,
  PdfToolId,
  PickedPdfFile,
  ServerConfig,
  StructuredError,
  TaskResult,
} from './domain/types';
import {
  extractStructuredError,
  isNativeAndroidAvailable,
  pdfBridge,
} from './native/pdfBridge';

export function App() {
  const [files, setFiles] = useState<PickedPdfFile[]>([]);
  const [selectedTool, setSelectedTool] = useState<PdfToolId>('merge');
  const [serverConfig, setServerConfig] = useState<ServerConfig | null>(null);
  const [showServerPanel, setShowServerPanel] = useState(false);

  const [busy, setBusy] = useState(false);
  const [busyFileId, setBusyFileId] = useState<string | null>(null);
  const [result, setResult] = useState<TaskResult | null>(null);
  const [error, setError] = useState<StructuredError | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const nativeAvailable = isNativeAndroidAvailable();
  const routeDecision = resolveTaskRoute(selectedTool, serverConfig);

  async function handlePickFiles() {
    setError(null);
    setNotice(null);
    setBusy(true);
    try {
      const picked = await pdfBridge.pickPdfs();
      if (picked.length > 0) {
        setFiles((prev) => [...prev, ...picked]);
        setNotice(`已添加 ${picked.length} 个 PDF 文件。`);
      }
    } catch (err) {
      const structured = extractStructuredError(err);
      if (structured.code !== 'CANCELLED') {
        setError(structured);
      }
    } finally {
      setBusy(false);
    }
  }

  function handleMoveFile(index: number, direction: -1 | 1) {
    setFiles((prev) => {
      const target = index + direction;
      if (target < 0 || target >= prev.length) {
        return prev;
      }
      const next = [...prev];
      const [item] = next.splice(index, 1);
      next.splice(target, 0, item);
      return next;
    });
  }

  function handleRemoveFile(index: number) {
    setFiles((prev) => prev.filter((_, idx) => idx !== index));
  }

  function handleClearFiles() {
    setFiles([]);
    setResult(null);
    setError(null);
    setNotice(null);
  }

  async function handleMerge(uris: string[], outputName: string) {
    setError(null);
    setNotice(null);
    setBusy(true);
    try {
      const outputFiles = await pdfBridge.mergePdfs(uris, outputName);
      setResult({
        tool: 'merge',
        files: outputFiles,
        completedAt: new Date().toISOString(),
      });
    } catch (err) {
      setError(extractStructuredError(err));
    } finally {
      setBusy(false);
    }
  }

  async function handleSplit(
    uri: string,
    ranges: PageRange[],
    outputPrefix: string,
  ) {
    setError(null);
    setNotice(null);
    setBusy(true);
    try {
      const outputFiles = await pdfBridge.splitPdf(uri, ranges, outputPrefix);
      setResult({
        tool: 'split',
        files: outputFiles,
        completedAt: new Date().toISOString(),
      });
    } catch (err) {
      setError(extractStructuredError(err));
    } finally {
      setBusy(false);
    }
  }

  async function handleRotate(
    uri: string,
    rotations: PageRotation[],
    outputName: string,
  ) {
    setError(null);
    setNotice(null);
    setBusy(true);
    try {
      const outputFiles = await pdfBridge.rotatePdf(uri, rotations, outputName);
      setResult({
        tool: 'rotate',
        files: outputFiles,
        completedAt: new Date().toISOString(),
      });
    } catch (err) {
      setError(extractStructuredError(err));
    } finally {
      setBusy(false);
    }
  }

  async function handleSaveToDownloads(file: PdfOutputFile) {
    setError(null);
    setNotice(null);
    setBusyFileId(file.id);
    try {
      const saved = await pdfBridge.saveToDownloads(file.path, file.name);
      setNotice(`已保存到系统下载目录：${saved.displayName}`);
    } catch (err) {
      setError(extractStructuredError(err));
    } finally {
      setBusyFileId(null);
    }
  }

  async function handleShareResult(file: PdfOutputFile) {
    setError(null);
    setNotice(null);
    setBusyFileId(file.id);
    try {
      await pdfBridge.shareResult(file.path, file.name);
    } catch (err) {
      setError(extractStructuredError(err));
    } finally {
      setBusyFileId(null);
    }
  }

  return (
    <div className="app-shell">
      <header className="top-bar">
        <div className="brand">
          <span className="brand-mark" aria-hidden="true">
            <PawMark size={13} />
          </span>
          <div>
            <h1 className="brand-title">Stirling PDF Hybrid</h1>
            <p className="brand-subtitle">
              {nativeAvailable ? 'Android 离线引擎就绪' : 'Web 预览模式（无原生插件）'}
            </p>
          </div>
        </div>

        <button
          type="button"
          className={`btn btn-sm ${serverConfig ? 'btn-secondary' : 'btn-ghost'}`}
          onClick={() => setShowServerPanel((open) => !open)}
        >
          {serverConfig ? '服务器已填(占位)' : '服务器设置'}
        </button>
      </header>

      <main className="main-stack">
        {showServerPanel && (
          <ServerSettingsPanel
            serverConfig={serverConfig}
            onSaveConfig={setServerConfig}
            onClose={() => setShowServerPanel(false)}
          />
        )}

        {error && (
          <div className="banner banner-error" role="alert">
            <div className="banner-content">
              <span className="error-code mono">{error.code}</span>
              <span>{error.message}</span>
            </div>
            <button
              type="button"
              className="icon-btn"
              onClick={() => setError(null)}
              aria-label="关闭错误提示"
            >
              ×
            </button>
          </div>
        )}

        {notice && (
          <div className="banner banner-info" role="status">
            <span>{notice}</span>
            <button
              type="button"
              className="icon-btn"
              onClick={() => setNotice(null)}
              aria-label="关闭提示"
            >
              ×
            </button>
          </div>
        )}

        <FileList
          files={files}
          busy={busy}
          onPickFiles={handlePickFiles}
          onMoveFile={handleMoveFile}
          onRemoveFile={handleRemoveFile}
          onClearFiles={handleClearFiles}
        />

        <ToolSelector
          selectedTool={selectedTool}
          serverConfig={serverConfig}
          onSelectTool={(tool) => {
            setSelectedTool(tool);
            setError(null);
          }}
        />

        <section className="card">
          <div className="section-header">
            <h2 className="section-title">参数配置</h2>
            <span
              className={`badge-pill ${
                routeDecision.mode === 'local'
                  ? 'badge-local'
                  : routeDecision.mode === 'requires_server'
                    ? 'badge-warn'
                    : 'badge-remote'
              }`}
            >
              {routeDecision.mode === 'local'
                ? '本地路由'
                : routeDecision.mode === 'requires_server'
                  ? '需要服务器'
                  : '远程占位'}
            </span>
          </div>

          {routeDecision.mode === 'local' ? (
            <>
              {routeDecision.tool === 'merge' && (
                <MergeForm
                  files={files}
                  busy={busy}
                  onSubmit={handleMerge}
                  onValidationError={setError}
                />
              )}
              {routeDecision.tool === 'split' && (
                <SplitForm
                  files={files}
                  busy={busy}
                  onSubmit={handleSplit}
                  onValidationError={setError}
                />
              )}
              {routeDecision.tool === 'rotate' && (
                <RotateForm
                  files={files}
                  busy={busy}
                  onSubmit={handleRotate}
                  onValidationError={setError}
                />
              )}
            </>
          ) : (
            <div className="remote-placeholder">
              <p className="remote-title">
                {routeDecision.mode === 'requires_server'
                  ? '该工具需要连接远程服务器'
                  : '远程任务执行通道尚未接入'}
              </p>
              <p className="remote-desc">{routeDecision.reason}</p>
              {routeDecision.mode === 'remote' && (
                <p className="remote-url mono">占位目标：{routeDecision.serverUrl}</p>
              )}
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                onClick={() => setShowServerPanel(true)}
              >
                打开服务器设置占位
              </button>
            </div>
          )}
        </section>

        <ResultPanel
          result={result}
          busyFileId={busyFileId}
          onSaveToDownloads={handleSaveToDownloads}
          onShareResult={handleShareResult}
        />
      </main>
    </div>
  );
}
