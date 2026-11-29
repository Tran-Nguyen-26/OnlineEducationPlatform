import { TabBar } from '../../components/ui/Page'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useParams, useSearchParams } from 'react-router-dom'
import { AlertTriangle, ArrowLeft, CheckCircle2, XCircle } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import type { CourseResponse, PublishValidationItem, PublishValidationResponse } from '../../types/api'
import { Badge } from '../../components/Badge'
import { Button } from '../../components/ui/Button'
import { OverviewTab } from './course-detail/OverviewTab'
import { ContentTab } from './course-detail/ContentTab'
import { QuizzesTab } from './course-detail/QuizzesTab'
import { AssignmentsTab } from './course-detail/AssignmentsTab'
import { StudentsTab } from './course-detail/StudentsTab'
import { AnalyticsTab } from './course-detail/AnalyticsTab'
import { GradebookView } from '../../components/GradebookView'
import { SessionsPanel } from '../../components/SessionsPanel'
import { AnnouncementsPanel } from '../../components/AnnouncementsPanel'

const TABS = [
  { key: 'overview', label: 'Tổng quan' },
  { key: 'content', label: 'Nội dung' },
  { key: 'quizzes', label: 'Quiz' },
  { key: 'assignments', label: 'Bài tập' },
  { key: 'students', label: 'Học sinh' },
  { key: 'gradebook', label: 'Bảng điểm' },
  { key: 'sessions', label: 'Lịch học & điểm danh' },
  { key: 'announcements', label: 'Thông báo' },
  { key: 'analytics', label: 'Phân tích' },
] as const

type TabKey = (typeof TABS)[number]['key']
const TAB_KEYS = new Set<string>(TABS.map((t) => t.key))

function targetTabForValidationItem(item: PublishValidationItem): { tab: TabKey; label: string } {
  const target = (item.targetType ?? item.code).toUpperCase()
  if (target.includes('MODULE') || target.includes('LESSON') || target.includes('CONTENT')) {
    return { tab: 'content', label: 'Đi tới Nội dung' }
  }
  if (target.includes('QUIZ') || target.includes('QUESTION') || target.includes('WEIGHT')) {
    return { tab: 'quizzes', label: 'Đi tới Quiz' }
  }
  if (target.includes('ASSIGNMENT') || target.includes('RUBRIC')) {
    return { tab: 'assignments', label: 'Đi tới Bài tập' }
  }
  return { tab: 'overview', label: 'Đi tới Tổng quan' }
}

export function CourseDetailPage() {
  const { courseId } = useParams<{ courseId: string }>()
  const [searchParams, setSearchParams] = useSearchParams()
  const queryClient = useQueryClient()

  const rawTab = searchParams.get('tab') ?? 'overview'
  const tab: TabKey = TAB_KEYS.has(rawTab) ? (rawTab as TabKey) : 'overview'

  function setTab(next: TabKey) {
    setSearchParams(
      (prev) => {
        const nextParams = new URLSearchParams(prev)
        nextParams.set('tab', next)
        nextParams.delete('lessonId')
        return nextParams
      },
      { replace: true },
    )
  }

  const courseQuery = useQuery({
    queryKey: ['courses', courseId],
    queryFn: () => apiClient.get<CourseResponse>(`/api/admin/courses/${courseId}`).then((r) => r.data),
  })

  const course = courseQuery.data

  const publishValidationQuery = useQuery({
    queryKey: ['courses', courseId, 'publish-validation'],
    queryFn: () => apiClient.get<PublishValidationResponse>(`/api/admin/courses/${courseId}/publish-validation`).then((r) => r.data),
    enabled: Boolean(courseId) && course?.lifecycleStatus === 'DRAFT',
  })

  const publishMutation = useMutation({
    mutationFn: () => apiClient.patch(`/api/admin/courses/${courseId}/status`, { status: 'PUBLISHED' }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['courses', courseId] })
      queryClient.invalidateQueries({ queryKey: ['courses'] })
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'publish-validation'] })
    },
    onError: (err) => window.alert(getApiErrorMessage(err)),
  })

  if (courseQuery.isLoading || !course || !courseId) {
    return <p className="text-slate-400">Đang tải...</p>
  }

  const validation = publishValidationQuery.data
  const errors = validation ? (validation.errors ?? validation.items.filter((i) => i.severity === 'ERROR')) : []
  const warnings = validation ? (validation.warnings ?? validation.items.filter((i) => i.severity === 'WARNING')) : []
  const canPublish = validation ? (validation.canPublish ?? (validation.valid && errors.length === 0)) : false

  return (
    <div>
      <Link to="/admin/courses" className="mb-4 inline-flex items-center gap-1 text-sm text-slate-500 hover:underline">
        <ArrowLeft size={16} /> Quay lại danh sách khóa học
      </Link>

      <div className="mb-6 flex items-start justify-between">
        <div>
          <h1 className="text-2xl font-extrabold tracking-tight text-slate-900">{course.title}</h1>
          <p className="mt-1 text-sm text-slate-500">
            {course.subjectName} · Tạo bởi {course.createdByEmail}
          </p>
          {course.description && <p className="mt-2 max-w-2xl text-sm text-slate-600">{course.description}</p>}
        </div>
        <Badge status={course.lifecycleStatus} />
      </div>

      {course.lifecycleStatus === 'DRAFT' && validation && (
        <div
          className={`mb-6 rounded-xl border p-4 ${
            canPublish
              ? 'border-emerald-200 bg-emerald-50/70'
              : 'border-amber-200 bg-amber-50/70'
          }`}
        >
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex items-center gap-2">
              {canPublish ? (
                <CheckCircle2 size={18} className="text-emerald-600" />
              ) : (
                <AlertTriangle size={18} className="text-amber-600" />
              )}
              <div>
                <div className="text-sm font-semibold text-slate-900">
                  {canPublish ? 'Khóa học đã đủ điều kiện công khai' : 'Tiến độ hoàn thiện trước khi công khai'}
                </div>
                <div className="text-xs text-slate-600">
                  {errors.length} lỗi cần khắc phục · {warnings.length} cảnh báo
                </div>
              </div>
            </div>
            <div className="flex items-center gap-2">
              <Button size="sm" variant="secondary" onClick={() => setTab('content')}>
                Soạn nội dung
              </Button>
              <Button
                size="sm"
                disabled={!canPublish || publishMutation.isPending}
                onClick={() => publishMutation.mutate()}
              >
                {publishMutation.isPending ? 'Đang công khai...' : 'Công khai khóa học'}
              </Button>
            </div>
          </div>

          {(errors.length > 0 || warnings.length > 0) && (
            <ul className="mt-3 space-y-1.5 border-t border-slate-200/70 pt-3">
              {errors.map((item, idx) => {
                const cta = targetTabForValidationItem(item)
                return (
                  <li key={`err-${idx}`} className="flex flex-wrap items-center justify-between gap-2 text-xs text-rose-800">
                    <span className="flex items-center gap-1.5">
                      <XCircle size={14} className="shrink-0 text-rose-600" />
                      <span>{item.message}</span>
                    </span>
                    <button
                      type="button"
                      onClick={() => setTab(cta.tab)}
                      className="font-semibold text-indigo-700 hover:underline"
                    >
                      {cta.label}
                    </button>
                  </li>
                )
              })}
              {warnings.map((item, idx) => {
                const cta = targetTabForValidationItem(item)
                return (
                  <li key={`warn-${idx}`} className="flex flex-wrap items-center justify-between gap-2 text-xs text-amber-800">
                    <span className="flex items-center gap-1.5">
                      <AlertTriangle size={14} className="shrink-0 text-amber-600" />
                      <span>{item.message}</span>
                    </span>
                    <button
                      type="button"
                      onClick={() => setTab(cta.tab)}
                      className="font-semibold text-indigo-700 hover:underline"
                    >
                      {cta.label}
                    </button>
                  </li>
                )
              })}
            </ul>
          )}
        </div>
      )}

      <TabBar tabs={TABS} active={tab} onChange={setTab} />

      {tab === 'overview' && <OverviewTab course={course} />}
      {tab === 'content' && <ContentTab courseId={courseId} />}
      {tab === 'quizzes' && <QuizzesTab courseId={courseId} />}
      {tab === 'assignments' && <AssignmentsTab courseId={courseId} />}
      {tab === 'students' && <StudentsTab courseId={courseId} />}
      {tab === 'gradebook' && <GradebookView courseId={courseId} />}
      {tab === 'sessions' && <SessionsPanel courseId={courseId} staff={true} />}
      {tab === 'announcements' && <AnnouncementsPanel courseId={courseId} canPost />}
      {tab === 'analytics' && <AnalyticsTab courseId={courseId} />}
    </div>
  )
}
