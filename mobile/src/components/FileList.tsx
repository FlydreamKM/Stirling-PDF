import type { PickedPdfFile } from '../domain/types';
import { formatBytes, shortenUri } from '../utils/format';
import { PawMark } from './PawMark';

interface FileListProps {
  files: PickedPdfFile[];
  busy: boolean;
  onPickFiles: () => void;
  onMoveFile: (index: number, direction: -1 | 1) => void;
  onRemoveFile: (index: number) => void;
  onClearFiles: () => void;
}

export function FileList({
  files,
  busy,
  onPickFiles,
  onMoveFile,
  onRemoveFile,
  onClearFiles,
}: FileListProps) {
  return (
    <section className="card">
      <div className="section-header">
        <div className="section-title-row">
          <h2 className="section-title">PDF 文件队列</h2>
          <span className="count-pill">{files.length}</span>
        </div>
        <div className="action-group">
          {files.length > 0 && (
            <button
              type="button"
              className="btn btn-ghost btn-sm"
              onClick={onClearFiles}
              disabled={busy}
            >
              清空
            </button>
          )}
          <button
            type="button"
            className="btn btn-primary btn-sm"
            onClick={onPickFiles}
            disabled={busy}
          >
            + 选择 PDF
          </button>
        </div>
      </div>

      {files.length === 0 ? (
        <div className="empty-state">
          <PawMark size={16} className="empty-paw" />
          <p className="empty-title">尚未选择文档</p>
          <p className="empty-desc">
            通过系统文档选择器多选 PDF，原生侧直接流式读取，不经 JS 传输文件内容。
          </p>
        </div>
      ) : (
        <ul className="file-list">
          {files.map((file, index) => (
            <li key={`${file.uri}-${index}`} className="file-row">
              <div className="file-index">{index + 1}</div>
              <div className="file-meta">
                <div className="file-name" title={file.name}>
                  {file.name}
                </div>
                <div className="file-sub">
                  <span>{formatBytes(file.size)}</span>
                  <span className="dot">·</span>
                  <span className="mono">{shortenUri(file.uri)}</span>
                </div>
              </div>
              <div className="file-controls">
                <button
                  type="button"
                  className="icon-btn"
                  aria-label="上移"
                  title="上移"
                  disabled={busy || index === 0}
                  onClick={() => onMoveFile(index, -1)}
                >
                  ↑
                </button>
                <button
                  type="button"
                  className="icon-btn"
                  aria-label="下移"
                  title="下移"
                  disabled={busy || index === files.length - 1}
                  onClick={() => onMoveFile(index, 1)}
                >
                  ↓
                </button>
                <button
                  type="button"
                  className="icon-btn icon-btn-danger"
                  aria-label="移除"
                  title="移除"
                  disabled={busy}
                  onClick={() => onRemoveFile(index)}
                >
                  ×
                </button>
              </div>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
