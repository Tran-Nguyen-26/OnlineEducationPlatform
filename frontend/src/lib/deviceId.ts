import { uuidV4 } from './apiClient'

const STORAGE_KEY = 'oep_device_id'
let memoryDeviceId: string | null = null

export function getDeviceId(): string {
  try {
    const existing = localStorage.getItem(STORAGE_KEY)
    if (existing && existing.trim()) return existing.trim()
    const created = uuidV4()
    localStorage.setItem(STORAGE_KEY, created)
    return created
  } catch {
    if (!memoryDeviceId) memoryDeviceId = uuidV4()
    return memoryDeviceId
  }
}

export function getDeviceInfo(): string {
  if (typeof navigator === 'undefined') return 'Web Browser'
  const ua = navigator.userAgent || ''
  let browser = 'Trình duyệt Web'
  if (ua.includes('Edg/')) browser = 'Edge'
  else if (ua.includes('Chrome/')) browser = 'Chrome'
  else if (ua.includes('Firefox/')) browser = 'Firefox'
  else if (ua.includes('Safari/')) browser = 'Safari'

  let os = ''
  if (ua.includes('Windows')) os = 'Windows'
  else if (ua.includes('Mac OS')) os = 'macOS'
  else if (ua.includes('Android')) os = 'Android'
  else if (ua.includes('iPhone') || ua.includes('iPad')) os = 'iOS'
  else if (ua.includes('Linux')) os = 'Linux'

  return (os ? `${browser} · ${os}` : browser).slice(0, 255)
}
