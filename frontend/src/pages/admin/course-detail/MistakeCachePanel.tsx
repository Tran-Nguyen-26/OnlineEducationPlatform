import { useMemo, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Database, Pencil, Plus, Search, Trash2, X } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type { MistakeCacheEntry } from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { Input } from '../../../components/ui/Input'

export function MistakeCachePanel({ courseId }: { courseId: string }) {
  const queryClient = useQueryClient()
  const [search, setSearch] = useState('')
  const [showCreate, setShowCreate] = useState(false)
  const [newQuestionId, setNewQuestionId] = useState('')
  const [newOptionId, setNewOptionId] = useState('')
  const [newPromptVersion, setNewPromptVersion] = useState('v1')
  const [newExplanation, setNewExplanation] = useState('')
  const [actionError, setActionError] = useState<string | null>(null)

  const [editingId, setEditingId] = useState<string | null>(null)
  const [editExplanation, setEditExplanation] = useState('')

  const cacheQuery = useQuery({
    queryKey: ['courses', courseId, 'mistake-cache'],
    queryFn: () =>
      apiClient.get<MistakeCacheEntry[]>(`/api/admin/courses/${courseId}/mistake-cache`).then((r) => r.data),
  })

  const invalidate = () => {
    queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'mistake-cache'] })
    queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'analytics'] })
  }

  const createMutation = useMutation({
    mutationFn: () =>
      apiClient.post(`/api/admin/courses/${courseId}/mistake-cache`, {
        questionId: newQuestionId.trim(),
        selectedOptionId: newOptionId.trim(),
        promptVersion: newPromptVersion.trim() || 'v1',
        explanation: newExplanation.trim(),
      }),
    onSuccess: () => {
      setActionError(null)
      setShowCreate(false)
      setNewQuestionId('')
      setNewOptionId('')
      setNewPromptVersion('v1')
      setNewExplanation('')
      invalidate()
    },
    onError: (err) => setActionError(getApiErrorMessage(err)),
  })

  const updateMutation = useMutation({
    mutationFn: ({ id, explanation }: { id: string; explanation: string }) =>
      apiClient.put(`/api/admin/courses/${courseId}/mistake-cache/${id}`, { explanation }),
    onSuccess: () => {
      setActionError(null)
      setEditingId(null)
      setEditExplanation('')
      invalidate()
    },
    onError: (err) => setActionError(getApiErrorMessage(err)),
  })

  const deleteMutation = useMutation({
    mutationFn: (id: string) =>
      apiClient.delete(`/api/admin/courses/${courseId}/mistake-cache/${id}`),
    onSuccess: () => {
      setActionError(null)
      invalidate()
    },
    onError: (err) => setActionError(getApiErrorMessage(err)),
  })

  const entries = useMemo(() => {
    const list = cacheQuery.data ?? []
    const q = search.trim().toLowerCase()
    if (!q) return list
    return list.filter((e) =>
      [e.questionText, e.selectedOptionText, e.explanation, e.questionId, e.selectedOptionId, e.model]
        .filter(Boolean)
        .some((v) => String(v).toLowerCase().includes(q)),
    )
  }, [cacheQuery.data, search])

  function handleCreateSubmit(e: FormEvent) {
    e.preventDefault()
    if (!newQuestionId.trim() || !newOptionId.trim() || !newExplanation.trim()) return
    createMutation.mutate()
  }

  return (
    <section className="rounded-xl border border-slate-200 bg-white p-5">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div>
          <h3 className="flex items-center gap-2 text-base font-semibold text-slate-900">
            <Database size={18} className="text-indigo-600" /> Quản lý Mistake Cache (Giải thích lỗi sai)
          </h3>
          <p className="text-xs text-slate-500">
            Biên tập lời giải thích được cache theo cặp (câu hỏi, đáp án sai) để phục vụ học viên tức thì (&lt;50ms).
          </p>
        </div>
        <Button size="sm" variant={showCreate ? 'secondary' : 'primary'} onClick={() => setShowCreate((v) => !v)}>
          {showCreate ? <><X size={14} /> Đóng form</> : <><Plus size={14} /> Thêm giải thích mẫu</>}
        </Button>
      </div>

      {showCreate && (
        <form onSubmit={handleCreateSubmit} className="mb-4 rounded-lg border border-indigo-200 bg-indigo-50/40 p-4 space-y-3">
          <div className="grid gap-3 sm:grid-cols-3">
            <div>
              <label htmlFor="mc-qid" className="mb-1 block text-xs font-medium text-slate-700">Question ID</label>
              <Input
                id="mc-qid"
                required
                value={newQuestionId}
                onChange={(e) => setNewQuestionId(e.target.value)}
                placeholder="UUID câu hỏi"
              />
            </div>
            <div>
              <label htmlFor="mc-oid" className="mb-1 block text-xs font-medium text-slate-700">Selected Option ID</label>
              <Input
                id="mc-oid"
                required
                value={newOptionId}
                onChange={(e) => setNewOptionId(e.target.value)}
                placeholder="UUID đáp án sai"
              />
            </div>
            <div>
              <label htmlFor="mc-ver" className="mb-1 block text-xs font-medium text-slate-700">Prompt Version</label>
              <Input
                id="mc-ver"
                value={newPromptVersion}
                onChange={(e) => setNewPromptVersion(e.target.value)}
                placeholder="v1"
              />
            </div>
          </div>
          <div>
            <label htmlFor="mc-exp" className="mb-1 block text-xs font-medium text-slate-700">Nội dung giải thích (Socratic)</label>
            <textarea
              id="mc-exp"
              required
              rows={3}
              value={newExplanation}
              onChange={(e) => setNewExplanation(e.target.value)}
              placeholder="Nhập giải thích lỗi sai..."
              className="w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm focus:border-indigo-500 focus:outline-none"
            />
          </div>
          <div className="flex justify-end">
            <Button type="submit" size="sm" disabled={createMutation.isPending}>
              {createMutation.isPending ? 'Đang lưu...' : 'Lưu cache'}
            </Button>
          </div>
        </form>
      )}

      <div className="mb-4 flex items-center gap-2">
        <div className="relative flex-1">
          <Search size={15} className="pointer-events-none absolute top-1/2 left-3 -translate-y-1/2 text-slate-400" />
          <Input
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Tìm theo câu hỏi, đáp án sai hoặc nội dung giải thích..."
            className="pl-9"
            aria-label="Tìm kiếm mistake cache"
          />
        </div>
        <span className="text-xs text-slate-500">{entries.length} mục</span>
      </div>

      {actionError && <p className="mb-3 rounded-md bg-red-50 p-2.5 text-sm text-red-700">{actionError}</p>}
      {cacheQuery.isLoading && <p className="text-sm text-slate-400">Đang tải danh sách cache...</p>}
      {cacheQuery.isError && <p className="text-sm text-red-600">{getApiErrorMessage(cacheQuery.error)}</p>}

      {!cacheQuery.isLoading && !cacheQuery.isError && entries.length === 0 && (
        <p className="rounded-lg border border-dashed border-slate-200 p-6 text-center text-sm text-slate-400">
          Chưa có dữ liệu Mistake Cache phù hợp.
        </p>
      )}

      <div className="space-y-3">
        {entries.map((entry) => {
          const isEditing = editingId === entry.id
          return (
            <div key={entry.id} className="rounded-lg border border-slate-200 p-4">
              <div className="mb-2 flex flex-wrap items-start justify-between gap-2">
                <div className="min-w-0 flex-1">
                  <div className="text-sm font-semibold text-slate-900">
                    {entry.questionText ?? `Câu hỏi: ${entry.questionId}`}
                  </div>
                  <div className="mt-0.5 text-xs text-rose-700">
                    Đáp án chọn sai: {entry.selectedOptionText ?? entry.selectedOptionId}
                  </div>
                </div>
                <div className="flex flex-wrap items-center gap-1.5">
                  <span
                    className={`rounded-full px-2 py-0.5 text-[11px] font-semibold ${
                      entry.source === 'ADMIN_EDITED'
                        ? 'bg-indigo-100 text-indigo-700'
                        : 'bg-teal-100 text-teal-700'
                    }`}
                  >
                    {entry.source === 'ADMIN_EDITED' ? 'Admin chỉnh sửa' : 'AI tạo'}
                  </span>
                  <span className="rounded-full bg-slate-100 px-2 py-0.5 font-mono text-[11px] text-slate-600">
                    {entry.promptVersion}
                  </span>
                  <span className="rounded-full bg-amber-50 px-2 py-0.5 text-[11px] font-medium text-amber-800">
                    {entry.hitCount} lượt hit
                  </span>
                </div>
              </div>

              {isEditing ? (
                <div className="mt-2 space-y-2">
                  <textarea
                    aria-label="Chỉnh sửa giải thích"
                    rows={3}
                    value={editExplanation}
                    onChange={(e) => setEditExplanation(e.target.value)}
                    className="w-full rounded-lg border border-indigo-300 px-3 py-2 text-sm focus:border-indigo-500 focus:outline-none"
                  />
                  <div className="flex items-center gap-2">
                    <Button
                      size="sm"
                      disabled={updateMutation.isPending || !editExplanation.trim()}
                      onClick={() => updateMutation.mutate({ id: entry.id, explanation: editExplanation.trim() })}
                    >
                      {updateMutation.isPending ? 'Đang lưu...' : 'Lưu'}
                    </Button>
                    <Button
                      size="sm"
                      variant="secondary"
                      onClick={() => {
                        setEditingId(null)
                        setEditExplanation('')
                      }}
                    >
                      Hủy
                    </Button>
                  </div>
                </div>
              ) : (
                <p className="mt-2 whitespace-pre-wrap rounded-md bg-slate-50 p-3 text-sm text-slate-700">
                  {entry.explanation}
                </p>
              )}

              <div className="mt-3 flex flex-wrap items-center justify-between gap-2 text-xs text-slate-400">
                <div>
                  {entry.model && <span className="mr-3 font-mono">Model: {entry.model}</span>}
                  <span>Cập nhật: {new Date(entry.updatedAt).toLocaleString('vi-VN')}</span>
                </div>
                {!isEditing && (
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      onClick={() => {
                        setEditingId(entry.id)
                        setEditExplanation(entry.explanation)
                      }}
                      className="inline-flex items-center gap-1 rounded border border-slate-200 px-2.5 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
                    >
                      <Pencil size={12} /> Sửa
                    </button>
                    <button
                      type="button"
                      disabled={deleteMutation.isPending}
                      onClick={() => deleteMutation.mutate(entry.id)}
                      className="inline-flex items-center gap-1 rounded border border-rose-200 px-2.5 py-1 text-xs font-medium text-rose-700 hover:bg-rose-50 disabled:opacity-50"
                    >
                      <Trash2 size={12} /> Xóa cache
                    </button>
                  </div>
                )}
              </div>
            </div>
          )
        })}
      </div>
    </section>
  )
}
