import {
  ArrowDownRight,
  BarChart3,
  BookOpenCheck,
  Download,
  GraduationCap,
  UsersRound,
  UserRoundCheck,
  type LucideIcon,
} from 'lucide-react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { Button } from '../../components/ui/Button'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import { downloadCsv } from '../../lib/csv'
import type { ReportOverview } from '../../types/api'

const formatNumber = new Intl.NumberFormat('vi-VN')
const formatPercent = (value: number | null) =>
  value === null ? '—' : `${new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 1 }).format(value)}%`
const tableHeading = 'whitespace-nowrap px-4 py-3.5 text-left text-[11px] font-semibold uppercase tracking-[0.08em] text-slate-500'

type StatTone = 'indigo' | 'sky' | 'emerald' | 'rose'

const statTone: Record<StatTone, { icon: string; value: string }> = {
  indigo: { icon: 'bg-indigo-50 text-indigo-600', value: 'text-slate-950' },
  sky: { icon: 'bg-sky-50 text-sky-600', value: 'text-slate-950' },
  emerald: { icon: 'bg-emerald-50 text-emerald-600', value: 'text-emerald-700' },
  rose: { icon: 'bg-rose-50 text-rose-600', value: 'text-rose-700' },
}

function MetricCard({
  label,
  value,
  detail,
  icon: Icon,
  tone,
}: {
  label: string
  value: string
  detail: string
  icon: LucideIcon
  tone: StatTone
}) {
  const colors = statTone[tone]

  return (
    <article className="group relative overflow-hidden rounded-2xl border border-slate-200/80 bg-white p-5 shadow-soft transition duration-200 hover:-translate-y-0.5 hover:border-indigo-200 hover:shadow-card">
      <div aria-hidden="true" className="absolute -right-5 -top-7 h-24 w-24 rounded-full bg-slate-50/80 transition group-hover:scale-125" />
      <div className="relative flex items-start justify-between gap-3">
        <div>
          <p className="text-sm font-medium text-slate-500">{label}</p>
          <p className={`mt-3 text-3xl font-bold tracking-tight ${colors.value}`}>{value}</p>
        </div>
        <span className={`flex h-11 w-11 shrink-0 items-center justify-center rounded-2xl ${colors.icon}`}>
          <Icon size={20} strokeWidth={1.9} aria-hidden="true" />
        </span>
      </div>
      <p className="relative mt-3 text-xs leading-5 text-slate-400">{detail}</p>
    </article>
  )
}

function SectionHeading({
  title,
  description,
  count,
  icon: Icon,
}: {
  title: string
  description: string
  count?: number
  icon: LucideIcon
}) {
  return (
    <div className="mb-5 flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
      <div className="flex items-start gap-3">
        <span className="mt-0.5 flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-indigo-50 text-indigo-600">
          <Icon size={19} aria-hidden="true" />
        </span>
        <div>
          <h2 className="text-base font-semibold text-slate-900">{title}</h2>
          <p className="mt-1 text-sm leading-5 text-slate-500">{description}</p>
        </div>
      </div>
      {count !== undefined && (
        <span className="w-fit rounded-full bg-slate-100 px-3 py-1 text-xs font-medium text-slate-600">
          {formatNumber.format(count)} mục
        </span>
      )}
    </div>
  )
}

function EmptyState({ children }: { children: string }) {
  return (
    <div className="flex flex-col items-center justify-center px-5 py-12 text-center">
      <span className="flex h-12 w-12 items-center justify-center rounded-2xl bg-slate-100 text-slate-400">
        <BarChart3 size={21} aria-hidden="true" />
      </span>
      <p className="mt-3 text-sm font-medium text-slate-700">{children}</p>
      <p className="mt-1 max-w-sm text-xs leading-5 text-slate-400">Số liệu sẽ xuất hiện tại đây khi có dữ liệu ghi danh.</p>
    </div>
  )
}

function RateCell({ value, kind }: { value: number | null; kind: 'completion' | 'dropout' }) {
  if (value === null) return <span className="text-sm text-slate-400">—</span>

  const width = Math.max(0, Math.min(100, value))
  const isHighDropout = kind === 'dropout' && value >= 30
  const barTone = kind === 'completion' ? 'bg-emerald-500' : isHighDropout ? 'bg-rose-500' : 'bg-slate-300'
  const valueTone = kind === 'completion'
    ? 'text-emerald-700'
    : isHighDropout
      ? 'rounded-full bg-rose-50 px-2 py-0.5 text-rose-700'
      : 'text-slate-600'

  return (
    <div className="flex min-w-28 items-center gap-2.5">
      <div
        role="progressbar"
        aria-label={kind === 'completion' ? 'Tỷ lệ hoàn thành' : 'Tỷ lệ bỏ học'}
        aria-valuemin={0}
        aria-valuemax={100}
        aria-valuenow={width}
        className="h-1.5 w-12 shrink-0 overflow-hidden rounded-full bg-slate-100 sm:w-16"
      >
        <div className={`h-full rounded-full ${barTone}`} style={{ width: `${width}%` }} />
      </div>
      <span className={`whitespace-nowrap text-xs font-semibold ${valueTone}`}>{formatPercent(value)}</span>
    </div>
  )
}

function LoadingState() {
  return (
    <div role="status" aria-label="Đang tải báo cáo" className="space-y-7">
      <span className="sr-only">Đang tải báo cáo thống kê...</span>
      <div className="h-36 animate-pulse rounded-3xl bg-indigo-50" />
      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4">
        {Array.from({ length: 4 }, (_, index) => <div key={index} className="h-36 animate-pulse rounded-2xl bg-white shadow-soft" />)}
      </div>
      <div className="h-80 animate-pulse rounded-2xl bg-white shadow-soft" />
    </div>
  )
}

function exportCourses(data: ReportOverview) {
  downloadCsv('bao-cao-khoa-hoc.csv', [
    ['Khóa học', 'Trạng thái', 'Đang học', 'Hoàn thành', 'Rút', 'Bị xóa', 'Danh sách chờ', 'Tỷ lệ hoàn thành (%)', 'Tỷ lệ bỏ học (%)'],
    ...data.courses.map((course) => [
      course.title,
      course.lifecycleStatus,
      course.active,
      course.completed,
      course.withdrawn,
      course.removed,
      course.waitlisted,
      course.completionRate ?? '',
      course.dropoutRate ?? '',
    ]),
  ])
}

function exportInstructors(data: ReportOverview) {
  downloadCsv('bao-cao-giao-vien.csv', [
    ['Giáo viên', 'Email', 'Số khóa', 'Đang học', 'Hoàn thành', 'Tỷ lệ hoàn thành (%)', 'Bài chờ chấm'],
    ...data.instructors.map((instructor) => [
      instructor.name,
      instructor.email,
      instructor.courses,
      instructor.activeStudents,
      instructor.completedStudents,
      instructor.completionRate ?? '',
      instructor.pendingGrading,
    ]),
  ])
}

export function ReportsPage() {
  const query = useQuery({
    queryKey: ['admin-report'],
    queryFn: () => apiClient.get<ReportOverview>('/api/admin/reports/overview').then((response) => response.data),
  })

  if (query.isLoading) return <LoadingState />
  if (query.isError) {
    return (
      <section role="alert" className="rounded-2xl border border-rose-200 bg-white p-6 shadow-soft sm:p-8">
        <div className="mx-auto max-w-lg text-center">
          <span className="mx-auto flex h-12 w-12 items-center justify-center rounded-2xl bg-rose-50 text-rose-600">
            <BarChart3 size={22} aria-hidden="true" />
          </span>
          <h1 className="mt-4 text-lg font-semibold text-slate-900">Chưa thể tải báo cáo</h1>
          <p className="mt-2 text-sm leading-6 text-slate-500">{getApiErrorMessage(query.error)}</p>
          <Button className="mt-5" size="sm" variant="secondary" onClick={() => query.refetch()}>
            Thử tải lại
          </Button>
        </div>
      </section>
    )
  }

  const data = query.data
  if (!data) return null

  const chartMax = Math.max(1, ...data.months.map((month) => Math.max(month.enrollments, month.completions)))
  const chartTicks = [1, 0.75, 0.5, 0.25, 0]
  const chartDescription = data.months
    .map((month) => `${month.month}: ${formatNumber.format(month.enrollments)} lượt ghi danh, ${formatNumber.format(month.completions)} lượt hoàn thành`)
    .join('; ')

  return (
    <div className="mx-auto max-w-[1440px] space-y-7 pb-8 sm:space-y-8">
      <header className="relative overflow-hidden rounded-3xl border border-indigo-100 bg-gradient-to-br from-white via-white to-indigo-50/80 px-5 py-6 shadow-soft sm:px-7 sm:py-7">
        <div aria-hidden="true" className="absolute -right-16 -top-24 h-64 w-64 rounded-full bg-indigo-100/50 blur-3xl" />
        <div className="relative flex flex-col gap-6 xl:flex-row xl:items-end xl:justify-between">
          <div className="max-w-2xl">
            <div className="flex items-center gap-2 text-xs font-semibold uppercase tracking-[0.12em] text-indigo-600">
              <BarChart3 size={15} aria-hidden="true" />
              <span>Tổng hợp toàn hệ thống</span>
            </div>
            <h1 className="mt-2 text-2xl font-bold tracking-tight text-slate-950 sm:text-3xl">Báo cáo &amp; thống kê</h1>
            <p className="mt-2 text-sm leading-6 text-slate-600 sm:text-base">
              Theo dõi tình hình học tập, mức độ hoàn thành và hoạt động của đội ngũ giảng dạy.
            </p>
          </div>
          <div className="flex flex-col gap-2 sm:flex-row sm:flex-wrap">
            <Button
              size="md"
              variant="secondary"
              className="h-10 rounded-xl px-3.5"
              onClick={() => exportCourses(data)}
              aria-label="Xuất báo cáo khóa học"
            >
              <Download size={16} aria-hidden="true" />
              Xuất báo cáo khóa học
            </Button>
            <Button
              size="md"
              variant="secondary"
              className="h-10 rounded-xl px-3.5"
              onClick={() => exportInstructors(data)}
              aria-label="Xuất báo cáo giáo viên"
            >
              <Download size={16} aria-hidden="true" />
              Xuất báo cáo giáo viên
            </Button>
          </div>
        </div>
      </header>

      <section aria-label="Các chỉ số tổng quan" className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <MetricCard
          label="Tổng lượt ghi danh"
          value={formatNumber.format(data.totalEnrollments)}
          detail="Không bao gồm danh sách chờ"
          icon={UsersRound}
          tone="indigo"
        />
        <MetricCard
          label="Đang học"
          value={formatNumber.format(data.activeEnrollments)}
          detail="Học viên đang theo học tại các khóa"
          icon={UserRoundCheck}
          tone="sky"
        />
        <MetricCard
          label="Tỷ lệ hoàn thành"
          value={formatPercent(data.overallCompletionRate)}
          detail={`${formatNumber.format(data.completedEnrollments)} lượt đã hoàn thành`}
          icon={GraduationCap}
          tone="emerald"
        />
        <MetricCard
          label="Tỷ lệ rút hoặc bị xóa"
          value={formatPercent(data.overallDropoutRate)}
          detail={`${formatNumber.format(data.dropouts)} lượt rút hoặc bị xóa`}
          icon={ArrowDownRight}
          tone="rose"
        />
      </section>

      <section className="rounded-2xl border border-slate-200/80 bg-white p-5 shadow-soft sm:p-6">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
          <div className="flex items-start gap-3">
            <span className="mt-0.5 flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-violet-50 text-violet-600">
              <BarChart3 size={19} aria-hidden="true" />
            </span>
            <div>
              <h2 className="text-base font-semibold text-slate-900">Xu hướng ghi danh</h2>
              <p className="mt-1 text-sm text-slate-500">Lượt ghi danh mới và lượt hoàn thành theo tháng</p>
            </div>
          </div>
          <span className="w-fit rounded-full bg-slate-50 px-3 py-1 text-xs font-medium text-slate-500 ring-1 ring-slate-200">
            6 tháng gần nhất
          </span>
        </div>

        {data.months.length === 0 ? (
          <EmptyState>Chưa có dữ liệu theo tháng</EmptyState>
        ) : (
          <>
            <div className="mt-6 overflow-x-auto pb-1">
              <div className="min-w-[560px]">
                <div className="flex gap-3">
                  <div aria-hidden="true" className="flex h-48 w-11 shrink-0 flex-col justify-between pb-0.5 text-right text-[11px] tabular-nums text-slate-400">
                    {chartTicks.map((tick) => (
                      <span key={tick}>{formatNumber.format(Math.round(chartMax * tick))}</span>
                    ))}
                  </div>
                  <div className="min-w-0 flex-1">
                    <div
                      role="img"
                      aria-label={`Biểu đồ xu hướng sáu tháng: ${chartDescription}`}
                      className="relative h-48 border-b border-l border-slate-200"
                    >
                      <div aria-hidden="true" className="pointer-events-none absolute inset-0 flex flex-col justify-between">
                        {chartTicks.map((tick) => (
                          <div key={tick} className="border-t border-dashed border-slate-100" />
                        ))}
                      </div>
                      <div aria-hidden="true" className="relative z-10 flex h-full items-end justify-between gap-2 px-2 sm:gap-3">
                        {data.months.map((month) => {
                          const hasEnrollments = month.enrollments > 0
                          const hasCompletions = month.completions > 0
                          const singleBar = hasEnrollments !== hasCompletions
                          const barWidth = singleBar ? 'w-10' : 'w-8'

                          return (
                            <div key={month.month} className="flex h-full min-w-0 flex-1 items-end justify-center gap-1.5">
                              {hasEnrollments && (
                                <div
                                  title={`${month.month} · Ghi danh mới: ${formatNumber.format(month.enrollments)}`}
                                  className={`${barWidth} max-w-10 rounded-t-md bg-indigo-500 transition-[height,background-color] duration-300 hover:bg-indigo-600`}
                                  style={{ height: `${(month.enrollments / chartMax) * 100}%` }}
                                />
                              )}
                              {hasCompletions && (
                                <div
                                  title={`${month.month} · Hoàn thành: ${formatNumber.format(month.completions)}`}
                                  className={`${barWidth} max-w-10 rounded-t-md bg-teal-500 transition-[height,background-color] duration-300 hover:bg-teal-600`}
                                  style={{ height: `${(month.completions / chartMax) * 100}%` }}
                                />
                              )}
                            </div>
                          )
                        })}
                      </div>
                    </div>
                    <div className="flex gap-2 px-2 pt-2 text-center">
                      {data.months.map((month) => (
                        <div key={month.month} className="min-w-0 flex-1">
                          <p className="truncate text-xs font-medium text-slate-600">{month.month}</p>
                          <p className="mt-1 whitespace-nowrap text-[10px] tabular-nums text-slate-400">
                            {formatNumber.format(month.enrollments)} / {formatNumber.format(month.completions)}
                          </p>
                        </div>
                      ))}
                    </div>
                  </div>
                </div>
              </div>
            </div>
            <div className="mt-5 flex flex-wrap items-center gap-x-5 gap-y-2 border-t border-slate-100 pt-4 text-xs text-slate-500">
              <span className="inline-flex items-center gap-2"><span className="h-2.5 w-2.5 rounded-sm bg-indigo-500" />Ghi danh mới</span>
              <span className="inline-flex items-center gap-2"><span className="h-2.5 w-2.5 rounded-sm bg-teal-500" />Hoàn thành</span>
              <span className="ml-auto text-[11px] text-slate-400">Số liệu dưới biểu đồ: ghi danh / hoàn thành</span>
            </div>
          </>
        )}
      </section>

      <section className="rounded-2xl border border-slate-200/80 bg-white p-5 shadow-soft sm:p-6">
        <SectionHeading
          title="Tình hình theo khóa học"
          description="Theo dõi học viên và tiến độ hoàn thành của từng khóa."
          count={data.courses.length}
          icon={BookOpenCheck}
        />
        {data.courses.length === 0 ? (
          <EmptyState>Chưa có khóa học để thống kê</EmptyState>
        ) : (
          <div role="region" aria-label="Bảng báo cáo theo khóa học" tabIndex={0} className="overflow-x-auto rounded-xl border border-slate-100 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500">
            <table className="w-full min-w-[900px] text-sm">
              <caption className="sr-only">Số liệu ghi danh và tỷ lệ hoàn thành theo khóa học</caption>
              <thead className="bg-slate-50/80">
                <tr>
                  <th scope="col" className={`${tableHeading} min-w-56`}>Khóa học</th>
                  <th scope="col" className={`${tableHeading} text-right`}>Đang học</th>
                  <th scope="col" className={`${tableHeading} text-right`}>Hoàn thành</th>
                  <th scope="col" className={`${tableHeading} text-right`}>Rút / xóa</th>
                  <th scope="col" className={`${tableHeading} text-right`}>Chờ</th>
                  <th scope="col" className={tableHeading}>Hoàn thành</th>
                  <th scope="col" className={tableHeading}>Bỏ học</th>
                  <th scope="col" className={tableHeading}>Chi tiết</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {data.courses.map((course) => (
                  <tr key={course.courseId} className="transition-colors hover:bg-indigo-50/40">
                    <th scope="row" className="max-w-sm px-4 py-4 text-left font-semibold text-slate-800">
                      <span className="line-clamp-2">{course.title}</span>
                    </th>
                    <td className="px-4 py-4 text-right tabular-nums text-slate-600">{formatNumber.format(course.active)}</td>
                    <td className="px-4 py-4 text-right tabular-nums text-slate-600">{formatNumber.format(course.completed)}</td>
                    <td className="px-4 py-4 text-right tabular-nums text-slate-600">{formatNumber.format(course.withdrawn + course.removed)}</td>
                    <td className="px-4 py-4 text-right tabular-nums text-slate-600">{formatNumber.format(course.waitlisted)}</td>
                    <td className="px-4 py-4"><RateCell value={course.completionRate} kind="completion" /></td>
                    <td className="px-4 py-4"><RateCell value={course.dropoutRate} kind="dropout" /></td>
                    <td className="px-4 py-4">
                      <Link
                        to={`/admin/courses/${course.courseId}?tab=analytics`}
                        className="inline-flex items-center gap-1 rounded-lg px-2 py-1.5 text-xs font-semibold text-indigo-600 transition hover:bg-indigo-50 hover:text-indigo-800 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500"
                      >
                        Phân tích
                        <span aria-hidden="true">→</span>
                      </Link>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        <p className="mt-3 text-xs leading-5 text-slate-400">
          Tỷ lệ tính trên lượt đang học, hoàn thành, rút và bị xóa. Tỷ lệ bỏ học từ 30% được đánh dấu để dễ nhận biết.
        </p>
      </section>

      <section className="rounded-2xl border border-slate-200/80 bg-white p-5 shadow-soft sm:p-6">
        <SectionHeading
          title="Hoạt động theo giáo viên"
          description="Tổng hợp số khóa, học viên và bài tập đang chờ chấm."
          count={data.instructors.length}
          icon={GraduationCap}
        />
        {data.instructors.length === 0 ? (
          <EmptyState>Chưa có giáo viên để thống kê</EmptyState>
        ) : (
          <div role="region" aria-label="Bảng báo cáo theo giáo viên" tabIndex={0} className="overflow-x-auto rounded-xl border border-slate-100 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-500">
            <table className="w-full min-w-[760px] text-sm">
              <caption className="sr-only">Số khóa, học viên và bài đang chờ chấm theo giáo viên</caption>
              <thead className="bg-slate-50/80">
                <tr>
                  <th scope="col" className={`${tableHeading} min-w-64`}>Giáo viên</th>
                  <th scope="col" className={`${tableHeading} text-right`}>Số khóa</th>
                  <th scope="col" className={`${tableHeading} text-right`}>Đang học</th>
                  <th scope="col" className={`${tableHeading} text-right`}>Hoàn thành</th>
                  <th scope="col" className={tableHeading}>Tỷ lệ hoàn thành</th>
                  <th scope="col" className={`${tableHeading} text-right`}>Chờ chấm</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {data.instructors.map((instructor) => (
                  <tr key={instructor.instructorId} className="transition-colors hover:bg-indigo-50/40">
                    <th scope="row" className="px-4 py-4 text-left">
                      <span className="block font-semibold text-slate-800">{instructor.name}</span>
                      <span className="mt-0.5 block text-xs font-normal text-slate-400">{instructor.email}</span>
                    </th>
                    <td className="px-4 py-4 text-right tabular-nums text-slate-600">{formatNumber.format(instructor.courses)}</td>
                    <td className="px-4 py-4 text-right tabular-nums text-slate-600">{formatNumber.format(instructor.activeStudents)}</td>
                    <td className="px-4 py-4 text-right tabular-nums text-slate-600">{formatNumber.format(instructor.completedStudents)}</td>
                    <td className="px-4 py-4"><RateCell value={instructor.completionRate} kind="completion" /></td>
                    <td className="px-4 py-4 text-right">
                      {instructor.pendingGrading > 0 ? (
                        <span className="inline-flex min-w-8 justify-center rounded-full bg-amber-50 px-2.5 py-1 text-xs font-semibold tabular-nums text-amber-700">
                          {formatNumber.format(instructor.pendingGrading)}
                        </span>
                      ) : (
                        <span className="text-sm tabular-nums text-slate-500">0</span>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>
    </div>
  )
}
