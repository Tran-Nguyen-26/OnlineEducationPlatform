import { TabBar } from '../../components/ui/Page'
import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, useParams } from 'react-router-dom'
import { AlertCircle, ArrowLeft, BookOpen, UserRound } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import type { CourseResponse } from '../../types/api'
import { Badge } from '../../components/Badge'
import { Button } from '../../components/ui/Button'
import { OverviewTab } from './course-detail/OverviewTab'
import { ContentTab } from './course-detail/ContentTab'
import { QuizzesTab } from './course-detail/QuizzesTab'
import { AssignmentsTab } from './course-detail/AssignmentsTab'
import { StudentsTab } from './course-detail/StudentsTab'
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
] as const

type TabKey = (typeof TABS)[number]['key']

export function CourseDetailPage() {
  const { courseId } = useParams<{ courseId: string }>()
  const [tab, setTab] = useState<TabKey>('overview')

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
        </div>
      </section>
    </div>
  )
}
