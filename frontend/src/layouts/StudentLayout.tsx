import { useState } from 'react'
import { Link, NavLink, Outlet, useLocation } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { Award, Bell, BookOpen, CalendarDays, ChevronDown, ClipboardList, Compass, GraduationCap, Home, LogOut, Receipt, Star, UserRound } from 'lucide-react'
import { useAuth } from '../auth/AuthContext'
import { cn } from '../lib/cn'
import { apiClient } from '../lib/apiClient'
import type { NotificationResponse } from '../types/api'
import { NotificationBell } from '../components/NotificationBell'
import { Avatar } from '../components/Avatar'

const PRIMARY_NAV = [
  { to: '/student', label: 'Trang chủ', icon: Home, end: true, mobileLabel: 'Trang chủ' },
  { to: '/student/my-courses', label: 'Khóa học', icon: BookOpen, mobileLabel: 'Khóa học' },
  { to: '/student/tasks', label: 'Bài tập & Quiz', icon: ClipboardList, mobileLabel: 'Bài tập' },
  { to: '/student/calendar', label: 'Lịch học', icon: CalendarDays, mobileLabel: 'Lịch học' },
  { to: '/student/grades', label: 'Kết quả', icon: Star, mobileLabel: 'Kết quả' },
]

const ACCOUNT_LINKS = [
  { to: '/student/explore', label: 'Khám phá khóa học', icon: Compass },
  { to: '/student/certificates', label: 'Chứng chỉ', icon: Award },
  { to: '/student/tuition', label: 'Học phí', icon: Receipt },
  { to: '/student/profile', label: 'Hồ sơ cá nhân', icon: UserRound },
]

export function StudentLayout() {
  const { user, logout } = useAuth()
  const location = useLocation()
  const [accountOpen, setAccountOpen] = useState(false)
  const isLearningSpace = /^\/student\/courses\/[^/]+/.test(location.pathname)
  const { data: notifications } = useQuery({
    queryKey: ['notifications'],
    queryFn: () => apiClient.get<NotificationResponse[]>('/api/notifications').then((r) => r.data),
    refetchInterval: 30_000,
  })
  const unread = notifications?.filter((n) => !n.read).length ?? 0

  const navIsActive = (to: string) => {
    if (to === '/student/my-courses') return location.pathname.startsWith('/student/my-courses') || location.pathname.startsWith('/student/explore') || isLearningSpace
    if (to === '/student/grades') return location.pathname.startsWith('/student/grades') || location.pathname.startsWith('/student/certificates')
    return to === '/student' ? location.pathname === to : location.pathname.startsWith(to)
  }

  return (
    <div className="min-h-screen bg-[#faf8ff] text-slate-900">
      <header className="sticky top-0 z-40 border-b border-indigo-100/80 bg-white/95 shadow-[0_1px_8px_rgb(31_41_55/0.04)] backdrop-blur-xl">
        <div className="mx-auto flex h-16 max-w-[1440px] items-center gap-5 px-4 sm:px-6 lg:px-8">
          <Link to="/student" className="flex shrink-0 items-center gap-2.5 rounded-lg focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-indigo-600">
            <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-indigo-50 text-indigo-700"><GraduationCap size={21} /></span>
            <span className="text-lg font-extrabold tracking-tight text-indigo-700">OEP <span className="hidden text-slate-800 sm:inline">Portal</span></span>
          </Link>

          <nav className="hidden min-w-0 flex-1 items-stretch justify-center gap-1 xl:flex" aria-label="Điều hướng chính">
            {PRIMARY_NAV.map((item) => (
              <NavLink
                key={item.to}
                to={item.to}
                end={item.end}
                className={() => cn(
                  'relative flex h-16 items-center px-3 text-sm font-semibold text-slate-600 transition hover:text-indigo-700 xl:px-4',
                  navIsActive(item.to) && 'text-indigo-700 after:absolute after:right-3 after:bottom-0 after:left-3 after:h-0.5 after:rounded-full after:bg-indigo-600 xl:after:right-4 xl:after:left-4',
                )}
              >{item.label}</NavLink>
            ))}
          </nav>

          <div className="ml-auto flex shrink-0 items-center gap-2 sm:gap-3">
            <div className="relative">
              <NotificationBell align="right" />
            </div>
            <div className="relative">
              <button
                type="button"
                onClick={() => setAccountOpen((open) => !open)}
                aria-expanded={accountOpen}
                aria-label="Mở menu tài khoản"
                className="flex min-h-11 items-center gap-2 rounded-xl px-1.5 text-left transition hover:bg-slate-50 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-indigo-600 sm:px-2"
              >
                <Avatar size={34} name={user?.fullName ?? user?.email} />
                <span className="hidden max-w-40 sm:block">
                  <span className="block truncate text-xs font-bold text-slate-900">{user?.fullName ?? user?.email}</span>
                  <span className="block truncate text-[11px] text-slate-500">Tài khoản học viên</span>
                </span>
                <ChevronDown size={15} className="hidden text-slate-400 sm:block" />
              </button>
              {accountOpen && <>
                <button className="fixed inset-0 z-10 cursor-default" aria-label="Đóng menu tài khoản" onClick={() => setAccountOpen(false)} />
                <div className="absolute top-full right-0 z-20 mt-2 w-60 overflow-hidden rounded-2xl border border-slate-200 bg-white p-1.5 shadow-xl">
                  <div className="border-b border-slate-100 px-3 py-2.5">
                    <div className="truncate text-sm font-bold">{user?.fullName ?? user?.email}</div>
                    <div className="truncate text-xs text-slate-500">{user?.email}</div>
                  </div>
                  {ACCOUNT_LINKS.map((item) => <Link key={item.to} to={item.to} onClick={() => setAccountOpen(false)} className="flex min-h-10 items-center gap-2.5 rounded-lg px-3 text-sm text-slate-700 hover:bg-indigo-50 hover:text-indigo-700"><item.icon size={16} />{item.label}</Link>)}
                  <Link to="/student/notifications" onClick={() => setAccountOpen(false)} className="flex min-h-10 items-center justify-between rounded-lg px-3 text-sm text-slate-700 hover:bg-indigo-50 hover:text-indigo-700"><span className="flex items-center gap-2.5"><Bell size={16} />Thông báo</span>{unread > 0 && <span className="rounded-full bg-red-50 px-2 py-0.5 text-xs font-bold text-red-700">{unread}</span>}</Link>
                  <button onClick={() => { setAccountOpen(false); logout() }} className="flex min-h-10 w-full items-center gap-2.5 rounded-lg px-3 text-left text-sm text-rose-700 hover:bg-rose-50"><LogOut size={16} />Đăng xuất</button>
                </div>
              </>}
            </div>
          </div>
        </div>
      </header>

      <main className={cn(
        isLearningSpace ? 'h-[calc(100dvh-4rem-4.75rem)] min-h-0 overflow-hidden p-0 xl:h-[calc(100dvh-4rem)]' : 'min-h-[calc(100dvh-4rem)] px-4 pt-6 pb-[calc(5.75rem+env(safe-area-inset-bottom))] sm:px-6 sm:pt-8 xl:px-8 xl:pb-8',
      )}>
        <div className={cn(isLearningSpace ? 'h-full min-h-0' : 'mx-auto max-w-[1440px]')}>
          <Outlet />
        </div>
      </main>

      <nav className="fixed inset-x-0 bottom-0 z-40 border-t border-indigo-100 bg-white/95 px-2 pt-1.5 pb-[calc(.375rem+env(safe-area-inset-bottom))] shadow-[0_-8px_24px_rgb(31_41_55/0.07)] backdrop-blur-xl xl:hidden" aria-label="Điều hướng di động">
        <div className="mx-auto grid max-w-lg grid-cols-5">
          {PRIMARY_NAV.map((item) => {
            const active = navIsActive(item.to)
            return <NavLink key={item.to} to={item.to} end={item.end} aria-current={active ? 'page' : undefined} className={cn('flex min-h-14 flex-col items-center justify-center gap-1 rounded-xl px-1 text-[10px] font-semibold transition focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-indigo-600', active ? 'text-indigo-700' : 'text-slate-500 hover:text-indigo-700')}>
              <span className={cn('flex h-7 w-10 items-center justify-center rounded-full transition', active && 'bg-indigo-50')}><item.icon size={19} strokeWidth={active ? 2.5 : 2} /></span>
              <span>{item.mobileLabel}</span>
            </NavLink>
          })}
        </div>
      </nav>
    </div>
  )
}
