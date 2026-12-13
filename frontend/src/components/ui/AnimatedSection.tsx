import { useEffect, useRef, useState, type ElementType, type ReactNode } from 'react'
import { cn } from '../../lib/cn'

/** Fades and rises into view the first time it scrolls on screen (IntersectionObserver). `delay` in ms staggers siblings. */
export function AnimatedSection({ children, className, delay = 0, as: Tag = 'div', id }: {
  children: ReactNode
  className?: string
  delay?: number
  as?: ElementType
  id?: string
}) {
  const ref = useRef<HTMLElement>(null)
  const [state, setState] = useState<'out' | 'in'>('out')

  useEffect(() => {
    const el = ref.current
    if (!el) return
    if (typeof IntersectionObserver === 'undefined') { setState('in'); return }
    const rect = el.getBoundingClientRect()
    if (rect.top < window.innerHeight + 120) { setState('in'); return }
    const io = new IntersectionObserver(
      (entries) => { if (entries.some((e) => e.isIntersecting)) { setState('in'); io.disconnect() } },
      { threshold: 0.01, rootMargin: '200px 0px 200px 0px' },
    )
    io.observe(el)
    const fallbackTimer = window.setTimeout(() => setState('in'), 800)
    return () => {
      io.disconnect()
      window.clearTimeout(fallbackTimer)
    }
  }, [])

  return (
    <Tag ref={ref} id={id} data-reveal={state} style={{ ['--reveal-delay' as string]: `${delay}ms` }} className={cn(className)}>
      {children}
    </Tag>
  )
}
