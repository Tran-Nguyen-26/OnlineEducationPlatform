import { lazy, Suspense } from 'react'
import { Navigate, Route, Routes, useLocation } from 'react-router-dom'
import { useAuth } from './auth/AuthContext'
import { ProtectedRoute } from './auth/ProtectedRoute'
import { LandingPage } from './pages/landing/LandingPage'
import { LoginPage } from './pages/LoginPage'

const RegisterPage = lazy(() => import('./pages/RegisterPage').then((m) => ({ default: m.RegisterPage })))
const VerifyEmailPage = lazy(() => import('./pages/VerifyEmailPage').then((m) => ({ default: m.VerifyEmailPage })))
const DormantReactivatePage = lazy(() => import('./pages/DormantReactivatePage').then((m) => ({ default: m.DormantReactivatePage })))
const ForgotPasswordPage = lazy(() => import('./pages/ForgotPasswordPage').then((m) => ({ default: m.ForgotPasswordPage })))
const ResetPasswordPage = lazy(() => import('./pages/ResetPasswordPage').then((m) => ({ default: m.ResetPasswordPage })))
const VerifyCertificatePage = lazy(() => import('./pages/VerifyCertificatePage').then((m) => ({ default: m.VerifyCertificatePage })))
const ChangePasswordPage = lazy(() => import('./pages/ChangePasswordPage').then((m) => ({ default: m.ChangePasswordPage })))

const AdminLayout = lazy(() => import('./layouts/AdminLayout').then((m) => ({ default: m.AdminLayout })))
const DashboardPage = lazy(() => import('./pages/admin/DashboardPage').then((m) => ({ default: m.DashboardPage })))
const SubjectsPage = lazy(() => import('./pages/admin/SubjectsPage').then((m) => ({ default: m.SubjectsPage })))
const CoursesPage = lazy(() => import('./pages/admin/CoursesPage').then((m) => ({ default: m.CoursesPage })))
const CourseDetailPage = lazy(() => import('./pages/admin/CourseDetailPage').then((m) => ({ default: m.CourseDetailPage })))
const TeachersPage = lazy(() => import('./pages/admin/TeachersPage').then((m) => ({ default: m.TeachersPage })))
const UsersPage = lazy(() => import('./pages/admin/UsersPage').then((m) => ({ default: m.UsersPage })))
const AuditLogPage = lazy(() => import('./pages/admin/AuditLogPage').then((m) => ({ default: m.AuditLogPage })))
const FinancePage = lazy(() => import('./pages/admin/FinancePage').then((m) => ({ default: m.FinancePage })))
const OpsPage = lazy(() => import('./pages/admin/OpsPage').then((m) => ({ default: m.OpsPage })))
const ReportsPage = lazy(() => import('./pages/admin/ReportsPage').then((m) => ({ default: m.ReportsPage })))
const BroadcastPage = lazy(() => import('./pages/admin/BroadcastPage').then((m) => ({ default: m.BroadcastPage })))
const PrivacyRequestsPage = lazy(() => import('./pages/admin/PrivacyRequestsPage').then((m) => ({ default: m.PrivacyRequestsPage })))
const UserDetailPage = lazy(() => import('./pages/admin/UserDetailPage').then((m) => ({ default: m.UserDetailPage })))
const ContentFlagsPage = lazy(() => import('./pages/admin/ContentFlagsPage').then((m) => ({ default: m.ContentFlagsPage })))

const StudentLayout = lazy(() => import('./layouts/StudentLayout').then((m) => ({ default: m.StudentLayout })))
const CourseOverviewPage = lazy(() => import('./pages/student/CourseOverviewPage').then((m) => ({ default: m.CourseOverviewPage })))
const CourseViewerPage = lazy(() => import('./pages/student/CourseViewerPage').then((m) => ({ default: m.CourseViewerPage })))
const StudentCoursesPage = lazy(() => import('./pages/student/StudentCoursesPage').then((m) => ({ default: m.StudentCoursesPage })))
const CertificatePage = lazy(() => import('./pages/student/CertificatePage').then((m) => ({ default: m.CertificatePage })))
const StudentDashboardPage = lazy(() => import('./pages/student/DashboardPage').then((m) => ({ default: m.DashboardPage })))
const CalendarPage = lazy(() => import('./pages/student/CalendarPage').then((m) => ({ default: m.CalendarPage })))
const TasksPage = lazy(() => import('./pages/student/TasksPage').then((m) => ({ default: m.TasksPage })))
const GradesPage = lazy(() => import('./pages/student/GradesPage').then((m) => ({ default: m.GradesPage })))
const CertificatesPage = lazy(() => import('./pages/student/CertificatesPage').then((m) => ({ default: m.CertificatesPage })))
const TuitionPage = lazy(() => import('./pages/student/TuitionPage').then((m) => ({ default: m.TuitionPage })))

const NotificationsPage = lazy(() => import('./pages/shared/NotificationsPage').then((m) => ({ default: m.NotificationsPage })))
const ProfilePage = lazy(() => import('./pages/shared/ProfilePage').then((m) => ({ default: m.ProfilePage })))

const TeacherLayout = lazy(() => import('./layouts/TeacherLayout').then((m) => ({ default: m.TeacherLayout })))
const MyCoursesPage = lazy(() => import('./pages/teacher/MyCoursesPage').then((m) => ({ default: m.MyCoursesPage })))
const TeacherDashboardPage = lazy(() => import('./pages/teacher/DashboardPage').then((m) => ({ default: m.TeacherDashboardPage })))
const PendingGradingPage = lazy(() => import('./pages/teacher/PendingGradingPage').then((m) => ({ default: m.PendingGradingPage })))
const CourseViewPage = lazy(() => import('./pages/teacher/CourseViewPage').then((m) => ({ default: m.CourseViewPage })))

function RoleHome() {
  const { user, loading } = useAuth()
  if (loading) return null
  if (!user) return <Navigate to="/login" replace />
  if (user.role === 'ADMIN') return <Navigate to="/admin" replace />
  if (user.role === 'STUDENT') return <Navigate to="/student" replace />
  if (user.role === 'INSTRUCTOR') return <Navigate to="/teacher" replace />
  return <Navigate to="/login" replace />
}

function HomeRoute() {
  const { user, loading } = useAuth()
  if (loading) return null
  return user ? <RoleHome /> : <LandingPage />
}

function StudentExploreRedirect() {
  const location = useLocation()
  const search = new URLSearchParams(location.search)
  search.delete('tab')
  return <Navigate to={{ pathname: '/student/my-courses', search: search.toString(), hash: location.hash }} replace />
}

function App() {
  return (
    <Suspense fallback={<div className="flex min-h-screen items-center justify-center bg-[#faf8ff] text-sm text-slate-500">Đang tải…</div>}>
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route path="/register" element={<RegisterPage />} />
      <Route path="/verify-email" element={<VerifyEmailPage />} />
      <Route path="/reactivate-account" element={<DormantReactivatePage />} />
      <Route path="/forgot-password" element={<ForgotPasswordPage />} />
      <Route path="/reset-password" element={<ResetPasswordPage />} />
      <Route path="/verify-certificate" element={<VerifyCertificatePage />} />

      <Route element={<ProtectedRoute />}>
        <Route path="/change-password" element={<ChangePasswordPage />} />
      </Route>

      <Route element={<ProtectedRoute allowedRoles={['ADMIN']} />}>
        <Route path="/admin" element={<AdminLayout />}>
          <Route index element={<DashboardPage />} />
          <Route path="subjects" element={<SubjectsPage />} />
          <Route path="courses" element={<CoursesPage />} />
          <Route path="courses/:courseId" element={<CourseDetailPage />} />
          <Route path="content-flags" element={<ContentFlagsPage />} />
          <Route path="teachers" element={<TeachersPage />} />
          <Route path="users" element={<UsersPage />} />
          <Route path="users/:userId" element={<UserDetailPage />} />
          <Route path="privacy-requests" element={<PrivacyRequestsPage />} />
          <Route path="finance" element={<FinancePage />} />
          <Route path="reports" element={<ReportsPage />} />
          <Route path="ops" element={<OpsPage />} />
          <Route path="grading" element={<PendingGradingPage />} />
          <Route path="broadcast" element={<BroadcastPage />} />
          <Route path="audit-logs" element={<AuditLogPage />} />
          <Route path="notifications" element={<NotificationsPage />} />
          <Route path="profile" element={<ProfilePage />} />
        </Route>
      </Route>

      <Route element={<ProtectedRoute allowedRoles={['STUDENT']} />}>
        <Route path="/student" element={<StudentLayout />}>
          <Route index element={<StudentDashboardPage />} />
          <Route path="my-courses" element={<StudentCoursesPage />} />
          <Route path="progress" element={<Navigate to="/student/my-courses" replace />} />
          <Route path="explore" element={<StudentExploreRedirect />} />
          <Route path="explore/:courseId" element={<CourseOverviewPage />} />
          <Route path="courses/:courseId" element={<CourseViewerPage />} />
          <Route path="tasks" element={<TasksPage />} />
          <Route path="calendar" element={<CalendarPage />} />
          <Route path="grades" element={<GradesPage />} />
          <Route path="certificates" element={<CertificatesPage />} />
          <Route path="certificates/:enrollmentId" element={<CertificatePage />} />
          <Route path="tuition" element={<TuitionPage />} />
          <Route path="notifications" element={<NotificationsPage />} />
          <Route path="profile" element={<ProfilePage />} />
        </Route>
      </Route>

      <Route element={<ProtectedRoute allowedRoles={['INSTRUCTOR']} />}>
        <Route path="/teacher" element={<TeacherLayout />}>
          <Route index element={<TeacherDashboardPage />} />
          <Route path="courses" element={<MyCoursesPage />} />
          <Route path="courses/:courseId" element={<CourseViewPage />} />
          <Route path="grading" element={<PendingGradingPage />} />
          <Route path="notifications" element={<NotificationsPage />} />
          <Route path="profile" element={<ProfilePage />} />
        </Route>
      </Route>

      <Route path="/" element={<HomeRoute />} />
      <Route path="*" element={<RoleHome />} />
    </Routes>
    </Suspense>
  )
}

export default App
