import type { PdfOutputFile, TaskResult } from '../domain/types';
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
};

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
          <span className="badge-pill badge-local">
            {result.files.length} 个输出
          </span>
        </div>
        <span className="muted-caption mono">{formatTime(result.completedAt)}</span>
      </div>

      <ul className="result-list">
        {result.files.map((file) => {
          const isBusy = busyFileId === file.id;
          return (
            <li key={file.id} className="result-item">
              <div className="result-info">
                <div className="file-name">{file.name}</div>
                <div className="file-sub">
                  <span>{file.pageCount} 页</span>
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
                  onClick={() => onSaveToDownloads(file)}
                  disabled={isBusy}
                >
                  保存到下载
                </button>
                <button
                  type="button"
                  className="btn btn-ghost btn-sm"
                  onClick={() => onShareResult(file)}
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
