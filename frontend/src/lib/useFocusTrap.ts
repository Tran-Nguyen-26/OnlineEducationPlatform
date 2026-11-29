import { useEffect, useRef, type RefObject } from 'react'

const FOCUSABLE_SELECTOR = [
  'a[href]',
  'button:not([disabled])',
  'textarea:not([disabled])',
  'input:not([disabled]):not([type="hidden"])',
  'select:not([disabled])',
  '[tabindex]:not([tabindex="-1"])',
].join(', ')

const openDialogStack: symbol[] = []
let previousBodyOverflow: string | null = null

function getFocusableElements(container: HTMLElement): HTMLElement[] {
  return Array.from(container.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR)).filter(
    (el) =>
      !el.hasAttribute('disabled') &&
      el.getAttribute('aria-hidden') !== 'true' &&
      el.style.display !== 'none' &&
      el.closest('[hidden]') === null,
  )
}

export interface UseFocusTrapOptions {
  open: boolean
  containerRef: RefObject<HTMLElement | null>
  onEscape?: () => void
  initialFocus?: 'first' | 'container'
}

/**
 * WCAG 2.1 dialog focus trap:
 * - Locks body scroll while at least one dialog is open (stack-safe for nested dialogs).
 * - Moves initial focus inside the panel (falling back to panel with tabIndex={-1}).
 * - Cycles Tab / Shift+Tab within focusable children of the top-of-stack dialog.
 * - Invokes onEscape only for the top-most dialog in the stack.
 * - Restores focus to the previously focused element when closed.
 */
export function useFocusTrap({
  open,
  containerRef,
  onEscape,
  initialFocus = 'first',
}: UseFocusTrapOptions) {
  const onEscapeRef = useRef(onEscape)
  onEscapeRef.current = onEscape

  const initialFocusRef = useRef(initialFocus)
  initialFocusRef.current = initialFocus

  useEffect(() => {
    if (!open) return

    const id = Symbol('focus-trap-dialog')
    const previouslyFocused = document.activeElement instanceof HTMLElement ? document.activeElement : null

    openDialogStack.push(id)
    if (openDialogStack.length === 1) {
      previousBodyOverflow = document.body.style.overflow
      document.body.style.overflow = 'hidden'
    }

    const container = containerRef.current
    if (container) {
      if (!container.hasAttribute('tabindex')) {
        container.setAttribute('tabindex', '-1')
      }
      if (!container.contains(document.activeElement)) {
        const focusables = getFocusableElements(container)
        if (initialFocusRef.current === 'first' && focusables.length > 0) {
          focusables[0].focus()
        } else {
          container.focus()
        }
      }
    }

    const handleKeyDown = (e: KeyboardEvent) => {
      if (openDialogStack[openDialogStack.length - 1] !== id) return

      if (e.key === 'Escape') {
        if (onEscapeRef.current) {
          e.preventDefault()
          e.stopPropagation()
          onEscapeRef.current()
        }
        return
      }

      if (e.key !== 'Tab') return
      const currentContainer = containerRef.current
      if (!currentContainer) return

      const focusables = getFocusableElements(currentContainer)
      if (focusables.length === 0) {
        e.preventDefault()
        currentContainer.focus()
        return
      }

      const first = focusables[0]
      const last = focusables[focusables.length - 1]
      const active = document.activeElement

      if (e.shiftKey) {
        if (active === first || !currentContainer.contains(active)) {
          e.preventDefault()
          last.focus()
        }
      } else if (active === last || !currentContainer.contains(active)) {
        e.preventDefault()
        first.focus()
      }
    }

    window.addEventListener('keydown', handleKeyDown)

    return () => {
      window.removeEventListener('keydown', handleKeyDown)
      const idx = openDialogStack.lastIndexOf(id)
      if (idx !== -1) openDialogStack.splice(idx, 1)

      if (openDialogStack.length === 0) {
        document.body.style.overflow = previousBodyOverflow ?? ''
        previousBodyOverflow = null
      }

      if (previouslyFocused && document.contains(previouslyFocused)) {
        previouslyFocused.focus()
      }
    }
  }, [open, containerRef])
}
