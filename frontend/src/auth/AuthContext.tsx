import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from 'react'
import { useQueryClient, type QueryClient } from '@tanstack/react-query'
import { apiClient, refreshAccessToken } from '../lib/apiClient'
import { getDeviceId } from '../lib/deviceId'
import { tokenStore } from '../lib/tokenStore'
import type { AuthResponse, MeResponse, RegisterResponse } from '../types/api'

interface AuthContextValue {
  user: MeResponse | null
  loading: boolean
  login: (email: string, password: string, confirmExamHandover?: boolean) => Promise<MeResponse>
  register: (email: string, password: string, fullName: string) => Promise<RegisterResponse>
  completeAuth: (auth: AuthResponse) => Promise<MeResponse>
  logout: () => void
  /** True after an explicit sign-out (this tab or another one) until the next sign-in. */
  sessionEnded: boolean
  refreshMe: () => Promise<MeResponse>
}

const AuthContext = createContext<AuthContextValue | undefined>(undefined)

/** The app always renders inside a QueryClientProvider; the guard only keeps isolated unit tests working. */
function useOptionalQueryClient() {
  try {
    return useQueryClient()
  } catch {
    return undefined
  }
}

export function AuthProvider({ children, queryClient: queryClientProp }: { children: ReactNode; queryClient?: QueryClient }) {
  const [user, setUser] = useState<MeResponse | null>(null)
  const [loading, setLoading] = useState(true)
  const [sessionEnded, setSessionEnded] = useState(false)
  const optionalQueryClient = useOptionalQueryClient()
  const queryClient = queryClientProp ?? optionalQueryClient
  const userIdRef = useRef<string | null>(null)

  useEffect(() => {
    userIdRef.current = user?.id ?? null
  }, [user])

  // Drop every cached response once nobody is signed in, so the next account never sees the previous one's data
  // (notes, profile, progress...). It runs after the signed-in screens have unmounted, so no stray 401 refetches.
  useEffect(() => {
    if (!loading && !user) queryClient?.clear()
  }, [loading, user, queryClient])

  // Tokens live in localStorage and are shared by every tab. Follow sign-outs and account switches made elsewhere,
  // otherwise this tab keeps showing the old account while its API calls already run as the new one.
  useEffect(
    () =>
      tokenStore.subscribe(() => {
        if (!tokenStore.getAccessToken()) {
          setSessionEnded(true)
          setUser(null)
          return
        }
        apiClient
          .get<MeResponse>('/api/auth/me')
          .then(({ data }) => {
            if (data.id === userIdRef.current) return
            setSessionEnded(false)
            setUser(data)
            void queryClient?.resetQueries()
          })
          .catch(() => undefined)
      }),
    [queryClient],
  )

  async function refreshMe(): Promise<MeResponse> {
    const { data } = await apiClient.get<MeResponse>('/api/auth/me')
    setUser(data)
    return data
  }

  const queryClientRef = useRef(queryClient)
  queryClientRef.current = queryClient

  useEffect(() => {
    if (!tokenStore.getAccessToken()) {
      setLoading(false)
      return
    }
    refreshMe()
      .catch(() => {
        tokenStore.clear()
        queryClientRef.current?.clear()
        setUser(null)
      })
      .finally(() => setLoading(false))
  }, [])

  async function completeAuth(data: AuthResponse): Promise<MeResponse> {
    queryClient?.clear()
    tokenStore.setTokens(data.accessToken, data.refreshToken)
    setSessionEnded(false)
    return refreshMe()
  }

  async function login(email: string, password: string, confirmExamHandover = false): Promise<MeResponse> {
    const { data } = await apiClient.post<AuthResponse>('/api/auth/login', {
      email,
      password,
      deviceId: getDeviceId(),
      confirmExamHandover,
    })
    return completeAuth(data)
  }

  async function register(email: string, password: string, fullName: string): Promise<RegisterResponse> {
    const { data } = await apiClient.post<RegisterResponse>('/api/auth/register', {
      email,
      password,
      fullName,
      consent: true,
    })
    return data
  }

  function logout() {
    const accessToken = tokenStore.getAccessToken()
    const refreshToken = tokenStore.getRefreshToken()
    if (refreshToken && accessToken) {
      apiClient
        .post('/api/auth/logout', { refreshToken }, { headers: { Authorization: `Bearer ${accessToken}` } })
        .catch(async (err: { response?: { status?: number } }) => {
          if (err?.response?.status === 401) {
            const refreshed = await refreshAccessToken()
            if (refreshed) {
              await apiClient
                .post('/api/auth/logout', { refreshToken }, { headers: { Authorization: `Bearer ${refreshed}` } })
                .catch(() => undefined)
            }
          }
        })
    }
    tokenStore.clear()
    queryClient?.clear()
    setSessionEnded(true)
    setUser(null)
  }

  return (
    <AuthContext.Provider value={{ user, loading, login, register, completeAuth, logout, sessionEnded, refreshMe }}>
      {children}
    </AuthContext.Provider>
  )
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext)
  if (!ctx) {
    throw new Error('useAuth must be used within AuthProvider')
  }
  return ctx
}
