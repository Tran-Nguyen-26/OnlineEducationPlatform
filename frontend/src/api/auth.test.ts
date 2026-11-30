import { beforeEach, describe, expect, it, vi } from 'vitest'
import { apiClient } from './client'
import {
  loginUser,
  registerInstructor,
  registerUser,
  requestForgotPasswordOtp,
  submitResetPassword,
  verifyForgotPasswordOtp,
} from './auth'

vi.mock('./client', () => ({
  apiClient: {
    POST: vi.fn(),
  },
}))

const mockPost = vi.mocked(apiClient.POST)

describe('auth API service', () => {
  beforeEach(() => {
    mockPost.mockReset()
  })

  it('registerUser trims payload and handles success + error codes', async () => {
    const authRes = {
      accessToken: 'acc',
      refreshToken: 'ref',
      tokenType: 'Bearer',
      expiresIn: 3600,
      user: {
        id: '1',
        email: 's@vnu.edu.vn',
        fullName: 'Student',
        role: 'STUDENT',
        mustChangePassword: false,
      },
    }
    mockPost.mockResolvedValueOnce({
      data: authRes,
      error: undefined,
      response: new Response(null, { status: 201 }),
    } as never)

    const res = await registerUser({
      email: '  s@vnu.edu.vn ',
      password: 'Password@123',
      fullName: ' Student ',
      phone: '  ',
    })
    expect(res.accessToken).toBe('acc')
    expect(mockPost).toHaveBeenCalledWith('/auth/register', {
      body: {
        email: 's@vnu.edu.vn',
        password: 'Password@123',
        fullName: 'Student',
        phone: null,
        dateOfBirth: null,
        organization: null,
        bio: null,
      },
    })

    // 409 EMAIL_TAKEN
    mockPost.mockResolvedValueOnce({
      data: undefined,
      error: { error: 'EMAIL_TAKEN' },
      response: new Response(null, { status: 409 }),
    } as never)
    await expect(
      registerUser({ email: 's@vnu.edu.vn', password: 'Password@123', fullName: 'Student' })
    ).rejects.toThrow(/đã được đăng ký/)

    // 502 Bad Gateway
    mockPost.mockResolvedValueOnce({
      data: undefined,
      error: {},
      response: new Response(null, { status: 502 }),
    } as never)
    await expect(
      registerUser({ email: 's@vnu.edu.vn', password: 'Password@123', fullName: 'Student' })
    ).rejects.toThrow(/502 Bad Gateway/)

    // Field validation details
    mockPost.mockResolvedValueOnce({
      data: undefined,
      error: { details: { password: 'Quá ngắn', email: 'Sai định dạng' } },
      response: new Response(null, { status: 400 }),
    } as never)
    await expect(registerUser({ email: 'bad', password: '1', fullName: 'S' })).rejects.toThrow(
      'Quá ngắn. Sai định dạng'
    )
  })

  it('loginUser handles success, BAD_CREDENTIALS, ACCOUNT_DISABLED, and network failure', async () => {
    mockPost.mockResolvedValueOnce({
      data: { accessToken: 'tok' },
      error: undefined,
      response: new Response(null, { status: 200 }),
    } as never)
    const ok = await loginUser({ email: ' admin@vnu.edu.vn ', password: 'Admin@123' })
    expect(ok.accessToken).toBe('tok')

    mockPost.mockResolvedValueOnce({
      data: undefined,
      error: { error: 'BAD_CREDENTIALS' },
      response: new Response(null, { status: 401 }),
    } as never)
    await expect(loginUser({ email: 'a@b.com', password: 'x' })).rejects.toThrow(
      /Sai email hoặc mật khẩu/
    )

    mockPost.mockResolvedValueOnce({
      data: undefined,
      error: { error: 'ACCOUNT_DISABLED' },
      response: new Response(null, { status: 403 }),
    } as never)
    await expect(loginUser({ email: 'a@b.com', password: 'x' })).rejects.toThrow(/vô hiệu hóa/)

    mockPost.mockRejectedValueOnce(new TypeError('Failed to fetch'))
    await expect(loginUser({ email: 'a@b.com', password: 'x' })).rejects.toThrow(
      /Không thể kết nối/
    )
  })

  it('forgot-password 3-step functions handle happy paths and domain errors', async () => {
    mockPost.mockResolvedValueOnce({
      data: {
        message: 'Sent',
        emailMasked: 'st***@vnu.edu.vn',
        cooldownSeconds: 60,
        expiresInSeconds: 300,
      },
      error: undefined,
      response: new Response(null, { status: 200 }),
    } as never)
    const otpReq = await requestForgotPasswordOtp({ email: '  STUDENT@vnu.edu.vn ' })
    expect(otpReq.cooldownSeconds).toBe(60)

    mockPost.mockResolvedValueOnce({
      data: undefined,
      error: { message: 'Đợi 45s' },
      response: new Response(null, { status: 429 }),
    } as never)
    await expect(requestForgotPasswordOtp({ email: 's@vnu.edu.vn' })).rejects.toThrow('Đợi 45s')

    // verify OTP
    mockPost.mockResolvedValueOnce({
      data: { resetToken: 'rst-1', expiresInSeconds: 600, message: 'OK' },
      error: undefined,
      response: new Response(null, { status: 200 }),
    } as never)
    const verified = await verifyForgotPasswordOtp({ email: 'S@vnu.edu.vn', otpCode: ' 123456 ' })
    expect(verified.resetToken).toBe('rst-1')

    mockPost.mockResolvedValueOnce({
      data: undefined,
      error: { error: 'OTP_EXPIRED' },
      response: new Response(null, { status: 400 }),
    } as never)
    await expect(
      verifyForgotPasswordOtp({ email: 's@vnu.edu.vn', otpCode: '123456' })
    ).rejects.toThrow(/hết hạn/)

    mockPost.mockResolvedValueOnce({
      data: undefined,
      error: { error: 'INVALID_OTP', message: 'Còn 3 lần' },
      response: new Response(null, { status: 400 }),
    } as never)
    await expect(
      verifyForgotPasswordOtp({ email: 's@vnu.edu.vn', otpCode: '000000' })
    ).rejects.toThrow('Còn 3 lần')

    // reset password
    mockPost.mockResolvedValueOnce({
      data: { message: 'Done' },
      error: undefined,
      response: new Response(null, { status: 200 }),
    } as never)
    const resetRes = await submitResetPassword({
      resetToken: 'rst-1',
      newPassword: 'NewPassword@1',
      confirmPassword: 'NewPassword@1',
    })
    expect(resetRes.message).toBe('Done')

    mockPost.mockResolvedValueOnce({
      data: undefined,
      error: { error: 'INVALID_RESET_TOKEN' },
      response: new Response(null, { status: 400 }),
    } as never)
    await expect(
      submitResetPassword({ resetToken: 'bad', newPassword: 'a', confirmPassword: 'a' })
    ).rejects.toThrow(/hết hạn hoặc không hợp lệ/)

    mockPost.mockResolvedValueOnce({
      data: undefined,
      error: { error: 'PASSWORD_CONFIRMATION_MISMATCH' },
      response: new Response(null, { status: 400 }),
    } as never)
    await expect(
      submitResetPassword({ resetToken: 'rst', newPassword: 'a', confirmPassword: 'b' })
    ).rejects.toThrow(/không khớp/)
  })

  it('registerInstructor handles success, APPLICATION_ALREADY_PENDING, and EMAIL_TAKEN', async () => {
    mockPost.mockResolvedValueOnce({
      data: { success: true, message: 'Submitted' },
      error: undefined,
      response: new Response(null, { status: 201 }),
    } as never)
    const ok = await registerInstructor({
      email: ' inst@vnu.edu.vn ',
      fullName: ' Instructor ',
      yearsOfExperience: 4,
    })
    expect(ok.success).toBe(true)

    mockPost.mockResolvedValueOnce({
      data: undefined,
      error: { error: 'APPLICATION_ALREADY_PENDING' },
      response: new Response(null, { status: 409 }),
    } as never)
    await expect(
      registerInstructor({ email: 'inst@vnu.edu.vn', fullName: 'Instructor' })
    ).rejects.toThrow(/chờ xét duyệt/)

    mockPost.mockResolvedValueOnce({
      data: undefined,
      error: { error: 'EMAIL_TAKEN' },
      response: new Response(null, { status: 409 }),
    } as never)
    await expect(
      registerInstructor({ email: 'inst@vnu.edu.vn', fullName: 'Instructor' })
    ).rejects.toThrow(/đã được đăng ký/)
  })
})
