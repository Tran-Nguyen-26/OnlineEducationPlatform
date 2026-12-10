import { describe, it, expect, vi, beforeEach } from 'vitest'
import { act, render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { AuthProvider, useAuth } from '../auth/AuthContext'
import { ProtectedRoute } from '../auth/ProtectedRoute'
import { apiClient } from '../lib/apiClient'
import { tokenStore } from '../lib/tokenStore'
import type { MeResponse } from '../types/api'

const me = (id: string): MeResponse => ({
  id,
  email: `${id}@oep.vn`,
  fullName: id,
  role: 'STUDENT',
  accountStatus: 'ACTIVE',
  isRootAdmin: false,
  mustChangePassword: false,
})

function Probe() {
  const location = useLocation()
  const from = (location.state as { from?: { pathname?: string } } | null)?.from?.pathname ?? 'none'
  return <div data-testid="probe">path={location.pathname}|from={from}</div>
}

function Who() {
  const { user, logout } = useAuth()
  return (
    <div>
      <span data-testid="who">{user?.id ?? 'nobody'}</span>
      <button onClick={logout}>sign-out</button>
    </div>
  )
}

function renderApp(initial: string, client = new QueryClient()) {
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[initial]}>
        <AuthProvider>
          <Routes>
            <Route path="/login" element={<Probe />} />
            <Route element={<ProtectedRoute allowedRoles={['STUDENT']} />}>
              <Route path="/student/tasks" element={<Who />} />
            </Route>
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return client
}

/** What another tab does: it writes localStorage, and the browser fires `storage` only in the OTHER tabs. */
function otherTab(change: () => void) {
  change()
  act(() => {
    window.dispatchEvent(new StorageEvent('storage', { key: 'oep.accessToken' }))
  })
}

describe('Session isolation between accounts and tabs', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    localStorage.clear()
  })

  it('after an explicit sign-out the next sign-in does not remember the page the previous user was on', async () => {
    tokenStore.setTokens('tok-a', 'ref-a')
    vi.spyOn(apiClient, 'get').mockResolvedValue({ data: me('alice') })
    vi.spyOn(apiClient, 'post').mockResolvedValue({ data: {} })
    renderApp('/student/tasks')
    expect(await screen.findByTestId('who')).toHaveTextContent('alice')

    fireEvent.click(screen.getByText('sign-out'))

    expect(await screen.findByTestId('probe')).toHaveTextContent('path=/login|from=none')
  })

  it('an unauthenticated visit still remembers the requested page', async () => {
    renderApp('/student/tasks')
    expect(await screen.findByTestId('probe')).toHaveTextContent('path=/login|from=/student/tasks')
  })

  it('sign-out clears every cached response', async () => {
    tokenStore.setTokens('tok-a', 'ref-a')
    vi.spyOn(apiClient, 'get').mockResolvedValue({ data: me('alice') })
    vi.spyOn(apiClient, 'post').mockResolvedValue({ data: {} })
    const client = new QueryClient()
    client.setQueryData(['student', 'note', 'lesson-1'], { content: 'alice private note' })
    renderApp('/student/tasks', client)
    expect(await screen.findByTestId('who')).toHaveTextContent('alice')

    fireEvent.click(screen.getByText('sign-out'))

    await waitFor(() => expect(client.getQueryData(['student', 'note', 'lesson-1'])).toBeUndefined())
  })

  it('a tab follows an account switch made in another tab instead of keeping the old account', async () => {
    tokenStore.setTokens('tok-a', 'ref-a')
    const get = vi.spyOn(apiClient, 'get').mockResolvedValue({ data: me('alice') })
    const client = renderApp('/student/tasks')
    expect(await screen.findByTestId('who')).toHaveTextContent('alice')

    get.mockResolvedValue({ data: me('bob') })
    otherTab(() => tokenStore.setTokens('tok-b', 'ref-b'))

    await waitFor(() => expect(screen.getByTestId('who')).toHaveTextContent('bob'))
    expect(client.getQueryCache().getAll().filter((q) => q.state.data !== undefined && q.queryKey[0] === 'student')).toHaveLength(0)
  })

  it('a silent token refresh of the same account in another tab changes nothing', async () => {
    tokenStore.setTokens('tok-a', 'ref-a')
    const get = vi.spyOn(apiClient, 'get').mockResolvedValue({ data: me('alice') })
    renderApp('/student/tasks')
    expect(await screen.findByTestId('who')).toHaveTextContent('alice')
    const calls = get.mock.calls.length

    otherTab(() => tokenStore.setTokens('tok-a2', 'ref-a2'))

    await waitFor(() => expect(get.mock.calls.length).toBeGreaterThan(calls))
    expect(screen.getByTestId('who')).toHaveTextContent('alice')
  })

  it('signing out in another tab signs this tab out too, without remembering the page', async () => {
    tokenStore.setTokens('tok-a', 'ref-a')
    vi.spyOn(apiClient, 'get').mockResolvedValue({ data: me('alice') })
    renderApp('/student/tasks')
    expect(await screen.findByTestId('who')).toHaveTextContent('alice')

    otherTab(() => tokenStore.clear())

    expect(await screen.findByTestId('probe')).toHaveTextContent('path=/login|from=none')
  })
})
