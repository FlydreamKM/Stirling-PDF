import { resolveTaskRoute } from '../domain/routing';
import type { PdfToolId, ServerConfig } from '../domain/types';

interface ToolOption {
  id: PdfToolId;
  label: string;
  caption: string;
}

const TOOL_OPTIONS: readonly ToolOption[] = [
  { id: 'merge', label: '合并', caption: '离线' },
  { id: 'split', label: '拆分', caption: '离线' },
  { id: 'rotate', label: '旋转', caption: '离线' },
  { id: 'compress', label: '压缩', caption: '远程' },
  { id: 'ocr', label: 'OCR', caption: '远程' },
];

interface ToolSelectorProps {
  selectedTool: PdfToolId;
  serverConfig: ServerConfig | null;
  onSelectTool: (tool: PdfToolId) => void;
}

export function ToolSelector({
  selectedTool,
  serverConfig,
  onSelectTool,
}: ToolSelectorProps) {
  return (
    <section className="card">
      <div className="section-header">
        <h2 className="section-title">工具模式</h2>
        <span className="muted-caption">离线优先 · 混合路由</span>
      </div>
      <div className="tool-grid" role="tablist" aria-label="PDF 工具">
        {TOOL_OPTIONS.map((item) => {
          const decision = resolveTaskRoute(item.id, serverConfig);
          const active = selectedTool === item.id;
          const badgeClass =
            decision.mode === 'local'
              ? 'badge-local'
              : decision.mode === 'requires_server'
                ? 'badge-warn'
                : 'badge-remote';
          const badgeText =
            decision.mode === 'local'
              ? '本地'
              : decision.mode === 'requires_server'
                ? '需服务器'
                : '待接入';

          return (
            <button
              key={item.id}
              type="button"
              role="tab"
              aria-selected={active}
              className={`tool-tab ${active ? 'tool-tab-active' : ''}`}
              onClick={() => onSelectTool(item.id)}
            >
              <span className="tool-label">{item.label}</span>
              <span className={`tool-badge ${badgeClass}`}>{badgeText}</span>
            </button>
          );
        })}
      </div>
    </section>
  );
}
