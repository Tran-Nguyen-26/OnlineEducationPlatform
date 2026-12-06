import { TabBar } from '../../components/ui/Page'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useParams, useSearchParams } from 'react-router-dom'
import { AlertCircle, AlertTriangle, ArrowLeft, BookOpen, CheckCircle2, UserRound, XCircle } from 'lucide-react'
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
    enabled: Boolean(courseId),
  })

  const backLink = (
    <Link
      to="/admin/courses"
      className="inline-flex min-h-10 items-center gap-2 rounded-lg px-2 text-sm font-medium text-slate-600 transition hover:bg-white hover:text-indigo-700 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500"
    >
      <ArrowLeft size={17} aria-hidden="true" /> Quay lại danh sách khóa học
    </Link>
  )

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

  if (courseQuery.isLoading) {
    return (
      <div className="mx-auto max-w-7xl space-y-5" aria-busy="true">
        {backLink}
        <div role="status" className="animate-pulse rounded-3xl border border-indigo-100 bg-white p-6 shadow-soft sm:p-8">
          <span className="sr-only">Đang tải chi tiết khóa học...</span>
          <div className="h-5 w-32 rounded-full bg-indigo-100" />
          <div className="mt-6 h-10 max-w-xl rounded-lg bg-slate-100" />
          <div className="mt-4 h-4 max-w-2xl rounded bg-slate-100" />
          <div className="mt-2 h-4 max-w-lg rounded bg-slate-100" />
        </div>
        <div className="h-14 rounded-2xl border border-slate-200 bg-white" aria-hidden="true" />
      </div>
    )
  }

  if (!course || !courseId) {
    return (
      <div className="mx-auto max-w-7xl space-y-5">
        {backLink}
        <div role="alert" className="rounded-2xl border border-rose-200 bg-white p-6 shadow-soft sm:p-8">
          <span className="flex h-11 w-11 items-center justify-center rounded-xl bg-rose-50 text-rose-700">
            <AlertCircle size={22} aria-hidden="true" />
          </span>
          <h1 className="mt-4 text-xl font-bold text-slate-900">Không thể tải chi tiết khóa học</h1>
          <p className="mt-2 text-sm text-slate-600">
            {courseQuery.isError ? getApiErrorMessage(courseQuery.error) : 'Không tìm thấy khóa học cần xem.'}
          </p>
          {courseId && (
            <Button variant="secondary" className="mt-5" onClick={() => void courseQuery.refetch()}>
              Thử lại
            </Button>
          )}
        </div>
      </div>
    )
  }

  const validation = publishValidationQuery.data
  const errors = validation ? (validation.errors ?? validation.items.filter((i) => i.severity === 'ERROR')) : []
  const warnings = validation ? (validation.warnings ?? validation.items.filter((i) => i.severity === 'WARNING')) : []
  const canPublish = validation ? (validation.canPublish ?? (validation.valid && errors.length === 0)) : false

  return (
    <div className="mx-auto max-w-7xl space-y-5 sm:space-y-6">
      {backLink}

      <header className="relative overflow-hidden rounded-3xl border border-indigo-100 bg-gradient-to-br from-white via-indigo-50/70 to-violet-50 p-6 shadow-card sm:p-8 lg:p-10">
        <div aria-hidden="true" className="pointer-events-none absolute -right-16 -top-24 h-64 w-64 rounded-full bg-violet-200/30 blur-3xl" />
        <div aria-hidden="true" className="pointer-events-none absolute -bottom-32 right-1/4 h-64 w-64 rounded-full bg-teal-100/40 blur-3xl" />
        <div className="relative flex flex-col gap-5 sm:flex-row sm:items-start sm:justify-between">
          <div className="min-w-0">
            <div className="mb-5 flex items-center gap-3">
              <span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-brand-gradient text-white shadow-md shadow-indigo-500/20">
                <BookOpen size={21} aria-hidden="true" />
              </span>
              <span className="inline-flex min-w-0 items-center rounded-full border border-indigo-200 bg-white/80 px-3 py-1 text-xs font-semibold text-indigo-800 sm:text-sm">
                <span className="truncate">{course.subjectName}</span>
              </span>
            </div>
            <h1 id="course-title" className="max-w-4xl text-3xl font-extrabold leading-tight tracking-tight text-slate-950 sm:text-4xl">
              {course.title}
            </h1>
            {course.description && (
              <p className="mt-4 max-w-3xl whitespace-pre-line text-sm leading-7 text-slate-700 sm:text-base">
                {course.description}
              </p>
            )}
          </div>
          <div className="shrink-0 self-start rounded-full border border-slate-200 bg-white px-2 py-1 shadow-sm">
            <Badge status={course.lifecycleStatus} />
          </div>
        </div>
        <div className="relative mt-7 flex items-start gap-2 border-t border-indigo-100 pt-5 text-sm text-slate-600">
          <UserRound size={17} className="mt-0.5 shrink-0 text-indigo-600" aria-hidden="true" />
          <span>Tạo bởi <span className="break-all font-medium text-slate-800">{course.createdByEmail}</span></span>
        </div>
      </header>

      {course.lifecycleStatus === 'DRAFT' && validation && (
        <div
          className={`rounded-2xl border p-4 ${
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

      <section aria-label="Quản lý khóa học" className="min-w-0">
        <TabBar
          tabs={TABS}
          active={tab}
          onChange={setTab}
          label="Các mục của khóa học"
          idPrefix="admin-course"
          panelId="admin-course-panel"
          className="mb-0 rounded-2xl border border-slate-200 bg-slate-100/80 p-1.5 shadow-soft"
        />
        <div id="admin-course-panel" role="tabpanel" aria-labelledby={`admin-course-tab-${tab}`} tabIndex={0} className="mt-6 min-w-0 rounded-lg focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500">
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
      </section>
    </div>
  )
}
