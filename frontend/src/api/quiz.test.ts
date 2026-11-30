import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  adjustScore,
  adminFetchQuizzes,
  createQuestion,
  createQuestionBank,
  createQuiz,
  deleteQuestion,
  deleteQuestionBank,
  deleteQuiz,
  fetchQuestionBanks,
  fetchQuestions,
  fetchQuiz,
  fetchQuizResults,
  fetchQuizzes,
  fetchTeachingCourses,
  reorderQuestions,
  updateQuestion,
  updateQuiz,
} from './quiz'

describe('quiz API service', () => {
  const storage = new Map<string, string>()
  let fetchMock: ReturnType<typeof vi.fn>

  beforeEach(() => {
    storage.clear()
    storage.set('access_token', 'inst-token')
    vi.stubGlobal('localStorage', {
      getItem: (k: string) => storage.get(k) ?? null,
    })
    fetchMock = vi.fn()
    vi.stubGlobal('fetch', fetchMock)
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  const jsonOk = (body: unknown) =>
    new Response(JSON.stringify(body), {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
    })

  it('fetchTeachingCourses uses /my/courses and falls back to /courses on failure', async () => {
    fetchMock.mockResolvedValueOnce(
      jsonOk({
        items: [
          { id: 'c1', title: 'Course 1', visibility: 'PUBLIC', lifecycle_status: 'PUBLISHED' },
        ],
      })
    )
    const primary = await fetchTeachingCourses()
    expect(primary).toHaveLength(1)

    fetchMock.mockResolvedValueOnce(
      new Response(JSON.stringify({ message: 'Not routed' }), { status: 404 })
    )
    fetchMock.mockResolvedValueOnce(
      jsonOk({
        items: [
          {
            id: 'c2',
            title: 'Fallback Course',
            visibility: 'PUBLIC',
            lifecycle_status: 'PUBLISHED',
          },
        ],
      })
    )
    const fallback = await fetchTeachingCourses()
    expect(fallback[0].id).toBe('c2')
  })

  it('covers CRUD operations for quizzes, banks, questions, reorder, results, score adjustment, and admin list', async () => {
    const pagination = { page: 1, page_size: 20, total: 1, has_next: false }

    fetchMock.mockResolvedValueOnce(jsonOk({ items: [], pagination }))
    expect((await fetchQuizzes('c1')).items).toEqual([])

    fetchMock.mockResolvedValueOnce(jsonOk({ id: 'q1', title: 'Quiz 1' }))
    expect((await fetchQuiz('c1', 'q1')).id).toBe('q1')

    fetchMock.mockResolvedValueOnce(jsonOk({ id: 'q1', title: 'New Quiz' }))
    expect((await createQuiz('c1', { title: 'New Quiz' })).title).toBe('New Quiz')

    fetchMock.mockResolvedValueOnce(jsonOk({ id: 'q1', title: 'Edited Quiz' }))
    expect((await updateQuiz('c1', 'q1', { title: 'Edited Quiz' })).title).toBe('Edited Quiz')

    fetchMock.mockResolvedValueOnce(jsonOk({ success: true, deleted_id: 'q1' }))
    expect((await deleteQuiz('c1', 'q1')).success).toBe(true)

    fetchMock.mockResolvedValueOnce(jsonOk({ items: [], pagination }))
    expect((await fetchQuestionBanks('c1')).items).toEqual([])

    fetchMock.mockResolvedValueOnce(
      jsonOk({ id: 'b1', course_id: 'c1', name: 'Bank 1', created_at: '' })
    )
    expect((await createQuestionBank('c1', 'Bank 1')).id).toBe('b1')

    fetchMock.mockResolvedValueOnce(jsonOk({ success: true, deleted_id: 'b1' }))
    expect((await deleteQuestionBank('c1', 'b1')).deleted_id).toBe('b1')

    fetchMock.mockResolvedValueOnce(jsonOk({ items: [], pagination }))
    expect((await fetchQuestions('c1', 'q1')).items).toEqual([])

    fetchMock.mockResolvedValueOnce(jsonOk({ id: 'ques-1', question_text: '2+2?' }))
    expect(
      (
        await createQuestion('c1', 'q1', {
          question_type: 'SINGLE_CHOICE',
          question_text: '2+2?',
          points: 1,
          options: [
            { option_text: '4', is_correct: true },
            { option_text: '5', is_correct: false },
          ],
        })
      ).id
    ).toBe('ques-1')

    fetchMock.mockResolvedValueOnce(jsonOk({ id: 'ques-1', question_text: '3+3?' }))
    expect(
      (await updateQuestion('c1', 'q1', 'ques-1', { question_text: '3+3?' })).question_text
    ).toBe('3+3?')

    fetchMock.mockResolvedValueOnce(jsonOk({ success: true, deleted_id: 'ques-1' }))
    expect((await deleteQuestion('c1', 'q1', 'ques-1')).success).toBe(true)

    fetchMock.mockResolvedValueOnce(jsonOk({ success: true, reordered_count: 2 }))
    expect((await reorderQuestions('c1', 'q1', ['ques-2', 'ques-1'])).reordered_count).toBe(2)

    fetchMock.mockResolvedValueOnce(jsonOk({ items: [], pagination }))
    expect((await fetchQuizResults('c1', 'q1')).items).toEqual([])

    fetchMock.mockResolvedValueOnce(jsonOk({ id: 'res-1', final_score: 9.5 }))
    expect((await adjustScore('c1', 'q1', 'res-1', 9.5, 'Bonus')).final_score).toBe(9.5)

    fetchMock.mockResolvedValueOnce(jsonOk({ items: [], pagination }))
    expect((await adminFetchQuizzes('c1', 1, 10)).items).toEqual([])
  })

  it('throws descriptive errors on non-JSON or HTTP failure responses', async () => {
    storage.clear()
    fetchMock.mockResolvedValueOnce(
      new Response('Plain text server error', { status: 500, statusText: 'Internal Server Error' })
    )
    await expect(fetchQuiz('c1', 'q1')).rejects.toThrow(/Request failed with status 500/)
  })
})
