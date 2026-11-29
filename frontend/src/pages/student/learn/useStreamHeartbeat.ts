import axios from 'axios'
import { useCallback, useEffect, useRef, useState } from 'react'
import { apiClient, uuidV4 } from '../../../lib/apiClient'
import { getDeviceId } from '../../../lib/deviceId'
import type { ApiErrorBody, StreamHeartbeatResponse } from '../../../types/api'

export interface ArchivedQuotaInfo {
  watchedSeconds: number
  limitSeconds: number
  warning: boolean
}

interface UseStreamHeartbeatOptions {
  lessonId?: string
  contentId: string
  enabled: boolean
  onTakenOver: () => void
  onQuotaExceeded?: () => void
  onQuotaUpdate?: (info: ArchivedQuotaInfo) => void
}

function extractApiError(err: unknown): { code?: string; message?: string } {
  if (axios.isAxiosError<ApiErrorBody>(err)) {
    return { code: err.response?.data?.code, message: err.response?.data?.message }
  }
  const maybe = err as { response?: { data?: { code?: string; message?: string } } } | null
  return { code: maybe?.response?.data?.code, message: maybe?.response?.data?.message }
}

export function useStreamHeartbeat({
  lessonId,
  contentId,
  enabled,
  onTakenOver,
  onQuotaExceeded,
  onQuotaUpdate,
}: UseStreamHeartbeatOptions) {
  const sessionIdRef = useRef<string>(uuidV4())
  const timerRef = useRef<number | null>(null)
  const lastPosRef = useRef<number>(0)
  const lastSentAtRef = useRef<number>(Date.now())
  const [takenOver, setTakenOver] = useState(false)
  const [archivedMonthlyWatchedSeconds, setArchivedMonthlyWatchedSeconds] = useState<number | null>(null)
  const [archivedMonthlyLimitSeconds, setArchivedMonthlyLimitSeconds] = useState<number | null>(null)
  const [archivedQuotaWarning, setArchivedQuotaWarning] = useState(false)
  const [quotaExceeded, setQuotaExceeded] = useState(false)
  const [quotaExceededMessage, setQuotaExceededMessage] = useState<string | null>(null)

  const stop = useCallback(() => {
    if (timerRef.current !== null) {
      window.clearInterval(timerRef.current)
      timerRef.current = null
    }
  }, [])

  const sendBeat = useCallback(
    async (positionSeconds: number, forceTakeover: boolean) => {
      if (!enabled || !lessonId) return
      const now = Date.now()
      const elapsedSec = forceTakeover ? 0 : Math.min(45, Math.max(0, Math.round((now - lastSentAtRef.current) / 1000)))
      lastSentAtRef.current = now
      lastPosRef.current = Math.floor(positionSeconds)
      try {
        const res = await apiClient.post<StreamHeartbeatResponse>('/api/media/stream-heartbeat', {
          lessonId,
          contentId,
          deviceId: getDeviceId(),
          sessionId: sessionIdRef.current,
          positionSeconds: Math.floor(positionSeconds),
          deltaSeconds: elapsedSec,
          forceTakeover,
        })
        const data = res?.data
        if (data) {
          if (data.archivedMonthlyWatchedSeconds !== undefined) {
            setArchivedMonthlyWatchedSeconds(data.archivedMonthlyWatchedSeconds ?? null)
          }
          if (data.archivedMonthlyLimitSeconds !== undefined) {
            setArchivedMonthlyLimitSeconds(data.archivedMonthlyLimitSeconds ?? null)
          }
          if (data.archivedQuotaWarning !== undefined) {
            setArchivedQuotaWarning(Boolean(data.archivedQuotaWarning))
          }
          if (data.archivedMonthlyWatchedSeconds != null && data.archivedMonthlyLimitSeconds != null) {
            onQuotaUpdate?.({
              watchedSeconds: data.archivedMonthlyWatchedSeconds,
              limitSeconds: data.archivedMonthlyLimitSeconds,
              warning: Boolean(data.archivedQuotaWarning),
            })
          }
        }
        setQuotaExceeded(false)
        setQuotaExceededMessage(null)
        if (forceTakeover) setTakenOver(false)
      } catch (err) {
        const { code, message } = extractApiError(err)
        if (code === 'STREAM_TAKEN_OVER') {
          setTakenOver(true)
          stop()
          onTakenOver()
        } else if (code === 'ARCHIVED_FAIR_USE_EXCEEDED') {
          setQuotaExceeded(true)
          setQuotaExceededMessage(
            message || 'Bạn đã dùng hết hạn mức xem 15 giờ/tháng ở chế độ lưu trữ tĩnh. Vui lòng nhập mã gia hạn hoặc thử lại vào tháng sau.',
          )
          stop()
          onQuotaExceeded?.()
        }
      }
    },
    [contentId, enabled, lessonId, onQuotaExceeded, onQuotaUpdate, onTakenOver, stop],
  )

  const start = useCallback(
    (getPos: () => number) => {
      if (!enabled || !lessonId) return
      lastSentAtRef.current = Date.now()
      void sendBeat(getPos(), true)
      if (timerRef.current !== null) window.clearInterval(timerRef.current)
      timerRef.current = window.setInterval(() => {
        void sendBeat(getPos(), false)
      }, 30_000)
    },
    [enabled, lessonId, sendBeat],
  )

  useEffect(() => () => stop(), [stop])

  return {
    sessionId: sessionIdRef.current,
    takenOver,
    setTakenOver,
    archivedMonthlyWatchedSeconds,
    archivedMonthlyLimitSeconds,
    archivedQuotaWarning,
    quotaExceeded,
    quotaExceededMessage,
    start,
    stop,
  }
}
