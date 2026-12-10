import { Pager, usePaged } from '../../components/Pager'
import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate } from 'react-router-dom'
import { Plus } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import type { CourseResponse, LearningMode, SubjectResponse } from '../../types/api'
import reportIcon from '../../assets/icons/report.png'
import viewIcon from '../../assets/icons/view.png'
import { Button } from '../../components/ui/Button'
import { Input } from '../../components/ui/Input'
import { Modal } from '../../components/ui/Modal'
import { Tooltip } from '../../components/ui/Tooltip'
import { Badge } from '../../components/Badge'
import { PhaseBadge } from '../../components/PhaseBadge'
import { AiTutorQuotaPanel } from './AiTutorQuotaPanel'

export function CoursesPage() {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const { data: courses, isLoading } = useQuery({
    queryKey: ['courses'],
    queryFn: () => apiClient.get<CourseResponse[]>('/api/admin/courses').then((r) => r.data),
  })
  const { data: subjects } = useQuery({
    queryKey: ['subjects'],
    queryFn: () => apiClient.get<SubjectResponse[]>('/api/admin/subjects').then((r) => r.data),
  })

  const [open, setOpen] = useState(false)
  const [search, setSearch] = useState('')
  const [statusFilter, setStatusFilter] = useState('')
  const filtered = (courses ?? []).filter((c) => (!statusFilter || c.lifecycleStatus === statusFilter) && c.title.toLowerCase().includes(search.trim().toLowerCase()))
  const pgd = usePaged(filtered, 15)
  const [subjectId, setSubjectId] = useState('')
  const [title, setTitle] = useState('')
  const [description, setDescription] = useState('')
  const [capacity, setCapacity] = useState('')
  const [feeAmount, setFeeAmount] = useState('')
  const [learningMode, setLearningMode] = useState<LearningMode>('SEQUENTIAL')
  const [accessPeriodDays, setAccessPeriodDays] = useState('')
  const [startAt, setStartAt] = useState('')
  const [endAt, setEndAt] = useState('')
  const [quizWeight, setQuizWeight] = useState('50')
  const [passing, setPassing] = useState('')
  const [error, setError] = useState<string | null>(null)

  function openCreate() {
    setSubjectId(subjects?.[0]?.id ?? '')
    setTitle('')
    setDescription('')
    setCapacity('')
    setFeeAmount('')
    setLearningMode('SEQUENTIAL')
    setAccessPeriodDays('')
    setStartAt('')
    setEndAt('')
    setQuizWeight('50')
    setPassing('')
    setError(null)
    setOpen(true)
  }

  const createMutation = useMutation({
    mutationFn: () =>
      apiClient.post<CourseResponse>('/api/admin/courses', {
        subjectId,
        title,
        description: description || null,
        capacity: capacity ? Number(capacity) : null,
        feeAmount: feeAmount ? Number(feeAmount) : null,
        learningMode,
        accessPeriodDays: accessPeriodDays ? Number(accessPeriodDays) : null,
        startAt: startAt ? new Date(startAt).toISOString() : null,
        endAt: endAt ? new Date(endAt).toISOString() : null,
        quizWeightPercent: Number(quizWeight),
        passingPercent: passing ? Number(passing) : null,
      }),
    onSuccess: (res) => {
      const created = res.data
      queryClient.setQueryData(['courses', created.id], created)
      queryClient.invalidateQueries({ queryKey: ['courses'] })
      setOpen(false)
      navigate(`/admin/courses/${created.id}?tab=content`)
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    createMutation.mutate()
  }

  return (
    <div>
      <div className="mb-6 flex items-center justify-between">
        <h1 className="text-2xl font-extrabold tracking-tight text-slate-900">Khóa học</h1>
        <Button onClick={openCreate} disabled={!subjects?.length}>
          <Plus size={16} /> Tạo khóa học
        </Button>
      </div>

      <AiTutorQuotaPanel />

      {!subjects?.length && (
        <p className="mb-4 text-sm text-amber-600">Hãy tạo ít nhất một lĩnh vực trước khi tạo khóa học.</p>
      )}

      <div className="mb-4 flex flex-wrap gap-3">
        <input
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Tìm theo tên khóa học..."
          className="h-9 w-72 rounded-md border border-slate-300 px-3 text-sm"
        />
        <select value={statusFilter} onChange={(e) => setStatusFilter(e.target.value)} className="h-9 rounded-md border border-slate-300 px-3 text-sm">
          <option value="">Tất cả trạng thái</option>
          <option value="DRAFT">Lưu nháp</option>
          <option value="PUBLISHED">Công khai</option>
          <option value="ARCHIVED">Lưu trữ</option>
          <option value="DISABLED">Tạm ngưng</option>
        </select>
      </div>

      <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
        <table className="w-full text-left text-sm">
          <thead className="bg-slate-50 text-slate-500">
            <tr>
              <th className="px-4 py-3 font-medium">Tên khóa học</th>
              <th className="px-4 py-3 font-medium">Lĩnh vực</th>
              <th className="px-4 py-3 font-medium">Trạng thái</th>
              <th className="px-4 py-3 font-medium">Sĩ số</th>
              <th className="px-4 py-3 font-medium">Học phí</th>
              <th className="px-4 py-3 font-medium">Thời gian</th>
              <th className="px-4 py-3 text-center font-medium">Thao tác</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {isLoading && (
              <tr>
                <td className="px-4 py-6 text-slate-400" colSpan={7}>
                  Đang tải...
                </td>
              </tr>
            )}
            {pgd.slice.map((course) => (
              <tr key={course.id} className="hover:bg-slate-50">
                <td className="px-4 py-3">
                  <Link to={`/admin/courses/${course.id}`} className="font-medium text-slate-900 hover:underline">
                    {course.title}
                  </Link>
                </td>
                <td className="px-4 py-3 text-slate-500">{course.subjectName}</td>
                <td className="px-4 py-3">
                  <Badge status={course.lifecycleStatus} />
                </td>
                <td className="px-4 py-3 text-slate-500">{course.capacity ?? '—'}</td>
                <td className="px-4 py-3 text-slate-500">{course.feeAmount ? `${course.feeAmount.toLocaleString('vi-VN')} đ` : 'Miễn phí'}</td>
                <td className="px-4 py-3 text-xs"><PhaseBadge phase={course.phase} /></td>
                <td className="px-4 py-3">
                  <div className="flex items-center justify-center gap-2">
                    <Tooltip content="Soạn giáo trình">
                      <Link
                        to={`/admin/courses/${course.id}?tab=content`}
                        aria-label={`Soạn giáo trình khóa học ${course.title}`}
                        className="inline-flex h-10 w-10 items-center justify-center rounded-lg text-indigo-700 transition hover:bg-indigo-50 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500"
                      >
                        <img src={reportIcon} alt="" aria-hidden="true" className="h-6 w-6 object-contain" />
                      </Link>
                    </Tooltip>
                    <Tooltip content="Chi tiết khóa học">
                      <Link
                        to={`/admin/courses/${course.id}`}
                        aria-label={`Chi tiết khóa học ${course.title}`}
                        className="inline-flex h-10 w-10 items-center justify-center rounded-lg text-slate-600 transition hover:bg-indigo-50 hover:text-indigo-700 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500"
                      >
                        <img src={viewIcon} alt="" aria-hidden="true" className="h-6 w-6 object-contain" />
                      </Link>
                    </Tooltip>
                  </div>
                </td>
              </tr>
            ))}
            {courses?.length === 0 && (
              <tr>
                <td className="px-4 py-6 text-slate-400" colSpan={7}>
                  Chưa có khóa học nào.
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>

      <Modal title="Tạo khóa học" open={open} onClose={() => setOpen(false)} size="wide">
        <form onSubmit={handleSubmit} className="space-y-4">
          <section className="rounded-2xl border border-slate-200 bg-slate-50/60 p-4 sm:p-5">
            <h3 className="mb-5 border-l-3 border-indigo-500 pl-3 text-base font-semibold text-slate-900">Thông tin cơ bản</h3>
            <div className="grid gap-x-5 gap-y-4 sm:grid-cols-2">
              <div className="min-w-0">
                <label htmlFor="create-course-subject" className="mb-2 block text-sm font-medium text-slate-700">Lĩnh vực</label>
                <select
                  id="create-course-subject"
                  required
                  value={subjectId}
                  onChange={(e) => setSubjectId(e.target.value)}
                  className="h-11 w-full rounded-lg border border-slate-300 bg-white px-3 text-sm outline-none transition focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/15"
                >
                  {subjects?.map((s) => (
                    <option key={s.id} value={s.id}>{s.name}</option>
                  ))}
                </select>
              </div>
              <div className="min-w-0">
                <label htmlFor="create-course-title" className="mb-2 block text-sm font-medium text-slate-700">Tên khóa học</label>
                <Input id="create-course-title" required value={title} onChange={(e) => setTitle(e.target.value)} placeholder="Ví dụ: Lập trình Python cơ bản" className="h-11" />
              </div>
              <div className="min-w-0 sm:col-span-2">
                <label htmlFor="create-course-description" className="mb-2 block text-sm font-medium text-slate-700">Mô tả / giới thiệu</label>
                <textarea
                  id="create-course-description"
                  rows={3}
                  value={description}
                  onChange={(e) => setDescription(e.target.value)}
                  placeholder="Giới thiệu ngắn gọn mục tiêu và nội dung khóa học..."
                  className="min-h-28 w-full resize-y rounded-lg border border-slate-300 bg-white px-3 py-3 text-sm outline-none transition placeholder:text-slate-400 focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/15"
                />
              </div>
            </div>
          </section>

          <section className="rounded-2xl border border-slate-200 bg-slate-50/60 p-4 sm:p-5">
            <h3 className="mb-5 border-l-3 border-indigo-500 pl-3 text-base font-semibold text-slate-900">Quy mô, lộ trình và thời gian</h3>
            <div className="grid gap-x-5 gap-y-4 sm:grid-cols-2">
              <div className="min-w-0">
                <label htmlFor="create-course-learning-mode" className="mb-2 block text-sm font-medium text-slate-700">Chế độ học</label>
                <select
                  id="create-course-learning-mode"
                  value={learningMode}
                  onChange={(e) => setLearningMode(e.target.value as LearningMode)}
                  className="h-11 w-full rounded-lg border border-slate-300 bg-white px-3 text-sm outline-none transition focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/15"
                >
                  <option value="SEQUENTIAL">Tuần tự (SEQUENTIAL)</option>
                  <option value="FREE_NAVIGATION">Tự do (FREE_NAVIGATION)</option>
                </select>
              </div>
              <div className="min-w-0">
                <label htmlFor="create-course-access-days" className="mb-2 block text-sm font-medium text-slate-700">Thời hạn truy cập (ngày) <span className="text-xs font-normal text-slate-500">(tùy chọn)</span></label>
                <Input id="create-course-access-days" type="number" min={1} value={accessPeriodDays} onChange={(e) => setAccessPeriodDays(e.target.value)} placeholder="VD: 180" className="h-11" />
              </div>
              <div className="min-w-0">
                <label htmlFor="create-course-capacity" className="mb-2 block text-sm font-medium text-slate-700">Sĩ số tối đa <span className="text-xs font-normal text-slate-500">(tùy chọn)</span></label>
                <Input id="create-course-capacity" type="number" min={1} value={capacity} onChange={(e) => setCapacity(e.target.value)} placeholder="Không giới hạn" className="h-11" />
              </div>
              <div className="min-w-0">
                <label htmlFor="create-course-fee" className="mb-2 block text-sm font-medium text-slate-700">Học phí (VNĐ) <span className="text-xs font-normal text-slate-500">(tùy chọn)</span></label>
                <Input id="create-course-fee" type="number" min={0} step={1000} value={feeAmount} onChange={(e) => setFeeAmount(e.target.value)} placeholder="0 = Miễn phí" className="h-11" />
              </div>
              <div className="min-w-0">
                <label htmlFor="create-course-start" className="mb-2 block text-sm font-medium text-slate-700">Khai giảng <span className="text-xs font-normal text-slate-500">(tùy chọn)</span></label>
                <Input id="create-course-start" type="datetime-local" value={startAt} onChange={(e) => setStartAt(e.target.value)} className="h-11 min-w-0" />
              </div>
              <div className="min-w-0">
                <label htmlFor="create-course-end" className="mb-2 block text-sm font-medium text-slate-700">Kết thúc <span className="text-xs font-normal text-slate-500">(tùy chọn)</span></label>
                <Input id="create-course-end" type="datetime-local" value={endAt} onChange={(e) => setEndAt(e.target.value)} className="h-11 min-w-0" />
              </div>
            </div>
          </section>

          <section className="rounded-2xl border border-slate-200 bg-slate-50/60 p-4 sm:p-5">
            <h3 className="mb-5 border-l-3 border-indigo-500 pl-3 text-base font-semibold text-slate-900">Đánh giá kết quả</h3>
            <div className="grid gap-x-5 gap-y-4 sm:grid-cols-2">
              <div className="min-w-0">
                <label htmlFor="create-course-quiz-weight" className="mb-2 block text-sm font-medium text-slate-700">Trọng số quiz (%)</label>
                <Input id="create-course-quiz-weight" type="number" min={0} max={100} value={quizWeight} onChange={(e) => setQuizWeight(e.target.value)} className="h-11" />
                <p className="mt-2 text-xs leading-5 text-slate-500">Phần còn lại dành cho bài tập.</p>
              </div>
              <div className="min-w-0">
                <label htmlFor="create-course-passing" className="mb-2 block text-sm font-medium text-slate-700">Điểm đạt tối thiểu (%)</label>
                <Input id="create-course-passing" type="number" min={0} max={100} value={passing} onChange={(e) => setPassing(e.target.value)} placeholder="Để trống nếu không áp dụng" className="h-11" />
              </div>
            </div>
          </section>

          {error && <p role="alert" className="rounded-lg bg-red-50 px-3 py-2 text-sm text-red-700">{error}</p>}

          <div className="flex flex-col-reverse gap-2 pt-2 sm:flex-row sm:justify-end">
            <Button type="button" variant="secondary" onClick={() => setOpen(false)} className="w-full sm:w-auto">Hủy</Button>
            <Button type="submit" disabled={createMutation.isPending} className="w-full sm:w-auto">
              {createMutation.isPending ? 'Đang tạo...' : 'Tạo khóa học'}
            </Button>
          </div>
        </form>
      </Modal>
      <Pager page={pgd.page} pages={pgd.pages} total={pgd.total} setPage={pgd.setPage} label="khóa học" />
    </div>
  )
}
