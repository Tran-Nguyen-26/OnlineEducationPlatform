import { AuthShell } from '../components/AuthShell'
import { useEffect, useState, type FormEvent } from 'react'
import { useSearchParams } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { Code2, Download, ShieldAlert, ShieldCheck } from 'lucide-react'
import QRCode from 'qrcode'
import { apiClient, getApiErrorMessage } from '../lib/apiClient'
import type { CertificateResponse } from '../types/api'
import { Button } from '../components/ui/Button'
import { Input } from '../components/ui/Input'

export function VerifyCertificatePage() {
  const [searchParams] = useSearchParams()
  const [code, setCode] = useState(searchParams.get('code') ?? '')
  const [submittedCode, setSubmittedCode] = useState(searchParams.get('code') ?? '')
  const [qrDataUrl, setQrDataUrl] = useState('')
  const [showJsonLd, setShowJsonLd] = useState(false)
  const [fetchedBadgeJson, setFetchedBadgeJson] = useState<Record<string, unknown> | null>(null)
  const [badgeError, setBadgeError] = useState<string | null>(null)
  const [loadingBadge, setLoadingBadge] = useState(false)

  const certQuery = useQuery({
    queryKey: ['verify-certificate', submittedCode],
    queryFn: () => apiClient.get<CertificateResponse>(`/api/certificates/verify/${submittedCode}`).then((r) => r.data),
    enabled: submittedCode.length > 0,
    retry: false,
  })

  const cert = certQuery.data
  const verifyUrl = cert
    ? `${typeof window !== 'undefined' ? window.location.origin : ''}/verify-certificate?code=${encodeURIComponent(cert.certificateNumber)}`
    : ''

  useEffect(() => {
    setShowJsonLd(false)
    setFetchedBadgeJson(null)
    setBadgeError(null)
  }, [submittedCode])

  useEffect(() => {
    if (!verifyUrl) {
      setQrDataUrl('')
      return
    }
    let cancelled = false
    QRCode.toDataURL(verifyUrl, { width: 160, margin: 2 })
      .then((url) => {
        if (!cancelled) setQrDataUrl(url)
      })
      .catch(() => {
        if (!cancelled) setQrDataUrl('')
      })
    return () => {
      cancelled = true
    }
  }, [verifyUrl])

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    setSubmittedCode(code.trim().toUpperCase())
  }

  async function resolveBadgeJson(target: CertificateResponse): Promise<Record<string, unknown>> {
    if (target.openBadgeJson) return target.openBadgeJson
    if (fetchedBadgeJson) return fetchedBadgeJson
    const url = target.openBadgeUrl || `/api/certificates/verify/${encodeURIComponent(target.certificateNumber)}/badge.json`
    const res = await apiClient.get<Record<string, unknown>>(url)
    setFetchedBadgeJson(res.data)
    return res.data
  }

  async function handleDownloadBadgeJson() {
    if (!cert) return
    setBadgeError(null)
    setLoadingBadge(true)
    try {
      const payload = await resolveBadgeJson(cert)
      const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/ld+json;charset=utf-8' })
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = `open-badge-${cert.certificateNumber}.json`
      document.body.appendChild(a)
      a.click()
      a.remove()
      URL.revokeObjectURL(url)
    } catch (err) {
      setBadgeError(getApiErrorMessage(err))
    } finally {
      setLoadingBadge(false)
    }
  }

  async function handleToggleJsonLd() {
    if (!cert) return
    if (showJsonLd) {
      setShowJsonLd(false)
      return
    }
    setBadgeError(null)
    if (!cert.openBadgeJson && !fetchedBadgeJson) {
      setLoadingBadge(true)
      try {
        await resolveBadgeJson(cert)
      } catch (err) {
        setBadgeError(getApiErrorMessage(err))
        setLoadingBadge(false)
        return
      }
      setLoadingBadge(false)
    }
    setShowJsonLd(true)
  }

  const badgeJsonToDisplay = cert ? (cert.openBadgeJson ?? fetchedBadgeJson) : null

  return (
    <AuthShell wide>
      <div className="w-full rounded-2xl bg-white p-8 shadow-depth ring-1 ring-slate-200/70">
        <div className="mb-6 flex items-center gap-2">
          <ShieldCheck className="text-slate-700" />
          <h1 className="text-xl font-bold text-slate-900">Xác thực chứng chỉ</h1>
        </div>

        <form onSubmit={handleSubmit} className="mb-6 flex gap-2">
          <Input value={code} onChange={(e) => setCode(e.target.value)} placeholder="VD: CERT-ABCD1234" className="flex-1" />
          <Button type="submit">Kiểm tra</Button>
        </form>

        {certQuery.isLoading && <p className="text-sm text-slate-400">Đang kiểm tra...</p>}
        {certQuery.isError && (
          <p className="rounded-md bg-red-50 p-3 text-sm text-red-700">{getApiErrorMessage(certQuery.error)}</p>
        )}
        {cert && (
          <div className="space-y-4">
            <div className={`rounded-xl border p-4 text-sm ${cert.revoked ? 'border-rose-200 bg-rose-50 text-rose-900' : 'border-emerald-200 bg-emerald-50 text-emerald-900'}`}>
              <div className="flex flex-wrap items-start justify-between gap-4">
                <div className="space-y-1.5">
                  <div className="flex flex-wrap items-center gap-2">
                    <p className="font-semibold">
                      {cert.revoked ? 'Chứng chỉ đã thu hồi.' : 'Chứng chỉ hợp lệ.'}
                    </p>
                    {cert.revoked ? (
                      <span className="inline-flex items-center gap-1 rounded-full bg-rose-100 px-2.5 py-0.5 text-xs font-semibold text-rose-800">
                        <ShieldAlert size={13} /> Chứng chỉ đã thu hồi
                      </span>
                    ) : cert.signatureValid === true ? (
                      <span className="inline-flex items-center gap-1 rounded-full bg-emerald-100 px-2.5 py-0.5 text-xs font-semibold text-emerald-800">
                        <ShieldCheck size={13} /> Chữ ký số RS256 hợp lệ
                      </span>
                    ) : cert.signatureValid === false ? (
                      <span className="inline-flex items-center gap-1 rounded-full bg-amber-100 px-2.5 py-0.5 text-xs font-semibold text-amber-800">
                        <ShieldAlert size={13} /> Chữ ký số không hợp lệ
                      </span>
                    ) : null}
                  </div>
                  {cert.revoked && cert.revocationReason && (
                    <p className="text-xs text-rose-800">Lý do: {cert.revocationReason}</p>
                  )}
                  <p>
                    <strong>{cert.studentFullName ?? 'Học viên'}</strong> đã hoàn thành khóa học{' '}
                    <strong>{cert.courseTitle}</strong> ({cert.subjectName}).
                  </p>
                  <div className="flex flex-wrap gap-x-4 gap-y-1 text-xs opacity-85">
                    <span>Cấp ngày {new Date(cert.issuedAt).toLocaleDateString('vi-VN')}</span>
                    <span className="font-mono">Mã: {cert.certificateNumber}</span>
                    {cert.finalPercent != null && (
                      <span className="font-semibold">Điểm tổng kết: {cert.finalPercent}%</span>
                    )}
                    {cert.badgeKid && <span className="font-mono">kid: {cert.badgeKid}</span>}
                  </div>
                </div>
                {qrDataUrl && (
                  <img
                    src={qrDataUrl}
                    alt={`QR xác thực chứng chỉ ${cert.certificateNumber}`}
                    className="h-24 w-24 shrink-0 rounded-lg border border-slate-200 bg-white p-1"
                  />
                )}
              </div>

              <div className="mt-4 flex flex-wrap gap-2">
                <Button type="button" size="sm" variant="secondary" disabled={loadingBadge} onClick={handleDownloadBadgeJson}>
                  <Download size={14} /> Tải Open Badge 3.0 (JSON-LD)
                </Button>
                <Button type="button" size="sm" variant="secondary" disabled={loadingBadge} onClick={handleToggleJsonLd}>
                  <Code2 size={14} /> {showJsonLd ? 'Ẩn JSON-LD' : 'Xem JSON-LD'}
                </Button>
              </div>
            </div>

            {badgeError && (
              <p className="rounded-md bg-red-50 p-3 text-sm text-red-700">{badgeError}</p>
            )}

            {showJsonLd && badgeJsonToDisplay && (
              <div className="rounded-xl border border-slate-200 bg-slate-50 p-3">
                <div className="mb-2 text-xs font-semibold text-slate-600 uppercase">Open Badges 3.0 (JSON-LD)</div>
                <pre className="max-h-72 overflow-auto rounded-lg bg-slate-900 p-3 text-left font-mono text-xs text-slate-100">
                  {JSON.stringify(badgeJsonToDisplay, null, 2)}
                </pre>
              </div>
            )}
          </div>
        )}
      </div>
    </AuthShell>
  )
}
