import { cn } from '../lib/cn'

const COLORS: Record<string, string> = {
  PENDING_VERIFICATION: 'bg-sky-100 text-sky-700',
  DORMANT: 'bg-slate-200 text-slate-700',
  CANCELLED: 'bg-slate-100 text-slate-600',
  APPROVED: 'bg-green-100 text-green-700',
  ACTIVE: 'bg-green-100 text-green-700',
  PUBLISHED: 'bg-green-100 text-green-700',
  AVAILABLE: 'bg-green-100 text-green-700',
  DRAFT: 'bg-slate-100 text-slate-600',
  PENDING: 'bg-amber-100 text-amber-700',
  UPLOADED: 'bg-amber-100 text-amber-700',
  ARCHIVED: 'bg-amber-100 text-amber-700',
  DISABLED: 'bg-red-100 text-red-700',
  FAILED: 'bg-red-100 text-red-700',
  GRADED: 'bg-green-100 text-green-700',
  SUBMITTED: 'bg-amber-100 text-amber-700',
  CLAIMED: 'bg-amber-100 text-amber-800',
  QUEUED: 'bg-sky-100 text-sky-700',
  AUTO_FINALIZED: 'bg-purple-100 text-purple-700',
  PENDING_REGRADE: 'bg-amber-100 text-amber-700',
  COMPLETED: 'bg-green-100 text-green-700',
  WITHDRAWN: 'bg-slate-100 text-slate-600',
  REMOVED: 'bg-red-100 text-red-700',
  PAID: 'bg-green-100 text-green-700',
  PARTIAL: 'bg-amber-100 text-amber-700',
  UNPAID: 'bg-red-100 text-red-700',
  WAITLISTED: 'bg-blue-100 text-blue-700',
  OPEN: 'bg-amber-100 text-amber-700',
  IN_REVIEW: 'bg-sky-100 text-sky-700',
  RESOLVED: 'bg-green-100 text-green-700',
  DISMISSED: 'bg-slate-100 text-slate-600',
  ACCEPTED: 'bg-green-100 text-green-700',
  REJECTED: 'bg-red-100 text-red-700',
  ARCHIVED_STATIC: 'bg-amber-100 text-amber-800',
  IN_PROGRESS: 'bg-amber-100 text-amber-800',
  PRE_TEST: 'bg-violet-100 text-violet-700',
  POST_TEST: 'bg-indigo-100 text-indigo-700',
  MINI_QUIZ: 'bg-teal-100 text-teal-700',
  MASS_EXAM: 'bg-rose-100 text-rose-700',
  REMEMBER: 'bg-slate-100 text-slate-700',
  UNDERSTAND: 'bg-blue-100 text-blue-700',
  APPLY: 'bg-emerald-100 text-emerald-700',
}

const LABELS: Record<string, string> = {
  PENDING_VERIFICATION: 'Chờ xác thực', DORMANT: 'Ngủ đông', CANCELLED: 'Đã hủy', APPROVED: 'Đã phê duyệt',
  OPEN: 'Đang chờ xử lý', IN_REVIEW: 'Đang xem xét', RESOLVED: 'Đã xử lý', DISMISSED: 'Đã bỏ qua',
  ACCEPTED: 'Được chấp nhận', REJECTED: 'Không chấp nhận',
  ACTIVE: 'Đang hoạt động', PUBLISHED: 'Công khai', DRAFT: 'Lưu nháp', ARCHIVED: 'Lưu trữ', DISABLED: 'Tạm ngưng',
  ARCHIVED_STATIC: 'Lưu trữ (chỉ đọc)',
  IN_PROGRESS: 'Đang làm',
  COMPLETED: 'Hoàn thành', WITHDRAWN: 'Đã rút', REMOVED: 'Đã loại', WAITLISTED: 'Danh sách chờ',
  PAID: 'Đã đóng đủ', PARTIAL: 'Đóng một phần', UNPAID: 'Chưa đóng',
  GRADED: 'Đã chấm', SUBMITTED: 'Đã nộp', CLAIMED: 'Đang khóa chấm', QUEUED: 'Đang xếp hàng chấm',
  AUTO_FINALIZED: 'Tự động chốt bài', PENDING_REGRADE: 'Chờ chấm lại', PENDING: 'Đang chờ', UPLOADED: 'Đã tải lên',
  AVAILABLE: 'Sẵn sàng', FAILED: 'Lỗi',
  PRE_TEST: 'Pre-test', POST_TEST: 'Kiểm tra sau bài', MINI_QUIZ: 'Mini-quiz ôn tập', MASS_EXAM: 'Thi tập trung',
  REMEMBER: 'Nhớ (Remember)', UNDERSTAND: 'Hiểu (Understand)', APPLY: 'Vận dụng (Apply)',
}

export function Badge({ status, className }: { status: string; className?: string }) {
  return (
    <span className={cn('inline-block whitespace-nowrap rounded-full px-2 py-0.5 text-xs font-medium', COLORS[status] ?? 'bg-slate-100 text-slate-600', className)}>
      {LABELS[status] ?? status}
    </span>
  )
}
