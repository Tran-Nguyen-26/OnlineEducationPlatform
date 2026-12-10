import { useEffect, useMemo, useRef, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useSearchParams } from 'react-router-dom'
import { BookOpen, Search } from 'lucide-react'
import { Button } from '../../components/ui/Button'
import { Input } from '../../components/ui/Input'
import { Modal } from '../../components/ui/Modal'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import type { MyEnrollmentResponse, MyProgressResponse, StudentCourseResponse } from '../../types/api'
import { CourseProgress, StudentCourseCard, type CourseListItem } from './StudentCourseCard'

function mergeCourses(progressRows: MyProgressResponse[], catalogue: StudentCourseResponse[]): CourseListItem[] {
  const progressByCourse = new Map<string, MyProgressResponse>()
  const catalogueByCourse = new Map(catalogue.map((course) => [course.id, course]))
  for (const progress of progressRows) {
    if (!progressByCourse.has(progress.courseId)) progressByCourse.set(progress.courseId, progress)
  }

  const joined: CourseListItem[] = []
  const discoverable: CourseListItem[] = []
  const history: CourseListItem[] = []
  for (const id of new Set([...progressByCourse.keys(), ...catalogueByCourse.keys()])) {
    const progress = progressByCourse.get(id)
    const course = catalogueByCourse.get(id)
    const title = course?.title ?? progress?.courseTitle ?? ''
    const subject = course?.subjectName ?? progress?.subjectName ?? ''
    let status = progress?.status
    if (!status) {
      if (course?.completed) status = 'COMPLETED'
      else if (course?.archivedStatic) status = 'ARCHIVED_STATIC'
      else if (course?.waitlisted) status = 'WAITLISTED'
      else if (course?.enrolled) status = 'ACTIVE'
    } else if (status === 'ACTIVE' && course?.archivedStatic) {
      status = 'ARCHIVED_STATIC'
    }

    const item = { id, title, subject, status, progress, course }
    if (status === 'ACTIVE' || status === 'COMPLETED' || status === 'WAITLISTED' || status === 'ARCHIVED_STATIC') {
      joined.push(item)
    } else if (course) {
      discoverable.push(item)
    } else {
      history.push(item)
    }
  }

  return [...joined, ...discoverable, ...history]
}

function canEnroll({ status, course }: CourseListItem) {
  return !!course && course.phase !== 'ENDED' &&
    (status === undefined || status === 'WITHDRAWN' || status === 'REMOVED')
}

export function StudentCoursesPage() {
  const queryClient = useQueryClient()
  const [params] = useSearchParams()
  const [search, setSearch] = useState('')
  const [subject, setSubject] = useState('')
  const [enrolling, setEnrolling] = useState<CourseListItem | null>(null)
  const [withdrawing, setWithdrawing] = useState<MyProgressResponse | null>(null)
  const [code, setCode] = useState('')
  const appliedInvite = useRef<string | null>(null)

  const catalogue = useQuery({
    queryKey: ['student', 'courses'],
    queryFn: () => apiClient.get<StudentCourseResponse[]>('/api/courses').then((r) => r.data),
  })
  const progress = useQuery({
    queryKey: ['student', 'progress'],
    queryFn: () => apiClient.get<MyProgressResponse[]>('/api/enrollments/progress').then((r) => r.data),
  })
  const courses = useMemo(() => mergeCourses(progress.data ?? [], catalogue.data ?? []), [progress.data, catalogue.data])
  const subjects = [...new Set(courses.map((item) => item.subject))].sort((a, b) => a.localeCompare(b, 'vi'))
  const searchTerm = search.trim().toLocaleLowerCase('vi')
  const visible = courses.filter((item) =>
    (!subject || item.subject === subject) && item.title.toLocaleLowerCase('vi').includes(searchTerm),
  )
  const tracked = courses.flatMap(({ status, progress }) =>
    progress && (status === 'ACTIVE' || status === 'COMPLETED' || status === 'ARCHIVED_STATIC') ? [progress] : [],
  )
  const average = tracked.length > 0
    ? Math.round((tracked.reduce((sum, item) => sum + item.percent, 0) / tracked.length) * 10) / 10
    : null

  function refreshCourses() {
    return queryClient.invalidateQueries({ queryKey: ['student'] })
  }

  const enroll = useMutation({
    mutationFn: ({ courseId, inviteCode }: { courseId: string; inviteCode: string }) =>
      apiClient.post<MyEnrollmentResponse>('/api/enrollments', { courseId, inviteCode }).then((r) => r.data),
    onSuccess: async (result) => {
      await refreshCourses()
      if (result.status !== 'WAITLISTED') setEnrolling(null)
    },
  })
  const { reset: resetEnroll } = enroll
  const withdraw = useMutation({
    mutationFn: (enrollmentId: string) => apiClient.post(`/api/enrollments/${enrollmentId}/withdraw`),
    onSuccess: async () => {
      await refreshCourses()
      setWithdrawing(null)
    },
  })

  const inviteCourseId = params.get('courseId')
  const inviteCode = params.get('code') ?? ''
  const inviteCourse = courses.find((item) => item.id === inviteCourseId && canEnroll(item))
  useEffect(() => {
    if (catalogue.isLoading || progress.isLoading || !inviteCourse) return
    const key = JSON.stringify([inviteCourse.id, inviteCode])
    if (appliedInvite.current === key) return
    appliedInvite.current = key
    resetEnroll()
    setEnrolling(inviteCourse)
    setCode(inviteCode.toUpperCase())
  }, [catalogue.isLoading, progress.isLoading, inviteCourse, inviteCode, resetEnroll])

  const loading = catalogue.isLoading || progress.isLoading
  const errors = [
    catalogue.isError && `Không thể tải danh mục khóa học. ${getApiErrorMessage(catalogue.error)}`,
    progress.isError && `Không thể tải tiến độ học tập. ${getApiErrorMessage(progress.error)}`,
  ].filter((message) => typeof message === 'string')
  const isWaitlisted = enroll.isSuccess && enroll.data.status === 'WAITLISTED'
  const leavingWaitlist = withdrawing?.status === 'WAITLISTED'

  function openEnroll(item: CourseListItem) {
    resetEnroll()
    setCode('')
    setEnrolling(item)
  }

  return (
    <div className="mx-auto max-w-[1320px]">
      <header className="mb-6 flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
        <h1 className="text-3xl font-extrabold tracking-tight text-slate-950 sm:text-4xl">Khóa học</h1>
        {average !== null && (
          <div className="w-full rounded-xl border border-indigo-100 bg-white px-4 py-3 sm:max-w-64">
            <CourseProgress value={average} label="Tiến độ trung bình" />
          </div>
        )}
      </header>

      <div className="mb-5 grid gap-2.5 sm:grid-cols-[minmax(0,1fr)_minmax(12rem,auto)]">
        <div className="relative">
          <Search aria-hidden="true" size={18} className="pointer-events-none absolute top-3.5 left-3.5 text-indigo-600" />
          <Input
            type="search"
            value={search}
            onChange={(event) => setSearch(event.target.value)}
            placeholder="Tìm khóa học…"
            aria-label="Tìm khóa học"
            className="h-11 rounded-xl border-indigo-100 pl-10"
          />
        </div>
        <select
          value={subject}
          onChange={(event) => setSubject(event.target.value)}
          aria-label="Lọc theo lĩnh vực"
          className="h-11 w-full rounded-xl border border-indigo-100 bg-white px-3 text-sm text-slate-700 focus-visible:outline-2 focus-visible:outline-indigo-600"
        >
          <option value="">Tất cả lĩnh vực</option>
          {subjects.map((name) => <option key={name} value={name}>{name}</option>)}
        </select>
      </div>

      {errors.map((message) => (
        <p key={message} role="alert" className="mb-4 rounded-xl border border-rose-200 bg-rose-50 p-4 text-sm text-rose-800">
          {message}
        </p>
      ))}
      {loading ? (
        <div role="status" className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
          <span className="sr-only">Đang tải khóa học…</span>
          {[1, 2, 3].map((n) => <div key={n} className="h-64 animate-pulse rounded-2xl bg-white" />)}
        </div>
      ) : visible.length > 0 ? (
        <ul aria-label="Danh sách khóa học" className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
          {visible.map((item) => (
            <li key={item.id}>
              <StudentCourseCard
                item={item}
                onEnroll={canEnroll(item) ? () => openEnroll(item) : undefined}
                onWithdraw={(row) => {
                  withdraw.reset()
                  setWithdrawing(row)
                }}
              />
            </li>
          ))}
        </ul>
      ) : (courses.length > 0 || errors.length === 0) && (
        <div role="status" className="rounded-2xl border border-dashed border-indigo-200 bg-white px-5 py-12 text-center">
          <BookOpen aria-hidden="true" size={24} className="mx-auto mb-3 text-indigo-500" />
          <p className="text-sm text-slate-700">
            {courses.length > 0 ? 'Không tìm thấy khóa học phù hợp.' : 'Chưa có khóa học nào.'}
          </p>
          {courses.length > 0 && (
            <Button variant="ghost" className="mt-2" onClick={() => { setSearch(''); setSubject('') }}>
              Xóa bộ lọc
            </Button>
          )}
        </div>
      )}

      <Modal
        title={isWaitlisted ? 'Đã vào danh sách chờ' : `Nhập mã khóa học: ${enrolling?.title ?? ''}`}
        open={enrolling !== null}
        onClose={() => { if (!enroll.isPending) setEnrolling(null) }}
      >
        {isWaitlisted ? (
          <>
            <p className="mb-4 text-sm leading-6 text-slate-600">
              Khóa học <strong>{enrolling?.title}</strong> đã đủ chỗ. Bạn sẽ được tự động chuyển sang trạng thái đang học khi có chỗ trống.
            </p>
            <div className="flex justify-end"><Button onClick={() => setEnrolling(null)}>Đã hiểu</Button></div>
          </>
        ) : (
          <form onSubmit={(event) => {
            event.preventDefault()
            if (!enroll.isPending && enrolling && code.trim()) {
              enroll.mutate({ courseId: enrolling.id, inviteCode: code.trim() })
            }
          }}>
            <label htmlFor="student-course-invite" className="mb-1.5 block text-sm font-medium text-slate-700">Mã mời</label>
            <Input
              id="student-course-invite"
              required
              value={code}
              onChange={(event) => setCode(event.target.value.toUpperCase())}
              placeholder="VD: KB7GJ4FE"
              className="mb-4 font-mono"
            />
            {enroll.isError && <p role="alert" className="mb-4 text-sm text-rose-700">{getApiErrorMessage(enroll.error)}</p>}
            <div className="flex justify-end gap-2">
              <Button type="button" variant="secondary" disabled={enroll.isPending} onClick={() => setEnrolling(null)}>Hủy</Button>
              <Button type="submit" disabled={enroll.isPending || !code.trim()}>
                {enroll.isPending ? 'Đang ghi danh…' : 'Ghi danh'}
              </Button>
            </div>
          </form>
        )}
      </Modal>

      <Modal
        title={leavingWaitlist ? 'Rời danh sách chờ' : 'Rút khỏi khóa học'}
        open={withdrawing !== null}
        onClose={() => { if (!withdraw.isPending) setWithdrawing(null) }}
      >
        <p className="mb-4 text-sm leading-6 text-slate-600">
          {leavingWaitlist ? 'Bạn sẽ mất vị trí trong danh sách chờ của khóa ' : 'Bạn sẽ mất quyền truy cập nội dung khóa '}
          <strong>{withdrawing?.courseTitle}</strong>. Bạn cần mã mời hợp lệ để ghi danh lại.
        </p>
        {withdraw.isError && <p role="alert" className="mb-4 text-sm text-rose-700">{getApiErrorMessage(withdraw.error)}</p>}
        <div className="flex justify-end gap-2">
          <Button variant="secondary" disabled={withdraw.isPending} onClick={() => setWithdrawing(null)}>Hủy</Button>
          <Button variant="danger" disabled={withdraw.isPending} onClick={() => withdrawing && withdraw.mutate(withdrawing.enrollmentId)}>
            {withdraw.isPending ? 'Đang xử lý…' : 'Xác nhận'}
          </Button>
        </div>
      </Modal>
    </div>
  )
}
