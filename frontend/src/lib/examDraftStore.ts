import { apiClient } from './apiClient'
import type { DraftAnswerPayload, SyncDraftRequest, SyncDraftResponse } from '../types/api'

const DB_NAME = 'oep-exam-drafts'
const DB_VERSION = 1
const STORE_NAME = 'drafts'
const LS_PREFIX = 'oep-exam-drafts:'

export interface StoredExamDraft {
  attemptId: string
  answers: Record<string, DraftAnswerPayload>
  dirtyQuestionIds: string[]
  lastSeq: number
  currentIndex: number
  updatedAt: string
}

interface MemoryEntry {
  answers: Record<string, DraftAnswerPayload>
  dirty: Set<string>
  lastSeq: number
  currentIndex: number
  updatedAt: string
}

const memoryEntries = new Map<string, MemoryEntry>()
const writeQueues = new Map<string, Promise<void>>()
const flushQueues = new Map<string, Promise<{ flushedCount: number; remainingDirty: number }>>()

let dbPromise: Promise<IDBDatabase | null> | null = null

function hasIndexedDb(): boolean {
  try {
    return typeof window !== 'undefined' && typeof window.indexedDB !== 'undefined' && window.indexedDB !== null
  } catch {
    return false
  }
}

function openDraftDb(): Promise<IDBDatabase | null> {
  if (!hasIndexedDb()) return Promise.resolve(null)
  if (dbPromise) return dbPromise

  dbPromise = new Promise<IDBDatabase | null>((resolve) => {
    try {
      const req = window.indexedDB.open(DB_NAME, DB_VERSION)
      req.onupgradeneeded = () => {
        const db = req.result
        if (!db.objectStoreNames.contains(STORE_NAME)) {
          db.createObjectStore(STORE_NAME, { keyPath: 'attemptId' })
        }
      }
      req.onsuccess = () => {
        const db = req.result
        db.onversionchange = () => {
          db.close()
          dbPromise = null
        }
        resolve(db)
      }
      req.onerror = () => {
        dbPromise = null
        resolve(null)
      }
      req.onblocked = () => {
        resolve(null)
      }
    } catch {
      dbPromise = null
      resolve(null)
    }
  })

  return dbPromise
}

function lsKey(attemptId: string): string {
  return `${LS_PREFIX}${attemptId}`
}

function readLocalStorage(attemptId: string): StoredExamDraft | null {
  try {
    if (typeof window === 'undefined' || !window.localStorage) return null
    const raw = window.localStorage.getItem(lsKey(attemptId))
    if (!raw) return null
    const parsed = JSON.parse(raw) as StoredExamDraft
    if (!parsed || typeof parsed !== 'object' || !parsed.answers) return null
    return parsed
  } catch {
    return null
  }
}

function writeLocalStorage(draft: StoredExamDraft): void {
  try {
    if (typeof window === 'undefined' || !window.localStorage) return
    window.localStorage.setItem(lsKey(draft.attemptId), JSON.stringify(draft))
  } catch {
    // Storage quota exceeded or unavailable
  }
}

function removeLocalStorage(attemptId: string): void {
  try {
    if (typeof window === 'undefined' || !window.localStorage) return
    window.localStorage.removeItem(lsKey(attemptId))
  } catch {
    // Ignore
  }
}

async function idbGet(attemptId: string): Promise<StoredExamDraft | null> {
  const db = await openDraftDb()
  if (!db) return readLocalStorage(attemptId)

  return new Promise<StoredExamDraft | null>((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, 'readonly')
      const store = tx.objectStore(STORE_NAME)
      const req = store.get(attemptId)
      req.onsuccess = () => {
        const val = req.result as StoredExamDraft | undefined
        resolve(val ?? readLocalStorage(attemptId))
      }
      req.onerror = () => resolve(readLocalStorage(attemptId))
    } catch {
      resolve(readLocalStorage(attemptId))
    }
  })
}

async function idbPut(draft: StoredExamDraft): Promise<void> {
  // Always mirror to localStorage as fast synchronous safety net, or fallback when IDB is unavailable
  writeLocalStorage(draft)
  const db = await openDraftDb()
  if (!db) return

  await new Promise<void>((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, 'readwrite')
      const store = tx.objectStore(STORE_NAME)
      store.put(draft)
      tx.oncomplete = () => resolve()
      tx.onerror = () => resolve()
      tx.onabort = () => resolve()
    } catch {
      resolve()
    }
  })
}

async function idbDelete(attemptId: string): Promise<void> {
  removeLocalStorage(attemptId)
  const db = await openDraftDb()
  if (!db) return

  await new Promise<void>((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, 'readwrite')
      const store = tx.objectStore(STORE_NAME)
      store.delete(attemptId)
      tx.oncomplete = () => resolve()
      tx.onerror = () => resolve()
      tx.onabort = () => resolve()
    } catch {
      resolve()
    }
  })
}

function toStored(attemptId: string, entry: MemoryEntry): StoredExamDraft {
  return {
    attemptId,
    answers: { ...entry.answers },
    dirtyQuestionIds: Array.from(entry.dirty),
    lastSeq: entry.lastSeq,
    currentIndex: entry.currentIndex,
    updatedAt: entry.updatedAt,
  }
}

function enqueueWrite(attemptId: string, task: () => Promise<void>): Promise<void> {
  const prev = writeQueues.get(attemptId) ?? Promise.resolve()
  const next = prev.catch(() => undefined).then(task)
  writeQueues.set(attemptId, next)
  return next
}

function getOrCreateEntry(attemptId: string): MemoryEntry {
  let entry = memoryEntries.get(attemptId)
  if (!entry) {
    const stored = readLocalStorage(attemptId)
    entry = stored
      ? {
          answers: { ...stored.answers },
          dirty: new Set(stored.dirtyQuestionIds ?? []),
          lastSeq: stored.lastSeq ?? 0,
          currentIndex: stored.currentIndex ?? 0,
          updatedAt: stored.updatedAt ?? new Date().toISOString(),
        }
      : {
          answers: {},
          dirty: new Set<string>(),
          lastSeq: 0,
          currentIndex: 0,
          updatedAt: new Date().toISOString(),
        }
    memoryEntries.set(attemptId, entry)
  }
  return entry
}

function isNewerPayload(candidate: DraftAnswerPayload, baseline: DraftAnswerPayload): boolean {
  const cSeq = candidate.clientSeq ?? 0
  const bSeq = baseline.clientSeq ?? 0
  if (cSeq !== bSeq) return cSeq > bSeq
  const cTime = Date.parse(candidate.interactionTimestamp) || 0
  const bTime = Date.parse(baseline.interactionTimestamp) || 0
  return cTime > bTime
}

/**
 * Merges locally persisted answers with server-hydrated draft answers.
 * Highest monotonic clientSeq (tie-broken by interactionTimestamp) wins per question.
 */
export function mergeDraftAnswers(
  local: StoredExamDraft | null,
  serverDrafts?: DraftAnswerPayload[],
): {
  answers: Record<string, DraftAnswerPayload>
  dirtyQuestionIds: Set<string>
  lastSeq: number
  currentIndex: number
} {
  const merged: Record<string, DraftAnswerPayload> = {}
  const serverByQuestion = new Map<string, DraftAnswerPayload>()

  for (const srv of serverDrafts ?? []) {
    const existing = serverByQuestion.get(srv.questionId)
    if (!existing || isNewerPayload(srv, existing)) {
      serverByQuestion.set(srv.questionId, srv)
      merged[srv.questionId] = srv
    }
  }

  const dirty = new Set<string>(local?.dirtyQuestionIds ?? [])

  for (const [qid, loc] of Object.entries(local?.answers ?? {})) {
    const srv = serverByQuestion.get(qid)
    if (!srv) {
      merged[qid] = loc
      if ((loc.clientSeq ?? 0) > 0) {
        dirty.add(qid)
      }
      continue
    }
    if (isNewerPayload(loc, srv)) {
      merged[qid] = loc
      dirty.add(qid)
    } else {
      merged[qid] = srv
      dirty.delete(qid)
    }
  }

  let maxSeq = local?.lastSeq ?? 0
  for (const ans of Object.values(merged)) {
    if ((ans.clientSeq ?? 0) > maxSeq) maxSeq = ans.clientSeq
  }

  return {
    answers: merged,
    dirtyQuestionIds: dirty,
    lastSeq: maxSeq,
    currentIndex: local?.currentIndex ?? 0,
  }
}

export const examDraftStore = {
  async loadDraft(attemptId: string): Promise<StoredExamDraft | null> {
    return idbGet(attemptId)
  },

  async hydrateAttempt(
    attemptId: string,
    serverDrafts?: DraftAnswerPayload[],
  ): Promise<{
    answers: Record<string, DraftAnswerPayload>
    dirtyQuestionIds: Set<string>
    lastSeq: number
    currentIndex: number
  }> {
    const local = await idbGet(attemptId)
    const merged = mergeDraftAnswers(local, serverDrafts)
    const inFlightMemory = memoryEntries.get(attemptId)

    const finalAnswers: Record<string, DraftAnswerPayload> = { ...merged.answers }
    const finalDirty = new Set<string>(merged.dirtyQuestionIds)
    let finalLastSeq = merged.lastSeq
    let finalCurrentIndex = merged.currentIndex

    if (inFlightMemory) {
      for (const [qid, memAns] of Object.entries(inFlightMemory.answers)) {
        const cur = finalAnswers[qid]
        if (!cur || isNewerPayload(memAns, cur)) {
          finalAnswers[qid] = memAns
        }
      }
      for (const qid of inFlightMemory.dirty) {
        finalDirty.add(qid)
      }
      finalLastSeq = Math.max(finalLastSeq, inFlightMemory.lastSeq)
      finalCurrentIndex = inFlightMemory.currentIndex
    }

    const entry: MemoryEntry = {
      answers: finalAnswers,
      dirty: finalDirty,
      lastSeq: finalLastSeq,
      currentIndex: finalCurrentIndex,
      updatedAt: new Date().toISOString(),
    }
    memoryEntries.set(attemptId, entry)
    await enqueueWrite(attemptId, () => idbPut(toStored(attemptId, entry)))
    return {
      answers: { ...entry.answers },
      dirtyQuestionIds: new Set(entry.dirty),
      lastSeq: entry.lastSeq,
      currentIndex: entry.currentIndex,
    }
  },

  async recordAnswer(
    attemptId: string,
    questionId: string,
    update: {
      selectedOptionId?: string | null
      selectedOptionIds?: string[] | null
      textAnswer?: string | null
      keywordAnswer?: string | null
      currentIndex?: number
    },
  ): Promise<StoredExamDraft> {
    const entry = getOrCreateEntry(attemptId)
    const nextSeq = entry.lastSeq + 1
    const nowIso = new Date().toISOString()

    const payload: DraftAnswerPayload = {
      questionId,
      selectedOptionId: update.selectedOptionId ?? null,
      selectedOptionIds: update.selectedOptionIds ?? null,
      textAnswer: update.textAnswer ?? null,
      keywordAnswer: update.keywordAnswer ?? null,
      interactionTimestamp: nowIso,
      clientSeq: nextSeq,
    }

    entry.lastSeq = nextSeq
    entry.answers[questionId] = payload
    entry.dirty.add(questionId)
    if (update.currentIndex !== undefined) {
      entry.currentIndex = update.currentIndex
    }
    entry.updatedAt = nowIso

    const snapshot = toStored(attemptId, entry)
    await enqueueWrite(attemptId, () => idbPut(snapshot))
    return snapshot
  },

  async setCurrentIndex(attemptId: string, currentIndex: number): Promise<void> {
    const entry = getOrCreateEntry(attemptId)
    entry.currentIndex = currentIndex
    entry.updatedAt = new Date().toISOString()
    const snapshot = toStored(attemptId, entry)
    await enqueueWrite(attemptId, () => idbPut(snapshot))
  },

  getDirtyQuestionIds(attemptId: string): Set<string> {
    const entry = memoryEntries.get(attemptId)
    if (!entry) return new Set(readLocalStorage(attemptId)?.dirtyQuestionIds ?? [])
    return new Set(entry.dirty)
  },

  /**
   * Serialized per-attemptId delta flush.
   * Concurrent calls (e.g. 20s interval + 5s debounce + online event) execute sequentially
   * and only mark a question clean if its clientSeq did not advance while the PUT was in flight.
   */
  flushDraft(
    attemptId: string,
    putFn?: (url: string, body: SyncDraftRequest) => Promise<unknown>,
  ): Promise<{ flushedCount: number; remainingDirty: number }> {
    const prev = flushQueues.get(attemptId) ?? Promise.resolve({ flushedCount: 0, remainingDirty: 0 })

    const next = prev
      .catch(() => ({ flushedCount: 0, remainingDirty: 0 }))
      .then(async () => {
        const entry = getOrCreateEntry(attemptId)
        if (entry.dirty.size === 0) {
          return { flushedCount: 0, remainingDirty: 0 }
        }

        const snapshotPayloads: DraftAnswerPayload[] = []
        const snapshotSeqs = new Map<string, number>()

        for (const qid of entry.dirty) {
          const ans = entry.answers[qid]
          if (ans) {
            snapshotPayloads.push({ ...ans })
            snapshotSeqs.set(qid, ans.clientSeq)
          }
        }

        if (snapshotPayloads.length === 0) {
          entry.dirty.clear()
          return { flushedCount: 0, remainingDirty: 0 }
        }

        const requestBody: SyncDraftRequest = {
          interactionTimestamp: new Date().toISOString(),
          answers: snapshotPayloads,
        }

        const sender =
          putFn ?? ((url: string, body: SyncDraftRequest) => apiClient.put<SyncDraftResponse>(url, body))

        await sender(`/api/attempts/${attemptId}/draft`, requestBody)

        for (const [qid, flushedSeq] of snapshotSeqs.entries()) {
          if (entry.answers[qid]?.clientSeq === flushedSeq) {
            entry.dirty.delete(qid)
          }
        }
        entry.updatedAt = new Date().toISOString()

        const updatedSnapshot = toStored(attemptId, entry)
        await enqueueWrite(attemptId, () => idbPut(updatedSnapshot))

        return {
          flushedCount: snapshotPayloads.length,
          remainingDirty: entry.dirty.size,
        }
      })

    flushQueues.set(attemptId, next)
    return next
  },

  async clearDraft(attemptId: string): Promise<void> {
    memoryEntries.delete(attemptId)
    await enqueueWrite(attemptId, () => idbDelete(attemptId))
  },

  _resetMemoryForTests(): void {
    memoryEntries.clear()
    writeQueues.clear()
    flushQueues.clear()
    dbPromise = null
  },
}
