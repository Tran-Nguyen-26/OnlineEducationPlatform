import { ArrowRight, BookOpen, KeyRound } from 'lucide-react'
import { Link } from 'react-router-dom'
import { Badge } from '../../components/Badge'
import { PhaseBadge } from '../../components/PhaseBadge'
import { Button } from '../../components/ui/Button'
import type { MyProgressResponse, StudentCourseResponse } from '../../types/api'

export type CourseListItem = {
  id: string
  title: string
  subject: string
  status?: string
  progress?: MyProgressResponse
  course?: StudentCourseResponse
}

const currency = new Intl.NumberFormat('vi-VN')

export function CourseProgress({ label, value }: { label: string; value: number }) {
  return (
    <div>
      <div className="mb-1.5 flex justify-between gap-2 text-xs text-slate-600">
        <span>{label}</span>
        <strong className="shrink-0 text-indigo-800">{value.toLocaleString('vi-VN')}%</strong>
      </div>
      <progress
        aria-label={label}
        max={100}
        value={value}
        className="block h-2 w-full appearance-none overflow-hidden rounded-full bg-indigo-100 [&::-moz-progress-bar]:bg-indigo-600 [&::-webkit-progress-bar]:bg-indigo-100 [&::-webkit-progress-value]:rounded-full [&::-webkit-progress-value]:bg-indigo-600"
      />
    </div>
  )
}

export function StudentCourseCard({ item, onEnroll, onWithdraw }: {
  item: CourseListItem
  onEnroll?: () => void
  onWithdraw: (progress: MyProgressResponse) => void
}) {
  const { id, title, subject, status, course, progress } = item
  const isActive = status === 'ACTIVE'
  const isCompleted = status === 'COMPLETED'
  const isWaitlisted = status === 'WAITLISTED'
  const isArchived = status === 'ARCHIVED_STATIC'
  const canOpen = isActive || isCompleted || isArchived
  const overview = `/student/explore/${id}`

  return (
    <article className="flex h-full min-w-0 flex-col rounded-2xl border border-indigo-100 bg-white p-4 shadow-sm sm:p-5">
      <div className="mb-3 flex flex-wrap items-center gap-2">
        <span className="inline-flex items-center gap-1.5 rounded-full bg-indigo-50 px-2.5 py-1 text-xs font-semibold text-indigo-800">
          <BookOpen aria-hidden="true" size={13} className="shrink-0" /> {subject}
        </span>
        {isActive ? (
          <span className="rounded-full bg-emerald-50 px-2.5 py-1 text-xs font-semibold text-emerald-800">Đang học</span>
        ) : isCompleted ? (
          <span className="rounded-full bg-emerald-50 px-2.5 py-1 text-xs font-semibold text-emerald-800">Đã hoàn thành</span>
        ) : status && status !== 'ARCHIVED_STATIC' && (
          <Badge status={status} />
        )}
        {isArchived && <Badge status="ARCHIVED_STATIC" />}
        {!status && course && <PhaseBadge phase={course.phase} />}
      </div>

      <h2 className="mb-3 text-lg leading-snug font-bold break-words text-slate-950">
        {course ? (
          <Link to={overview} className="rounded-sm hover:text-indigo-700 focus-visible:outline-2 focus-visible:outline-indigo-600">
            {title}
          </Link>
        ) : title}
      </h2>

      {progress && !isWaitlisted && (
        <div className="mb-3 rounded-xl bg-indigo-50/70 p-3">
          <CourseProgress value={progress.percent} label={`${progress.completedLessons}/${progress.totalLessons} bài đã hoàn thành`} />
        </div>
      )}
      {progress && progress.paymentStatus !== 'NOT_APPLICABLE' && (
        <div className="mb-3 flex flex-wrap items-center gap-2 text-xs text-slate-600">
          {progress.feeAmount != null && (
            <span>Học phí {currency.format(progress.feeAmount)} đ · Đã đóng {currency.format(progress.totalPaid ?? 0)} đ</span>
          )}
          <Badge status={progress.paymentStatus} />
        </div>
      )}
      {isWaitlisted && (
        <p className="mb-3 text-sm leading-6 text-slate-600">Bạn sẽ được tự động vào học khi có chỗ trống.</p>
      )}
      {course && !canOpen && !isWaitlisted && (
        <div className="mb-3 space-y-2 text-sm text-slate-600">
          {course.instructors.length > 0 && <p className="font-medium">{course.instructors.join(', ')}</p>}
          {course.description && <p className="line-clamp-2 leading-6">{course.description}</p>}
          <div className="flex flex-wrap gap-x-3 gap-y-1 text-xs">
            <strong className="text-slate-800">{course.feeAmount ? `${currency.format(course.feeAmount)} đ` : 'Miễn phí'}</strong>
            {course.capacity != null && <span>Tối đa {course.capacity} học viên</span>}
            <span>{course.learningMode === 'SEQUENTIAL' ? 'Học theo thứ tự' : 'Tự chọn bài học'}</span>
          </div>
          {course.prerequisites.length > 0 && (
            <p className="text-xs leading-5">
              Yêu cầu hoàn thành trước:{' '}
              {course.prerequisites.map((prerequisite) => `${prerequisite.title}${prerequisite.met ? ' (đã đạt)' : ' (chưa đạt)'}`).join(', ')}
            </p>
          )}
        </div>
      )}

      <div className="mt-auto flex flex-wrap items-center gap-2 border-t border-indigo-50 pt-3 empty:hidden">
        {canOpen && (
          <Link
            to={`/student/courses/${id}`}
            className="inline-flex min-h-11 items-center gap-2 rounded-lg bg-indigo-700 px-4 text-sm font-semibold text-white hover:bg-indigo-800 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-600"
          >
            {isCompleted || isArchived ? 'Xem lại khóa học' : 'Tiếp tục học'} <ArrowRight aria-hidden="true" size={16} />
          </Link>
        )}
        {isCompleted && (
          <Link
            to={progress ? `/student/certificates/${progress.enrollmentId}` : '/student/certificates'}
            className="inline-flex min-h-11 items-center rounded-lg px-2 text-sm font-semibold text-indigo-700 hover:bg-indigo-50 focus-visible:outline-2 focus-visible:outline-indigo-600"
          >
            Xem chứng chỉ
          </Link>
        )}
        {(progress?.status === 'ACTIVE' || progress?.status === 'WAITLISTED') && (
          <Button type="button" variant="ghost" className="ml-auto h-auto min-h-11 px-2 text-xs text-slate-500 hover:bg-rose-50 hover:text-rose-700" onClick={() => onWithdraw(progress)}>
            {isWaitlisted ? 'Rời danh sách chờ' : 'Rút khỏi khóa học'}
          </Button>
        )}
        {onEnroll && (
          <Button type="button" variant="secondary" className="min-h-11 text-indigo-800" onClick={onEnroll}>
            <KeyRound aria-hidden="true" size={16} /> Nhập mã để học
          </Button>
        )}
        {!canOpen && !isWaitlisted && !onEnroll && course?.phase === 'ENDED' && (
          <p className="py-1 text-xs font-medium text-slate-600">Khóa học đã kết thúc.</p>
        )}
      </div>
    </article>
  )
}
