import { apiClient } from './apiClient'
import type { InitiateMultipartResponse, PartUploadUrl } from '../types/api'

/** Files larger than 100 MiB automatically switch to S3 Multipart Presigned Upload (M03 Wave 5). */
export const MULTIPART_THRESHOLD_BYTES = 100 * 1024 * 1024
export const DEFAULT_MULTIPART_PART_BYTES = 16 * 1024 * 1024

export interface UploadProgressInfo {
  percent: number
  loaded: number
  total: number
  completedParts?: number
  totalParts?: number
}

export class UploadHttpError extends Error {
  status: number
  constructor(message: string, status: number) {
    super(message)
    this.status = status
  }
}

/**
 * Direct presigned PUT upload via raw XMLHttpRequest.
 * Never attach Authorization or Idempotency-Key headers because presigned S3/MinIO URLs reject unsigned extra headers.
 */
export function uploadWithProgress(
  url: string,
  file: Blob,
  mimeType: string,
  onProgress?: (info: UploadProgressInfo) => void,
  signal?: AbortSignal,
): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException('Đã hủy tải lên', 'AbortError'))
      return
    }

    const xhr = new XMLHttpRequest()
    const totalFallback = file.size || 0

    const onAbort = () => {
      xhr.abort()
    }

    const cleanup = () => {
      signal?.removeEventListener('abort', onAbort)
    }

    xhr.open('PUT', url, true)
    xhr.setRequestHeader('Content-Type', mimeType || 'application/octet-stream')

    xhr.upload.onprogress = (event) => {
      const total = event.lengthComputable && event.total > 0 ? event.total : totalFallback
      const loaded = event.loaded
      const percent = total > 0 ? Math.min(100, Math.round((loaded / total) * 100)) : 0
      onProgress?.({ percent, loaded, total })
    }

    xhr.onload = () => {
      cleanup()
      if (xhr.status >= 200 && xhr.status < 300) {
        onProgress?.({ percent: 100, loaded: totalFallback, total: totalFallback })
        resolve()
      } else {
        reject(new UploadHttpError(`Tải file lên thất bại (HTTP ${xhr.status})`, xhr.status))
      }
    }

    xhr.onerror = () => {
      cleanup()
      reject(new Error('Lỗi kết nối khi tải file lên kho lưu trữ.'))
    }

    xhr.onabort = () => {
      cleanup()
      reject(new DOMException('Đã hủy tải lên', 'AbortError'))
    }

    signal?.addEventListener('abort', onAbort, { once: true })
    xhr.send(file)
  })
}

/**
 * Uploads a single multipart chunk to a presigned S3 UploadPart URL and returns its ETag header.
 * Intentionally omits Content-Type because UploadPartRequest presignatures do not sign Content-Type.
 */
export function uploadPartWithProgress(
  url: string,
  chunk: Blob,
  onPartBytes?: (loadedBytes: number) => void,
  signal?: AbortSignal,
): Promise<string> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException('Đã hủy tải lên', 'AbortError'))
      return
    }

    const xhr = new XMLHttpRequest()
    const onAbort = () => xhr.abort()
    const cleanup = () => signal?.removeEventListener('abort', onAbort)

    xhr.open('PUT', url, true)

    xhr.upload.onprogress = (event) => {
      onPartBytes?.(Math.min(chunk.size, event.loaded))
    }

    xhr.onload = () => {
      cleanup()
      if (xhr.status >= 200 && xhr.status < 300) {
        const rawETag = xhr.getResponseHeader('ETag') ?? xhr.getResponseHeader('etag')
        if (!rawETag || !rawETag.trim()) {
          reject(new Error('Kho lưu trữ không trả về ETag cho phần tải lên (kiểm tra CORS ExposeHeaders: ETag).'))
          return
        }
        onPartBytes?.(chunk.size)
        resolve(rawETag.trim())
      } else {
        reject(new UploadHttpError(`Tải phần tệp thất bại (HTTP ${xhr.status})`, xhr.status))
      }
    }

    xhr.onerror = () => {
      cleanup()
      reject(new Error('Lỗi kết nối khi tải phần tệp lên kho lưu trữ.'))
    }

    xhr.onabort = () => {
      cleanup()
      reject(new DOMException('Đã hủy tải lên', 'AbortError'))
    }

    signal?.addEventListener('abort', onAbort, { once: true })
    xhr.send(chunk)
  })
}

export interface MultipartUploadOptions {
  contentId: string
  file: File
  mimeType: string
  onProgress?: (info: UploadProgressInfo) => void
  signal?: AbortSignal
  partSizeBytes?: number
  concurrency?: number
  maxRetries?: number
  retryBaseDelayMs?: number
  partUploader?: (url: string, chunk: Blob, onPartBytes: (loaded: number) => void, signal?: AbortSignal) => Promise<string>
}

/**
 * Orchestrates S3 Multipart Presigned Upload (> 100 MiB):
 * initiate -> parallel part uploads (concurrency 3, retry 3x + URL refresh on 403) -> complete,
 * with automatic best-effort /multipart/abort on cancellation or unrecoverable failure.
 */
export async function uploadMultipartWithProgress({
  contentId,
  file,
  mimeType,
  onProgress,
  signal,
  partSizeBytes = DEFAULT_MULTIPART_PART_BYTES,
  concurrency = 3,
  maxRetries = 3,
  retryBaseDelayMs = 400,
  partUploader = uploadPartWithProgress,
}: MultipartUploadOptions): Promise<void> {
  if (signal?.aborted) {
    throw new DOMException('Đã hủy tải lên', 'AbortError')
  }

  const { data: init } = await apiClient.post<InitiateMultipartResponse>(
    `/api/admin/lesson-contents/${contentId}/multipart/initiate`,
    {
      fileName: file.name,
      mimeType,
      fileSize: file.size,
      partSizeBytes,
    },
  )

  const totalParts = init.totalParts
  const effectivePartSize = init.partSizeBytes
  const urlByPart = new Map<number, string>(init.partUrls.map((p) => [p.partNumber, p.uploadUrl]))
  const loadedByPart = new Array<number>(totalParts).fill(0)
  const completedParts: { partNumber: number; eTag: string }[] = []
  let completedCount = 0

  const emitProgress = () => {
    const loaded = Math.min(file.size, loadedByPart.reduce((sum, v) => sum + v, 0))
    const percent = file.size > 0 ? Math.min(100, Math.round((loaded / file.size) * 100)) : 0
    onProgress?.({
      percent,
      loaded,
      total: file.size,
      completedParts: completedCount,
      totalParts,
    })
  }

  let nextPart = 1
  let fatalError: unknown = null

  const uploadOnePart = async (partNumber: number): Promise<void> => {
    const start = (partNumber - 1) * effectivePartSize
    const end = Math.min(file.size, start + effectivePartSize)
    const chunk = file.slice(start, end)
    let url = urlByPart.get(partNumber) ?? ''

    for (let attempt = 1; attempt <= maxRetries; attempt++) {
      if (signal?.aborted) {
        throw new DOMException('Đã hủy tải lên', 'AbortError')
      }
      if (!url) {
        const refreshed = await apiClient.post<PartUploadUrl>(
          `/api/admin/lesson-contents/${contentId}/multipart/part-url`,
          { uploadId: init.uploadId, objectKey: init.objectKey, partNumber },
        )
        url = refreshed.data.uploadUrl
        urlByPart.set(partNumber, url)
      }
      try {
        const eTag = await partUploader(
          url,
          chunk,
          (loadedBytes) => {
            loadedByPart[partNumber - 1] = loadedBytes
            emitProgress()
          },
          signal,
        )
        completedParts.push({ partNumber, eTag })
        completedCount += 1
        loadedByPart[partNumber - 1] = chunk.size
        emitProgress()
        return
      } catch (err) {
        if ((err instanceof DOMException && err.name === 'AbortError') || (err instanceof Error && err.name === 'AbortError')) {
          throw err
        }
        if (attempt >= maxRetries) {
          throw err
        }
        // On 403 (expired presigned part URL), force URL refresh on next retry
        if (err instanceof UploadHttpError && err.status === 403) {
          url = ''
        }
        loadedByPart[partNumber - 1] = 0
        emitProgress()
        if (retryBaseDelayMs > 0) {
          await new Promise((r) => setTimeout(r, retryBaseDelayMs * attempt))
        }
      }
    }
  }

  try {
    const workerCount = Math.max(1, Math.min(concurrency, totalParts))
    const workers = Array.from({ length: workerCount }, async () => {
      while (!fatalError) {
        if (signal?.aborted) {
          fatalError = new DOMException('Đã hủy tải lên', 'AbortError')
          return
        }
        const current = nextPart++
        if (current > totalParts) return
        try {
          await uploadOnePart(current)
        } catch (err) {
          fatalError = err
          return
        }
      }
    })
    await Promise.all(workers)
    if (fatalError) {
      throw fatalError
    }

    completedParts.sort((a, b) => a.partNumber - b.partNumber)
    await apiClient.post(`/api/admin/lesson-contents/${contentId}/multipart/complete`, {
      uploadId: init.uploadId,
      objectKey: init.objectKey,
      fileSize: file.size,
      parts: completedParts,
    })
    onProgress?.({
      percent: 100,
      loaded: file.size,
      total: file.size,
      completedParts: totalParts,
      totalParts,
    })
  } catch (err) {
    await apiClient
      .post(`/api/admin/lesson-contents/${contentId}/multipart/abort`, {
        uploadId: init.uploadId,
        objectKey: init.objectKey,
      })
      .catch(() => undefined)
    throw err
  }
}
