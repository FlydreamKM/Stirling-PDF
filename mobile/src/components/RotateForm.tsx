import { useEffect, useState, type FormEvent } from 'react';
import type {
  PageRotation,
  PickedPdfFile,
  RotationAngle,
  StructuredError,
} from '../domain/types';
import {
  ALLOWED_ROTATION_ANGLES,
  validateRotateParams,
} from '../domain/validation';

interface RotationDraftRow {
  id: number;
  page: string;
  degrees: RotationAngle;
}

interface RotateFormProps {
  files: PickedPdfFile[];
  busy: boolean;
  onSubmit: (
    uri: string,
    rotations: PageRotation[],
    outputName: string,
  ) => void;
  onValidationError: (error: StructuredError) => void;
}

export function RotateForm({
  files,
  busy,
  onSubmit,
  onValidationError,
}: RotateFormProps) {
  const [selectedUri, setSelectedUri] = useState(files[0]?.uri ?? '');
  const [outputName, setOutputName] = useState('rotated.pdf');
  const [rows, setRows] = useState<RotationDraftRow[]>([
    { id: 1, page: '1', degrees: 90 },
  ]);

  useEffect(() => {
    if (files.length === 0) {
      setSelectedUri('');
      return;
    }
    if (!files.some((file) => file.uri === selectedUri)) {
      setSelectedUri(files[0].uri);
    }
  }, [files, selectedUri]);

  function addRow() {
    const nextId = rows.reduce((max, row) => Math.max(max, row.id), 0) + 1;
    const nextPage = String(rows.length + 1);
    setRows([...rows, { id: nextId, page: nextPage, degrees: 90 }]);
  }

  function updateRow(
    id: number,
    patch: Partial<Pick<RotationDraftRow, 'page' | 'degrees'>>,
  ) {
    setRows(rows.map((row) => (row.id === id ? { ...row, ...patch } : row)));
  }

  function removeRow(id: number) {
    if (rows.length <= 1) {
      return;
    }
    setRows(rows.filter((row) => row.id !== id));
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    const numericRules = rows.map((row) => ({
      page: Number(row.page.trim()),
      degrees: row.degrees,
    }));
    const result = validateRotateParams(selectedUri, numericRules, outputName);
    if (!result.ok) {
      onValidationError(result.error);
      return;
    }
    onSubmit(result.value.uri, result.value.rotations, result.value.outputName);
  }

  return (
    <form className="form-stack" onSubmit={handleSubmit}>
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

      <div className="field">
        <div className="field-row-header">
          <span className="field-label">页面旋转规则（仅允许 90° / 180° / 270°）</span>
          <button
            type="button"
            className="btn btn-ghost btn-sm"
            onClick={addRow}
            disabled={busy}
          >
            + 添加页
          </button>
        </div>
        <div className="rule-list">
          {rows.map((row) => (
            <div key={row.id} className="rule-row">
              <div className="rule-page-input">
                <span className="rule-prefix">第</span>
                <input
                  type="number"
                  min={1}
                  step={1}
                  className="input input-compact mono"
                  value={row.page}
                  onChange={(e) => updateRow(row.id, { page: e.target.value })}
                  disabled={busy}
                  aria-label="页码"
                />
                <span className="rule-prefix">页</span>
              </div>

              <div className="angle-group" role="group" aria-label="旋转角度">
                {ALLOWED_ROTATION_ANGLES.map((angle) => (
                  <button
                    key={angle}
                    type="button"
                    className={`angle-btn ${row.degrees === angle ? 'angle-btn-active' : ''}`}
                    onClick={() => updateRow(row.id, { degrees: angle })}
                    disabled={busy}
                  >
                    {angle}°
                  </button>
                ))}
              </div>

              <button
                type="button"
                className="icon-btn icon-btn-danger"
                onClick={() => removeRow(row.id)}
                disabled={busy || rows.length <= 1}
                aria-label="删除规则"
              >
                ×
              </button>
            </div>
          ))}
        </div>
      </div>

      <label className="field">
        <span className="field-label">输出文件名</span>
        <input
          type="text"
          className="input"
          value={outputName}
          onChange={(e) => setOutputName(e.target.value)}
          placeholder="rotated.pdf"
          disabled={busy}
        />
      </label>

      <button
        type="submit"
        className="btn btn-primary btn-block"
        disabled={busy || !selectedUri}
      >
        {busy ? '正在旋转…' : '离线旋转 PDF'}
      </button>
    </form>
  );
}
