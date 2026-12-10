import { useMemo, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowDown, ArrowUp, FolderUp, GripVertical, Pencil, Plus, Trash2 } from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import type { ContentType, ModuleResponse } from '../../../types/api'
import { Button } from '../../../components/ui/Button'
import { Input } from '../../../components/ui/Input'
import { Modal } from '../../../components/ui/Modal'
import { Tooltip } from '../../../components/ui/Tooltip'
import { ModuleItem } from './ModuleItem'
import { AiIndexStatusPanel } from './AiIndexStatusPanel'
import { ImportWorkbenchModal } from './ImportWorkbenchModal'

const EXECUTABLE_EXTENSIONS = new Set([
  'exe', 'bat', 'cmd', 'sh', 'msi', 'dll', 'com', 'scr', 'ps1', 'vbs', 'app', 'dmg', 'pkg', 'jar', 'bin',
])

const IGNORED_NAMES = new Set(['.ds_store', 'thumbs.db', 'desktop.ini'])

export function isIgnoredImportPath(rawPath: string): boolean {
  const normalized = rawPath.replace(/\\/g, '/').trim()
  if (!normalized || normalized.endsWith('/')) return true
  const segments = normalized.split('/').filter(Boolean)
  if (segments.length === 0) return true
  if (segments.some((seg) => seg === '__MACOSX' || seg.startsWith('.'))) return true
  const baseName = segments[segments.length - 1].toLowerCase()
  return IGNORED_NAMES.has(baseName)
}

export function isExecutableFileName(fileName: string): boolean {
  const parts = fileName.toLowerCase().split('.')
  if (parts.length < 2) return false
  return EXECUTABLE_EXTENSIONS.has(parts[parts.length - 1])
}

export function isSubtitleFileName(fileName: string): boolean {
  const ext = fileName.toLowerCase().split('.').pop() ?? ''
  return ext === 'vtt' || ext === 'srt'
}

export function inferContentTypeFromFileName(fileName: string): ContentType | null {
  if (isExecutableFileName(fileName) || isSubtitleFileName(fileName)) return null
  const ext = fileName.toLowerCase().split('.').pop() ?? ''
  if (ext === 'mp4' || ext === 'mov' || ext === 'webm' || ext === 'mkv') return 'VIDEO'
  if (ext === 'pdf') return 'PDF'
  if (ext === 'ppt' || ext === 'pptx') return 'SLIDE'
  if (ext === 'doc' || ext === 'docx') return 'DOCUMENT'
  return 'FILE'
}

function fileStem(fileName: string): string {
  const idx = fileName.lastIndexOf('.')
  return (idx > 0 ? fileName.slice(0, idx) : fileName).toLowerCase()
}

function subtitleBaseStem(fileName: string): string {
  const stem = fileStem(fileName)
  return stem.replace(/\.(vi|en|vn)$/i, '')
}

function naturalCompare(a: string, b: string): number {
  return a.localeCompare(b, undefined, { numeric: true, sensitivity: 'base' })
}

export interface ParsedImportFile<T = { path: string }> {
  id: string
  path: string
  fileName: string
  contentType: ContentType
  isSubtitle: boolean
  item: T
  subtitleItem?: T
  subtitleName?: string
}

export interface ParsedImportLesson<T = { path: string }> {
  id: string
  title: string
  files: ParsedImportFile<T>[]
}

export interface ParsedImportModule<T = { path: string }> {
  id: string
  title: string
  lessons: ParsedImportLesson<T>[]
}

export interface ParsedImportTree<T = { path: string }> {
  modules: ParsedImportModule<T>[]
  unassigned: ParsedImportFile<T>[]
  ignoredPaths: string[]
  strippedExecutables: string[]
}

/**
 * Pure parser for folder/ZIP import paths:
 * - Parses `01_Chuong.../01_Bai.../file` (and strips single wrapper folder when present)
 * - Ignores `__MACOSX`, `.DS_Store`, dotfiles, and system thumbnails
 * - Strips executable files (.exe, .bat, .sh, ...)
 * - Auto-pairs `.mp4` videos with `.vtt`/`.srt` subtitle files in the same lesson
 * - Places top-level or 2-level loose files into `unassigned`
 */
export function parseImportEntries<T extends { path: string }>(
  entries: T[],
  options?: { stripTopFolder?: boolean },
): ParsedImportTree<T> {
  const ignoredPaths: string[] = []
  const strippedExecutables: string[] = []
  const validEntries: { entry: T; segments: string[]; rawPath: string }[] = []

  for (const entry of entries) {
    const rawPath = entry.path.replace(/\\/g, '/').trim()
    if (isIgnoredImportPath(rawPath)) {
      ignoredPaths.push(entry.path)
      continue
    }
    const segments = rawPath.split('/').filter(Boolean)
    const fileName = segments[segments.length - 1]
    if (isExecutableFileName(fileName)) {
      strippedExecutables.push(entry.path)
      continue
    }
    validEntries.push({ entry, segments, rawPath })
  }

  let shouldStripRoot = false
  if (validEntries.length > 0) {
    const firstSegment = validEntries[0].segments[0]
    const allShareRoot = validEntries.every((v) => v.segments.length >= 2 && v.segments[0] === firstSegment)
    const hasFourPlusLevels = validEntries.some((v) => v.segments.length >= 4)
    if (allShareRoot && (options?.stripTopFolder || hasFourPlusLevels)) {
      shouldStripRoot = true
    }
  }

  type LessonBucket = {
    rawEntries: { entry: T; fileName: string; rawPath: string }[]
  }
  const moduleMap = new Map<string, Map<string, LessonBucket>>()
  const unassigned: ParsedImportFile<T>[] = []
  let seq = 0
  const nextId = (prefix: string) => `${prefix}-${++seq}`

  for (const item of validEntries) {
    const segs = shouldStripRoot ? item.segments.slice(1) : item.segments
    const fileName = segs[segs.length - 1]
    if (segs.length < 3) {
      const contentType = inferContentTypeFromFileName(fileName) ?? 'FILE'
      unassigned.push({
        id: nextId('unassigned'),
        path: item.rawPath,
        fileName,
        contentType,
        isSubtitle: isSubtitleFileName(fileName),
        item: item.entry,
      })
      continue
    }

    const moduleTitle = segs[0].trim()
    const lessonTitle = segs[1].trim()
    let lessonMap = moduleMap.get(moduleTitle)
    if (!lessonMap) {
      lessonMap = new Map()
      moduleMap.set(moduleTitle, lessonMap)
    }
    let bucket = lessonMap.get(lessonTitle)
    if (!bucket) {
      bucket = { rawEntries: [] }
      lessonMap.set(lessonTitle, bucket)
    }
    bucket.rawEntries.push({ entry: item.entry, fileName, rawPath: item.rawPath })
  }

  const modules: ParsedImportModule<T>[] = Array.from(moduleMap.entries())
    .sort(([a], [b]) => naturalCompare(a, b))
    .map(([moduleTitle, lessonMap]) => {
      const lessons: ParsedImportLesson<T>[] = Array.from(lessonMap.entries())
        .sort(([a], [b]) => naturalCompare(a, b))
        .map(([lessonTitle, bucket]) => {
          const sorted = [...bucket.rawEntries].sort((a, b) => naturalCompare(a.fileName, b.fileName))
          const subtitleItems = sorted.filter((x) => isSubtitleFileName(x.fileName))
          const contentItems = sorted.filter((x) => !isSubtitleFileName(x.fileName))
          const usedSubtitles = new Set<string>()

          const files: ParsedImportFile<T>[] = contentItems.map((c) => {
            const contentType = inferContentTypeFromFileName(c.fileName) ?? 'FILE'
            let pairedSub: { entry: T; fileName: string; rawPath: string } | undefined
            if (contentType === 'VIDEO') {
              const vStem = fileStem(c.fileName)
              pairedSub = subtitleItems.find(
                (s) => !usedSubtitles.has(s.rawPath) && (fileStem(s.fileName) === vStem || subtitleBaseStem(s.fileName) === vStem),
              )
              if (pairedSub) {
                usedSubtitles.add(pairedSub.rawPath)
              }
            }
            return {
              id: nextId('file'),
              path: c.rawPath,
              fileName: c.fileName,
              contentType,
              isSubtitle: false,
              item: c.entry,
              subtitleItem: pairedSub?.entry,
              subtitleName: pairedSub?.fileName,
            }
          })

          // Fallback: if 1 video without subtitle and 1 remaining subtitle in same lesson, auto-pair them
          const remainingSubs = subtitleItems.filter((s) => !usedSubtitles.has(s.rawPath))
          const videosWithoutSub = files.filter((f) => f.contentType === 'VIDEO' && !f.subtitleItem)
          if (remainingSubs.length === 1 && videosWithoutSub.length === 1) {
            videosWithoutSub[0].subtitleItem = remainingSubs[0].entry
            videosWithoutSub[0].subtitleName = remainingSubs[0].fileName
            usedSubtitles.add(remainingSubs[0].rawPath)
          }

          for (const s of subtitleItems) {
            if (!usedSubtitles.has(s.rawPath)) {
              unassigned.push({
                id: nextId('unassigned'),
                path: s.rawPath,
                fileName: s.fileName,
                contentType: 'FILE',
                isSubtitle: true,
                item: s.entry,
              })
            }
          }

          return {
            id: nextId('lesson'),
            title: lessonTitle,
            files,
          }
        })

      return {
        id: nextId('module'),
        title: moduleTitle,
        lessons,
      }
    })

  return { modules, unassigned, ignoredPaths, strippedExecutables }
}

export function ContentTab({ courseId }: { courseId: string }) {
  const queryClient = useQueryClient()
  const modulesQuery = useQuery({
    queryKey: ['courses', courseId, 'modules'],
    queryFn: () => apiClient.get<ModuleResponse[]>(`/api/admin/courses/${courseId}/modules`).then((r) => r.data),
  })

  const orderedModules = useMemo(
    () => [...(modulesQuery.data ?? [])].sort((a, b) => a.position - b.position),
    [modulesQuery.data],
  )

  const [editing, setEditing] = useState<ModuleResponse | 'new' | null>(null)
  const [title, setTitle] = useState('')
  const [description, setDescription] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [importOpen, setImportOpen] = useState(false)
  const [draggedModuleId, setDraggedModuleId] = useState<string | null>(null)

  function openCreate() {
    setEditing('new')
    setTitle('')
    setDescription('')
    setError(null)
  }

  function openEdit(module: ModuleResponse) {
    setEditing(module)
    setTitle(module.title)
    setDescription(module.description ?? '')
    setError(null)
  }

  const nextPosition = orderedModules.length

  const invalidateModules = () => {
    queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'modules'] })
    queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'publish-validation'] })
  }

  const createMutation = useMutation({
    mutationFn: () =>
      apiClient.post(`/api/admin/courses/${courseId}/modules`, { title, description: description || null, position: nextPosition }),
    onSuccess: () => {
      invalidateModules()
      setEditing(null)
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  const updateMutation = useMutation({
    mutationFn: (module: ModuleResponse) =>
      apiClient.patch(`/api/admin/modules/${module.id}`, { title, description: description || null, position: module.position }),
    onSuccess: () => {
      invalidateModules()
      setEditing(null)
    },
    onError: (err) => setError(getApiErrorMessage(err)),
  })

  const deleteMutation = useMutation({
    mutationFn: (moduleId: string) => apiClient.delete(`/api/admin/modules/${moduleId}`),
    onSuccess: invalidateModules,
    onError: (err) => window.alert(getApiErrorMessage(err)),
  })

  const reorderMutation = useMutation({
    mutationFn: (orderedIds: string[]) =>
      apiClient.patch(`/api/admin/courses/${courseId}/modules/reorder`, { orderedIds }),
    onSuccess: invalidateModules,
    onError: (err) => window.alert(getApiErrorMessage(err)),
  })

  function moveModule(index: number, delta: -1 | 1) {
    const nextIndex = index + delta
    if (nextIndex < 0 || nextIndex >= orderedModules.length) return
    const next = [...orderedModules]
    const [moved] = next.splice(index, 1)
    next.splice(nextIndex, 0, moved)
    reorderMutation.mutate(next.map((m) => m.id))
  }

  function handleModuleDrop(targetId: string) {
    if (!draggedModuleId || draggedModuleId === targetId) {
      setDraggedModuleId(null)
      return
    }
    const fromIdx = orderedModules.findIndex((m) => m.id === draggedModuleId)
    const toIdx = orderedModules.findIndex((m) => m.id === targetId)
    setDraggedModuleId(null)
    if (fromIdx < 0 || toIdx < 0) return
    const next = [...orderedModules]
    const [moved] = next.splice(fromIdx, 1)
    next.splice(toIdx, 0, moved)
    reorderMutation.mutate(next.map((m) => m.id))
  }

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    if (editing === 'new') createMutation.mutate()
    else if (editing) updateMutation.mutate(editing)
  }

  const saving = createMutation.isPending || updateMutation.isPending

  return (
    <div>
      <AiIndexStatusPanel courseId={courseId} />
      <div className="mb-4 flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <p className="text-sm leading-6 text-slate-600">Cấu trúc: Chương (module) → Bài học (lesson) → Nội dung (video/tài liệu/văn bản).</p>
        <div className="flex flex-wrap items-center gap-2 self-start sm:shrink-0">
          <Button size="sm" variant="secondary" onClick={() => setImportOpen(true)}>
            <FolderUp size={16} /> Import thư mục / ZIP
          </Button>
          <Button size="sm" onClick={openCreate}>
            <Plus size={16} /> Thêm chương
          </Button>
        </div>
      </div>

      {modulesQuery.isLoading && <p role="status" className="surface p-6 text-sm text-slate-600">Đang tải nội dung khóa học...</p>}
      {modulesQuery.isError && (
        <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 p-5 text-sm text-rose-800">
          Không thể tải nội dung: {getApiErrorMessage(modulesQuery.error)}
          <Button type="button" variant="secondary" size="sm" className="mt-3 flex" onClick={() => void modulesQuery.refetch()}>Thử lại</Button>
        </div>
      )}
      {orderedModules.length === 0 && !modulesQuery.isLoading && !modulesQuery.isError && (
        <p className="rounded-xl border border-dashed border-slate-300 bg-white p-8 text-center text-sm text-slate-600">
          Chưa có chương nào. Bấm "Thêm chương" hoặc "Import thư mục / ZIP" để bắt đầu soạn nội dung.
        </p>
      )}

      <div className="space-y-3">
        {orderedModules.map((module, idx) => (
          <div
            key={module.id}
            draggable
            onDragStart={() => setDraggedModuleId(module.id)}
            onDragOver={(e) => e.preventDefault()}
            onDrop={() => handleModuleDrop(module.id)}
            onDragEnd={() => setDraggedModuleId(null)}
            className={`rounded-lg border bg-white transition ${
              draggedModuleId === module.id ? 'border-indigo-400 opacity-70' : 'border-slate-200'
            }`}
          >
            <div className="flex items-center justify-between px-4 py-3">
              <div className="flex flex-1 items-center gap-2">
                <Tooltip content="Kéo để sắp xếp chương">
                  <span className="cursor-grab text-slate-300 hover:text-slate-500">
                    <GripVertical size={16} />
                  </span>
                </Tooltip>
                <div className="flex-1">
                  <div className="font-medium text-slate-900">{module.title}</div>
                  {module.description && <div className="text-sm text-slate-500">{module.description}</div>}
                </div>
              </div>
              <div className="flex items-center gap-1">
                <button
                  type="button"
                  disabled={idx === 0 || reorderMutation.isPending}
                  onClick={() => moveModule(idx, -1)}
                  className="p-1 text-slate-400 hover:text-slate-700 disabled:opacity-30"
                  aria-label="Chuyển chương lên"
                >
                  <ArrowUp size={15} />
                </button>
                <button
                  type="button"
                  disabled={idx === orderedModules.length - 1 || reorderMutation.isPending}
                  onClick={() => moveModule(idx, 1)}
                  className="p-1 text-slate-400 hover:text-slate-700 disabled:opacity-30"
                  aria-label="Chuyển chương xuống"
                >
                  <ArrowDown size={15} />
                </button>
                <button onClick={() => openEdit(module)} className="p-1 text-slate-400 hover:text-slate-700" aria-label="Sửa">
                  <Pencil size={16} />
                </button>
                <button
                  onClick={() => deleteMutation.mutate(module.id)}
                  className="p-1 text-slate-400 hover:text-red-600"
                  aria-label="Xóa"
                >
                  <Trash2 size={16} />
                </button>
              </div>
            </div>
            <ModuleItem module={module} courseId={courseId} />
          </div>
        ))}
      </div>

      <Modal title={editing === 'new' ? 'Thêm chương' : 'Sửa chương'} open={editing !== null} onClose={() => setEditing(null)}>
        <form onSubmit={handleSubmit}>
          <label className="mb-1 block text-sm font-medium text-slate-700">Tên chương</label>
          <Input required value={title} onChange={(e) => setTitle(e.target.value)} className="mb-4" />
          <label className="mb-1 block text-sm font-medium text-slate-700">Mô tả</label>
          <Input value={description} onChange={(e) => setDescription(e.target.value)} className="mb-4" />
          {error && <p className="mb-4 text-sm text-red-600">{error}</p>}
          <div className="flex justify-end gap-2">
            <Button type="button" variant="secondary" onClick={() => setEditing(null)}>
              Hủy
            </Button>
            <Button type="submit" disabled={saving}>
              {saving ? 'Đang lưu...' : 'Lưu'}
            </Button>
          </div>
        </form>
      </Modal>

      <ImportWorkbenchModal
        courseId={courseId}
        open={importOpen}
        onClose={() => setImportOpen(false)}
        onImported={invalidateModules}
      />
    </div>
  )
}
