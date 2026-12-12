export type UserRole = 'STUDENT' | 'INSTRUCTOR' | 'ADMIN'
export type AccountStatus = 'PENDING_VERIFICATION' | 'ACTIVE' | 'DORMANT' | 'DISABLED'
export type CourseLifecycleStatus = 'DRAFT' | 'PUBLISHED' | 'ARCHIVED' | 'DISABLED'
export type LearningMode = 'FREE_NAVIGATION' | 'SEQUENTIAL'
export type BloomLevel = 'REMEMBER' | 'UNDERSTAND' | 'APPLY'
export type QuizType = 'LEGACY' | 'PRE_TEST' | 'POST_TEST' | 'MINI_QUIZ' | 'MASS_EXAM'
export type InviteCodeType = 'ENROLLMENT' | 'EXTENSION'
export type ContentFlagTargetType = 'LESSON' | 'LESSON_CONTENT' | 'QUIZ' | 'ASSIGNMENT' | 'RUBRIC' | 'QA'
export type ContentFlagCategory = 'CONTENT_ERROR' | 'RUBRIC_ISSUE' | 'BROKEN_MEDIA' | 'OTHER'
export type ContentFlagStatus = 'OPEN' | 'IN_REVIEW' | 'RESOLVED' | 'DISMISSED'

export interface AuthResponse {
  accessToken: string
  refreshToken: string
  expiresInSeconds: number
  role: UserRole
  mustChangePassword: boolean
}

export interface RegisterResponse {
  userId: string
  email: string
  accountStatus: AccountStatus
  verificationExpiresInSeconds: number
  resendCooldownSeconds: number
}

export interface DeviceSessionResponse {
  id: string
  deviceId: string | null
  deviceInfo: string | null
  ipAddress: string | null
  createdAt: string
  lastUsedAt: string
  current: boolean
}

export type PrivacyRequestType = 'LOCK' | 'DELETE'
export type PrivacyRequestStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'CANCELLED'

export interface PrivacyRequestResponse {
  id: string
  userId: string
  userEmail: string
  requestType: PrivacyRequestType
  status: PrivacyRequestStatus
  reason: string | null
  requestedAt: string
  processedBy: string | null
  processedAt: string | null
  adminNote: string | null
}

export interface MeResponse {
  id: string
  email: string
  role: UserRole
  fullName: string | null
  mustChangePassword: boolean
  accountStatus: AccountStatus
  isRootAdmin: boolean
}

export interface NotificationResponse {
  id: string
  eventType: string
  title: string
  message: string
  targetType: string | null
  targetId: string | null
  read: boolean
  createdAt: string
}

export interface AdminDashboardStatsResponse {
  totalSubjects: number
  totalCourses: number
  draftCourses: number
  publishedCourses: number
  archivedCourses: number
  disabledCourses: number
  totalTeachers: number
  totalStudents: number
  totalEnrollments: number
  activeEnrollments: number
  completedEnrollments: number
  withdrawnEnrollments: number
  removedEnrollments: number
  completionRatePercent: number
}

export interface MyProgressResponse {
  enrollmentId: string
  courseId: string
  courseTitle: string
  subjectName: string
  status: string
  totalLessons: number
  completedLessons: number
  percent: number
  feeAmount: number | null
  totalPaid: number | null
  paymentStatus: PaymentStatus
}

export interface SubjectResponse {
  id: string
  name: string
  description: string | null
  active: boolean
}

export type PaymentStatus = 'NOT_APPLICABLE' | 'UNPAID' | 'PARTIAL' | 'PAID'

export interface CourseResponse {
  id: string
  subjectId: string
  subjectName: string
  title: string
  description: string | null
  lifecycleStatus: CourseLifecycleStatus
  capacity: number | null
  startAt: string | null
  endAt: string | null
  accessPeriodDays?: number | null
  learningMode: LearningMode
  feeAmount: number | null
  createdByEmail: string
  createdAt: string
  updatedAt: string
  quizWeightPercent: number
  passingPercent: number | null
  phase: CoursePhase
  version: number
}

export type CoursePhase = 'UPCOMING' | 'ONGOING' | 'ENDED'

export interface CoursePrerequisiteResponse {
  prerequisiteCourseId: string
  prerequisiteCourseTitle: string
}

export interface CertificateResponse {
  id: string
  certificateNumber: string
  issuedAt: string
  studentFullName: string | null
  studentEmail?: string | null
  courseTitle: string
  subjectName: string
  finalPercent?: number | null
  revoked?: boolean
  revocationReason?: string | null
  signatureValid?: boolean
  badgeKid?: string | null
  openBadgeUrl?: string | null
  openBadgeJson?: Record<string, unknown> | null
  openBadgeJwt?: string | null
}

export interface BulkEnrollRowResult {
  email: string
  status: string
  message: string
  temporaryPassword: string | null
}

export interface TuitionPaymentResponse {
  id: string
  amount: number
  note: string | null
  paidAt: string
  recordedByEmail: string
  type: 'PAYMENT' | 'DISCOUNT' | 'REFUND'
  receiptNo: string
}

export interface CourseInstructorResponse {
  instructorId: string
  email: string
  fullName: string | null
  addedAt: string
}

export interface InviteCodeResponse {
  id: string
  code: string
  expiresAt: string | null
  active: boolean
  createdAt: string
  maxUses: number | null
  usedCount: number
  codeType?: InviteCodeType
  extensionDays?: number | null
  batchId?: string | null
  revokedAt?: string | null
  revokedReason?: string | null
  reissuedFromId?: string | null
}

export interface AdminUserResponse {
  id: string
  email: string
  role: UserRole
  accountStatus: AccountStatus
  isRootAdmin: boolean
  fullName: string | null
  createdAt: string
}

export interface CreateTeacherResponse {
  userId: string
  email: string
  fullName: string
  temporaryPassword: string
}

export interface LessonCompletionRuleResponse {
  lessonId: string
  configured: boolean
  minimumTimeSeconds: number
  minVideoPercentage: number
  requireQuiz: boolean
  requireAssignment: boolean
  requireDocRead?: boolean
}

export interface AuditLogResponse {
  id: string
  actorId: string
  actorEmail: string
  action: string
  targetType: string
  targetId: string
  metadata: string | null
  createdAt: string
}

export interface ApiErrorBody {
  code: string
  message: string
}

export interface ResetLinkResponse {
  token: string
  expiresAt: string
}

export interface ModuleResponse {
  id: string
  courseId: string
  title: string
  description: string | null
  position: number
  isDefault: boolean
}

export interface LessonResponse {
  id: string
  moduleId: string
  title: string
  description: string | null
  position: number
  required: boolean
  learningOutcomeId?: string | null
  learningOutcomeCode?: string | null
}

export type ContentType = 'TEXT' | 'LINK' | 'VIDEO' | 'PDF' | 'SLIDE' | 'DOCUMENT' | 'FILE'
export type UploadStatus = 'PENDING' | 'UPLOADED' | 'AVAILABLE' | 'FAILED'

export interface LessonContentResponse {
  id: string
  lessonId: string
  contentType: ContentType
  title: string | null
  textContent: string | null
  externalUrl: string | null
  fileName: string | null
  mimeType: string | null
  fileSize: number | null
  durationSeconds: number | null
  uploadStatus: UploadStatus
  position: number
  transcodeStatus: 'PENDING' | 'PROCESSING' | 'READY' | 'FAILED' | null
  vttFileName?: string | null
  learningOutcomeId?: string | null
  learningOutcomeCode?: string | null
}

export interface UploadUrlResponse {
  uploadUrl: string
  objectKey: string
  expiresInSeconds: number
  fileId?: string
}

export interface PartUploadUrl {
  partNumber: number
  uploadUrl: string
}

export interface InitiateMultipartResponse {
  uploadId: string
  objectKey: string
  partSizeBytes: number
  totalParts: number
  partUrls: PartUploadUrl[]
  expiresInSeconds: number
}

export type QuizGradingPolicy = 'HIGHEST' | 'LATEST' | 'AVERAGE'

export interface QuizResponse {
  version: number
  id: string
  courseId: string
  lessonId: string | null
  title: string
  quizType: QuizType
  description: string | null
  timeLimitSeconds: number | null
  deadline: string | null
  maxAttempts: number
  gradingPolicy: QuizGradingPolicy
  randomizeQuestions: boolean
  randomizeAnswers: boolean
  showScore: boolean
  showCorrectAnswers: boolean
  locked: boolean
  questionCount: number
  randomQuestionCount: number | null
  weightPercent?: number | null
  startTime?: string | null
  endTime?: string | null
  moduleId?: string | null
}

export type QuestionType = 'TRUE_FALSE' | 'SINGLE_CHOICE' | 'MULTIPLE_CHOICE' | 'KEYWORD_FILL' | 'ESSAY'

export interface OptionResponse {
  id: string
  optionText: string
  correct: boolean
  position: number
}

export interface QuizQuestionResponse {
  questionId: string
  questionType: QuestionType
  questionText: string
  keywordAnswer: string | null
  position: number
  points: number
  options: OptionResponse[]
  learningOutcomeId?: string | null
  learningOutcomeCode?: string | null
  bloomLevel?: BloomLevel | null
}

export type QuestionResponse = QuizQuestionResponse

export interface AssignmentResponse {
  id: string
  courseId: string
  lessonId: string | null
  title: string
  instructions: string | null
  deadline: string | null
  maxSubmissions: number
  allowLateSubmission: boolean
  allowText: boolean
  allowFiles: boolean
  maxScore: number
  createdByEmail: string | null
  createdAt: string
  blindGrading: boolean
  weightPercent?: number | null
}

// ---- Student-facing ----

export interface StudentCourseResponse {
  id: string
  title: string
  description: string | null
  subjectName: string
  capacity: number | null
  learningMode: LearningMode
  feeAmount: number | null
  enrolled: boolean
  waitlisted: boolean
  completed: boolean
  archivedStatic?: boolean
  prerequisites: { courseId: string; title: string; met: boolean }[]
  phase: CoursePhase
  startAt: string | null
  endAt: string | null
  instructors: string[]
}

export type EnrollmentStatus = 'ACTIVE' | 'COMPLETED' | 'WITHDRAWN' | 'REMOVED' | 'WAITLISTED' | 'ARCHIVED_STATIC'

export interface MyEnrollmentResponse {
  enrollmentId: string
  courseId: string
  courseTitle: string
  subjectName: string
  status: EnrollmentStatus
  enrolledAt: string
  completedAt: string | null
  withdrawnAt: string | null
  removedAt: string | null
  accessExpiresAt?: string | null
  archivedAt?: string | null
  effectivelyArchived?: boolean
  certificateNumber?: string | null
  certificateRevoked?: boolean
  certificateRevocationReason?: string | null
}

export interface AdminEnrollmentResponse {
  enrollmentId: string
  studentId: string
  studentEmail: string
  studentFullName: string | null
  status: EnrollmentStatus
  enrolledAt: string
  completedAt: string | null
  withdrawnAt: string | null
  removedAt: string | null
  feeAmount: number | null
  totalPaid: number | null
  paymentStatus: PaymentStatus
  accessExpiresAt?: string | null
  archivedAt?: string | null
  effectivelyArchived?: boolean
  certificateNumber?: string | null
  certificateRevoked?: boolean
  certificateRevocationReason?: string | null
}

export type LessonProgressStatus = 'NOT_STARTED' | 'IN_PROGRESS' | 'COMPLETED'

export interface OutlineContent {
  id: string
  contentType: ContentType
  title: string | null
  textContent: string | null
  externalUrl: string | null
  fileName: string | null
  mimeType: string | null
  durationSeconds: number | null
  uploadStatus: UploadStatus
  transcodeStatus: 'PENDING' | 'PROCESSING' | 'READY' | 'FAILED' | null
}

export interface OutlineLesson {
  id: string
  title: string
  description: string | null
  position: number
  required: boolean
  locked: boolean
  progressStatus: LessonProgressStatus
  watchedPercent: number
  timeSpentSeconds: number
  completionRequirement: { minimumTimeSeconds: number; minVideoPercentage: number | null; requireQuiz: boolean; requireAssignment: boolean; requireDocRead?: boolean } | null
  contents: OutlineContent[]
  learningOutcomeId?: string | null
  learningOutcomeCode?: string | null
  bloomLevel?: BloomLevel | null
  watchedSeconds?: number
  docReadAt?: string | null
  fastTracked?: boolean
}

export interface OutlineModule {
  id: string
  title: string
  description: string | null
  position: number
  lessons: OutlineLesson[]
}

export interface CourseOutlineResponse {
  courseId: string
  enrollmentId?: string
  title: string
  enrollmentStatus: EnrollmentStatus
  readOnly: boolean
  learningMode: LearningMode
  modules: OutlineModule[]
  accessExpiresAt?: string | null
  effectivelyArchived?: boolean
  archivedMonthlyWatchedSeconds?: number | null
  archivedMonthlyLimitSeconds?: number | null
}

export interface ViewUrlResponse {
  viewUrl: string
  expiresInSeconds: number
  /** API path of the adaptive-stream master playlist once the video has been transcoded */
  hlsUrl: string | null
  subtitleUrl?: string | null
  watermarkText?: string | null
}

export interface StudentQuizResponse {
  id: string
  courseId: string
  lessonId: string | null
  title: string
  description: string | null
  timeLimitSeconds: number | null
  deadline: string | null
  maxAttempts: number | null
  gradingPolicy: QuizGradingPolicy
  locked: boolean
  attemptsUsed: number
  canAttempt: boolean
  hasInProgress?: boolean
  passed?: boolean
  bestScore: number | null
  quizType?: QuizType
  weightPercent?: number | null
  startTime?: string | null
  endTime?: string | null
  lateEntryCutoff?: string | null
  remediationRequired?: boolean
  remediationVideoPercent?: number | null
  cooldownUntil?: string | null
}

export interface QuestionForAttempt {
  questionId: string
  questionType: QuestionType
  questionText: string
  position: number
  points: number
  options: { id: string; optionText: string; position: number }[]
}

export interface DraftAnswerPayload {
  questionId: string
  selectedOptionId?: string | null
  selectedOptionIds?: string[] | null
  textAnswer?: string | null
  keywordAnswer?: string | null
  interactionTimestamp: string
  clientSeq: number
}

export interface StartAttemptResponse {
  attemptId: string
  attemptNumber: number
  startedAt: string
  timeLimitSeconds: number | null
  remainingSeconds?: number | null
  questions: QuestionForAttempt[]
  quizType?: QuizType
  serverTime?: string | null
  endsAt?: string | null
  graceSeconds?: number | null
  draftAnswers?: DraftAnswerPayload[]
}

export type QuizAttemptStatus = 'IN_PROGRESS' | 'QUEUED' | 'SUBMITTED' | 'TIMED_OUT' | 'AUTO_FINALIZED' | 'GRADED'

export interface AttemptSummaryResponse {
  attemptId: string
  attemptNumber: number
  status: QuizAttemptStatus
  submittedAt: string | null
  score: number | null
  pendingManual: boolean
}

export interface AttemptResultResponse {
  attemptId: string
  attemptNumber: number
  status: QuizAttemptStatus
  submittedAt: string
  score: number | null
  questionResults: { questionId: string; correct: boolean | null; awardedScore: number | null }[]
  pendingManual: number
  queued?: boolean
  socraticHints?: string[]
}

export interface SyncDraftRequest {
  interactionTimestamp: string
  answers: DraftAnswerPayload[]
}

export interface SyncDraftResponse {
  attemptId: string
  syncedCount: number
  syncedAt: string
}

export interface AttemptStatusResponse {
  attemptId: string
  status: QuizAttemptStatus
  result?: AttemptResultResponse | null
}

export interface StudentAssignmentResponse {
  id: string
  courseId: string
  lessonId: string | null
  title: string
  instructions: string | null
  deadline: string | null
  maxSubmissions: number
  allowLateSubmission: boolean
  allowText: boolean
  allowFiles: boolean
  maxScore: number
  submissionCount: number
  canSubmit: boolean
  graded: boolean
  score: number | null
}

export interface SubmissionFileResponse {
  id: string
  fileName: string
  fileType: string | null
  fileSize: number
  uploadStatus: UploadStatus
  extractedWordCount?: number | null
  extractedCharCount?: number | null
}

export type AssignmentSubmissionStatus = 'SUBMITTED' | 'CLAIMED' | 'PENDING_REGRADE' | 'GRADED'

export interface GradeRubricScoreItem {
  criterionId?: string | null
  criterionTitle: string
  maxPoints: number
  awardedPoints: number
  comment?: string | null
  position?: number
}

export interface ClaimSubmissionResponse {
  submissionId: string
  claimedBy: string
  claimedAt: string
  claimExpiresAt: string
  lockToken: string
  version: number
}

export interface MySubmissionResponse {
  id: string
  textContent: string | null
  submissionCount: number
  status: AssignmentSubmissionStatus
  submittedAt: string
  late: boolean
  files: SubmissionFileResponse[]
  score: number | null
  feedback: string | null
  claimedBy?: string | null
  claimedByName?: string | null
  claimedAt?: string | null
  claimExpiresAt?: string | null
  rubricScores?: GradeRubricScoreItem[]
}

// ---- Teacher-facing ----

export interface InstructorCourseResponse {
  id: string
  title: string
  description: string | null
  subjectName: string
  lifecycleStatus: CourseLifecycleStatus
}

export interface ContentItem {
  id: string
  contentType: ContentType
  title: string | null
  textContent: string | null
  externalUrl: string | null
  fileName: string | null
  uploadStatus: UploadStatus
}

export interface ContentLesson {
  id: string
  title: string
  description: string | null
  position: number
  required: boolean
  contents: ContentItem[]
}

export interface ContentModule {
  id: string
  title: string
  description: string | null
  position: number
  lessons: ContentLesson[]
}

export interface CourseContentResponse {
  courseId: string
  title: string
  modules: ContentModule[]
}

export interface TeacherAssignmentResponse {
  id: string
  title: string
  instructions: string | null
  deadline: string | null
  maxScore: number
  submissionCount: number
}

export interface RosterEntryResponse {
  enrollmentId: string
  studentId: string
  studentEmail: string
  studentFullName: string | null
  status: EnrollmentStatus
  enrolledAt: string
  totalLessons: number
  completedLessons: number
  progressPercent: number
  avatarUrl: string | null
}

export interface SubmissionForGradingResponse {
  submissionId: string
  /** null when the assignment is graded blind */
  studentId: string | null
  studentName: string
  studentEmail: string | null
  textContent: string | null
  submissionCount: number
  status: AssignmentSubmissionStatus
  submittedAt: string
  late: boolean
  files: SubmissionFileResponse[]
  score: number | null
  feedback: string | null
  version: number
  anonymous: boolean
  claimedBy?: string | null
  claimedByName?: string | null
  claimedAt?: string | null
  claimExpiresAt?: string | null
  rubricScores?: GradeRubricScoreItem[]
}

// ---- Shared (Q&A) ----

export interface MessageResponse {
  id: string
  senderId: string
  senderName: string
  senderRole: UserRole
  lessonId: string | null
  content: string
  createdAt: string
  attachments: { id: string; fileName: string | null; fileType: string | null; fileSize: number | null; url: string }[]
  videoTimestampSeconds?: number | null
}

export interface MyCertificateResponse {
  enrollmentId: string
  certificateNumber: string
  issuedAt: string
  courseTitle: string
  subjectName: string
}

export interface ProfileResponse {
  email: string
  role: UserRole
  fullName: string | null
  phone: string | null
  dateOfBirth: string | null
  organization: string | null
  bio: string | null
  avatarUrl: string | null
}

export interface GradebookColumn { id: string; kind: 'QUIZ' | 'ASSIGNMENT'; title: string; maxScore: number | null; deadline: string | null }
export interface GradebookCell { score: number | null; attempts: number; status: 'NONE' | 'IN_PROGRESS' | 'SUBMITTED' | 'GRADED' }
export interface GradebookRow {
  enrollmentId: string
  studentId: string
  studentName: string
  studentEmail: string
  enrollmentStatus: string
  cells: Record<string, GradebookCell>
  averagePercent: number | null
  quizPercent: number | null
  assignmentPercent: number | null
  finalPercent: number | null
  passed: boolean | null
  pending: boolean
}
export interface GradebookResponse { courseId: string; courseTitle: string | null; quizWeightPercent: number; passingPercent: number | null; columns: GradebookColumn[]; rows: GradebookRow[] }

export interface PendingGradingResponse {
  submissionId: string
  assignmentId: string
  assignmentTitle: string
  courseId: string
  courseTitle: string
  studentName: string
  studentEmail: string
  status: string
  late: boolean
  submittedAt: string
  anonymous?: boolean
  claimedBy?: string | null
  claimedByName?: string | null
  claimedAt?: string | null
  claimExpiresAt?: string | null
  rubricScores?: GradeRubricScoreItem[]
}

export interface TeacherDashboardResponse {
  courseCount: number
  activeStudents: number
  courses: {
    courseId: string
    title: string
    subjectName: string
    lifecycleStatus: string
    activeStudents: number
    completedStudents: number
    waitlistedStudents: number
    capacity: number | null
  }[]
}

export interface AnnouncementResponse { id: string; title: string; content: string; authorName: string; authorRole: UserRole; createdAt: string }

export interface PageResponse<T> { items: T[]; page: number; size: number; total: number; totalPages: number }

export interface AdminUserDetailResponse {
  id: string
  email: string
  role: UserRole
  accountStatus: AccountStatus
  isRootAdmin: boolean
  createdAt: string
  fullName: string | null
  phone: string | null
  dateOfBirth: string | null
  organization: string | null
  bio: string | null
  enrollments: {
    enrollmentId: string
    courseId: string
    courseTitle: string
    status: EnrollmentStatus
    enrolledAt: string
    feeAmount: number | null
    totalPaid: number | null
    paymentStatus: PaymentStatus
  }[]
  assignedCourses: { courseId: string; courseTitle: string; lifecycleStatus: CourseLifecycleStatus }[]
}

export interface FinanceSummary { expected: number; collected: number; outstanding: number }
export interface FinanceCourseRow {
  courseId: string
  courseTitle: string
  feeAmount: number
  paidEnrollments: number
  enrollments: number
  expected: number
  collected: number
  outstanding: number
}
export interface FinanceOutstandingRow {
  enrollmentId: string
  studentId: string
  studentName: string
  studentEmail: string
  courseId: string
  courseTitle: string
  enrollmentStatus: string
  feeAmount: number
  paid: number
  due: number
  paymentStatus: PaymentStatus
}
export interface FinancePaymentRow {
  paymentId: string
  enrollmentId: string
  studentName: string
  studentEmail: string
  courseTitle: string
  amount: number
  note: string | null
  paidAt: string
  recordedByEmail: string
  type: 'PAYMENT' | 'DISCOUNT' | 'REFUND'
  receiptNo: string
}

export interface QuizAttemptRow {
  attemptId: string; studentId: string; studentName: string; studentEmail: string; attemptNumber: number
  status: string; startedAt: string; submittedAt: string | null; durationSeconds: number | null
  autoScore: number | null; finalScore: number | null; adjustmentReason: string | null
}
export interface QuizQuestionStat { questionId: string; position: number; text: string; type: string; points: number; answeredCount: number; correctCount: number }
export interface QuizAnalyticsResponse {
  quizId: string; quizTitle: string; maxScore: number; maxAttempts: number; attemptCount: number; studentCount: number
  averageScore: number | null; attempts: QuizAttemptRow[]; questions: QuizQuestionStat[]
}

export interface BankQuestionResponse {
  questionId: string; questionType: QuestionType; questionText: string; keywordAnswer: string | null
  options: OptionResponse[]; usedInQuizzes: number; createdAt: string
  learningOutcomeId?: string | null; learningOutcomeCode?: string | null; bloomLevel?: BloomLevel | null
}

export type AttendanceStatus = 'PRESENT' | 'LATE' | 'EXCUSED' | 'ABSENT'
export interface SessionResponse {
  id: string; title: string; startsAt: string; endsAt: string | null; location: string | null; note: string | null
  present: number; late: number; excused: number; absent: number; marked: number; myStatus: AttendanceStatus | null
}
export interface AttendanceRosterRow { enrollmentId: string; studentId: string; studentName: string; studentEmail: string; status: AttendanceStatus | null; note: string | null }
export interface AttendanceSummaryRow {
  enrollmentId: string; studentId: string; studentName: string; studentEmail: string; sessionsMarked: number
  present: number; late: number; excused: number; absent: number; attendanceRate: number | null
}

export interface ReportCourseRow { courseId: string; title: string; lifecycleStatus: string; active: number; completed: number; withdrawn: number; removed: number; waitlisted: number; completionRate: number | null; dropoutRate: number | null }
export interface ReportInstructorRow { instructorId: string; name: string; email: string; courses: number; activeStudents: number; completedStudents: number; completionRate: number | null; pendingGrading: number }
export interface ReportMonthRow { month: string; enrollments: number; completions: number }
export interface ReportOverview {
  totalEnrollments: number; activeEnrollments: number; completedEnrollments: number; dropouts: number
  overallCompletionRate: number | null; overallDropoutRate: number | null
  courses: ReportCourseRow[]; instructors: ReportInstructorRow[]; months: ReportMonthRow[]
}

export interface CourseCompletionResponse {
  enrollmentStatus: EnrollmentStatus; requiredLessons: number; completedRequiredLessons: number
  quizzes: number; attemptedQuizzes: number; assignments: number; submittedAssignments: number
  quizPercent: number | null; assignmentPercent: number | null; finalPercent: number | null
  passingPercent: number | null; passed: boolean | null; pendingGrading: number; waived: number; phase: CoursePhase
  eligible: boolean; completed: boolean; surveySubmitted?: boolean
}

export interface PendingEssay {
  answerId: string; attemptId: string; quizId: string; quizTitle: string; courseId: string; courseTitle: string
  studentName: string; studentEmail: string | null; questionText: string; maxPoints: number; textAnswer: string | null; submittedAt: string
  anonymous?: boolean
}
export interface AppealResponse {
  id: string; targetType: 'ASSIGNMENT_SUBMISSION' | 'QUIZ_ATTEMPT'; targetId: string; targetTitle: string; courseId: string; courseTitle: string
  studentName: string; studentEmail: string | null; reason: string; status: 'OPEN' | 'ACCEPTED' | 'REJECTED'; response: string | null
  createdAt: string; resolvedAt: string | null; anonymous?: boolean
  deltaPercent?: number | null
  highDeltaAlert?: boolean
  canResolve?: boolean
}
export interface CourseOverview {
  id: string; title: string; description: string | null; subjectName: string; feeAmount: number | null; learningMode: LearningMode
  capacity: number | null; enrolledCount: number; phase: CoursePhase; startAt: string | null; endAt: string | null
  instructors: { name: string; organization: string | null; bio: string | null; avatarUrl: string | null }[]
  prerequisites: { courseId: string; title: string; met: boolean }[]
  modules: { title: string; lessons: string[] }[]
  lessonCount: number; quizCount: number; assignmentCount: number; sessionCount: number
  quizWeightPercent: number; passingPercent: number | null; myStatus: EnrollmentStatus | null
}
export interface CalendarEvent {
  type: 'SESSION' | 'QUIZ_DEADLINE' | 'ASSIGNMENT_DEADLINE'; itemId: string; title: string; courseId: string; courseTitle: string
  at: string; endsAt: string | null; location: string | null; done: boolean
}
export interface WaiverItem { type: 'QUIZ' | 'ASSIGNMENT'; id: string; title: string; deadline: string | null; done: boolean; waived: boolean; waiverId: string | null; reason: string | null }

export interface AttemptReviewResponse {
  attemptId: string; attemptNumber: number
  essays: { questionText: string; textAnswer: string | null; maxPoints: number; awardedScore: number | null; feedback: string | null; graded: boolean }[]
  mistakes: { questionId: string; questionText: string }[]
}
export interface ContentHistoryEntry { action: 'CREATED' | 'UPDATED' | 'FILE_REPLACED'; version: number; changedAt: string; changedBy: string | null }
export type NotificationPrefs = Record<'COURSE_UPDATES' | 'GRADING' | 'REMINDERS' | 'MESSAGES', boolean>

// ---- Wave 2: Authoring, Learning Outcomes, Access Period & Content Flags ----

export interface LearningOutcomeResponse {
  id: string
  courseId: string
  code: string
  title: string
  description: string | null
  bloomLevel: BloomLevel
  position: number
  createdAt: string
  updatedAt: string
}

export interface RubricCriterionResponse {
  id: string
  assignmentId: string
  title: string
  description: string | null
  maxPoints: number
  position: number
  createdAt: string
}

export interface PublishValidationItem {
  code: string
  severity: 'ERROR' | 'WARNING'
  message: string
  targetType?: string | null
  targetId?: string | null
}

export interface PublishValidationResponse {
  valid: boolean
  canPublish?: boolean
  items: PublishValidationItem[]
  errors?: PublishValidationItem[]
  warnings?: PublishValidationItem[]
}

export interface ImportStructureRequest {
  learningOutcomes?: {
    code: string
    title: string
    description?: string | null
    bloomLevel: BloomLevel
    position?: number
  }[]
  modules: {
    title: string
    description?: string | null
    position?: number
    lessons: {
      title: string
      description?: string | null
      position?: number
      required?: boolean
      learningOutcomeCode?: string | null
    }[]
  }[]
}

export interface ImportStructureResponse {
  createdOutcomes: number
  createdModules: number
  createdLessons: number
  skippedDuplicates?: number
}

export interface BatchInviteCodeRequest {
  count: number
  codeType: InviteCodeType
  expiresAt?: string | null
  maxUses?: number | null
  extensionDays?: number | null
}

export interface BatchInviteCodeResponse {
  batchId: string
  count: number
  codeType: InviteCodeType
  codes: InviteCodeResponse[]
}

export interface ContentFlagResponse {
  id: string
  courseId: string
  targetType: ContentFlagTargetType
  targetId: string
  reportedBy: string
  reportedByEmail?: string | null
  reportedByName?: string | null
  category: ContentFlagCategory
  description: string
  status: ContentFlagStatus
  resolvedBy: string | null
  resolvedAt: string | null
  resolutionNote: string | null
  version: number
  createdAt: string
  updatedAt: string
}

export interface StreamHeartbeatResponse {
  active: boolean
  ttlSeconds: number
  archivedMonthlyWatchedSeconds?: number | null
  archivedMonthlyLimitSeconds?: number | null
  archivedQuotaWarning?: boolean
}

// ---- Wave 3: Exam & Essay Engine ----

export interface OpsStatusResponse {
  outbox: { pending: number; failed: number }
  notificationQueue: number
  deadLetterQueue: number
  examSubmissionQueue?: number
  examPanicMode?: boolean
  examPanicReason?: string | null
  examPanicSince?: string | null
}

// ---- Wave 4: Open Badges 3.0, CSAT/NPS Survey & Course Analytics ----

export interface CourseSurveyDto {
  id: string
  csatScore: number
  npsScore: number
  comment: string | null
  submittedAt: string
}

export interface CourseSurveyMeResponse {
  submitted: boolean
  eligible: boolean
  survey: CourseSurveyDto | null
}

export interface CourseSurveySubmitRequest {
  csatScore: number
  npsScore: number
  comment?: string | null
}

export interface CourseSurveySubmitResponse {
  survey: CourseSurveyDto
  completedNow: boolean
  certificateNumber: string | null
}

export type MistakeExplanationSource = 'AI_GENERATED' | 'ADMIN_EDITED'

export interface MistakeCacheEntry {
  id: string
  courseId: string
  questionId: string
  selectedOptionId: string
  questionText?: string | null
  selectedOptionText?: string | null
  promptVersion: string
  explanation: string
  source: MistakeExplanationSource
  hitCount: number
  inputTokens?: number | null
  outputTokens?: number | null
  model?: string | null
  createdAt: string
  updatedAt: string
}

export interface UpsertMistakeCacheRequest {
  questionId: string
  selectedOptionId: string
  promptVersion?: string
  explanation: string
}

export interface LessonDropOffItem {
  lessonId: string
  moduleTitle: string
  lessonTitle: string
  enrolledCount: number
  startedCount: number
  completedCount: number
  avgWatchedPercent: number
  completionRate: number
  dropOffRate: number
}

export interface LearningGainBucket {
  bucket: string
  count: number
}

export interface CourseLearningGain {
  pairedStudentCount: number
  avgPrePercent: number | null
  avgPostPercent: number | null
  avgLearningGain: number | null
  normalizedGain: number | null
  distribution: LearningGainBucket[]
}

export interface LoMasteryItem {
  learningOutcomeId: string
  code: string
  title: string
  bloomLevel: BloomLevel
  questionCount: number
  answerCount: number
  correctRate: number
  masteryLevel: 'HIGH' | 'MEDIUM' | 'LOW'
}

export interface CourseSurveyCommentItem {
  csatScore?: number
  npsScore?: number
  comment: string | null
  submittedAt?: string
}

export interface CourseCsatNpsSummary {
  responseCount: number
  avgCsat: number | null
  npsScore: number | null
  promoters: number
  passives: number
  detractors: number
  recentComments: (CourseSurveyCommentItem | string)[]
}

export interface CourseAnalyticsAiFinOps {
  totalTurns: number
  answeredTurns: number
  abstainedTurns: number
  fallbackTurns: number
  inputTokens: number
  outputTokens: number
  estimatedCostUsd: number
  avgLatencyMs?: number | null
  p95LatencyMs?: number | null
  mistakeCacheEntries: number
  mistakeCacheHits: number
  estimatedSavedTokens: number
  daily?: { date: string; turns: number; inputTokens: number; outputTokens: number; estimatedCostUsd?: number }[]
}

export interface CourseAnalyticsResponse {
  courseId?: string
  lessonDropOff: LessonDropOffItem[]
  learningGain: CourseLearningGain
  loMasteryMap: LoMasteryItem[]
  csatNps: CourseCsatNpsSummary
  aiFinOps: CourseAnalyticsAiFinOps
}
