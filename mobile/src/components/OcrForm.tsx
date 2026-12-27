import { useEffect, useState, type FormEvent } from 'react';
import type {
  OcrParams,
  OcrRenderType,
  OcrType,
  PickedPdfFile,
  StructuredError,
} from '../domain/types';
import { parseOcrLanguages, validateOcrParams } from '../domain/validation';

interface OcrFormProps {
  files: PickedPdfFile[];
  serverUrl: string;
  busy: boolean;
  onSubmit: (params: OcrParams) => void;
  onValidationError: (error: StructuredError) => void;
}

const COMMON_LANGUAGES: ReadonlyArray<{ code: string; label: string }> = [
  { code: 'eng', label: '英文 (eng)' },
  { code: 'chi_sim', label: '简中 (chi_sim)' },
  { code: 'chi_tra', label: '繁中 (chi_tra)' },
  { code: 'jpn', label: '日文 (jpn)' },
  { code: 'deu', label: '德文 (deu)' },
  { code: 'fra', label: '法文 (fra)' },
  { code: 'kor', label: '韩文 (kor)' },
];

export function OcrForm({
  files,
  serverUrl,
  busy,
  onSubmit,
  onValidationError,
}: OcrFormProps) {
  const [selectedUri, setSelectedUri] = useState(files[0]?.uri ?? '');
  const [languagesInput, setLanguagesInput] = useState('eng');
  const [ocrType, setOcrType] = useState<OcrType>('skip-text');
  const [ocrRenderType, setOcrRenderType] = useState<OcrRenderType>('hocr');
  const [sidecar, setSidecar] = useState(false);
  const [deskew, setDeskew] = useState(false);
  const [rotatePages, setRotatePages] = useState(false);
  const [clean, setClean] = useState(false);
  const [cleanFinal, setCleanFinal] = useState(false);
  const [removeImagesAfter, setRemoveImagesAfter] = useState(false);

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
  const parsedLanguages = parseOcrLanguages(languagesInput);
  const activeSet = new Set(parsedLanguages.ok ? parsedLanguages.value : []);

  function togglePresetLanguage(code: string) {
    const current = parsedLanguages.ok ? [...parsedLanguages.value] : [];
    const next = current.includes(code)
      ? current.filter((item) => item !== code)
      : [...current, code];
    setLanguagesInput(next.join(', '));
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    const result = validateOcrParams({
      uri: selectedUri,
      fileName: selectedFile?.name,
      languages: languagesInput,
      ocrType,
      ocrRenderType,
      sidecar,
      deskew,
      rotatePages,
      clean,
      cleanFinal,
      removeImagesAfter,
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
        <span className="mono">POST /api/v1/misc/ocr-pdf</span>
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

      <div className="field">
        <span className="field-label">识别语言（服务端已安装的 Tesseract 语言包）</span>
        <div className="chip-group">
          {COMMON_LANGUAGES.map((lang) => {
            const active = activeSet.has(lang.code);
            return (
              <button
                key={lang.code}
                type="button"
                className={`chip-btn ${active ? 'chip-btn-active' : ''}`}
                onClick={() => togglePresetLanguage(lang.code)}
                disabled={busy}
              >
                {lang.label}
              </button>
            );
          })}
        </div>
        <input
          type="text"
          className="input mono"
          value={languagesInput}
          onChange={(e) => setLanguagesInput(e.target.value)}
          placeholder="例如: eng, chi_sim"
          disabled={busy}
        />
        <span className="field-note">
          {parsedLanguages.ok
            ? `将按多字段提交 languages：${parsedLanguages.value.join(' + ')}`
            : parsedLanguages.error.message}
        </span>
      </div>

      <div className="field-grid-2">
        <label className="field">
          <span className="field-label">OCR 模式（ocrType）</span>
          <select
            className="input"
            value={ocrType}
            onChange={(e) => setOcrType(e.target.value as OcrType)}
            disabled={busy}
          >
            <option value="skip-text">skip-text（跳过已有文字页）</option>
            <option value="force-ocr">force-ocr（强制重做全部页）</option>
            <option value="Normal">Normal（标准）</option>
          </select>
        </label>

        <label className="field">
          <span className="field-label">渲染类型（ocrRenderType）</span>
          <select
            className="input"
            value={ocrRenderType}
            onChange={(e) => setOcrRenderType(e.target.value as OcrRenderType)}
            disabled={busy}
          >
            <option value="hocr">hocr（默认）</option>
            <option value="sandwich">sandwich</option>
          </select>
        </label>
      </div>

      <div className="checkbox-stack">
        <label className="checkbox-row">
          <input
            type="checkbox"
            checked={sidecar}
            onChange={(e) => setSidecar(e.target.checked)}
            disabled={busy}
          />
          <span>同时导出纯文本 Sidecar（服务端将返回包含 PDF + TXT 的 ZIP）</span>
        </label>

        <label className="checkbox-row">
          <input
            type="checkbox"
            checked={deskew}
            onChange={(e) => setDeskew(e.target.checked)}
            disabled={busy}
          />
          <span>自动纠偏（deskew）</span>
        </label>

        <label className="checkbox-row">
          <input
            type="checkbox"
            checked={rotatePages}
            onChange={(e) => setRotatePages(e.target.checked)}
            disabled={busy}
          />
          <span>自动页面方向校正（rotatePages）</span>
        </label>

        <label className="checkbox-row">
          <input
            type="checkbox"
            checked={clean}
            onChange={(e) => setClean(e.target.checked)}
            disabled={busy}
          />
          <span>清理输入扫描图像（clean）</span>
        </label>

        <label className="checkbox-row">
          <input
            type="checkbox"
            checked={cleanFinal}
            onChange={(e) => setCleanFinal(e.target.checked)}
            disabled={busy}
          />
          <span>清理最终输出图像（cleanFinal）</span>
        </label>

        <label className="checkbox-row">
          <input
            type="checkbox"
            checked={removeImagesAfter}
            onChange={(e) => setRemoveImagesAfter(e.target.checked)}
            disabled={busy}
          />
          <span>OCR 后移除图像仅留文本层（removeImagesAfter）</span>
        </label>
      </div>

      <button
        type="submit"
        className="btn btn-primary btn-block"
        disabled={busy || !selectedUri}
      >
        {busy ? '正在远程执行 OCR…' : '远程执行 OCR'}
      </button>
    </form>
  );
}
