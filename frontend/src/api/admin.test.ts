import axios from 'axios'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  fetchAdminUserDetail,
  fetchAdminUsers,
  fetchAdminUserStats,
  updateAdminUserStatus,
} from './adminUsers'
import {
  approveInstructorApplication,
  fetchInstructorApplicationDetail,
  fetchInstructorApplications,
  fetchInstructorApplicationStats,
  rejectInstructorApplication,
} from './instructorApplications'

vi.mock('axios')
const mockedAxios = vi.mocked(axios, true)

describe('Admin Users & Instructor Applications API services', () => {
  const storage = new Map<string, string>()

  beforeEach(() => {
    storage.clear()
    vi.stubGlobal('localStorage', {
      getItem: (key: string) => storage.get(key) ?? null,
      setItem: (key: string, val: string) => storage.set(key, val),
      removeItem: (key: string) => storage.delete(key),
    })
    vi.clearAllMocks()
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('fetchAdminUsers formats zero-padded stt, passes filters, and attaches Bearer token', async () => {
    storage.set('access_token', 'admin-jwt')
    mockedAxios.get.mockResolvedValueOnce({
      data: {
        content: [
          {
            id: 'u1',
            fullName: 'User One',
            email: 'u1@vnu.edu.vn',
            role: 'STUDENT',
            accountStatus: 'ACTIVE',
            createdAt: '2026-01-01T00:00:00Z',
          },
        ],
        totalElements: 9,
        totalPages: 2,
        size: 8,
        number: 1,
      },
    })

    const page = await fetchAdminUsers({
      page: 1,
      size: 8,
      search: ' user ',
      role: 'STUDENT',
      status: 'ALL',
    })

    expect(page.content[0].stt).toBe('09')
    expect(mockedAxios.get).toHaveBeenCalledWith('/api/admin/users', {
      params: { page: 1, size: 8, search: 'user', role: 'STUDENT' },
      headers: { Authorization: 'Bearer admin-jwt' },
    })

    mockedAxios.get.mockResolvedValueOnce({
      data: { totalUsers: 10, activeUsers: 8, lockedUsers: 2 },
    })
    const stats = await fetchAdminUserStats()
    expect(stats.totalUsers).toBe(10)

    mockedAxios.get.mockResolvedValueOnce({
      data: {
        id: 'u1',
        fullName: 'User One',
        email: 'u1@vnu.edu.vn',
        role: 'STUDENT',
        accountStatus: 'ACTIVE',
        createdAt: '',
      },
    })
    const detail = await fetchAdminUserDetail('u1')
    expect(detail.id).toBe('u1')

    mockedAxios.patch.mockResolvedValueOnce({
      data: {
        success: true,
        message: 'Locked',
        data: {
          id: 'u1',
          fullName: 'User One',
          email: 'u1@vnu.edu.vn',
          role: 'STUDENT',
          accountStatus: 'LOCKED',
          createdAt: '',
        },
      },
    })
    const updated = await updateAdminUserStatus('u1', 'LOCKED', 'Spam')
    expect(updated.accountStatus).toBe('LOCKED')
  })

  it('instructorApplications API covers list, stats, detail, approve, and reject', async () => {
    // Without token -> empty headers
    mockedAxios.get.mockResolvedValueOnce({
      data: {
        content: [
          {
            id: 'app-1',
            email: 'inst@vnu.edu.vn',
            fullName: 'Dr. Nguyen',
            status: 'PENDING',
            submittedAt: '2026-01-01T00:00:00Z',
          },
        ],
        totalElements: 1,
        totalPages: 1,
        size: 8,
        number: 0,
      },
    })

    const apps = await fetchInstructorApplications({ status: 'PENDING', search: ' nguyen ' })
    expect(apps.content[0].stt).toBe('01')
    expect(mockedAxios.get).toHaveBeenCalledWith('/api/admin/instructor-applications', {
      params: { page: 0, size: 8, search: 'nguyen', status: 'PENDING' },
      headers: {},
    })

    storage.set('access_token', 'admin-token')
    mockedAxios.get.mockResolvedValueOnce({
      data: { total: 5, pending: 2, approved: 2, rejected: 1 },
    })
    expect((await fetchInstructorApplicationStats()).pending).toBe(2)

    mockedAxios.get.mockResolvedValueOnce({
      data: {
        id: 'app-1',
        email: 'inst@vnu.edu.vn',
        fullName: 'Dr. Nguyen',
        status: 'PENDING',
        submittedAt: '',
      },
    })
    expect((await fetchInstructorApplicationDetail('app-1')).email).toBe('inst@vnu.edu.vn')

    mockedAxios.post.mockResolvedValueOnce({
      data: { success: true, message: 'Approved' },
    })
    expect((await approveInstructorApplication('app-1')).success).toBe(true)

    mockedAxios.post.mockResolvedValueOnce({
      data: { success: true, message: 'Rejected' },
    })
    expect((await rejectInstructorApplication('app-1', 'Thiếu minh chứng')).success).toBe(true)
  })
})
