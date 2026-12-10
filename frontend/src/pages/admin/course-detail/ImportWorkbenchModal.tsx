import { useEffect, useMemo, useRef, useState } from 'react'
import { Tooltip } from '../../../components/ui/Tooltip'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { BlobReader, Uint8ArrayWriter, ZipReader, type Entry } from '@zip.js/zip.js'
import {
  AlertTriangle,
  Check,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Copy,
  Download,
  FileArchive,
  FolderOpen,
  RefreshCw,
  Subtitles,
  Trash2,
  Upload,
} from 'lucide-react'
import { apiClient, getApiErrorMessage } from '../../../lib/apiClient'
import { SAMPLE_TREE_TEXT, downloadSampleCourseZip } from '../../../lib/sampleCourseZip'
import { uploadWithProgress } from '../../../lib/uploadWithProgress'
import type {
  ContentType,
  ImportStructureRequest,
  ImportStructureResponse,
  LearningOutcomeResponse,
  LessonContentResponse,
  LessonResponse,
  ModuleResponse,
  UploadUrlResponse,
} from '../../../types/api'
import { Modal } from '../../../components/ui/Modal'
import { Button } from '../../../components/ui/Button'
import { Input } from '../../../components/ui/Input'
import { parseImportEntries, type ParsedImportFile, type ParsedImportModule } from './ContentTab'

const ZIP_WARN_BYTES = 500 * 1024 * 1024

interface ImportFileSource {
  name: string
  size: number
  isLazyZip: boolean
  loadBlob: () => Promise<Blob>
}

interface FileEntry {
  path: string
  source: ImportFileSource
}

interface EditableFile {
  id: string
  source: ImportFileSource
  fileName: string
  contentType: ContentType
  isSubtitle: boolean
  subtitleSource?: ImportFileSource
  subtitleName?: string
}

interface EditableLesson {
  id: string
  title: string
  required: boolean
  learningOutcomeCode: string
  files: EditableFile[]
}

interface EditableModule {
  id: string
  title: string
  lessons: EditableLesson[]
}

interface UploadTask {
  id: string
  contentId: string
  lessonTitle: string
  fileName: string
  source: ImportFileSource
  contentType: ContentType
  subtitleSource?: ImportFileSource
  status: 'pending' | 'extracting' | 'uploading' | 'done' | 'error'
  percent: number
  error?: string
}

function guessMime(name: string, contentType?: ContentType): string {
  const ext = name.toLowerCase().split('.').pop() ?? ''
  if (ext === 'mp4' || contentType === 'VIDEO') return 'video/mp4'
  if (ext === 'pdf' || contentType === 'PDF') return 'application/pdf'
  if (ext === 'vtt') return 'text/vtt'
  if (ext === 'srt') return 'text/plain'
  if (ext === 'md') return 'text/markdown'
  if (ext === 'json') return 'application/json'
  if (ext === 'docx') return 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'
  if (ext === 'pptx') return 'application/vnd.openxmlformats-officedocument.presentationml.presentation'
  return 'application/octet-stream'
}

function toEditableTree(
  parsedModules: ParsedImportModule<FileEntry>[],
  parsedUnassigned: ParsedImportFile<FileEntry>[],
): { modules: EditableModule[]; unassigned: EditableFile[] } {
  return {
    modules: parsedModules.map((m) => ({
      id: m.id,
      title: m.title,
      lessons: m.lessons.map((l) => ({
        id: l.id,
        title: l.title,
        required: true,
        learningOutcomeCode: '',
        files: l.files.map((f) => ({
          id: f.id,
          source: f.item.source,
          fileName: f.fileName,
          contentType: f.contentType,
          isSubtitle: f.isSubtitle,
          subtitleSource: f.subtitleItem?.source,
          subtitleName: f.subtitleName,
        })),
      })),
    })),
    unassigned: parsedUnassigned.map((f) => ({
      id: f.id,
      source: f.item.source,
      fileName: f.fileName,
      contentType: f.contentType,
      isSubtitle: f.isSubtitle,
    })),
  }
}

export function ImportWorkbenchModal({
  courseId,
  open,
  onClose,
  onImported,
}: {
  courseId: string
  open: boolean
  onClose: () => void
  onImported?: () => void
}) {
  const queryClient = useQueryClient()
  const folderRef = useRef<HTMLInputElement>(null)
  const zipRef = useRef<HTMLInputElement>(null)
  const zipReaderRef = useRef<ZipReader<Blob> | null>(null)

  async function closeZipReader() {
    const reader = zipReaderRef.current
    zipReaderRef.current = null
    if (reader) {
      try {
        await reader.close()
      } catch {
        // Ignore close error on already-closed ZipReader
      }
    }
  }

  useEffect(() => {
    if (!open) {
      void closeZipReader()
    }
    return () => {
      void closeZipReader()
    }
  }, [open])

  const outcomesQuery = useQuery({
    queryKey: ['courses', courseId, 'learning-outcomes'],
    queryFn: () =>
      apiClient.get<LearningOutcomeResponse[]>(`/api/admin/courses/${courseId}/learning-outcomes`).then((r) => r.data),
    enabled: open,
  })

  const [modules, setModules] = useState<EditableModule[]>([])
  const [unassigned, setUnassigned] = useState<EditableFile[]>([])
  const [strippedCount, setStrippedCount] = useState(0)
  const [ignoredCount, setIgnoredCount] = useState(0)
  const [zipWarning, setZipWarning] = useState<string | null>(null)
  const [parseError, setParseError] = useState<string | null>(null)
  const [extracting, setExtracting] = useState(false)
  const [guideOpen, setGuideOpen] = useState(true)
  const [copiedSample, setCopiedSample] = useState(false)

  // Move unassigned item target
  const [moveTargets, setMoveTargets] = useState<Record<string, string>>({})

  // Execution state
  const [importing, setImporting] = useState(false)
  const [importError, setImportError] = useState<string | null>(null)
  const [structureResult, setStructureResult] = useState<ImportStructureResponse | null>(null)
  const [tasks, setTasks] = useState<UploadTask[]>([])

  const allLessonTargets = useMemo(
    () =>
      modules.flatMap((m) =>
        m.lessons.map((l) => ({
          key: `${m.id}::${l.id}`,
          moduleId: m.id,
          lessonId: l.id,
          label: `${m.title} › ${l.title}`,
        })),
      ),
    [modules],
  )

  function applyParsed(entries: FileEntry[], stripTopFolder: boolean) {
    const parsed = parseImportEntries(entries, { stripTopFolder })
    const editable = toEditableTree(parsed.modules, parsed.unassigned)
    setModules(editable.modules)
    setUnassigned(editable.unassigned)
    setStrippedCount(parsed.strippedExecutables.length)
    setIgnoredCount(parsed.ignoredPaths.length)
    setMoveTargets({})
    setTasks([])
    setStructureResult(null)
    setImportError(null)
    setParseError(null)
    setGuideOpen(false)
  }

  async function handleCopySample() {
    try {
      await navigator.clipboard?.writeText(SAMPLE_TREE_TEXT)
      setCopiedSample(true)
      window.setTimeout(() => setCopiedSample(false), 2000)
    } catch {
      // Clipboard unavailable in restricted browser context
    }
  }

  function handleFolderSelect(fileList: FileList | null) {
    if (!fileList || fileList.length === 0) return
    void closeZipReader()
    setZipWarning(null)
    const entries: FileEntry[] = Array.from(fileList).map((file) => ({
      path: (file as File & { webkitRelativePath?: string }).webkitRelativePath || file.name,
      source: {
        name: file.name,
        size: file.size,
        isLazyZip: false,
        loadBlob: async () => file,
      },
    }))
    applyParsed(entries, true)
  }

  async function handleZipSelect(zipFile: File | null) {
    if (!zipFile) return
    setParseError(null)
    if (zipFile.size > ZIP_WARN_BYTES) {
      setZipWarning(
        `Tệp ZIP có kích thước ${(zipFile.size / (1024 * 1024)).toFixed(0)} MB (> 500 MB). Hệ thống sẽ chỉ đọc mục lục trước và giải nén lần lượt từng tệp khi tải lên để tiết kiệm RAM.`,
      )
    } else {
      setZipWarning(null)
    }

    setExtracting(true)
    await closeZipReader()
    try {
      const reader = new ZipReader(new BlobReader(zipFile), { useWebWorkers: false })
      zipReaderRef.current = reader
      const zipEntries: Entry[] = await reader.getEntries()
      const entries: FileEntry[] = []
      for (const entry of zipEntries) {
        if (entry.directory || typeof entry.getData !== 'function') continue
        const entryPath = entry.filename
        const baseName = entryPath.split('/').filter(Boolean).pop() ?? entryPath
        const mime = guessMime(baseName)
        const targetEntry = entry
        entries.push({
          path: entryPath,
          source: {
            name: baseName,
            size: entry.uncompressedSize,
            isLazyZip: true,
            loadBlob: async () => {
              const bytes = await targetEntry.getData!(new Uint8ArrayWriter())
              const copy = new Uint8Array(bytes.byteLength)
              copy.set(bytes)
              return new File([copy], baseName, { type: mime })
            },
          },
        })
      }
      applyParsed(entries, false)
    } catch (err) {
      await closeZipReader()
      setParseError(err instanceof Error ? err.message : 'Không thể đọc mục lục tệp ZIP.')
    } finally {
      setExtracting(false)
    }
  }

  function assignUnassignedFile(fileId: string) {
    const fileItem = unassigned.find((u) => u.id === fileId)
    const targetKey = moveTargets[fileId] || allLessonTargets[0]?.key
    if (!fileItem || !targetKey) return
    const [targetModId, targetLesId] = targetKey.split('::')

    setModules((prev) =>
      prev.map((m) =>
        m.id !== targetModId
          ? m
          : {
              ...m,
              lessons: m.lessons.map((l) => {
                if (l.id !== targetLesId) return l
                if (fileItem.isSubtitle) {
                  const firstVideo = l.files.find((f) => f.contentType === 'VIDEO' && !f.subtitleSource) ?? l.files.find((f) => f.contentType === 'VIDEO')
                  if (firstVideo) {
                    return {
                      ...l,
                      files: l.files.map((f) =>
                        f.id === firstVideo.id
                          ? { ...f, subtitleSource: fileItem.source, subtitleName: fileItem.fileName }
                          : f,
                      ),
                    }
                  }
                }
                return { ...l, files: [...l.files, fileItem] }
              }),
            },
      ),
    )
    setUnassigned((prev) => prev.filter((u) => u.id !== fileId))
  }

  async function executeSingleTask(task: UploadTask): Promise<void> {
    setTasks((prev) =>
      prev.map((t) =>
        t.id === task.id
          ? { ...t, status: task.source.isLazyZip ? 'extracting' : 'uploading', percent: 0, error: undefined }
          : t,
      ),
    )
    try {
      const blob = await task.source.loadBlob()
      setTasks((prev) => prev.map((t) => (t.id === task.id ? { ...t, status: 'uploading', percent: 0 } : t)))

      const mimeType = guessMime(task.source.name, task.contentType)
      const { data: up } = await apiClient.post<UploadUrlResponse>(`/api/admin/lesson-contents/${task.contentId}/upload-url`, {
        fileName: task.source.name,
        mimeType,
        fileSize: blob.size,
      })
      await uploadWithProgress(up.uploadUrl, blob, mimeType, (info) => {
        setTasks((prev) => prev.map((t) => (t.id === task.id ? { ...t, percent: info.percent } : t)))
      })
      await apiClient.post(`/api/admin/lesson-contents/${task.contentId}/complete-upload`, {
        fileSize: blob.size,
      })

      if (task.subtitleSource) {
        const subBlob = await task.subtitleSource.loadBlob()
        const subMime = guessMime(task.subtitleSource.name)
        const { data: subUp } = await apiClient.post<UploadUrlResponse>(
          `/api/admin/lesson-contents/${task.contentId}/subtitle/upload-url`,
          {
            fileName: task.subtitleSource.name,
            mimeType: subMime,
            fileSize: subBlob.size,
          },
        )
        await uploadWithProgress(subUp.uploadUrl, subBlob, subMime)
        await apiClient.post(`/api/admin/lesson-contents/${task.contentId}/subtitle/complete-upload`, {
          objectKey: subUp.objectKey,
          fileName: task.subtitleSource.name,
          fileSize: subBlob.size,
        })
      }

      setTasks((prev) => prev.map((t) => (t.id === task.id ? { ...t, status: 'done', percent: 100 } : t)))
    } catch (err) {
      const msg = err instanceof Error && !('isAxiosError' in err) ? err.message : getApiErrorMessage(err)
      setTasks((prev) => prev.map((t) => (t.id === task.id ? { ...t, status: 'error', error: msg } : t)))
    }
  }

  async function runQueue(queueTasks: UploadTask[]) {
    let cursor = 0
    const hasLazyZip = queueTasks.some((t) => t.source.isLazyZip)
    const concurrency = hasLazyZip ? 1 : Math.min(2, queueTasks.length)
    const workers = Array.from({ length: concurrency }, async () => {
      while (cursor < queueTasks.length) {
        const current = queueTasks[cursor++]
        if (current) {
          await executeSingleTask(current)
        }
      }
    })
    await Promise.all(workers)
  }

  async function handleStartImport() {
    if (modules.length === 0) return
    setImporting(true)
    setImportError(null)
    try {
      const requestBody: ImportStructureRequest = {
        modules: modules.map((m, mIdx) => ({
          title: m.title.trim(),
          position: mIdx,
          lessons: m.lessons.map((l, lIdx) => ({
            title: l.title.trim(),
            position: lIdx,
            required: l.required,
            learningOutcomeCode: l.learningOutcomeCode || null,
          })),
        })),
      }
      const { data: res } = await apiClient.post<ImportStructureResponse>(
        `/api/admin/courses/${courseId}/import-structure`,
        requestBody,
      )
      setStructureResult(res)

      // Fetch created modules & lessons to resolve real lessonIds
      const serverModules = await apiClient
        .get<ModuleResponse[]>(`/api/admin/courses/${courseId}/modules`)
        .then((r) => r.data)

      const lessonIdMap = new Map<string, string>()
      for (const sm of serverModules) {
        const serverLessons = await apiClient
          .get<LessonResponse[]>(`/api/admin/modules/${sm.id}/lessons`)
          .then((r) => r.data)
        for (const sl of serverLessons) {
          lessonIdMap.set(`${sm.title.trim()}::${sl.title.trim()}`, sl.id)
        }
      }

      const createdTasks: UploadTask[] = []
      for (const m of modules) {
        for (const l of m.lessons) {
          const realLessonId = lessonIdMap.get(`${m.title.trim()}::${l.title.trim()}`)
          if (!realLessonId) continue
          for (let fIdx = 0; fIdx < l.files.length; fIdx++) {
            const f = l.files[fIdx]
            const { data: content } = await apiClient.post<LessonContentResponse>(
              `/api/admin/lessons/${realLessonId}/contents`,
              {
                contentType: f.contentType,
                title: f.fileName.replace(/\.[^.]+$/, ''),
                position: fIdx,
              },
            )
            createdTasks.push({
              id: `${content.id}`,
              contentId: content.id,
              lessonTitle: `${m.title} › ${l.title}`,
              fileName: f.fileName,
              source: f.source,
              contentType: f.contentType,
              subtitleSource: f.subtitleSource,
              status: 'pending',
              percent: 0,
            })
          }
        }
      }

      setTasks(createdTasks)
      if (createdTasks.length > 0) {
        await runQueue(createdTasks)
      }

      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'modules'] })
      queryClient.invalidateQueries({ queryKey: ['modules'] })
      queryClient.invalidateQueries({ queryKey: ['lessons'] })
      queryClient.invalidateQueries({ queryKey: ['courses', courseId, 'publish-validation'] })
      onImported?.()
    } catch (err) {
      setImportError(getApiErrorMessage(err))
    } finally {
      setImporting(false)
    }
  }

  async function retryTask(task: UploadTask) {
    await executeSingleTask(task)
    queryClient.invalidateQueries({ queryKey: ['lessons'] })
  }

  async function retryAllFailed() {
    const failed = tasks.filter((t) => t.status === 'error')
    if (failed.length === 0) return
    await runQueue(failed)
    queryClient.invalidateQueries({ queryKey: ['lessons'] })
  }

  const folderInputProps = { webkitdirectory: '', directory: '' } as Record<string, string>
  const doneCount = tasks.filter((t) => t.status === 'done').length
  const failedCount = tasks.filter((t) => t.status === 'error').length

  return (
    <Modal title="Import giáo trình từ thư mục / tệp ZIP" open={open} onClose={onClose} size="2xl">
      <div className="max-h-[78vh] space-y-4 overflow-y-auto pr-1">
        <div className="rounded-lg border border-slate-200 bg-slate-50 text-xs text-slate-700">
          <div className="flex flex-wrap items-center justify-between gap-2 px-3 py-2.5">
            <button
              type="button"
              onClick={() => setGuideOpen((v) => !v)}
              className="flex items-center gap-1.5 font-semibold text-slate-800 hover:text-indigo-700"
            >
              {guideOpen ? <ChevronUp size={15} /> : <ChevronDown size={15} />}
              Hướng dẫn đặt tên thư mục / file .ZIP
            </button>
            <div className="flex flex-wrap items-center gap-2">
              <Button
                type="button"
                size="sm"
                variant="secondary"
                onClick={() => downloadSampleCourseZip()}
              >
                <Download size={14} /> Tải file ZIP mẫu
              </Button>
              <Button
                type="button"
                size="sm"
                variant="secondary"
                onClick={() => void handleCopySample()}
              >
                {copiedSample ? <Check size={14} className="text-emerald-600" /> : <Copy size={14} />}
                {copiedSample ? 'Đã sao chép' : 'Sao chép cấu trúc mẫu'}
              </Button>
            </div>
          </div>

          {guideOpen && (
            <div className="space-y-2.5 border-t border-slate-200 bg-white/80 px-3 py-3">
              <pre className="overflow-x-auto rounded-md bg-slate-900 p-3 font-mono text-[11px] leading-relaxed text-slate-100">
                {SAMPLE_TREE_TEXT}
              </pre>
              <ol className="list-inside list-decimal space-y-1 text-slate-600">
                <li>
                  Dùng tiền tố số <code>01_</code>, <code>02_</code> ở tên Chương, Bài học và Tệp để hệ thống sắp xếp đúng thứ tự (hỗ trợ <code>01, 02, ..., 10</code>).
                </li>
                <li>
                  Giữ đúng 3 tầng <code>Chương / Bài học / Tệp</code> (có thể bọc thêm 1 thư mục gốc tên khóa học); tệp nằm sai tầng sẽ vào khay <strong>Tệp chưa phân loại</strong> để bạn gán lại.
                </li>
                <li>
                  Phụ đề <code>.vtt</code>/<code>.srt</code> đặt cạnh video có cùng tên gốc (ví dụ <code>01_bai_giang.mp4</code> ↔ <code>01_bai_giang.vtt</code> hoặc <code>.vi.srt</code>) sẽ tự động ghép cặp.
                </li>
                <li>
                  Giới hạn: Video <code>.mp4/.mov/.webm/.mkv</code> ≤ 2 GB · Tài liệu <code>.pdf/.docx/.pptx</code> ≤ 20 MB · Phụ đề <code>.vtt/.srt</code> &amp; <code>.md/.json</code> ≤ 5 MB (tự bỏ <code>__MACOSX</code>, <code>.DS_Store</code> và chặn tệp thực thi).
                </li>
                <li>
                  Hệ thống chỉ đọc mục lục tệp <code>.zip</code> trước và giải nén lần lượt từng tệp khi tải lên để tiết kiệm RAM; nếu khóa học có nhiều video nặng hãy ưu tiên <strong>Chọn thư mục</strong> để không cần nén.
                </li>
              </ol>
            </div>
          )}
        </div>

        <div className="flex flex-wrap items-center gap-3">
          <Button type="button" size="sm" variant="secondary" disabled={importing || extracting} onClick={() => folderRef.current?.click()}>
            <FolderOpen size={15} /> Chọn thư mục
          </Button>
          <Button type="button" size="sm" variant="secondary" disabled={importing || extracting} onClick={() => zipRef.current?.click()}>
            <FileArchive size={15} /> Chọn tệp .ZIP
          </Button>
          <input
            ref={folderRef}
            type="file"
            multiple
            {...folderInputProps}
            className="hidden"
            onChange={(e) => {
              handleFolderSelect(e.target.files)
              e.target.value = ''
            }}
          />
          <input
            ref={zipRef}
            type="file"
            accept=".zip,application/zip"
            className="hidden"
            onChange={(e) => {
              void handleZipSelect(e.target.files?.[0] ?? null)
              e.target.value = ''
            }}
          />
          {extracting && <span className="text-xs text-indigo-600">Đang đọc mục lục tệp ZIP...</span>}
          {(strippedCount > 0 || ignoredCount > 0) && (
            <span className="text-xs text-slate-500">
              Đã lọc bỏ {ignoredCount} tệp hệ thống{strippedCount > 0 ? ` · ${strippedCount} tệp thực thi không an toàn` : ''}
            </span>
          )}
        </div>

        {zipWarning && (
          <div className="flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-800">
            <AlertTriangle size={15} className="mt-0.5 shrink-0" />
            <span>{zipWarning}</span>
          </div>
        )}
        {parseError && <p className="text-sm text-rose-600">{parseError}</p>}

        {/* Editable Modules -> Lessons -> Files Preview */}
        {modules.length > 0 && tasks.length === 0 && (
          <div className="space-y-3">
            <h3 className="text-sm font-semibold text-slate-800">Xem trước cấu trúc ({modules.length} chương)</h3>
            {modules.map((m) => (
              <div key={m.id} className="rounded-lg border border-slate-200 bg-white p-3">
                <div className="mb-2 flex items-center gap-2">
                  <Input
                    value={m.title}
                    onChange={(e) =>
                      setModules((prev) => prev.map((x) => (x.id === m.id ? { ...x, title: e.target.value } : x)))
                    }
                    className="h-8 flex-1 text-sm font-semibold"
                    aria-label="Tên chương"
                  />
                  <Tooltip content="Xóa chương khỏi bản import">
                    <button
                      type="button"
                      onClick={() => setModules((prev) => prev.filter((x) => x.id !== m.id))}
                      className="p-1 text-slate-400 hover:text-rose-600"
                    >
                      <Trash2 size={15} />
                    </button>
                  </Tooltip>
                </div>

                <div className="space-y-2 pl-3">
                  {m.lessons.map((l) => (
                    <div key={l.id} className="rounded border border-slate-100 bg-slate-50 p-2.5">
                      <div className="mb-2 flex flex-wrap items-center gap-2">
                        <Input
                          value={l.title}
                          onChange={(e) =>
                            setModules((prev) =>
                              prev.map((mod) =>
                                mod.id !== m.id
                                  ? mod
                                  : {
                                      ...mod,
                                      lessons: mod.lessons.map((les) =>
                                        les.id === l.id ? { ...les, title: e.target.value } : les,
                                      ),
                                    },
                              ),
                            )
                          }
                          className="h-8 min-w-44 flex-1 text-xs font-medium"
                          aria-label="Tên bài học"
                        />
                        {outcomesQuery.data && outcomesQuery.data.length > 0 && (
                          <select
                            value={l.learningOutcomeCode}
                            onChange={(e) =>
                              setModules((prev) =>
                                prev.map((mod) =>
                                  mod.id !== m.id
                                    ? mod
                                    : {
                                        ...mod,
                                        lessons: mod.lessons.map((les) =>
                                          les.id === l.id ? { ...les, learningOutcomeCode: e.target.value } : les,
                                        ),
                                      },
                                ),
                              )
                            }
                            className="h-8 rounded-md border border-slate-300 bg-white px-2 text-xs"
                          >
                            <option value="">LO (tùy chọn)</option>
                            {outcomesQuery.data.map((lo) => (
                              <option key={lo.id} value={lo.code}>
                                {lo.code}
                              </option>
                            ))}
                          </select>
                        )}
                        <label className="flex items-center gap-1 text-xs text-slate-600">
                          <input
                            type="checkbox"
                            checked={l.required}
                            onChange={(e) =>
                              setModules((prev) =>
                                prev.map((mod) =>
                                  mod.id !== m.id
                                    ? mod
                                    : {
                                        ...mod,
                                        lessons: mod.lessons.map((les) =>
                                          les.id === l.id ? { ...les, required: e.target.checked } : les,
                                        ),
                                      },
                                ),
                              )
                            }
                          />
                          Bắt buộc
                        </label>
                        <Tooltip content="Xóa bài học">
                        <button
                          type="button"
                          onClick={() =>
                            setModules((prev) =>
                              prev.map((mod) =>
                                mod.id !== m.id
                                  ? mod
                                  : { ...mod, lessons: mod.lessons.filter((les) => les.id !== l.id) },
                              ),
                            )
                          }
                          className="p-1 text-slate-400 hover:text-rose-600"
                        >
                          <Trash2 size={14} />
                        </button>
                        </Tooltip>
                      </div>

                      <ul className="space-y-1 text-xs text-slate-600">
                        {l.files.map((f) => (
                          <li key={f.id} className="flex items-center justify-between gap-2 rounded bg-white px-2 py-1">
                            <span className="flex items-center gap-1.5 truncate">
                              <span className="rounded bg-slate-100 px-1.5 py-0.5 text-[10px] font-semibold text-slate-700">
                                {f.contentType}
                              </span>
                              <span className="truncate">{f.fileName}</span>
                              {f.subtitleName && (
                                <span className="inline-flex items-center gap-1 rounded bg-emerald-50 px-1.5 py-0.5 text-[10px] text-emerald-700">
                                  <Subtitles size={10} /> {f.subtitleName}
                                </span>
                              )}
                            </span>
                            <button
                              type="button"
                              onClick={() =>
                                setModules((prev) =>
                                  prev.map((mod) =>
                                    mod.id !== m.id
                                      ? mod
                                      : {
                                          ...mod,
                                          lessons: mod.lessons.map((les) =>
                                            les.id !== l.id
                                              ? les
                                              : { ...les, files: les.files.filter((x) => x.id !== f.id) },
                                          ),
                                        },
                                  ),
                                )
                              }
                              className="text-slate-400 hover:text-rose-600"
                            >
                              <Trash2 size={12} />
                            </button>
                          </li>
                        ))}
                        {l.files.length === 0 && <li className="text-slate-400">Chưa có tệp nào trong bài này.</li>}
                      </ul>
                    </div>
                  ))}
                </div>
              </div>
            ))}
          </div>
        )}

        {/* Unassigned Files Tray */}
        {unassigned.length > 0 && tasks.length === 0 && (
          <div className="rounded-lg border border-amber-200 bg-amber-50/60 p-3">
            <h3 className="mb-2 text-sm font-semibold text-amber-900">
              Tệp chưa phân loại ({unassigned.length})
            </h3>
            <p className="mb-2 text-xs text-amber-800">
              Các tệp không nằm trong cấu trúc <code>Chương/Bài/Tệp</code> (hoặc phụ đề chưa ghép cặp). Chọn bài học đích để chuyển vào.
            </p>
            <div className="space-y-2">
              {unassigned.map((u) => (
                <div key={u.id} className="flex flex-wrap items-center justify-between gap-2 rounded bg-white px-2.5 py-1.5 text-xs">
                  <span className="truncate font-medium text-slate-700">
                    {u.fileName} {u.isSubtitle ? '(Phụ đề)' : `(${u.contentType})`}
                  </span>
                  <div className="flex items-center gap-2">
                    <select
                      value={moveTargets[u.id] ?? allLessonTargets[0]?.key ?? ''}
                      onChange={(e) => setMoveTargets((prev) => ({ ...prev, [u.id]: e.target.value }))}
                      className="h-7 max-w-60 rounded border border-slate-300 px-2 text-xs"
                    >
                      {allLessonTargets.map((t) => (
                        <option key={t.key} value={t.key}>
                          {t.label}
                        </option>
                      ))}
                    </select>
                    <Button
                      type="button"
                      size="sm"
                      variant="secondary"
                      disabled={allLessonTargets.length === 0}
                      onClick={() => assignUnassignedFile(u.id)}
                    >
                      Chuyển vào bài
                    </Button>
                    <Tooltip content="Bỏ qua tệp">
                    <button
                      type="button"
                      onClick={() => setUnassigned((prev) => prev.filter((x) => x.id !== u.id))}
                      className="text-slate-400 hover:text-rose-600"
                    >
                      <Trash2 size={13} />
                    </button>
                    </Tooltip>
                  </div>
                </div>
              ))}
            </div>
          </div>
        )}

        {/* Upload Queue Progress */}
        {tasks.length > 0 && (
          <div className="space-y-2 rounded-lg border border-slate-200 bg-slate-50 p-3">
            <div className="flex items-center justify-between">
              <div className="text-sm font-semibold text-slate-900">
                Tiến độ tải lên: {doneCount}/{tasks.length} tệp hoàn tất
                {structureResult && (
                  <span className="ml-2 text-xs font-normal text-slate-500">
                    (Tạo mới {structureResult.createdModules} chương, {structureResult.createdLessons} bài học)
                  </span>
                )}
              </div>
              {failedCount > 0 && (
                <Button type="button" size="sm" variant="secondary" onClick={retryAllFailed}>
                  <RefreshCw size={13} /> Thử lại {failedCount} lỗi
                </Button>
              )}
            </div>
            <div className="max-h-60 space-y-1.5 overflow-y-auto">
              {tasks.map((task) => (
                <div key={task.id} className="rounded border border-slate-200 bg-white px-3 py-2 text-xs">
                  <div className="flex items-center justify-between gap-2">
                    <span className="truncate font-medium text-slate-800">
                      {task.lessonTitle} · {task.fileName}
                    </span>
                    <span className="shrink-0">
                      {task.status === 'done' && (
                        <span className="inline-flex items-center gap-1 font-medium text-emerald-700">
                          <CheckCircle2 size={13} /> Hoàn tất
                        </span>
                      )}
                      {task.status === 'extracting' && <span className="text-amber-600">Đang giải nén...</span>}
                      {task.status === 'uploading' && <span className="text-indigo-700">{task.percent}%</span>}
                      {task.status === 'pending' && <span className="text-slate-400">Đang chờ</span>}
                      {task.status === 'error' && (
                        <button
                          type="button"
                          onClick={() => void retryTask(task)}
                          className="inline-flex items-center gap-1 font-medium text-rose-600 hover:underline"
                        >
                          <RefreshCw size={12} /> Thử lại
                        </button>
                      )}
                    </span>
                  </div>
                  {task.status === 'uploading' && (
                    <div className="mt-1 h-1.5 w-full overflow-hidden rounded-full bg-slate-200">
                      <div className="h-full bg-indigo-600 transition-all" style={{ width: `${task.percent}%` }} />
                    </div>
                  )}
                  {task.error && <p className="mt-1 text-rose-600">{task.error}</p>}
                </div>
              ))}
            </div>
          </div>
        )}

        {importError && <p className="text-sm text-rose-600">{importError}</p>}

        <div className="flex justify-end gap-2 border-t border-slate-100 pt-3">
          <Button type="button" variant="secondary" onClick={onClose} disabled={importing}>
            Đóng
          </Button>
          {tasks.length === 0 && (
            <Button type="button" disabled={modules.length === 0 || importing || extracting} onClick={() => void handleStartImport()}>
              <Upload size={15} /> {importing ? 'Đang import...' : 'Bắt đầu Import & Tải lên'}
            </Button>
          )}
        </div>
      </div>
    </Modal>
  )
}
