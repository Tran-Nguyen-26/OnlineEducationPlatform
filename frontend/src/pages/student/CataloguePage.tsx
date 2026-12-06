import { useEffect, useRef, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { GraduationCap, KeyRound, Search } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import type { MyEnrollmentResponse, StudentCourseResponse } from '../../types/api'
import { Button } from '../../components/ui/Button'
import { PhaseBadge } from '../../components/PhaseBadge'
import { TiltCard } from '../../components/ui/TiltCard'
import { coverFor } from '../../lib/cover'
import { Input } from '../../components/ui/Input'
import { Modal } from '../../components/ui/Modal'

export function CataloguePage() {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const [searchParams] = useSearchParams()
  const coursesQuery = useQuery({
    queryKey: ['student', 'courses'],
    queryFn: () => apiClient.get<StudentCourseResponse[]>('/api/courses').then((r) => r.data),
  })

  const [enrolling, setEnrolling] = useState<StudentCourseResponse | null>(null)
  const [code, setCode] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [waitlisted, setWaitlisted] = useState(false)
  const [search, setSearch] = useState('')
  const [subject, setSubject] = useState('')
  const appliedDeepLinkRef = useRef<string | null>(null)

  const deepCourseId = searchParams.get('courseId')
  const deepCode = searchParams.get('code')

  useEffect(() => {
    if (!deepCourseId || !coursesQuery.data) return
    const key = `${deepCourseId}:${deepCode ?? ''}`
    if (appliedDeepLinkRef.current === key) return
    const match = coursesQuery.data.find((c) => c.id === deepCourseId)
    if (!match) return
    appliedDeepLinkRef.current = key
    if (!match.enrolled && !match.waitlisted && !match.completed) {
      setEnrolling(match)
      setCode((deepCode ?? '').toUpperCase())
      setError(null)
      setWaitlisted(false)
    }
  }, [deepCourseId, deepCode, coursesQuery.data])

  const visibleCourses = (coursesQuery.data ?? []).filter((course) =>
    (!subject || course.subjectName === subject) && course.title.toLowerCase().includes(search.trim().toLowerCase()),
  )

  const enrollMutation = useMutation({
    mutationFn: () => apiClient.post<MyEnrollmentResponse>('/api/enrollments', { courseId: enrolling?.id, inviteCode: code }),
    onSuccess: (res) => {
      queryClient.invalidateQueries({ queryKey: ['student', 'courses'] })
      queryClient.invalidateQueries({ queryKey: ['student', 'enrollments'] })
      if (res.data.status === 'WAITLISTED') {
        setWaitlisted(true)
      } else {
        setEnrolling(null)
      }
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  function openEnroll(course: StudentCourseResponse) {
    setEnrolling(course)
    setCode('')
    setError(null)
    setWaitlisted(false)
  }

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    enrollMutation.mutate()
  }

  return (
    <div className="mx-auto max-w-[1320px]">
      <p className="mb-1 text-xs font-bold tracking-[0.12em] text-indigo-700 uppercase">Danh mục học tập</p>
      <h1 className="text-3xl font-extrabold tracking-tight text-slate-950">Khám phá khóa học</h1>
      <p className="mb-6 mt-2 text-sm text-slate-600">
        Mọi khóa học đều hiện giới thiệu công khai — nhập mã do trung tâm cung cấp để vào học.
      </p>

      <div className="mb-7 grid gap-2 rounded-2xl border border-indigo-100 bg-white p-2 shadow-[0_4px_18px_rgb(73_56_161/0.05)] sm:grid-cols-[1fr_auto] sm:items-center">
        <label className="flex min-w-0 items-center gap-3 rounded-xl px-3 focus-within:ring-2 focus-within:ring-indigo-500">
          <Search size={18} className="shrink-0 text-indigo-600" />
          <input
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Tìm theo tên khóa học..."
            aria-label="Tìm khóa học"
            className="h-11 min-w-0 flex-1 bg-transparent text-[15px] text-slate-900 outline-none placeholder:text-slate-400"
          />
        </label>
        <select value={subject} onChange={(e) => setSubject(e.target.value)} aria-label="Lọc theo lĩnh vực" className="h-11 w-full rounded-xl bg-[#f4f3ff] px-3 text-sm text-slate-700 outline-none focus-visible:ring-2 focus-visible:ring-indigo-500 sm:w-auto">
          <option value="">Tất cả lĩnh vực</option>
          {[...new Set((coursesQuery.data ?? []).map((c) => c.subjectName))].map((n) => (
            <option key={n} value={n}>{n}</option>
          ))}
        </select>
      </div>

      {coursesQuery.isLoading && <div className="grid gap-5 md:grid-cols-2 xl:grid-cols-3">{[1, 2, 3].map((n) => <div key={n} className="h-72 animate-pulse rounded-2xl bg-white" />)}</div>}
      {coursesQuery.isError && <div className="rounded-2xl border border-rose-200 bg-rose-50 p-5 text-sm text-rose-800">{getApiErrorMessage(coursesQuery.error)}</div>}

      <div className="grid grid-cols-1 gap-5 md:grid-cols-2 xl:grid-cols-3">
        {!coursesQuery.isLoading && !coursesQuery.isError && visibleCourses.map((course) => (
          <TiltCard key={course.id} max={6} className="h-full">
          <div className="surface flex h-full flex-col overflow-hidden">
            <div className={`relative h-36 overflow-hidden bg-gradient-to-br ${coverFor(course.subjectName)}`}>
              <div className="absolute inset-0 opacity-40 [background:radial-gradient(circle_at_80%_20%,white,transparent_45%)]" />
              <div className="absolute -right-6 -bottom-16 h-48 w-48 rounded-full border border-white/25" />
              <div className="absolute -right-1 -bottom-11 h-36 w-36 rounded-full border border-white/20" />
              <span className="absolute top-4 left-4 rounded-full bg-white/95 px-2.5 py-1 text-[11px] font-bold tracking-wide text-slate-800 uppercase">{course.subjectName}</span>
              <GraduationCap className="absolute top-1/2 right-7 -translate-y-1/2 text-white/75" size={40} strokeWidth={1.5} />
              <span className="absolute right-4 bottom-4 rounded-md bg-slate-950/15 px-2 py-1 text-[10px] font-semibold tracking-wide text-white">{course.learningMode === 'SEQUENTIAL' ? 'LỘ TRÌNH TUẦN TỰ' : 'TỰ DO HỌC'}</span>
            </div>
            <div className="flex flex-1 flex-col p-5">
            <h2 className="min-h-14 text-lg font-bold leading-snug text-slate-950"><Link to={`/student/explore/${course.id}`} className="hover:text-indigo-700">{course.title}</Link></h2>
            <div className="mt-1 flex flex-wrap items-center gap-2 text-xs text-slate-500">
              <PhaseBadge phase={course.phase} />
              {course.archivedStatic && (
                <span className="inline-flex rounded-full bg-amber-100 px-2 py-0.5 text-xs font-medium text-amber-800">
                  Lưu trữ tĩnh (ARCHIVED_STATIC)
                </span>
              )}
              {course.instructors.length > 0 && <span>GV: {course.instructors.join(', ')}</span>}
            </div>
            {course.description && <p className="mt-2 flex-1 text-sm text-slate-500">{course.description}</p>}
            <div className="mt-3 flex flex-wrap gap-2 text-xs text-slate-600">
              <span className="rounded-lg bg-[#f4f3ff] px-2.5 py-1.5">{course.feeAmount ? `${course.feeAmount.toLocaleString('vi-VN')} đ` : 'Miễn phí'}</span>
              {course.capacity && <span className="rounded-lg bg-[#f4f3ff] px-2.5 py-1.5">Tối đa {course.capacity} học viên</span>}
            </div>
            {course.prerequisites.length > 0 && (
              <div className="mt-2 text-xs text-slate-500">
                Yêu cầu hoàn thành trước:{' '}
                {course.prerequisites.map((p, i) => (
                  <span key={p.courseId} className={p.met ? 'font-medium text-emerald-800' : 'font-medium text-amber-800'}>
                    {i > 0 && ', '}{p.title} {p.met ? '✓' : '(chưa đạt)'}
                  </span>
                ))}
              </div>
            )}
            <div className="mt-4 border-t border-indigo-50 pt-4">
              {course.completed ? (
                <div className="flex gap-2">
                  <Button className="flex-1" onClick={() => navigate(`/student/courses/${course.id}`)}>Xem lại khóa học</Button>
                  <Button variant="secondary" className="flex-1" onClick={() => navigate('/student/certificates')}>Chứng chỉ</Button>
                </div>
              ) : course.waitlisted ? (
                <p className="rounded-md bg-blue-50 p-2 text-center text-sm text-blue-700">Đang trong danh sách chờ</p>
              ) : course.enrolled ? (
                <Button className="w-full" onClick={() => navigate(`/student/courses/${course.id}`)}>
                  Vào học
                </Button>
              ) : (
                <Button variant="secondary" className="w-full" onClick={() => openEnroll(course)}>
                  <KeyRound size={16} /> Nhập mã để học
                </Button>
              )}
            </div>
            </div>
          </div>
          </TiltCard>
        ))}
        {!coursesQuery.isLoading && !coursesQuery.isError && visibleCourses.length === 0 && <p className="rounded-2xl border border-dashed border-indigo-200 bg-white p-8 text-center text-sm text-slate-600 md:col-span-2 lg:col-span-3">{coursesQuery.data?.length ? 'Không tìm thấy khóa học phù hợp với bộ lọc.' : 'Chưa có khóa học nào được công khai.'}</p>}
      </div>

      <Modal title={`Nhập mã khóa học: ${enrolling?.title ?? ''}`} open={enrolling !== null} onClose={() => setEnrolling(null)}>
        {waitlisted ? (
          <div>
            <p className="mb-4 text-sm text-slate-600">
              Khóa học hiện đã đầy chỗ. Bạn đã được thêm vào <strong>danh sách chờ</strong> — hệ thống sẽ tự động chuyển
              bạn sang trạng thái học khi có chỗ trống. Xem trạng thái tại "Tiến độ của tôi".
            </p>
            <div className="flex justify-end">
              <Button type="button" onClick={() => setEnrolling(null)}>
                Đã hiểu
              </Button>
            </div>
          </div>
        ) : (
          <form onSubmit={handleSubmit}>
            <label className="mb-1 block text-sm font-medium text-slate-700">Mã kích hoạt</label>
            <Input
              required
              value={code}
              onChange={(e) => setCode(e.target.value.toUpperCase())}
              placeholder="VD: KB7GJ4FE"
              className="mb-4 font-mono"
            />
            {error && <p className="mb-4 text-sm text-red-600">{error}</p>}
            <div className="flex justify-end gap-2">
              <Button type="button" variant="secondary" onClick={() => setEnrolling(null)}>
                Hủy
              </Button>
              <Button type="submit" disabled={enrollMutation.isPending}>
                {enrollMutation.isPending ? 'Đang xác nhận...' : 'Vào học'}
              </Button>
            </div>
          </form>
        )}
      </Modal>
    </div>
  )
}
