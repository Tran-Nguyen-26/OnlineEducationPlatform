import { cloneElement, useId, useLayoutEffect, useRef, useState, type CSSProperties, type FocusEvent, type ReactElement, type ReactNode } from 'react'
import { createPortal } from 'react-dom'

type TooltipSide = 'top' | 'bottom'

interface TooltipProps {
  content: ReactNode
  children: ReactElement<{ 'aria-describedby'?: string }>
  side?: TooltipSide
  wrapperClassName?: string
  wrapperStyle?: CSSProperties
}

interface TooltipPosition {
  top: number
  left: number
  side: TooltipSide
}

/** Immediate, accessible tooltip that escapes overflow containers such as tables and modals. */
export function Tooltip({ content, children, side = 'top', wrapperClassName = 'inline-flex', wrapperStyle }: TooltipProps) {
  const id = useId()
  const triggerRef = useRef<HTMLSpanElement>(null)
  const tooltipRef = useRef<HTMLDivElement>(null)
  const [hovered, setHovered] = useState(false)
  const [focused, setFocused] = useState(false)
  const [position, setPosition] = useState<TooltipPosition | null>(null)
  const open = hovered || focused

  useLayoutEffect(() => {
    if (!open) return

    function updatePosition() {
      const trigger = triggerRef.current
      const tooltip = tooltipRef.current
      if (!trigger || !tooltip) return

      const anchor = trigger.getBoundingClientRect()
      const popup = tooltip.getBoundingClientRect()
      let nextSide = side
      if (nextSide === 'top' && anchor.top < popup.height + 12) nextSide = 'bottom'
      else if (nextSide === 'bottom' && window.innerHeight - anchor.bottom < popup.height + 12) nextSide = 'top'

      const halfWidth = popup.width / 2
      const center = anchor.left + anchor.width / 2
      const left = Math.min(Math.max(center, halfWidth + 8), window.innerWidth - halfWidth - 8)
      const top = nextSide === 'top' ? anchor.top - 8 : anchor.bottom + 8
      setPosition({ top, left, side: nextSide })
    }

    updatePosition()
    window.addEventListener('resize', updatePosition)
    window.addEventListener('scroll', updatePosition, true)
    return () => {
      window.removeEventListener('resize', updatePosition)
      window.removeEventListener('scroll', updatePosition, true)
    }
  }, [open, side, content])

  function handleBlur(event: FocusEvent<HTMLSpanElement>) {
    const nextTarget = event.relatedTarget
    if (!(nextTarget instanceof Node) || !event.currentTarget.contains(nextTarget)) setFocused(false)
  }

  const describedBy = [children.props['aria-describedby'], open ? id : undefined].filter(Boolean).join(' ')
  const trigger = cloneElement(children, { 'aria-describedby': describedBy || undefined })
  const tooltip = open && typeof document !== 'undefined'
    ? createPortal(
        <div
          ref={tooltipRef}
          id={id}
          role="tooltip"
          className="pointer-events-none z-[10000] max-w-xs rounded-lg bg-violet-700 px-2.5 py-1.5 text-xs font-medium leading-5 text-white shadow-lg shadow-violet-900/25"
          style={{
            position: 'fixed',
            top: position?.top ?? 0,
            left: position?.left ?? 0,
            transform: position?.side === 'bottom' ? 'translate(-50%, 0)' : 'translate(-50%, -100%)',
            visibility: position ? 'visible' : 'hidden',
          }}
        >
          {content}
        </div>,
        document.body,
      )
    : null

  return (
    <>
      <span
        ref={triggerRef}
        className={wrapperClassName}
        style={wrapperStyle}
        onMouseEnter={() => setHovered(true)}
        onMouseLeave={() => setHovered(false)}
        onFocusCapture={() => setFocused(true)}
        onBlurCapture={handleBlur}
      >
        {trigger}
      </span>
      {tooltip}
    </>
  )
}
