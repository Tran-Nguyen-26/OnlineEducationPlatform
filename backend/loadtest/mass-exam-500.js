// Mass Exam 500 CCU: login warmup, synchronized exam start, draft sync, 0-10s jitter, 200/202 submit + /status poll.
import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';
import { BASE, PASSWORD, ipFor, email, auth, uuid } from './lib.js';

const users = Number(__ENV.USERS || 500);
const students = Number(__ENV.STUDENTS || 500);
const pollTimeoutSeconds = Number(__ENV.POLL_TIMEOUT_SECONDS || 60);

export const options = {
  scenarios: {
    mass_exam: {
      executor: 'per-vu-iterations',
      vus: students,
      iterations: 1,
      maxDuration: '8m',
    },
  },
  thresholds: {
    'http_req_duration{name:POST start-attempt}': ['p(95)<1500'],
    'http_req_duration{name:PUT draft-sync}': ['p(95)<500'],
    'http_req_duration{name:POST submit-attempt}': ['p(95)<1500'],
    'http_req_duration{name:GET attempt-status}': ['p(95)<500'],
    http_req_failed: ['rate<0.01'],
    mass_exam_graded: [`count>=${Math.floor(students * 0.99)}`],
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

const gradedCount = new Counter('mass_exam_graded');
const submitToGradedMs = new Trend('submit_to_graded_ms');

function loginUser(vu) {
  const idx = ((vu - 1) % users) + 1;
  const userEmail = `load${String(idx).padStart(4, '0')}@oep.load`;
  for (let attempt = 0; attempt < 6; attempt++) {
    const res = http.post(`${BASE}/api/auth/login`, JSON.stringify({ email: userEmail, password: PASSWORD }), {
      headers: { 'Content-Type': 'application/json', 'X-Forwarded-For': ipFor(vu) },
      tags: { name: 'POST /api/auth/login' },
    });
    if (res.status === 200) {
      return res.json('accessToken');
    }
    if (res.status === 429) {
      sleep(Number(res.headers['Retry-After'] || 1));
      continue;
    }
    sleep(0.5);
  }
  return null;
}

export function setup() {
  const token = __ENV.QUIZ_ID ? null : loginUser(1);
  let quizId = __ENV.QUIZ_ID || null;
  if (!quizId && token) {
    const p = auth(token, 1);
    const en = http.get(`${BASE}/api/enrollments`, p).json();
    const firstCourse = Array.isArray(en) && en.length > 0 ? en[0] : null;
    if (firstCourse) {
      const quizzes = http.get(`${BASE}/api/quizzes?courseId=${firstCourse.courseId}`, p).json();
      if (Array.isArray(quizzes) && quizzes.length > 0) {
        const mass = quizzes.find((q) => q.quizType === 'MASS_EXAM') || quizzes[0];
        quizId = mass.id;
      }
    }
  }
  // Login warmup barrier target timestamp (give VUs a short window to warm up bcrypt logins before start)
  const warmupMs = Number(__ENV.WARMUP_MS || 25000);
  return { quizId, syncStartAt: Date.now() + warmupMs };
}

export default function (data) {
  const vu = __VU;
  if (!data.quizId) return;

  // 1. Login warmup before synchronized exam start
  const token = loginUser(vu);
  if (!token) return;

  const waitBeforeStartSec = Math.max(0, (data.syncStartAt - Date.now()) / 1000);
  if (waitBeforeStartSec > 0) {
    sleep(waitBeforeStartSec);
  }

  // 2. Synchronized start (cache-hit on prewarmed exam:prewarm:{quizId})
  const startRes = http.post(
    `${BASE}/api/quizzes/${data.quizId}/attempts`,
    '{}',
    {
      ...auth(token, vu, { 'Idempotency-Key': uuid(), 'X-Device-Id': `k6-dev-${vu}` }),
      tags: { name: 'POST start-attempt' },
    }
  );
  if (!check(startRes, { 'start 200': (r) => r.status === 200 })) {
    console.warn(`start failed vu=${vu} status=${startRes.status} body=${String(startRes.body).slice(0, 120)}`);
    return;
  }
  const attempt = startRes.json();

  // 3. Student thinks & syncs monotonic draft to Redis
  sleep(Math.random() * 5);
  const nowIso = new Date().toISOString();
  const draftAnswers = (attempt.questions || []).map((q, idx) => {
    const opts = q.options || [];
    return {
      questionId: q.questionId,
      selectedOptionId: opts.length ? opts[0].id : null,
      selectedOptionIds: opts.length ? [opts[0].id] : [],
      textAnswer: opts.length ? null : 'answer',
      keywordAnswer: opts.length ? null : 'answer',
      interactionTimestamp: nowIso,
      clientSeq: idx + 1,
    };
  });
  const draftRes = http.put(
    `${BASE}/api/attempts/${attempt.attemptId}/draft`,
    JSON.stringify({ interactionTimestamp: nowIso, answers: draftAnswers }),
    {
      ...auth(token, vu),
      tags: { name: 'PUT draft-sync' },
    }
  );
  check(draftRes, { 'draft 200': (r) => r.status === 200 });

  // 4. 0-10s jitter before submit
  sleep(Math.random() * 10);

  const submitAnswers = draftAnswers.map((d) => ({
    questionId: d.questionId,
    selectedOptionIds: d.selectedOptionIds,
    textAnswer: d.textAnswer,
  }));
  const submitT0 = Date.now();
  const submitRes = http.post(
    `${BASE}/api/attempts/${attempt.attemptId}/submit`,
    JSON.stringify({ answers: submitAnswers }),
    {
      ...auth(token, vu, { 'Idempotency-Key': uuid() }),
      tags: { name: 'POST submit-attempt' },
    }
  );
  const submitOk = check(submitRes, {
    'submit 200 or 202': (r) => r.status === 200 || r.status === 202,
  });
  if (!submitOk) {
    console.warn(`submit failed vu=${vu} status=${submitRes.status} body=${String(submitRes.body).slice(0, 120)}`);
    return;
  }

  if (submitRes.status === 200) {
    gradedCount.add(1);
    submitToGradedMs.add(Date.now() - submitT0);
    return;
  }

  // 5. Async 202 Accepted: poll GET /api/attempts/{attemptId}/status until GRADED or AUTO_FINALIZED
  const deadlineMs = Date.now() + pollTimeoutSeconds * 1000;
  while (Date.now() < deadlineMs) {
    sleep(1);
    const statusRes = http.get(`${BASE}/api/attempts/${attempt.attemptId}/status`, {
      ...auth(token, vu),
      tags: { name: 'GET attempt-status' },
    });
    if (statusRes.status === 200) {
      const body = statusRes.json();
      if (body && (body.status === 'GRADED' || body.status === 'AUTO_FINALIZED')) {
        gradedCount.add(1);
        submitToGradedMs.add(Date.now() - submitT0);
        return;
      }
    }
  }
  console.warn(`status poll timed out for vu=${vu} attempt=${attempt.attemptId}`);
}
