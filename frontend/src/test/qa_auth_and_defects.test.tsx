import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, waitFor, renderHook } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { ReactNode } from 'react'
import { AuthProvider, useAuth } from '../auth/AuthContext'
import { ProtectedRoute } from '../auth/ProtectedRoute'
import { apiClient } from '../lib/apiClient'
import { tokenStore } from '../lib/tokenStore'
import { STATUS_LABEL, useCourseTasks } from '../pages/student/useCourseTasks'
import { GradesPage } from '../pages/student/GradesPage'
import { ProfilePage } from '../pages/shared/ProfilePage'
import type { MeResponse, ProfileResponse } from '../types/api'

function LocationProbe() {
  const loc = useLocation()
  const fromPath = (loc.state as { from?: { pathname?: string } } | null)?.from?.pathname ?? 'none'
  return (
    <div data-testid="loc-probe">
      path={loc.pathname}|from={fromPath}
    </div>
  )
}

describe('QA Frontend Auth Guards, Course Tasks & Defect Characterizations', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    localStorage.clear()
  })

  it('useAuth throws outside AuthProvider and manages bootstrap, login, register, and logout lifecycle', async () => {
    expect(() => renderHook(() => useAuth())).toThrow('useAuth must be used within AuthProvider')

    // 1. Bootstrap with invalid token clears storage
    tokenStore.setTokens('stale-acc', 'stale-ref')
    const getSpy = vi.spyOn(apiClient, 'get').mockRejectedValueOnce(new Error('401'))
    const postSpy = vi.spyOn(apiClient, 'post')

    function AuthHarness() {
      const { user, loading, login, register, logout } = useAuth()
      if (loading) return <div>bootstrapping</div>
      return (
        <div>
          <span data-testid="user-email">{user?.email ?? 'anonymous'}</span>
          <button onClick={() => login('student@oep.vn', 'Secret123!', true)}>do-login</button>
          <button onClick={() => register('new@oep.vn', 'Secret123!', 'Học viên Mới')}>do-register</button>
          <button onClick={() => logout()}>do-logout</button>
        </div>
      )
    }

    render(
      <AuthProvider>
        <AuthHarness />
      </AuthProvider>,
    )

    await waitFor(() => expect(screen.getByTestId('user-email')).toHaveTextContent('anonymous'))
    expect(tokenStore.getAccessToken()).toBeNull()

    // 2. Register does not auto-login
    postSpy.mockResolvedValueOnce({
      data: { id: 'u-new', email: 'new@oep.vn', verificationRequired: true },
    })
    fireEvent.click(screen.getByText('do-register'))
    await waitFor(() => expect(postSpy).toHaveBeenCalledWith('/api/auth/register', expect.objectContaining({ consent: true })))
    expect(screen.getByTestId('user-email')).toHaveTextContent('anonymous')

    // 3. Login stores tokens and fetches /api/auth/me
    postSpy.mockResolvedValueOnce({
      data: { accessToken: 'live-acc', refreshToken: 'live-ref' },
    })
    const meUser: MeResponse = {
      id: 'u-1',
      email: 'student@oep.vn',
      fullName: 'Nguyễn Học Viên',
      role: 'STUDENT',
      accountStatus: 'ACTIVE',
      isRootAdmin: false,
      mustChangePassword: false,
    }
    getSpy.mockResolvedValueOnce({ data: meUser })
    fireEvent.click(screen.getByText('do-login'))

    await waitFor(() => expect(screen.getByTestId('user-email')).toHaveTextContent('student@oep.vn'))
    expect(tokenStore.getAccessToken()).toBe('live-acc')

    // 4. Logout posts refreshToken with Bearer accessToken and clears state
    postSpy.mockResolvedValueOnce({ data: {} })
    fireEvent.click(screen.getByText('do-logout'))
    await waitFor(() => expect(screen.getByTestId('user-email')).toHaveTextContent('anonymous'))
    expect(postSpy).toHaveBeenCalledWith(
      '/api/auth/logout',
      { refreshToken: 'live-ref' },
      { headers: { Authorization: 'Bearer live-acc' } },
    )
    expect(tokenStore.getAccessToken()).toBeNull()
  })

  it('ProtectedRoute enforces loading, unauthenticated state.from, mustChangePassword, and allowedRoles', async () => {
    // Case A: Unauthenticated -> redirects to /login with state.from
    render(
      <MemoryRouter initialEntries={['/student/grades']}>
        <AuthProvider>
          <Routes>
            <Route path="/login" element={<LocationProbe />} />
            <Route element={<ProtectedRoute allowedRoles={['STUDENT']} />}>
              <Route path="/student/grades" element={<div>secret-grades</div>} />
            </Route>
          </Routes>
        </AuthProvider>
      </MemoryRouter>,
    )
    expect(await screen.findByTestId('loc-probe')).toHaveTextContent('path=/login|from=/student/grades')

    // Case B: Authenticated with mustChangePassword=true -> redirects to /change-password
    tokenStore.setTokens('tok-mcp', 'ref-mcp')
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce({
      data: {
        id: 'u-mcp',
        email: 'first@oep.vn',
        fullName: 'First Login',
        role: 'STUDENT',
        accountStatus: 'ACTIVE',
        isRootAdmin: false,
        mustChangePassword: true,
      } satisfies MeResponse,
    })

    const { unmount } = render(
      <MemoryRouter initialEntries={['/student']}>
        <AuthProvider>
          <Routes>
            <Route element={<ProtectedRoute allowedRoles={['STUDENT']} />}>
              <Route path="/student" element={<div>student-home</div>} />
              <Route path="/change-password" element={<div>force-change-pw</div>} />
            </Route>
          </Routes>
        </AuthProvider>
      </MemoryRouter>,
    )
    expect(screen.getByText('Đang tải...')).toBeInTheDocument()
    expect(await screen.findByText('force-change-pw')).toBeInTheDocument()
    unmount()

    // Case C: Role mismatch (STUDENT visiting ADMIN route) -> redirects to /login
    tokenStore.setTokens('tok-role', 'ref-role')
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce({
      data: {
        id: 'u-std',
        email: 'std@oep.vn',
        fullName: 'Student',
        role: 'STUDENT',
        accountStatus: 'ACTIVE',
        isRootAdmin: false,
        mustChangePassword: false,
      } satisfies MeResponse,
    })

    const { unmount: unmountRole } = render(
      <MemoryRouter initialEntries={['/admin']}>
        <AuthProvider>
          <Routes>
            <Route path="/login" element={<div>role-denied-login</div>} />
            <Route element={<ProtectedRoute allowedRoles={['ADMIN']} />}>
              <Route path="/admin" element={<div>admin-secret</div>} />
            </Route>
          </Routes>
        </AuthProvider>
      </MemoryRouter>,
    )
    expect(await screen.findByText('role-denied-login')).toBeInTheDocument()
    unmountRole()

    // Case D: Authorized STUDENT renders Outlet
    tokenStore.setTokens('tok-ok', 'ref-ok')
    vi.spyOn(apiClient, 'get').mockResolvedValueOnce({
      data: {
        id: 'u-ok',
        email: 'ok@oep.vn',
        fullName: 'Valid Student',
        role: 'STUDENT',
        accountStatus: 'ACTIVE',
        isRootAdmin: false,
        mustChangePassword: false,
      } satisfies MeResponse,
    })
    render(
      <MemoryRouter initialEntries={['/student']}>
        <AuthProvider>
          <Routes>
            <Route element={<ProtectedRoute allowedRoles={['STUDENT']} />}>
              <Route path="/student" element={<div>student-portal-ready</div>} />
            </Route>
          </Routes>
        </AuthProvider>
      </MemoryRouter>,
    )
    expect(await screen.findByText('student-portal-ready')).toBeInTheDocument()
  })

  it('useCourseTasks computes TODO, DONE, GRADED, and OVERDUE statuses for ACTIVE courses', async () => {
    expect(STATUS_LABEL.GRADED).toBe('Đã chấm')
    const pastIso = new Date(Date.now() - 86_400_000).toISOString()
    const futureIso = new Date(Date.now() + 86_400_000).toISOString()

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/enrollments/progress') {
        return {
          data: [{ enrollmentId: 'e1', courseId: 'c1', courseTitle: 'Lập trình C', status: 'ACTIVE', progressPercent: 50 }],
        }
      }
      if (url === '/api/quizzes') {
        return {
          data: [
            { id: 'q-done', title: 'Quiz 1', deadline: futureIso, attemptsUsed: 1, locked: false, bestScore: 9 },
            { id: 'q-over', title: 'Quiz 2', deadline: pastIso, attemptsUsed: 0, locked: false, bestScore: null },
            { id: 'q-todo', title: 'Quiz 3', deadline: futureIso, attemptsUsed: 0, locked: false, bestScore: null },
          ],
        }
      }
      if (url === '/api/assignments') {
        return {
          data: [
            { id: 'a-grad', title: 'Essay 1', deadline: futureIso, graded: true, submissionCount: 1, canSubmit: false, score: 85, maxScore: 100 },
            { id: 'a-done', title: 'Essay 2', deadline: futureIso, graded: false, submissionCount: 1, canSubmit: true, score: null, maxScore: 100 },
            { id: 'a-over', title: 'Essay 3', deadline: pastIso, graded: false, submissionCount: 0, canSubmit: false, score: null, maxScore: 100 },
          ],
        }
      }
      return { data: [] }
    })

    const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const wrapper = ({ children }: { children: ReactNode }) => <QueryClientProvider client={qc}>{children}</QueryClientProvider>
    const { result } = renderHook(() => useCourseTasks(), { wrapper })

    await waitFor(() => expect(result.current.loading).toBe(false))
    const byKey = Object.fromEntries(result.current.tasks.map((t) => [t.key, t.status]))
    expect(byKey).toEqual({
      'quiz-q-done': 'DONE',
      'quiz-q-over': 'OVERDUE',
      'quiz-q-todo': 'TODO',
      'assignment-a-grad': 'GRADED',
      'assignment-a-done': 'DONE',
      'assignment-a-over': 'OVERDUE',
    })
  })

  // ==========================================================================
  // BUG-FE-UNIT-01 Characterization Tests
  // ==========================================================================

  it('BUG-FE-UNIT-01a (fixed): logout clears the QueryClient cache, so User B never sees User A ["profile"]', async () => {
    // Match production QueryClient settings from src/main.tsx (staleTime: 15_000)
    const sharedQueryClient = new QueryClient({
      defaultOptions: { queries: { staleTime: 15_000, refetchOnWindowFocus: false, retry: false } },
    })

    let activeAccount: 'ALICE' | 'BOB' = 'ALICE'

    vi.spyOn(apiClient, 'post').mockImplementation(async (url) => {
      if (url === '/api/auth/login') {
        return { data: { accessToken: `tok-${activeAccount}`, refreshToken: `ref-${activeAccount}` } }
      }
      return { data: {} }
    })

    vi.spyOn(apiClient, 'get').mockImplementation(async (url) => {
      if (url === '/api/auth/me') {
        return {
          data:
            activeAccount === 'ALICE'
              ? ({ id: 'u-alice', email: 'alice@oep.vn', fullName: 'Alice Nguyễn', role: 'STUDENT', accountStatus: 'ACTIVE', isRootAdmin: false, mustChangePassword: false } satisfies MeResponse)
              : ({ id: 'u-bob', email: 'bob@oep.vn', fullName: 'Bob Trần', role: 'STUDENT', accountStatus: 'ACTIVE', isRootAdmin: false, mustChangePassword: false } satisfies MeResponse),
        }
      }
      if (url === '/api/users/me/profile') {
        return {
          data:
            activeAccount === 'ALICE'
              ? ({
                  id: 'u-alice',
                  email: 'alice@oep.vn',
                  fullName: 'Alice Nguyễn',
                  phone: '0901112222',
                  dateOfBirth: '2001-05-10',
                  organization: 'OEP Secret Lab',
                  bio: 'Alice private PII bio',
                  avatarUrl: null,
                } as unknown as ProfileResponse)
              : ({
                  id: 'u-bob',
                  email: 'bob@oep.vn',
                  fullName: 'Bob Trần',
                  phone: '0989998888',
                  dateOfBirth: null,
                  organization: null,
                  bio: 'Bob bio',
                  avatarUrl: null,
                } as unknown as ProfileResponse),
        }
      }
      return { data: [] }
    })

    tokenStore.setTokens('tok-ALICE', 'ref-ALICE')

    function SwitchAccountHarness() {
      const { user, logout, login } = useAuth()
      return (
        <div>
          <div data-testid="active-auth-user">{user?.email ?? 'logged-out'}</div>
          <button onClick={() => logout()}>btn-logout</button>
          <button
            onClick={() => {
              activeAccount = 'BOB'
              void login('bob@oep.vn', 'BobPass123!')
            }}
          >
            btn-login-bob
          </button>
          {user && <ProfilePage />}
        </div>
      )
    }

    render(
      <QueryClientProvider client={sharedQueryClient}>
        <MemoryRouter>
          <AuthProvider queryClient={sharedQueryClient}>
            <SwitchAccountHarness />
          </AuthProvider>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    // 1. Alice loads her ProfilePage
    await waitFor(() => expect(screen.getByTestId('active-auth-user')).toHaveTextContent('alice@oep.vn'))
    await waitFor(() => expect(screen.getByDisplayValue('0901112222')).toBeInTheDocument())
    expect(screen.getByDisplayValue('Alice private PII bio')).toBeInTheDocument()

    // 2. Alice logs out -> AuthContext clears tokens, user, AND QueryClient cache!
    fireEvent.click(screen.getByText('btn-logout'))
    await waitFor(() => expect(screen.getByTestId('active-auth-user')).toHaveTextContent('logged-out'))
    await waitFor(() => expect(sharedQueryClient.getQueryData<ProfileResponse>(['profile'])).toBeUndefined())

    // 3. Bob logs in immediately on the same browser tab -> ProfilePage loads Bob's own profile (no Alice PII leak!)
    fireEvent.click(screen.getByText('btn-login-bob'))
    await waitFor(() => expect(screen.getByTestId('active-auth-user')).toHaveTextContent('bob@oep.vn'))
    await waitFor(() => expect(screen.getByDisplayValue('0989998888')).toBeInTheDocument())
    expect(screen.getByDisplayValue('bob@oep.vn')).toBeInTheDocument()
    expect(screen.queryByDisplayValue('alice@oep.vn')).not.toBeInTheDocument()
    expect(screen.queryByDisplayValue('0901112222')).not.toBeInTheDocument()
    expect(screen.queryByDisplayValue('Alice private PII bio')).not.toBeInTheDocument()
  })

  it('BUG-FE-UNIT-01b: useCourseTasks skips COMPLETED courses, causing GradesPage to show "Chưa có điểm nào." for completed courses', async () => {
    const requestedUrls: Array<{ url: string; courseId?: string }> = []

    vi.spyOn(apiClient, 'get').mockImplementation(async (url, config) => {
      const cid = (config?.params as { courseId?: string } | undefined)?.courseId
      requestedUrls.push({ url, courseId: cid })
      if (url === '/api/enrollments/progress') {
        return {
          data: [
            {
              enrollmentId: 'enr-comp-1',
              courseId: 'course-completed-101',
              courseTitle: 'Cấu trúc dữ liệu & Giải thuật',
              status: 'COMPLETED',
              progressPercent: 100,
            },
          ],
        }
      }
      if (url === '/api/quizzes' && cid === 'course-completed-101') {
        return {
          data: [{ id: 'q-final', title: 'Thi cuối kỳ', deadline: null, attemptsUsed: 1, locked: false, bestScore: 95 }],
        }
      }
      if (url === '/api/appeals/mine') {
        return { data: [] }
      }
      return { data: [] }
    })

    const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={qc}>
        <MemoryRouter>
          <GradesPage />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    // Fixed: GradesPage renders the COMPLETED course card AND loads its graded quiz score (95)!
    expect(await screen.findByText('Cấu trúc dữ liệu & Giải thuật')).toBeInTheDocument()
    expect((await screen.findAllByText('Thi cuối kỳ')).length).toBeGreaterThan(0)
    expect(screen.getAllByText('95').length).toBeGreaterThan(0)
    expect(requestedUrls.some((r) => r.courseId === 'course-completed-101')).toBe(true)
  })
})
