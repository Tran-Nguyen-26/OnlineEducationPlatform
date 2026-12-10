/** Route local MinIO presigned reads through the frontend without changing their signed Host. */
export function browserStorageUrl(signedUrl: string): string {
  const signedOrigin = 'http://host.docker.internal:9000'
  if ((window.location.hostname === 'localhost' || window.location.hostname === '127.0.0.1')
    && signedUrl.startsWith(`${signedOrigin}/`)) {
    return `${window.location.origin}/storage${signedUrl.slice(signedOrigin.length)}`
  }
  return signedUrl
}
