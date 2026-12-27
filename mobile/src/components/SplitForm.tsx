import { useEffect, useState, type FormEvent } from 'react';
import type { PageRange, PickedPdfFile, StructuredError } from '../domain/types';
import { parseSplitRanges, validateSplitParams } from '../domain/validation';

interface SplitFormProps {
  files: PickedPdfFile[];
  busy: boolean;
  onSubmit: (uri: string, ranges: PageRange[], outputPrefix: string) => void;
  onValidationError: (error: StructuredError) => void;
}

export function SplitForm({
  files,
  busy,
  onSubmit,
  onValidationError,
}: SplitFormProps) {
  const [selectedUri, setSelectedUri] = useState(files[0]?.uri ?? '');
  const [rangesInput, setRangesInput] = useState('1-2, 4-5');
  const [outputPrefix, setOutputPrefix] = useState('split');

  useEffect(() => {
    if (files.length === 0) {
      setSelectedUri('');
      return;
    }
    if (!files.some((file) => file.uri === selectedUri)) {
      setSelectedUri(files[0].uri);
    }
  }, [files, selectedUri]);

  const parsedPreview = parseSplitRanges(rangesInput);

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    const result = validateSplitParams(selectedUri, rangesInput, outputPrefix);
    if (!result.ok) {
      onValidationError(result.error);
      return;
    }
    onSubmit(result.value.uri, result.value.ranges, result.value.outputPrefix);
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

      <label className="field">
        <span className="field-label">拆分范围（1-based，逗号分隔）</span>
        <input
          type="text"
          className="input mono"
          value={rangesInput}
          onChange={(e) => setRangesInput(e.target.value)}
          placeholder="例如: 1-2, 4-5"
          disabled={busy}
        />
        <span className="field-note">
          {parsedPreview.ok
            ? `将生成 ${parsedPreview.value.length} 个 PDF：${parsedPreview.value
                .map((r) => (r.start === r.end ? `第 ${r.start} 页` : `第 ${r.start}-${r.end} 页`))
                .join(' / ')}`
            : parsedPreview.error.message}
        </span>
      </label>

      <label className="field">
        <span className="field-label">输出文件名前缀</span>
        <input
          type="text"
          className="input"
          value={outputPrefix}
          onChange={(e) => setOutputPrefix(e.target.value)}
          placeholder="split"
          disabled={busy}
        />
      </label>

      <button
        type="submit"
        className="btn btn-primary btn-block"
        disabled={busy || !selectedUri}
      >
        {busy ? '正在拆分…' : '离线拆分 PDF'}
      </button>
    </form>
  );
}
