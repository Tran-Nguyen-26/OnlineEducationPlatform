const ACCESS_KEY = 'oep.accessToken'
const REFRESH_KEY = 'oep.refreshToken'

export const tokenStore = {
  getAccessToken(): string | null {
    return localStorage.getItem(ACCESS_KEY)
  },
  getRefreshToken(): string | null {
    return localStorage.getItem(REFRESH_KEY)
  },
  setTokens(accessToken: string, refreshToken: string) {
    localStorage.setItem(ACCESS_KEY, accessToken)
    localStorage.setItem(REFRESH_KEY, refreshToken)
  },
  clear() {
    localStorage.removeItem(ACCESS_KEY)
    localStorage.removeItem(REFRESH_KEY)
  },
  /**
   * Calls `listener` when ANOTHER tab signs in, signs out or switches account (the browser only fires `storage`
   * in the other tabs, never in the one that wrote). Returns an unsubscribe function.
   */
  subscribe(listener: () => void): () => void {
    function onStorage(event: StorageEvent) {
      if (event.key === null || event.key === ACCESS_KEY || event.key === REFRESH_KEY) listener()
    }
    window.addEventListener('storage', onStorage)
    return () => window.removeEventListener('storage', onStorage)
  },
}
