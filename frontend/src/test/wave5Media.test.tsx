import { describe, it, expect, vi, beforeEach } from 'vitest'
import { apiClient } from '../lib/apiClient'
import {
  MULTIPART_THRESHOLD_BYTES,
  UploadHttpError,
  uploadMultipartWithProgress,
  type UploadProgressInfo,
} from '../lib/uploadWithProgress'

describe('Wave 5 — Large Video Multipart Upload (M03)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('uses 100 MiB threshold constant', () => {
    expect(MULTIPART_THRESHOLD_BYTES).toBe(100 * 1024 * 1024)
  })

  it('initiates, uploads all parts in parallel, refreshes URL on 403 retry, and completes sorted parts', async () => {
    const file = new File([new Uint8Array(30)], 'lecture.mp4', { type: 'video/mp4' })
    const postSpy = vi.spyOn(apiClient, 'post').mockImplementation(async (url: string, body?: unknown) => {
      if (url.endsWith('/multipart/initiate')) {
        return {
          data: {
            uploadId: 'up-1',
            objectKey: 'lesson-contents/abc/lecture.mp4',
            partSizeBytes: 10,
            totalParts: 3,
            partUrls: [
              { partNumber: 1, uploadUrl: 'https://s3.test/p1' },
              { partNumber: 2, uploadUrl: 'https://s3.test/p2-expired' },
              { partNumber: 3, uploadUrl: 'https://s3.test/p3' },
            ],
            expiresInSeconds: 900,
          },
        }
      }
      if (url.endsWith('/multipart/part-url')) {
        const req = body as { partNumber: number }
        return { data: { partNumber: req.partNumber, uploadUrl: `https://s3.test/p${req.partNumber}-fresh` } }
      }
      if (url.endsWith('/multipart/complete')) {
        return { data: { id: 'c1', uploadStatus: 'AVAILABLE' } }
      }
      throw new Error(`Unexpected POST ${url}`)
    })

    let p2Attempts = 0
    const progressEvents: UploadProgressInfo[] = []
    await uploadMultipartWithProgress({
      contentId: 'c1',
      file,
      mimeType: 'video/mp4',
      partSizeBytes: 10,
      concurrency: 2,
      maxRetries: 3,
      retryBaseDelayMs: 0,
      onProgress: (info) => progressEvents.push(info),
      partUploader: async (url, chunk, onPartBytes) => {
        if (url === 'https://s3.test/p2-expired') {
          p2Attempts += 1
          throw new UploadHttpError('Expired URL', 403)
        }
        onPartBytes(chunk.size)
        if (url.includes('p1')) return '"etag-1"'
        if (url.includes('p2-fresh')) {
          p2Attempts += 1
          return '"etag-2"'
        }
        return '"etag-3"'
      },
    })

    expect(p2Attempts).toBe(2)
    expect(postSpy).toHaveBeenCalledWith(
      '/api/admin/lesson-contents/c1/multipart/part-url',
      { uploadId: 'up-1', objectKey: 'lesson-contents/abc/lecture.mp4', partNumber: 2 },
    )
    expect(postSpy).toHaveBeenCalledWith(
      '/api/admin/lesson-contents/c1/multipart/complete',
      {
        uploadId: 'up-1',
        objectKey: 'lesson-contents/abc/lecture.mp4',
        fileSize: 30,
        parts: [
          { partNumber: 1, eTag: '"etag-1"' },
          { partNumber: 2, eTag: '"etag-2"' },
          { partNumber: 3, eTag: '"etag-3"' },
        ],
      },
    )
    const lastProgress = progressEvents[progressEvents.length - 1]
    expect(lastProgress?.percent).toBe(100)
    expect(lastProgress?.completedParts).toBe(3)
    expect(lastProgress?.totalParts).toBe(3)
  })

  it('aborts multipart upload cleanly when AbortController cancels mid-upload', async () => {
    const file = new File([new Uint8Array(20)], 'cancel.mp4', { type: 'video/mp4' })
    const postSpy = vi.spyOn(apiClient, 'post').mockImplementation(async (url: string) => {
      if (url.endsWith('/multipart/initiate')) {
        return {
          data: {
            uploadId: 'up-cancel',
            objectKey: 'lesson-contents/xyz/cancel.mp4',
            partSizeBytes: 10,
            totalParts: 2,
            partUrls: [
              { partNumber: 1, uploadUrl: 'https://s3.test/p1' },
              { partNumber: 2, uploadUrl: 'https://s3.test/p2' },
            ],
            expiresInSeconds: 900,
          },
        }
      }
      if (url.endsWith('/multipart/abort')) {
        return { data: null }
      }
      throw new Error(`Unexpected POST ${url}`)
    })

    const controller = new AbortController()
    await expect(
      uploadMultipartWithProgress({
        contentId: 'c2',
        file,
        mimeType: 'video/mp4',
        partSizeBytes: 10,
        concurrency: 1,
        retryBaseDelayMs: 0,
        signal: controller.signal,
        partUploader: async () => {
          controller.abort()
          throw new DOMException('Aborted', 'AbortError')
        },
      }),
    ).rejects.toThrow(/Aborted|Đã hủy/)

    expect(postSpy).toHaveBeenCalledWith('/api/admin/lesson-contents/c2/multipart/abort', {
      uploadId: 'up-cancel',
      objectKey: 'lesson-contents/xyz/cancel.mp4',
    })
  })
})
