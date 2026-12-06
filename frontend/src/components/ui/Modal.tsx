import { useId, useRef, type ReactNode } from 'react'
import { X } from 'lucide-react'
import { cn } from '../../lib/cn'
import { useFocusTrap } from '../../lib/useFocusTrap'

type ModalSize = 'default' | 'wide' | 'md' | 'lg' | 'xl' | '2xl'

const SIZE_CLASS: Record<ModalSize, string> = {
  default: 'max-w-lg',
  wide: 'max-w-3xl',
  md: 'max-w-md',
  lg: 'max-w-lg',
  xl: 'max-w-xl',
  '2xl': 'max-w-3xl',
}

interface ModalProps {
  title: string
  open: boolean
  onClose: () => void
  children: ReactNode
  size?: ModalSize
}

export function Modal({ title, open, onClose, children, size = 'default' }: ModalProps) {
  const headingId = useId()
  const panelRef = useRef<HTMLDivElement>(null)

  useFocusTrap({
    open,
    containerRef: panelRef,
    onEscape: onClose,
  })

  if (!open) return null
  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/45 p-4 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-labelledby={headingId}
      onMouseDown={(e) => { if (e.target === e.currentTarget) onClose() }}
    >
      <div
        ref={panelRef}
        tabIndex={-1}
        className={cn('max-h-[calc(100dvh-2rem)] w-full overflow-y-auto animate-pop rounded-2xl bg-white p-5 shadow-depth ring-1 ring-slate-200/70 outline-none sm:p-6', SIZE_CLASS[size])}
      >
        <div className="mb-4 flex items-center justify-between">
          <h2 id={headingId} className="text-lg font-semibold text-slate-900">{title}</h2>
          <button type="button" onClick={onClose} className="text-slate-400 hover:text-slate-700" aria-label="Đóng">
            <X size={20} />
          </button>
        </div>
        {children}
      </div>
    </div>
  )
}
