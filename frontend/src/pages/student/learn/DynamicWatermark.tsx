import { useEffect, useState } from 'react'

const POSITIONS = [
  'top-4 left-4',
  'top-4 right-4',
  'top-1/3 left-6',
  'top-1/3 right-6',
  'bottom-14 left-6',
  'bottom-14 right-6',
]

export function DynamicWatermark({ text }: { text?: string | null }) {
  const [posIndex, setPosIndex] = useState(0)
  const [clock, setClock] = useState(() =>
    new Date().toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' }),
  )

  useEffect(() => {
    if (!text) return
    const timer = window.setInterval(() => {
      setPosIndex((i) => (i + 1) % POSITIONS.length)
      setClock(new Date().toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' }))
    }, 20_000)
    return () => window.clearInterval(timer)
  }, [text])

  if (!text) return null

  return (
    <div
      aria-hidden="true"
      className={`pointer-events-none absolute z-20 select-none rounded bg-black/25 px-2 py-0.5 font-mono text-[11px] text-white/60 backdrop-blur-[1px] transition-all duration-700 ${POSITIONS[posIndex]}`}
    >
      {text} · {clock}
    </div>
  )
}
