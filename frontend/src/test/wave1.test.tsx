import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { Badge } from '../components/Badge'
import { DynamicWatermark } from '../pages/student/learn/DynamicWatermark'
import { LessonContent } from '../pages/student/learn/LessonContent'
import { RegisterPage } from '../pages/RegisterPage'
import { AuthProvider } from '../auth/AuthContext'
import { apiClient } from '../lib/apiClient'
import { tokenStore } from '../lib/tokenStore'
import { getDeviceId } from '../lib/deviceId'

describe('Wave 1 frontend features', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    localStorage.clear()
    tokenStore.clear()
  })

  it('Badge renders Vietnamese labels for PENDING_VERIFICATION and DORMANT', () => {
    const { rerender } = render(<Badge status="PENDING_VERIFICATION" />)
    expect(screen.getByText('Chờ xác thực')).toBeInTheDocument()
    rerender(<Badge status="DORMANT" />)
    expect(screen.getByText('Ngủ đông')).toBeInTheDocument()
  })

  it('DynamicWatermark renders non-selectable overlay with learner identity', () => {
    render(<DynamicWatermark text="student@oep.local · #ABCD1234" />)
    const el = screen.getByText(/student@oep\.local · #ABCD1234/)
    expect(el).toHaveClass('pointer-events-none')
    expect(el).toHaveClass('select-none')
  })

  it('LessonContent renders DynamicWatermark and subtitle <track> when provided', async () => {
    vi.spyOn(apiClient, 'get').mockResolvedValue({
      data: {
        viewUrl: 'https://cdn.example.com/video.mp4',
        hlsUrl: null,
        subtitleUrl: 'https://cdn.example.com/sub.vtt',
        watermarkText: 'hv@oep.local · #11223344',
        expiresInSeconds: 600,
      },
    })
    const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    const { container } = render(
      <QueryClientProvider client={qc}>
        <LessonContent
          idPrefix="w1"
          lessonId="lesson-1"
          content={{
            id: 'c1',
            contentType: 'VIDEO',
            title: 'Video Subtitled',
            textContent: null,
            externalUrl: null,
            fileName: 'lecture.mp4',
            mimeType: 'video/mp4',
            uploadStatus: 'AVAILABLE',
            durationSeconds: 120,
            transcodeStatus: null,
          }}
          onVideoPercent={() => {}}
        />
      </QueryClientProvider>,
    )
    expect(await screen.findByText(/hv@oep\.local · #11223344/)).toBeInTheDocument()
    const track = container.querySelector('track[kind="subtitles"]')
    expect(track).not.toBeNull()
    expect(track?.getAttribute('src')).toBe('https://cdn.example.com/sub.vtt')
  })

  it('getDeviceId persists a stable device UUID across calls', () => {
    const first = getDeviceId()
    const second = getDeviceId()
    expect(first).toBe(second)
    expect(first.length).toBeGreaterThan(10)
  })

  it('RegisterPage mentions Heartbeat in consent and submits without auto-login', async () => {
    const postSpy = vi.spyOn(apiClient, 'post').mockResolvedValue({
      data: {
        userId: 'u1',
        email: 'new@oep.local',
        accountStatus: 'PENDING_VERIFICATION',
        verificationExpiresInSeconds: 900,
        resendCooldownSeconds: 60,
      },
    })
    const { container } = render(
      <MemoryRouter>
        <AuthProvider>
          <RegisterPage />
        </AuthProvider>
      </MemoryRouter>,
    )

    expect(screen.getByText(/Heartbeat 30 giây/i)).toBeInTheDocument()
    const inputs = container.querySelectorAll('input')
    fireEvent.change(inputs[0], { target: { value: 'Nguyen Van A' } })
    fireEvent.change(inputs[1], { target: { value: 'new@oep.local' } })
    fireEvent.change(inputs[2], { target: { value: 'StrongPass123' } })
    fireEvent.click(inputs[3])
    fireEvent.click(screen.getByRole('button', { name: 'Đăng ký' }))

    await waitFor(() => expect(postSpy).toHaveBeenCalledWith('/api/auth/register', expect.objectContaining({ consent: true })))
    expect(tokenStore.getAccessToken()).toBeNull()
  })
})
