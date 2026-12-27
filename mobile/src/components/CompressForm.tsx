import { useEffect, useState, type FormEvent } from 'react';
import type {
  CompressParams,
  PickedPdfFile,
  StructuredError,
} from '../domain/types';
import {
  MAX_OPTIMIZE_LEVEL,
  MIN_OPTIMIZE_LEVEL,
  validateCompressParams,
} from '../domain/validation';

interface CompressFormProps {
  files: PickedPdfFile[];
  serverUrl: string;
  busy: boolean;
  onSubmit: (params: CompressParams) => void;
  onValidationError: (error: StructuredError) => void;
}

function levelDescription(level: number): string {
  if (level <= 3) return '轻度（无损结构优化）';
  if (level <= 6) return '均衡（适度图像压缩）';
  return '高强（显著降采样减体积）';
}

export function CompressForm({
  files,
  serverUrl,
  busy,
  onSubmit,
  onValidationError,
}: CompressFormProps) {
  const [selectedUri, setSelectedUri] = useState(files[0]?.uri ?? '');
  const [optimizeLevel, setOptimizeLevel] = useState(5);
  const [grayscale, setGrayscale] = useState(false);
  const [linearize, setLinearize] = useState(false);

  useEffect(() => {
    if (files.length === 0) {
      setSelectedUri('');
      return;
    }
    if (!files.some((file) => file.uri === selectedUri)) {
      setSelectedUri(files[0].uri);
    }
  }, [files, selectedUri]);

  const selectedFile = files.find((file) => file.uri === selectedUri);

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    const result = validateCompressParams({
      uri: selectedUri,
      fileName: selectedFile?.name,
      optimizeLevel,
      grayscale,
      linearize,
    });
    if (!result.ok) {
      onValidationError(result.error);
      return;
    }
    onSubmit(result.value);
  }

  return (
    <form className="form-stack" onSubmit={handleSubmit}>
      <p className="form-hint">
        目标服务器：<span className="mono">{serverUrl}</span> · 接口{' '}
        <span className="mono">POST /api/v1/misc/compress-pdf</span>
      </p>

      <label className="field">
        <span className="field-label">源 PDF 文件</span>
        <select
          className="input"
          value={selectedUri}
          onChange={(e) => setSelectedUri(e.target.value)}
          disabled={busy || files.length === 0}
        >
          {files.length === 0 ? (
            <option value="">请先在文件队列中选择 PDF</option>
          ) : (
            files.map((file, idx) => (
              <option key={`${file.uri}-${idx}`} value={file.uri}>
                {idx + 1}. {file.name}
              </option>
            ))
          )}
        </select>
      </label>

      <label className="field">
        <div className="field-row-header">
          <span className="field-label">压缩级别（optimizeLevel: 1–9）</span>
          <span className="badge-pill badge-remote mono">
            Lv.{optimizeLevel} · {levelDescription(optimizeLevel)}
          </span>
        </div>
        <input
          type="range"
          className="range-input"
          min={MIN_OPTIMIZE_LEVEL}
          max={MAX_OPTIMIZE_LEVEL}
          step={1}
          value={optimizeLevel}
          onChange={(e) => setOptimizeLevel(Number(e.target.value))}
          disabled={busy}
        />
        <div className="range-scale mono">
          <span>1 轻度</span>
          <span>5 均衡</span>
          <span>9 最强</span>
        </div>
      </label>

      <div className="checkbox-stack">
        <label className="checkbox-row">
          <input
            type="checkbox"
            checked={grayscale}
            onChange={(e) => setGrayscale(e.target.checked)}
            disabled={busy}
          />
          <span>转为灰度图像（grayscale）</span>
        </label>

        <label className="checkbox-row">
          <input
            type="checkbox"
            checked={linearize}
            onChange={(e) => setLinearize(e.target.checked)}
            disabled={busy}
          />
          <span>Web 快速线性化（linearize）</span>
        </label>
      </div>

      <button
        type="submit"
        className="btn btn-primary btn-block"
        disabled={busy || !selectedUri}
      >
        {busy ? '正在远程压缩…' : '远程压缩 PDF'}
      </button>
    </form>
  );
}
