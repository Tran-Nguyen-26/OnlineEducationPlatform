import { useRef, useState } from 'react'
import { Bold, Code, Heading2, Italic, List } from 'lucide-react'
import { Markdown } from '../lib/markdown'
import { cn } from '../lib/cn'
import { Tooltip } from './ui/Tooltip'

export const ESSAY_MIN_WORDS = 50
export const ESSAY_MIN_CHARS = 300

export function countEssayMetrics(text: string): { words: number; chars: number } {
  const words = (text.match(/[\p{L}\p{N}]+/gu) ?? []).length
  const chars = text.replace(/\s+/g, '').length
  return { words, chars }
}

type FormatKind = 'bold' | 'italic' | 'heading' | 'bullet' | 'code'

function applyMarkdownFormat(
  value: string,
  start: number,
  end: number,
  kind: FormatKind,
): { nextValue: string; selStart: number; selEnd: number } {
  const selected = value.slice(start, end)
  const lineStart = value.lastIndexOf('\n', Math.max(0, start - 1)) + 1

  if (kind === 'bold') {
    const inner = selected || 'văn bản in đậm'
    const inserted = `**${inner}**`
    return {
      nextValue: value.slice(0, start) + inserted + value.slice(end),
      selStart: start + 2,
      selEnd: start + 2 + inner.length,
    }
  }

  if (kind === 'italic') {
    const inner = selected || 'văn bản in nghiêng'
    const inserted = `*${inner}*`
    return {
      nextValue: value.slice(0, start) + inserted + value.slice(end),
      selStart: start + 1,
      selEnd: start + 1 + inner.length,
    }
  }

  if (kind === 'heading') {
    if (selected) {
      const prefixed = selected
        .split('\n')
        .map((line) => (line.startsWith('## ') ? line : `## ${line}`))
        .join('\n')
      return {
        nextValue: value.slice(0, start) + prefixed + value.slice(end),
        selStart: start,
        selEnd: start + prefixed.length,
      }
    }
    const lineEndIdx = value.indexOf('\n', start)
    const lineEnd = lineEndIdx === -1 ? value.length : lineEndIdx
    const line = value.slice(lineStart, lineEnd)
    if (line.length === 0) {
      const inserted = '## Tiêu đề'
      return {
        nextValue: value.slice(0, lineStart) + inserted + value.slice(lineEnd),
        selStart: lineStart + 3,
        selEnd: lineStart + inserted.length,
      }
    }
    if (line.startsWith('## ')) {
      return { nextValue: value, selStart: start, selEnd: end }
    }
    return {
      nextValue: value.slice(0, lineStart) + '## ' + value.slice(lineStart),
      selStart: start + 3,
      selEnd: end + 3,
    }
  }

  if (kind === 'bullet') {
    if (selected) {
      const prefixed = selected
        .split('\n')
        .map((line) => (line.startsWith('- ') ? line : `- ${line}`))
        .join('\n')
      return {
        nextValue: value.slice(0, start) + prefixed + value.slice(end),
        selStart: start,
        selEnd: start + prefixed.length,
      }
    }
    const lineEndIdx = value.indexOf('\n', start)
    const lineEnd = lineEndIdx === -1 ? value.length : lineEndIdx
    const line = value.slice(lineStart, lineEnd)
    if (line.length === 0) {
      const inserted = '- Mục danh sách'
      return {
        nextValue: value.slice(0, lineStart) + inserted + value.slice(lineEnd),
        selStart: lineStart + 2,
        selEnd: lineStart + inserted.length,
      }
    }
    if (line.startsWith('- ')) {
      return { nextValue: value, selStart: start, selEnd: end }
    }
    return {
      nextValue: value.slice(0, lineStart) + '- ' + value.slice(lineStart),
      selStart: start + 2,
      selEnd: end + 2,
    }
  }

  const inner = selected || 'code'
  const prefix = start > 0 && value[start - 1] !== '\n' ? '\n' : ''
  const suffix = end < value.length && value[end] !== '\n' ? '\n' : ''
  const inserted = `${prefix}\`\`\`\n${inner}\n\`\`\`${suffix}`
  const selStart = start + prefix.length + 4
  return {
    nextValue: value.slice(0, start) + inserted + value.slice(end),
    selStart,
    selEnd: selStart + inner.length,
  }
}

export function MarkdownEditor({
  value,
  onChange,
  placeholder = 'Nhập nội dung bài làm (hỗ trợ Markdown)...',
  disabled = false,
  rows = 6,
  idPrefix = 'markdown-editor',
  minWords = ESSAY_MIN_WORDS,
  minChars = ESSAY_MIN_CHARS,
  ariaLabel = 'Trình soạn thảo Markdown',
}: {
  value: string
  onChange: (value: string) => void
  placeholder?: string
  disabled?: boolean
  rows?: number
  idPrefix?: string
  minWords?: number
  minChars?: number
  ariaLabel?: string
}) {
  const [tab, setTab] = useState<'write' | 'preview'>('write')
  const textareaRef = useRef<HTMLTextAreaElement | null>(null)
  const { words, chars } = countEssayMetrics(value)
  const targetReached = words >= minWords && chars >= minChars

  function handleFormat(kind: FormatKind) {
    if (disabled) return
    const el = textareaRef.current
    const start = el?.selectionStart ?? value.length
    const end = el?.selectionEnd ?? value.length
    const { nextValue, selStart, selEnd } = applyMarkdownFormat(value, start, end, kind)
    onChange(nextValue)
    if (tab !== 'write') setTab('write')
    requestAnimationFrame(() => {
      const target = textareaRef.current
      if (!target) return
      target.focus()
      target.setSelectionRange(selStart, selEnd)
    })
  }

  const toolbarBtn =
    'inline-flex h-7 items-center gap-1 rounded px-2 text-xs font-medium text-slate-600 hover:bg-slate-200/70 hover:text-slate-900 disabled:pointer-events-none disabled:opacity-40'

  return (
    <div className="overflow-hidden rounded-md border border-slate-300 bg-white">
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-200 bg-slate-50 px-2 py-1.5">
        <div className="flex flex-wrap items-center gap-0.5" role="toolbar" aria-label="Công cụ định dạng Markdown">
          <Tooltip content="In đậm (**)">
          <button
            type="button"
            className={toolbarBtn}
            disabled={disabled || tab === 'preview'}
            aria-label="In đậm"
            onClick={() => handleFormat('bold')}
          >
            <Bold size={13} />
          </button>
          </Tooltip>
          <Tooltip content="In nghiêng (*)">
          <button
            type="button"
            className={toolbarBtn}
            disabled={disabled || tab === 'preview'}
            aria-label="In nghiêng"
            onClick={() => handleFormat('italic')}
          >
            <Italic size={13} />
          </button>
          </Tooltip>
          <Tooltip content="Tiêu đề (## )">
          <button
            type="button"
            className={toolbarBtn}
            disabled={disabled || tab === 'preview'}
            aria-label="Tiêu đề"
            onClick={() => handleFormat('heading')}
          >
            <Heading2 size={13} />
          </button>
          </Tooltip>
          <Tooltip content="Danh sách (- )">
          <button
            type="button"
            className={toolbarBtn}
            disabled={disabled || tab === 'preview'}
            aria-label="Danh sách"
            onClick={() => handleFormat('bullet')}
          >
            <List size={13} />
          </button>
          </Tooltip>
          <Tooltip content="Khối mã (```)">
          <button
            type="button"
            className={toolbarBtn}
            disabled={disabled || tab === 'preview'}
            aria-label="Khối mã"
            onClick={() => handleFormat('code')}
          >
            <Code size={13} />
          </button>
          </Tooltip>
        </div>
        <div className="inline-flex rounded-md border border-slate-200 bg-white p-0.5 text-xs" role="tablist">
          <button
            type="button"
            role="tab"
            aria-selected={tab === 'write'}
            className={cn(
              'rounded px-2.5 py-1 font-medium transition-colors',
              tab === 'write' ? 'bg-slate-900 text-white' : 'text-slate-600 hover:text-slate-900',
            )}
            onClick={() => setTab('write')}
          >
            Soạn thảo
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={tab === 'preview'}
            className={cn(
              'rounded px-2.5 py-1 font-medium transition-colors',
              tab === 'preview' ? 'bg-slate-900 text-white' : 'text-slate-600 hover:text-slate-900',
            )}
            onClick={() => setTab('preview')}
          >
            Xem trước
          </button>
        </div>
      </div>

      {tab === 'write' ? (
        <textarea
          ref={textareaRef}
          aria-label={ariaLabel}
          value={value}
          onChange={(e) => onChange(e.target.value)}
          rows={rows}
          disabled={disabled}
          placeholder={placeholder}
          className="block w-full resize-y border-0 bg-white px-3 py-2 text-sm text-slate-800 placeholder:text-slate-400 focus:outline-none disabled:bg-slate-50 disabled:text-slate-500"
        />
      ) : (
        <div className="min-h-32 bg-white px-3 py-2" data-testid="markdown-preview">
          {value.trim() ? (
            <Markdown text={value} idPrefix={idPrefix} />
          ) : (
            <p className="text-sm text-slate-400">Chưa có nội dung để xem trước.</p>
          )}
        </div>
      )}

      <div className="flex flex-wrap items-center justify-between gap-2 border-t border-slate-200 bg-slate-50 px-3 py-1.5 text-xs">
        <span className="text-slate-600" data-testid="markdown-word-char-count">
          {words} từ · {chars} ký tự
        </span>
        <span
          data-testid="markdown-target-status"
          className={cn(
            'rounded-full border px-2 py-0.5 font-medium',
            targetReached
              ? 'border-emerald-200 bg-emerald-50 text-emerald-700'
              : 'border-slate-200 bg-white text-slate-500',
          )}
        >
          {targetReached
            ? `Đạt mục tiêu (≥ ${minWords} từ, ≥ ${minChars} ký tự)`
            : `Mục tiêu: ≥ ${minWords} từ, ≥ ${minChars} ký tự`}
        </span>
      </div>
    </div>
  )
}
