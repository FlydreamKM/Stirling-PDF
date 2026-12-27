import { useState, type FormEvent } from 'react';
import type { PickedPdfFile, StructuredError } from '../domain/types';
import { validateMergeParams } from '../domain/validation';

interface MergeFormProps {
  files: PickedPdfFile[];
  busy: boolean;
  onSubmit: (uris: string[], outputName: string) => void;
  onValidationError: (error: StructuredError) => void;
}

export function MergeForm({
  files,
  busy,
  onSubmit,
  onValidationError,
}: MergeFormProps) {
  const [outputName, setOutputName] = useState('merged.pdf');

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    const result = validateMergeParams(
      files.map((file) => file.uri),
      outputName,
    );
    if (!result.ok) {
      onValidationError(result.error);
      return;
    }
    onSubmit(result.value.uris, result.value.outputName);
  }

  return (
    <form className="form-stack" onSubmit={handleSubmit}>
      <p className="form-hint">
        将按上方文件队列顺序依次合并全部 {files.length} 个 PDF（至少需要 2 个文件）。
      </p>

      <label className="field">
        <span className="field-label">输出文件名</span>
        <input
          type="text"
          className="input"
          value={outputName}
          onChange={(e) => setOutputName(e.target.value)}
          placeholder="merged.pdf"
          disabled={busy}
        />
      </label>

      <button
        type="submit"
        className="btn btn-primary btn-block"
        disabled={busy || files.length < 2}
      >
        {busy ? '正在合并…' : `离线合并 ${files.length} 个 PDF`}
      </button>
    </form>
  );
}
