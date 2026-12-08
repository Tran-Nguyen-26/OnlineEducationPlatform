import { useQuery } from '@tanstack/react-query'
import { BarChart3, Bot, Compass, MessageSquareHeart, TrendingUp } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type { CourseAnalyticsResponse, CourseSurveyCommentItem } from '../../../types/api'
import { Badge } from '../../../components/Badge'
import { Tooltip } from '../../../components/ui/Tooltip'
import { MistakeCachePanel } from './MistakeCachePanel'

function clampPct(value: number | null | undefined): number {
  if (value == null || Number.isNaN(value)) return 0
  return Math.max(0, Math.min(100, value))
}

function masteryBadgeMeta(level: string): string {
  switch (level) {
    case 'HIGH':
      return 'bg-emerald-100 text-emerald-700'
    case 'MEDIUM':
      return 'bg-amber-100 text-amber-800'
    default:
      return 'bg-rose-100 text-rose-700'
  }
}

function masteryBarColor(level: string): string {
  switch (level) {
    case 'HIGH':
      return 'bg-emerald-500'
    case 'MEDIUM':
      return 'bg-amber-500'
    default:
      return 'bg-rose-500'
  }
}

function normalizeComment(item: CourseSurveyCommentItem | string): CourseSurveyCommentItem {
  return typeof item === 'string' ? { comment: item } : item
}

export function AnalyticsTab({ courseId }: { courseId: string }) {
  const analyticsQuery = useQuery({
    queryKey: ['courses', courseId, 'analytics'],
    queryFn: () =>
      apiClient.get<CourseAnalyticsResponse>(`/api/admin/courses/${courseId}/analytics`).then((r) => r.data),
  })

  if (analyticsQuery.isLoading) {
    return <p className="text-slate-400">Đang tải dữ liệu phân tích...</p>
  }
  if (analyticsQuery.isError) {
    return <p className="rounded-md bg-red-50 p-4 text-sm text-red-700">{getApiErrorMessage(analyticsQuery.error)}</p>
  }

  const data = analyticsQuery.data
  if (!data) return null

  const lessonDropOff = data.lessonDropOff ?? []
  const learningGain = data.learningGain
  const loMasteryMap = data.loMasteryMap ?? []
  const csatNps = data.csatNps
  const aiFinOps = data.aiFinOps

  const gainBuckets = learningGain?.distribution ?? []
  const maxBucketCount = Math.max(1, ...gainBuckets.map((b) => b.count))

  const totalNpsRespondents = (csatNps?.promoters ?? 0) + (csatNps?.passives ?? 0) + (csatNps?.detractors ?? 0)
  const promoterPct = totalNpsRespondents > 0 ? Math.round(((csatNps?.promoters ?? 0) / totalNpsRespondents) * 100) : 0
  const passivePct = totalNpsRespondents > 0 ? Math.round(((csatNps?.passives ?? 0) / totalNpsRespondents) * 100) : 0
  const detractorPct = totalNpsRespondents > 0 ? Math.max(0, 100 - promoterPct - passivePct) : 0

  return (
    <div className="space-y-8">
      {/* 1. Drop-off theo bài học */}
      <section className="rounded-xl border border-slate-200 bg-white p-5">
        <div className="mb-4 flex items-center gap-2">
          <BarChart3 size={18} className="text-indigo-600" />
          <h2 className="text-base font-semibold text-slate-900">1. Drop-off theo bài học</h2>
        </div>
        {lessonDropOff.length === 0 ? (
          <p className="text-sm text-slate-400">Chưa có dữ liệu tiến độ bài học.</p>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead className="bg-slate-50 text-xs text-slate-500 uppercase">
                <tr>
                  <th className="px-3 py-2.5 font-medium">Chương / Bài học</th>
                  <th className="px-3 py-2.5 font-medium">Ghi danh / Bắt đầu / Hoàn thành</th>
                  <th className="px-3 py-2.5 font-medium">Xem TB (%)</th>
                  <th className="px-3 py-2.5 font-medium">Hoàn thành (%)</th>
                  <th className="px-3 py-2.5 font-medium">Drop-off (%)</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {lessonDropOff.map((row) => (
                  <tr key={row.lessonId}>
                    <td className="px-3 py-3">
                      <div className="text-xs text-slate-400">{row.moduleTitle}</div>
                      <div className="font-medium text-slate-900">{row.lessonTitle}</div>
                    </td>
                    <td className="px-3 py-3 text-xs text-slate-600">
                      {row.enrolledCount} / {row.startedCount} / {row.completedCount}
                    </td>
                    <td className="px-3 py-3">
                      <div className="flex items-center gap-2">
                        <div className="h-2 w-24 overflow-hidden rounded-full bg-slate-100">
                          <div
                            className="h-full rounded-full bg-sky-500"
                            style={{ width: `${clampPct(row.avgWatchedPercent)}%` }}
                          />
                        </div>
                        <span className="text-xs font-medium text-slate-700">{row.avgWatchedPercent}%</span>
                      </div>
                    </td>
                    <td className="px-3 py-3">
                      <div className="flex items-center gap-2">
                        <div className="h-2 w-24 overflow-hidden rounded-full bg-slate-100">
                          <div
                            className="h-full rounded-full bg-emerald-500"
                            style={{ width: `${clampPct(row.completionRate)}%` }}
                          />
                        </div>
                        <span className="text-xs font-medium text-emerald-700">{row.completionRate}%</span>
                      </div>
                    </td>
                    <td className="px-3 py-3">
                      <div className="flex items-center gap-2">
                        <div className="h-2 w-24 overflow-hidden rounded-full bg-slate-100">
                          <div
                            className={`h-full rounded-full ${row.dropOffRate >= 40 ? 'bg-rose-500' : 'bg-amber-400'}`}
                            style={{ width: `${clampPct(row.dropOffRate)}%` }}
                          />
                        </div>
                        <span className={`text-xs font-semibold ${row.dropOffRate >= 40 ? 'text-rose-700' : 'text-slate-700'}`}>
                          {row.dropOffRate}%
                        </span>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      {/* 2. Learning Gain (Post - Pre) */}
      <section className="rounded-xl border border-slate-200 bg-white p-5">
        <div className="mb-4 flex items-center gap-2">
          <TrendingUp size={18} className="text-indigo-600" />
          <h2 className="text-base font-semibold text-slate-900">2. Learning Gain (Post − Pre)</h2>
        </div>
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-5">
          <div className="rounded-lg bg-slate-50 p-3">
            <div className="text-xs text-slate-500">Học viên ghép cặp</div>
            <div className="mt-1 text-xl font-bold text-slate-900">{learningGain?.pairedStudentCount ?? 0}</div>
          </div>
          <div className="rounded-lg bg-slate-50 p-3">
            <div className="text-xs text-slate-500">Pre-test TB</div>
            <div className="mt-1 text-xl font-bold text-slate-900">
              {learningGain?.avgPrePercent != null ? `${learningGain.avgPrePercent}%` : '—'}
            </div>
          </div>
          <div className="rounded-lg bg-slate-50 p-3">
            <div className="text-xs text-slate-500">Post-test TB</div>
            <div className="mt-1 text-xl font-bold text-slate-900">
              {learningGain?.avgPostPercent != null ? `${learningGain.avgPostPercent}%` : '—'}
            </div>
          </div>
          <div className="rounded-lg bg-indigo-50 p-3">
            <div className="text-xs text-indigo-600">Learning Gain</div>
            <div className="mt-1 text-xl font-bold text-indigo-800">
              {learningGain?.avgLearningGain != null
                ? `${learningGain.avgLearningGain >= 0 ? '+' : ''}${learningGain.avgLearningGain}%`
                : '—'}
            </div>
          </div>
          <div className="rounded-lg bg-emerald-50 p-3">
            <div className="text-xs text-emerald-700">Normalized Gain (g)</div>
            <div className="mt-1 text-xl font-bold text-emerald-800">
              {learningGain?.normalizedGain != null ? Number(learningGain.normalizedGain).toFixed(2) : '—'}
            </div>
          </div>
        </div>

        {gainBuckets.length > 0 && (
          <div className="mt-5 space-y-2">
            <div className="text-xs font-medium text-slate-500 uppercase">Phân bố mức tăng điểm</div>
            {gainBuckets.map((b) => (
              <div key={b.bucket} className="flex items-center gap-3 text-xs">
                <span className="w-28 shrink-0 font-mono text-slate-600">{b.bucket}</span>
                <div className="h-3 flex-1 overflow-hidden rounded-full bg-slate-100">
                  <div
                    className="h-full rounded-full bg-indigo-500"
                    style={{ width: `${Math.round((b.count / maxBucketCount) * 100)}%` }}
                  />
                </div>
                <span className="w-12 text-right font-semibold text-slate-800">{b.count} HV</span>
              </div>
            ))}
          </div>
        )}
      </section>

      {/* 3. LO Mastery Map */}
      <section className="rounded-xl border border-slate-200 bg-white p-5">
        <div className="mb-4 flex items-center gap-2">
          <Compass size={18} className="text-indigo-600" />
          <h2 className="text-base font-semibold text-slate-900">3. LO Mastery Map</h2>
        </div>
        {loMasteryMap.length === 0 ? (
          <p className="text-sm text-slate-400">Chưa có chuẩn đầu ra hoặc dữ liệu trả lời câu hỏi.</p>
        ) : (
          <div className="space-y-3">
            {loMasteryMap.map((lo) => (
              <div key={lo.learningOutcomeId} className="rounded-lg border border-slate-100 bg-slate-50/60 p-3.5">
                <div className="mb-2 flex flex-wrap items-center justify-between gap-2">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="rounded bg-indigo-100 px-2 py-0.5 font-mono text-xs font-bold text-indigo-700">
                      {lo.code}
                    </span>
                    <span className="text-sm font-medium text-slate-900">{lo.title}</span>
                    <Badge status={lo.bloomLevel} />
                  </div>
                  <div className="flex items-center gap-2">
                    <span className="text-xs text-slate-500">
                      {lo.questionCount} câu hỏi · {lo.answerCount} lượt trả lời
                    </span>
                    <span className={`rounded-full px-2.5 py-0.5 text-xs font-bold ${masteryBadgeMeta(lo.masteryLevel)}`}>
                      {lo.masteryLevel}
                    </span>
                  </div>
                </div>
                <div className="flex items-center gap-3">
                  <div className="h-2.5 flex-1 overflow-hidden rounded-full bg-slate-200">
                    <div
                      className={`h-full rounded-full ${masteryBarColor(lo.masteryLevel)}`}
                      style={{ width: `${clampPct(lo.correctRate)}%` }}
                    />
                  </div>
                  <span className="w-14 text-right text-xs font-semibold text-slate-800">{lo.correctRate}%</span>
                </div>
              </div>
            ))}
          </div>
        )}
      </section>

      {/* 4. CSAT & NPS */}
      <section className="rounded-xl border border-slate-200 bg-white p-5">
        <div className="mb-4 flex items-center gap-2">
          <MessageSquareHeart size={18} className="text-indigo-600" />
          <h2 className="text-base font-semibold text-slate-900">4. CSAT &amp; NPS</h2>
        </div>
        <div className="grid grid-cols-3 gap-3">
          <div className="rounded-lg bg-slate-50 p-3">
            <div className="text-xs text-slate-500">Số phản hồi</div>
            <div className="mt-1 text-xl font-bold text-slate-900">{csatNps?.responseCount ?? 0}</div>
          </div>
          <div className="rounded-lg bg-amber-50 p-3">
            <div className="text-xs text-amber-800">CSAT trung bình</div>
            <div className="mt-1 text-xl font-bold text-amber-900">
              {csatNps?.avgCsat != null ? `${Number(csatNps.avgCsat).toFixed(1)} / 5` : '—'}
            </div>
          </div>
          <div className="rounded-lg bg-indigo-50 p-3">
            <div className="text-xs text-indigo-700">Điểm NPS (-100..+100)</div>
            <div className="mt-1 text-xl font-bold text-indigo-900">
              {csatNps?.npsScore != null ? (csatNps.npsScore > 0 ? `+${csatNps.npsScore}` : csatNps.npsScore) : '—'}
            </div>
          </div>
        </div>

        <div className="mt-4">
          <div className="mb-1.5 flex flex-wrap justify-between gap-2 text-xs text-slate-600">
            <span>Promoter (9–10): <strong>{csatNps?.promoters ?? 0}</strong> ({promoterPct}%)</span>
            <span>Passive (7–8): <strong>{csatNps?.passives ?? 0}</strong> ({passivePct}%)</span>
            <span>Detractor (0–6): <strong>{csatNps?.detractors ?? 0}</strong> ({detractorPct}%)</span>
          </div>
          <div className="flex h-3 w-full overflow-hidden rounded-full bg-slate-100">
            {promoterPct > 0 && <Tooltip content={`Promoter ${promoterPct}%`} wrapperClassName="inline-flex h-full shrink-0" wrapperStyle={{ width: `${promoterPct}%` }}><div className="h-full w-full bg-emerald-500" /></Tooltip>}
            {passivePct > 0 && <Tooltip content={`Passive ${passivePct}%`} wrapperClassName="inline-flex h-full shrink-0" wrapperStyle={{ width: `${passivePct}%` }}><div className="h-full w-full bg-amber-400" /></Tooltip>}
            {detractorPct > 0 && <Tooltip content={`Detractor ${detractorPct}%`} wrapperClassName="inline-flex h-full shrink-0" wrapperStyle={{ width: `${detractorPct}%` }}><div className="h-full w-full bg-rose-500" /></Tooltip>}
          </div>
        </div>

        {(csatNps?.recentComments?.length ?? 0) > 0 && (
          <div className="mt-4 space-y-2">
            <div className="text-xs font-medium text-slate-500 uppercase">Nhận xét gần đây</div>
            {csatNps.recentComments.map((raw, idx) => {
              const item = normalizeComment(raw)
              if (!item.comment) return null
              return (
                <div key={idx} className="rounded-lg border border-slate-100 bg-slate-50 px-3 py-2 text-sm text-slate-700">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span>“{item.comment}”</span>
                    <span className="text-xs text-slate-400">
                      {item.csatScore != null ? `CSAT ${item.csatScore}/5` : ''}
                      {item.npsScore != null ? ` · NPS ${item.npsScore}` : ''}
                    </span>
                  </div>
                </div>
              )
            })}
          </div>
        )}
      </section>

      {/* 5. AI FinOps & Mistake Cache Summary */}
      <section className="rounded-xl border border-slate-200 bg-white p-5">
        <div className="mb-4 flex items-center gap-2">
          <Bot size={18} className="text-indigo-600" />
          <h2 className="text-base font-semibold text-slate-900">5. AI FinOps &amp; Mistake Cache Summary</h2>
        </div>
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
          <div className="rounded-lg bg-slate-50 p-3">
            <div className="text-xs text-slate-500">Tổng lượt AI Tutor</div>
            <div className="mt-1 text-xl font-bold text-slate-900">{aiFinOps?.totalTurns ?? 0}</div>
            <div className="mt-1 text-[11px] text-slate-500">
              Trả lời: {aiFinOps?.answeredTurns ?? 0} · Từ chối: {aiFinOps?.abstainedTurns ?? 0} · Fallback: {aiFinOps?.fallbackTurns ?? 0}
            </div>
          </div>
          <div className="rounded-lg bg-slate-50 p-3">
            <div className="text-xs text-slate-500">Tokens (Input / Output)</div>
            <div className="mt-1 text-lg font-bold text-slate-900">
              {(aiFinOps?.inputTokens ?? 0).toLocaleString('en-US')} / {(aiFinOps?.outputTokens ?? 0).toLocaleString('en-US')}
            </div>
            {(aiFinOps?.avgLatencyMs != null || aiFinOps?.p95LatencyMs != null) && (
              <div className="mt-1 text-[11px] text-slate-500">
                Latency TB: {aiFinOps?.avgLatencyMs ?? '—'}ms · P95: {aiFinOps?.p95LatencyMs ?? '—'}ms
              </div>
            )}
          </div>
          <div className="rounded-lg bg-indigo-50 p-3">
            <div className="text-xs text-indigo-700">Chi phí ước tính (USD)</div>
            <div className="mt-1 text-xl font-bold text-indigo-900">
              ${Number(aiFinOps?.estimatedCostUsd ?? 0).toFixed(4)}
            </div>
          </div>
          <div className="rounded-lg bg-emerald-50 p-3">
            <div className="text-xs text-emerald-700">Mistake Cache Hits &amp; Tiết kiệm</div>
            <div className="mt-1 text-xl font-bold text-emerald-900">
              {aiFinOps?.mistakeCacheHits ?? 0} hits ({aiFinOps?.mistakeCacheEntries ?? 0} mẫu)
            </div>
            <div className="mt-1 text-[11px] text-emerald-700">
              Tiết kiệm ~{(aiFinOps?.estimatedSavedTokens ?? 0).toLocaleString('en-US')} tokens
            </div>
          </div>
        </div>
      </section>

      {/* 6. Embedded MistakeCachePanel */}
      <MistakeCachePanel courseId={courseId} />
    </div>
  )
}
