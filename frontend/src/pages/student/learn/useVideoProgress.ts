import { useCallback, useRef } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { apiClient } from '../../../lib/apiClient'
import type { ContentType } from '../../../types/api'

/**
 * Reports the highest watched percentage of an external YouTube LINK video to the server (throttled: only when it grew
 * by >= 5 points or reached 100). Uploaded VIDEO contents use tamper-proof stream-heartbeat instead and skip this PATCH.
 */
export function useVideoProgress(courseId: string, lessonId: string, enabled: boolean, skipLegacyPatch = false) {
  const queryClient = useQueryClient()
  const best = useRef(0)
  const sent = useRef(0)

  return useCallback((percent: number, contentType?: ContentType) => {
    if (!enabled || skipLegacyPatch || !Number.isFinite(percent)) return
    if (contentType && contentType !== 'LINK') return
    const p = Math.max(0, Math.min(100, Math.floor(percent)))
    if (p > best.current) best.current = p
    if (best.current >= sent.current + 5 || (best.current >= 98 && sent.current < 100)) {
      sent.current = best.current >= 98 ? 100 : best.current
      apiClient.patch(`/api/lessons/${lessonId}/video-progress`, { percent: sent.current })
        .then(() => queryClient.invalidateQueries({ queryKey: ['student', 'courses', courseId, 'outline'] }))
        .catch(() => { sent.current = Math.max(0, sent.current - 5) })
    }
  }, [courseId, lessonId, enabled, skipLegacyPatch, queryClient])
}
