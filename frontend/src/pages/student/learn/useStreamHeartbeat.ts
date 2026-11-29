import axios from 'axios'
import { useCallback, useEffect, useRef, useState } from 'react'
import { apiClient, uuidV4 } from '../../../lib/apiClient'
import { getDeviceId } from '../../../lib/deviceId'

interface UseStreamHeartbeatOptions {
  lessonId?: string
  contentId: string
  enabled: boolean
  onTakenOver: () => void
}

export function useStreamHeartbeat({ lessonId, contentId, enabled, onTakenOver }: UseStreamHeartbeatOptions) {
  const sessionIdRef = useRef<string>(uuidV4())
  const timerRef = useRef<number | null>(null)
  const lastPosRef = useRef<number>(0)
  const lastSentAtRef = useRef<number>(Date.now())
  const [takenOver, setTakenOver] = useState(false)

  const sendBeat = useCallback(
    async (positionSeconds: number, forceTakeover: boolean) => {
      if (!enabled || !lessonId) return
      const now = Date.now()
      const elapsedSec = forceTakeover ? 0 : Math.min(45, Math.max(0, Math.round((now - lastSentAtRef.current) / 1000)))
      lastSentAtRef.current = now
      lastPosRef.current = Math.floor(positionSeconds)
      try {
        await apiClient.post('/api/media/stream-heartbeat', {
          lessonId,
          contentId,
          deviceId: getDeviceId(),
          sessionId: sessionIdRef.current,
          positionSeconds: Math.floor(positionSeconds),
          deltaSeconds: elapsedSec,
          forceTakeover,
        })
        if (forceTakeover) setTakenOver(false)
      } catch (err) {
        if (axios.isAxiosError(err) && err.response?.data?.code === 'STREAM_TAKEN_OVER') {
          setTakenOver(true)
          if (timerRef.current !== null) {
            window.clearInterval(timerRef.current)
            timerRef.current = null
          }
          onTakenOver()
        }
      }
    },
    [contentId, enabled, lessonId, onTakenOver],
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

  const stop = useCallback(() => {
    if (timerRef.current !== null) {
      window.clearInterval(timerRef.current)
      timerRef.current = null
    }
  }, [])

  useEffect(() => () => stop(), [stop])

  return {
    sessionId: sessionIdRef.current,
    takenOver,
    setTakenOver,
    start,
    stop,
  }
}
