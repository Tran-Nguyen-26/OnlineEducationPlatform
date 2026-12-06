import { useEffect, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, useParams } from 'react-router-dom'
import { ArrowLeft, Award, Code2, Download, Printer, ShieldAlert, ShieldCheck } from 'lucide-react'
import QRCode from 'qrcode'
import { apiClient, getApiErrorMessage } from '../../lib/apiClient'
import type { CertificateResponse } from '../../types/api'
import { Button } from '../../components/ui/Button'

export function CertificatePage() {
  const { enrollmentId } = useParams<{ enrollmentId: string }>()
  const [qrDataUrl, setQrDataUrl] = useState('')
  const [showJsonLd, setShowJsonLd] = useState(false)
  const [fetchedBadgeJson, setFetchedBadgeJson] = useState<Record<string, unknown> | null>(null)
  const [badgeError, setBadgeError] = useState<string | null>(null)
  const [loadingBadge, setLoadingBadge] = useState(false)

  const certQuery = useQuery({
    queryKey: ['student', 'enrollments', enrollmentId, 'certificate'],
    queryFn: () => apiClient.get<CertificateResponse>(`/api/enrollments/${enrollmentId}/certificate`).then((r) => r.data),
    enabled: !!enrollmentId,
  })

  const cert = certQuery.data
  const verifyUrl = cert
    ? `${typeof window !== 'undefined' ? window.location.origin : ''}/verify-certificate?code=${encodeURIComponent(cert.certificateNumber)}`
    : ''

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

  if (certQuery.isLoading) return <p className="p-8 text-slate-400">Đang tải...</p>
  if (certQuery.isError) {
    return <p className="p-8 text-red-600">{getApiErrorMessage(certQuery.error)}</p>
  }
  if (!cert) return null

  const badgeJsonToDisplay = cert.openBadgeJson ?? fetchedBadgeJson

  return (
    <div className="min-h-[70vh] print:bg-white print:p-0">
      <div className="mx-auto mb-6 flex max-w-3xl flex-wrap items-center justify-between gap-2 print:hidden">
        <Link to="/student/certificates" className="inline-flex items-center gap-1 text-sm text-slate-500 hover:underline">
          <ArrowLeft size={16} /> Quay lại danh sách chứng chỉ
        </Link>
        <div className="flex flex-wrap items-center gap-2">
          <Button variant="secondary" size="sm" disabled={loadingBadge} onClick={handleDownloadBadgeJson}>
            <Download size={15} /> Tải Open Badge 3.0 (JSON-LD)
          </Button>
          <Button variant="secondary" size="sm" disabled={loadingBadge} onClick={handleToggleJsonLd}>
            <Code2 size={15} /> {showJsonLd ? 'Ẩn JSON-LD' : 'Xem JSON-LD'}
          </Button>
          <Button onClick={() => window.print()}>
            <Printer size={16} /> In / Lưu PDF
          </Button>
        </div>
      </div>

      <div className="mx-auto max-w-3xl rounded-3xl bg-brand-gradient p-1.5 shadow-depth [print-color-adjust:exact] print:rounded-none print:shadow-none">
        <div className="relative overflow-hidden rounded-[1.35rem] bg-white px-8 py-12 text-center sm:px-14 print:rounded-none">
          <div className="pointer-events-none absolute -top-24 -left-24 h-64 w-64 rounded-full bg-indigo-200/50 blur-3xl print:hidden" />
          <div className="pointer-events-none absolute -right-24 -bottom-24 h-64 w-64 rounded-full bg-teal-200/50 blur-3xl print:hidden" />
          <div className="pointer-events-none absolute inset-4 rounded-2xl border border-indigo-200/70" />

          <div className="relative">
            <span className="mx-auto flex h-16 w-16 items-center justify-center rounded-full bg-brand-gradient text-white shadow-lg shadow-indigo-500/30"><Award size={30} /></span>
            <p className="mt-5 text-xs font-semibold tracking-[0.35em] text-indigo-600 uppercase">Chứng chỉ hoàn thành khóa học</p>

            <div className="mt-3 flex flex-wrap items-center justify-center gap-2">
              {cert.revoked ? (
                <span className="inline-flex items-center gap-1.5 rounded-full bg-rose-100 px-3 py-1 text-xs font-semibold text-rose-800">
                  <ShieldAlert size={14} /> Chứng chỉ đã thu hồi
                </span>
              ) : cert.signatureValid === true ? (
                <span className="inline-flex items-center gap-1.5 rounded-full bg-emerald-100 px-3 py-1 text-xs font-semibold text-emerald-800">
                  <ShieldCheck size={14} /> Chữ ký số RS256 hợp lệ
                </span>
              ) : cert.signatureValid === false ? (
                <span className="inline-flex items-center gap-1.5 rounded-full bg-amber-100 px-3 py-1 text-xs font-semibold text-amber-800">
                  <ShieldAlert size={14} /> Chữ ký số không hợp lệ
                </span>
              ) : null}
              {cert.badgeKid && (
                <span className="rounded-full bg-slate-100 px-2.5 py-1 font-mono text-[11px] text-slate-600">
                  kid: {cert.badgeKid}
                </span>
              )}
            </div>

            {cert.revoked && cert.revocationReason && (
              <p className="mt-2 text-xs text-rose-700">Lý do thu hồi: {cert.revocationReason}</p>
            )}

            <p className="mt-6 text-sm text-slate-500">Chứng nhận</p>
            <h1 className="text-brand-gradient mt-2 text-4xl font-extrabold tracking-tight sm:text-5xl">
              {cert.studentFullName ?? cert.studentEmail ?? 'Học viên'}
            </h1>
            <p className="mt-6 text-slate-600">đã hoàn thành xuất sắc khóa học</p>
            <h2 className="mt-2 text-2xl font-bold text-slate-900 sm:text-3xl">{cert.courseTitle}</h2>
            <p className="mt-1 text-sm text-slate-500">Môn: {cert.subjectName}</p>
            {cert.finalPercent != null && (
              <p className="mt-2 text-sm font-semibold text-indigo-700">
                Điểm tổng kết: {cert.finalPercent}%
              </p>
            )}

            <div className="mx-auto mt-10 h-px w-40 bg-gradient-to-r from-transparent via-indigo-300 to-transparent" />

            <div className="mt-6 grid gap-4 text-sm text-slate-600 sm:grid-cols-3 sm:items-end">
              <div className="sm:text-left">
                <div className="text-xs text-slate-400">Ngày cấp</div>
                <div className="font-semibold">{new Date(cert.issuedAt).toLocaleDateString('vi-VN')}</div>
              </div>
              <div className="flex flex-col items-center">
                {qrDataUrl && (
                  <img
                    src={qrDataUrl}
                    alt={`QR xác thực chứng chỉ ${cert.certificateNumber}`}
                    className="mb-2 h-24 w-24 rounded-lg border border-slate-200 bg-white p-1"
                  />
                )}
                <div className="mx-auto mb-1 h-px w-32 bg-slate-300" />
                <div className="text-xs text-slate-400">Online Education Platform</div>
              </div>
              <div className="sm:text-right">
                <div className="text-xs text-slate-400">Số chứng chỉ</div>
                <div className="font-mono font-semibold text-slate-800">{cert.certificateNumber}</div>
              </div>
            </div>
            <p className="mt-8 text-xs text-slate-400">
              Xác thực chứng chỉ này tại {verifyUrl}
            </p>
          </div>
        </div>
      </div>

      {badgeError && (
        <p className="mx-auto mt-4 max-w-3xl rounded-md bg-red-50 p-3 text-sm text-red-700 print:hidden">{badgeError}</p>
      )}

      {showJsonLd && badgeJsonToDisplay && (
        <div className="mx-auto mt-6 max-w-3xl rounded-2xl border border-slate-200 bg-white p-4 shadow-sm print:hidden">
          <div className="mb-2 flex items-center justify-between">
            <span className="text-xs font-semibold tracking-wide text-slate-600 uppercase">Open Badges 3.0 Verifiable Credential (JSON-LD)</span>
            <span className="font-mono text-xs text-slate-400">{cert.certificateNumber}</span>
          </div>
          <pre className="max-h-80 overflow-auto rounded-lg bg-slate-900 p-4 text-left font-mono text-xs text-slate-100">
            {JSON.stringify(badgeJsonToDisplay, null, 2)}
          </pre>
        </div>
      )}
    </div>
  )
}
