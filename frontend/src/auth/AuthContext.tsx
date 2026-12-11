import { createContext, useContext, useEffect, useState, type ReactNode } from 'react'
import type { QueryClient } from '@tanstack/react-query'
import { apiClient } from '../lib/apiClient'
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
  refreshMe: () => Promise<MeResponse>
}

const AuthContext = createContext<AuthContextValue | undefined>(undefined)

export function AuthProvider({ children, queryClient }: { children: ReactNode; queryClient?: QueryClient }) {
  const [user, setUser] = useState<MeResponse | null>(null)
  const [loading, setLoading] = useState(true)

  async function refreshMe(): Promise<MeResponse> {
    const { data } = await apiClient.get<MeResponse>('/api/auth/me')
    setUser(data)
    return data
  }

  useEffect(() => {
    if (!tokenStore.getAccessToken()) {
      setLoading(false)
      return
    }
    refreshMe()
      .catch(() => {
        tokenStore.clear()
        queryClient?.clear()
        setUser(null)
      })
      .finally(() => setLoading(false))
  }, [])

  async function completeAuth(data: AuthResponse): Promise<MeResponse> {
    queryClient?.clear()
    tokenStore.setTokens(data.accessToken, data.refreshToken)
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
        .catch(() => undefined)
    }
    tokenStore.clear()
    queryClient?.clear()
    setUser(null)
  }

  return (
    <AuthContext.Provider value={{ user, loading, login, register, completeAuth, logout, refreshMe }}>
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
