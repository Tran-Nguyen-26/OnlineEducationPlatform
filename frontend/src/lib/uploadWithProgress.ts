export interface UploadProgressInfo {
  percent: number
  loaded: number
  total: number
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
        reject(new Error(`Tải file lên thất bại (HTTP ${xhr.status})`))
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
