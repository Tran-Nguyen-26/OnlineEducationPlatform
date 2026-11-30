import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

describe('apiClient middleware', () => {
  const storage = new Map<string, string>()
  let locationState = { pathname: '/dashboard', href: 'http://localhost:5173/dashboard' }
  let fetchSpy: ReturnType<typeof vi.fn>

  beforeEach(() => {
    storage.clear()
    locationState = { pathname: '/dashboard', href: 'http://localhost:5173/dashboard' }
    vi.stubGlobal('localStorage', {
      getItem: (key: string) => storage.get(key) ?? null,
      setItem: (key: string, val: string) => storage.set(key, val),
      removeItem: (key: string) => storage.delete(key),
      clear: () => storage.clear(),
    })
    vi.stubGlobal('window', { location: locationState })
    fetchSpy = vi.fn()
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('skips Authorization header on public auth endpoints and attaches it on protected endpoints', async () => {
    const { apiClient } = await import('./client')
    storage.set('access_token', 'jwt-secret-token')

    fetchSpy.mockImplementation(async (input: Request | string) => {
      const req = input instanceof Request ? input : new Request(input)
      return new Response(JSON.stringify({ ok: true, auth: req.headers.get('Authorization') }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    })

    await apiClient.POST(
      '/auth/login' as never,
      {
        baseUrl: 'http://localhost:5173/api',
        fetch: fetchSpy,
        body: { email: 'a@b.com', password: '123' },
      } as never
    )
    const loginReq = fetchSpy.mock.calls[0][0] as Request
    expect(loginReq.headers.get('Authorization')).toBeNull()

    await apiClient.POST(
      '/auth/change-password' as never,
      {
        baseUrl: 'http://localhost:5173/api',
        fetch: fetchSpy,
        body: { oldPassword: 'old', newPassword: 'new' },
      } as never
    )
    const changePwdReq = fetchSpy.mock.calls[1][0] as Request
    expect(changePwdReq.headers.get('Authorization')).toBe('Bearer jwt-secret-token')
  })

  it('removes access_token and redirects to /login on 401 for protected endpoints only', async () => {
    const { apiClient } = await import('./client')
    storage.set('access_token', 'expired-token')

    fetchSpy.mockImplementation(async () => new Response('{}', { status: 401 }))

    // Public auth 401 should NOT redirect or clear token
    await apiClient.POST(
      '/auth/login' as never,
      {
        baseUrl: 'http://localhost:5173/api',
        fetch: fetchSpy,
        body: {},
      } as never
    )
    expect(storage.get('access_token')).toBe('expired-token')
    expect(locationState.href).toBe('http://localhost:5173/dashboard')

    // Protected endpoint 401 SHOULD clear token and redirect
    await apiClient.POST(
      '/auth/change-password' as never,
      {
        baseUrl: 'http://localhost:5173/api',
        fetch: fetchSpy,
        body: {},
      } as never
    )
    expect(storage.has('access_token')).toBe(false)
    expect(locationState.href).toBe('/login')
  })
})
