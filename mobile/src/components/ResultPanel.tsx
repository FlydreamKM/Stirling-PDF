import type { OutputMimeType, PdfOutputFile, TaskResult } from '../domain/types';
import { formatBytes, formatTime } from '../utils/format';

interface ResultPanelProps {
  result: TaskResult | null;
  busyFileId: string | null;
  onSaveToDownloads: (file: PdfOutputFile) => void;
  onShareResult: (file: PdfOutputFile) => void;
}

const TOOL_TITLES: Record<TaskResult['tool'], string> = {
  merge: '合并完成',
  split: '拆分完成',
  rotate: '旋转完成',
  compress: '压缩完成',
  ocr: 'OCR 完成',
};

function fileTypeLabel(file: PdfOutputFile): { label: string; mime: OutputMimeType } {
  if (file.mimeType === 'application/zip' || file.name.toLowerCase().endsWith('.zip')) {
    return { label: 'ZIP', mime: 'application/zip' };
  }
  if (file.mimeType === 'text/plain' || file.name.toLowerCase().endsWith('.txt')) {
    return { label: 'TXT', mime: 'text/plain' };
  }
  return { label: 'PDF', mime: 'application/pdf' };
}

export function ResultPanel({
  result,
  busyFileId,
  onSaveToDownloads,
  onShareResult,
}: ResultPanelProps) {
  if (!result) {
    return null;
  }

  return (
    <section className="card card-result">
      <div className="section-header">
        <div className="section-title-row">
          <h2 className="section-title">{TOOL_TITLES[result.tool]}</h2>
          <span
            className={`badge-pill ${
              result.source === 'remote' ? 'badge-remote' : 'badge-local'
            }`}
          >
            {result.source === 'remote' ? '远程结果' : '本地结果'} · {result.files.length} 个输出
          </span>
        </div>
        <span className="muted-caption mono">{formatTime(result.completedAt)}</span>
      </div>

      <ul className="result-list">
        {result.files.map((file) => {
          const isBusy = busyFileId === file.id;
          const typeInfo = fileTypeLabel(file);
          return (
            <li key={file.id} className="result-item">
              <div className="result-info">
                <div className="file-name">{file.name}</div>
                <div className="file-sub">
                  <span className="mono">{typeInfo.label}</span>
                  {typeof file.pageCount === 'number' && file.pageCount > 0 && (
                    <>
                      <span className="dot">·</span>
                      <span>{file.pageCount} 页</span>
                    </>
                  )}
                  <span className="dot">·</span>
                  <span>{formatBytes(file.size)}</span>
                  <span className="dot">·</span>
                  <span className="mono">cache</span>
                </div>
              </div>
              <div className="result-actions">
                <button
                  type="button"
                  className="btn btn-secondary btn-sm"
                  onClick={() => onSaveToDownloads({ ...file, mimeType: typeInfo.mime })}
                  disabled={isBusy}
                >
                  保存到下载
                </button>
                <button
                  type="button"
                  className="btn btn-ghost btn-sm"
                  onClick={() => onShareResult({ ...file, mimeType: typeInfo.mime })}
                  disabled={isBusy}
                >
                  分享
                </button>
              </div>
            </li>
          );
        })}
      </ul>
    </section>
  );
}
