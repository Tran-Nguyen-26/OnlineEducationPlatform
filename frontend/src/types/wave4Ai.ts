export interface AiQuota {
  used: number
  limit: number
  remaining: number
  resetAt: string
}

export interface AiCitation {
  chunk_id: string
  content_id: string
  lesson_id: string
  source_title: string
  excerpt: string
  version_number: number
  page_number: number | null
  heading: string | null
  json_path: string | null
  start_seconds?: number | null
  end_seconds?: number | null
}

export type AiAnswerStatus = 'ANSWERED' | 'ABSTAINED' | 'FALLBACK' | 'RETRIEVED'

export interface AiMessage {
  id: string
  role: 'USER' | 'ASSISTANT'
  content: string
  answer_status?: AiAnswerStatus | null
  fallback_used?: boolean
  citations: AiCitation[]
  created_at?: string
  input_tokens?: number | null
  output_tokens?: number | null
  model?: string | null
  latency_ms?: number | null
  prompt_version?: string | null
  video_timestamp_seconds?: number | null
}

export interface AiConversation {
  id: string
  title: string
  created_at?: string
  updated_at?: string
}

export interface AiTutorStatus {
  status: 'NOT_READY' | 'INDEXING' | 'READY' | 'DEGRADED'
  ready_sources: number
  indexing_sources: number
  failed_sources: number
}

export interface TimestampContext {
  lessonId: string
  lessonTitle?: string
  seconds: number
}

export interface MistakeExplanationResponse {
  questionId: string
  selectedOptionId: string
  promptVersion: string
  explanation: string
  source: 'AI_GENERATED' | 'ADMIN_EDITED' | string
  cacheHit: boolean
  latencyMs: number
  model?: string | null
}

export function formatVideoTimestamp(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds))
  const mins = Math.floor(s / 60)
  const secs = s % 60
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`
}
