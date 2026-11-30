package com.oep.corelms.controller;

import com.oep.corelms.config.SecurityConfig;
import com.oep.corelms.dto.course.CourseDtos;
import com.oep.corelms.dto.course.LessonContentDtos;
import com.oep.corelms.dto.course.LessonDtos;
import com.oep.corelms.dto.course.ModuleDtos;
import com.oep.corelms.dto.quiz.QuizDtos;
import com.oep.corelms.exception.GlobalExceptionHandler;
import com.oep.corelms.service.CourseManagementService;
import com.oep.corelms.service.JwtService;
import com.oep.corelms.service.QuizManagementService;
import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.enums.AccountStatus;
import com.oep.coremodel.enums.ContentType;
import com.oep.coremodel.enums.CourseInstructorRole;
import com.oep.coremodel.enums.CourseLifecycleStatus;
import com.oep.coremodel.enums.CourseVisibility;
import com.oep.coremodel.enums.LearningMode;
import com.oep.coremodel.enums.QuestionType;
import com.oep.coremodel.enums.QuizGradingPolicy;
import com.oep.coremodel.enums.UploadStatus;
import com.oep.coremodel.enums.UserRole;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({CourseManagementController.class, QuizManagementController.class})
@ContextConfiguration(classes = {
        CourseManagementController.class,
        QuizManagementController.class,
        SecurityConfig.class,
        JwtService.class,
        GlobalExceptionHandler.class
})
class CourseAndQuizApiIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private JwtService jwtService;

    @MockBean private CourseManagementService courseService;
    @MockBean private QuizManagementService quizService;

    private String bearer(UUID id, UserRole role) {
        User u = new User();
        u.setId(id);
        u.setEmail(role.name().toLowerCase() + "@vnu.edu.vn");
        u.setRole(role);
        u.setAccountStatus(AccountStatus.ACTIVE);
        return "Bearer " + jwtService.generateAccessToken(u);
    }

    @Test
    void courseControllerEndpoints_coverCatalogLifecycleInstructorsModulesLessonsAndContents() throws Exception {
        UUID instId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID moduleId = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();
        UUID contentId = UUID.randomUUID();
        String instAuth = bearer(instId, UserRole.INSTRUCTOR);
        String adminAuth = bearer(adminId, UserRole.ADMIN);

        CourseDtos.CourseResponse courseResp = new CourseDtos.CourseResponse(
                courseId, "Distributed Systems", "Desc", CourseVisibility.PUBLIC,
                CourseLifecycleStatus.PUBLISHED, 50, LearningMode.FREE_NAVIGATION,
                null, null, instId, Instant.now(), Instant.now());
        CourseDtos.CoursePage page = new CourseDtos.CoursePage(
                List.of(courseResp), new CourseDtos.PageInfo(1, 20, 1, false));

        // Public anonymous GET /api/v1/courses & /api/v1/courses/{courseId}
        when(courseService.listPublicCourses(1, 20, "dist")).thenReturn(page);
        mvc.perform(get("/api/v1/courses?q=dist"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].title").value("Distributed Systems"));

        when(courseService.getCourse(null, courseId)).thenReturn(courseResp);
        mvc.perform(get("/api/v1/courses/" + courseId))
                .andExpect(status().isOk());

        // Teaching courses, create, update, lifecycle transitions
        when(courseService.listTeachingCourses(instId, 1, 20)).thenReturn(page);
        mvc.perform(get("/api/v1/my/courses").header("Authorization", instAuth))
                .andExpect(status().isOk());

        when(courseService.createCourse(eq(instId), any())).thenReturn(courseResp);
        mvc.perform(post("/api/v1/courses").header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Distributed Systems\",\"capacity\":50}"))
                .andExpect(status().isCreated());

        when(courseService.updateCourse(eq(instId), eq(courseId), any())).thenReturn(courseResp);
        mvc.perform(patch("/api/v1/courses/" + courseId).header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Updated DS\"}"))
                .andExpect(status().isOk());

        when(courseService.publishCourse(instId, courseId)).thenReturn(courseResp);
        when(courseService.unpublishCourse(instId, courseId)).thenReturn(courseResp);
        when(courseService.archiveCourse(instId, courseId)).thenReturn(courseResp);
        when(courseService.restoreCourse(instId, courseId)).thenReturn(courseResp);
        when(courseService.disableCourse(adminId, courseId)).thenReturn(courseResp);
        when(courseService.enableCourse(adminId, courseId)).thenReturn(courseResp);

        mvc.perform(post("/api/v1/courses/" + courseId + "/publish").header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/courses/" + courseId + "/unpublish").header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/courses/" + courseId + "/archive").header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/courses/" + courseId + "/restore").header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/courses/" + courseId + "/disable").header("Authorization", adminAuth)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/courses/" + courseId + "/enable").header("Authorization", adminAuth)).andExpect(status().isOk());

        // Co-instructors
        UUID coInstId = UUID.randomUUID();
        CourseDtos.InstructorResponse instResp = new CourseDtos.InstructorResponse(
                coInstId, CourseInstructorRole.CO_INSTRUCTOR, Instant.now());
        when(courseService.listCourseInstructors(instId, courseId))
                .thenReturn(new CourseDtos.InstructorList(List.of(instResp)));
        when(courseService.addCoInstructor(eq(instId), eq(courseId), any())).thenReturn(instResp);
        when(courseService.removeCoInstructor(instId, courseId, coInstId))
                .thenReturn(new CourseDtos.DeleteInstructorResponse(true, coInstId));

        mvc.perform(get("/api/v1/courses/" + courseId + "/instructors").header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/courses/" + courseId + "/instructors").header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"instructor_id\":\"" + coInstId + "\"}"))
                .andExpect(status().isCreated());
        mvc.perform(delete("/api/v1/courses/" + courseId + "/instructors/" + coInstId).header("Authorization", instAuth))
                .andExpect(status().isOk());

        // Modules
        ModuleDtos.Response modResp = new ModuleDtos.Response(
                moduleId, courseId, "Mod 1", "Desc", 0, true, Instant.now(), Instant.now());
        when(courseService.listModules(instId, courseId, 1, 20))
                .thenReturn(new ModuleDtos.PageResponse(List.of(modResp), new CourseDtos.PageInfo(1, 20, 1, false)));
        when(courseService.createModule(eq(instId), eq(courseId), any())).thenReturn(modResp);
        when(courseService.getModule(instId, courseId, moduleId)).thenReturn(modResp);
        when(courseService.updateModule(eq(instId), eq(courseId), eq(moduleId), any())).thenReturn(modResp);
        when(courseService.reorderModules(eq(instId), eq(courseId), any()))
                .thenReturn(new ModuleDtos.ReorderResponse(true, List.of(moduleId)));

        mvc.perform(get("/api/v1/courses/" + courseId + "/modules").header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/courses/" + courseId + "/modules").header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Mod 1\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/courses/" + courseId + "/modules/" + moduleId).header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(patch("/api/v1/courses/" + courseId + "/modules/" + moduleId).header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Mod 1 Updated\"}"))
                .andExpect(status().isOk());
        mvc.perform(patch("/api/v1/courses/" + courseId + "/module-order").header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ordered_ids\":[\"" + moduleId + "\"]}"))
                .andExpect(status().isOk());

        // Lessons
        LessonDtos.Response lessonResp = new LessonDtos.Response(
                lessonId, moduleId, "Lesson 1", "Desc", 0, true, Instant.now(), Instant.now());
        when(courseService.listLessons(instId, courseId, moduleId, 1, 20))
                .thenReturn(new LessonDtos.PageResponse(List.of(lessonResp), new CourseDtos.PageInfo(1, 20, 1, false)));
        when(courseService.createLesson(eq(instId), eq(courseId), eq(moduleId), any())).thenReturn(lessonResp);
        when(courseService.getLesson(instId, courseId, moduleId, lessonId)).thenReturn(lessonResp);
        when(courseService.updateLesson(eq(instId), eq(courseId), eq(moduleId), eq(lessonId), any())).thenReturn(lessonResp);
        when(courseService.reorderLessons(eq(instId), eq(courseId), eq(moduleId), any()))
                .thenReturn(new LessonDtos.ReorderResponse(true, List.of(lessonId)));

        String lessonsBase = "/api/v1/courses/" + courseId + "/modules/" + moduleId + "/lessons";
        mvc.perform(get(lessonsBase).header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(post(lessonsBase).header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Lesson 1\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get(lessonsBase + "/" + lessonId).header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(patch(lessonsBase + "/" + lessonId).header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Lesson 1 Updated\"}"))
                .andExpect(status().isOk());
        mvc.perform(patch("/api/v1/courses/" + courseId + "/modules/" + moduleId + "/lesson-order")
                        .header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ordered_ids\":[\"" + lessonId + "\"]}"))
                .andExpect(status().isOk());

        // Lesson Contents
        LessonContentDtos.Response lcResp = new LessonContentDtos.Response(
                contentId, lessonId, ContentType.TEXT, "Reading", "Hello", null, null, null, null,
                UploadStatus.AVAILABLE, 0, 1, Instant.now(), Instant.now());
        when(courseService.listLessonContents(instId, courseId, moduleId, lessonId, 1, 20, null))
                .thenReturn(new LessonContentDtos.PageResponse(List.of(lcResp), new CourseDtos.PageInfo(1, 20, 1, false)));
        when(courseService.createLessonContent(eq(instId), eq(courseId), eq(moduleId), eq(lessonId), any())).thenReturn(lcResp);
        when(courseService.getLessonContent(instId, courseId, moduleId, lessonId, contentId)).thenReturn(lcResp);
        when(courseService.updateLessonContent(eq(instId), eq(courseId), eq(moduleId), eq(lessonId), eq(contentId), any())).thenReturn(lcResp);
        when(courseService.deleteLessonContent(instId, courseId, moduleId, lessonId, contentId))
                .thenReturn(new LessonContentDtos.DeleteResponse(true, contentId));

        String contentsBase = lessonsBase + "/" + lessonId + "/contents";
        mvc.perform(get(contentsBase).header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(post(contentsBase).header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content_type\":\"TEXT\",\"title\":\"Reading\",\"text_content\":\"Hello\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get(contentsBase + "/" + contentId).header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(patch(contentsBase + "/" + contentId).header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Reading 2\"}"))
                .andExpect(status().isOk());
        mvc.perform(delete(contentsBase + "/" + contentId).header("Authorization", instAuth)).andExpect(status().isOk());
    }

    @Test
    void quizControllerEndpoints_coverQuizzesBanksQuestionsReorderAndResults() throws Exception {
        UUID instId = UUID.randomUUID();
        UUID courseId = UUID.randomUUID();
        UUID quizId = UUID.randomUUID();
        UUID bankId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID resultId = UUID.randomUUID();
        String instAuth = bearer(instId, UserRole.INSTRUCTOR);
        QuizDtos.PageInfo pageInfo = new QuizDtos.PageInfo(1, 20, 1, false);

        QuizDtos.QuizResponse quizResp = new QuizDtos.QuizResponse(
                quizId, courseId, null, "Quiz 1", "Desc", "FIXED", 600, null,
                2, QuizGradingPolicy.HIGHEST, false, false, true, false, false, instId, Instant.now(), Instant.now());
        when(quizService.listQuizzes(instId, courseId, 1, 20)).thenReturn(new QuizDtos.QuizPage(List.of(quizResp), pageInfo));
        when(quizService.createQuiz(eq(instId), eq(courseId), any())).thenReturn(quizResp);
        when(quizService.getQuiz(instId, courseId, quizId)).thenReturn(quizResp);
        when(quizService.updateQuiz(eq(instId), eq(courseId), eq(quizId), any())).thenReturn(quizResp);
        when(quizService.deleteQuiz(instId, courseId, quizId)).thenReturn(new QuizDtos.DeleteResponse(true, quizId));

        String base = "/api/v1/courses/" + courseId;
        mvc.perform(get(base + "/quizzes").header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(post(base + "/quizzes").header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Quiz 1\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get(base + "/quizzes/" + quizId).header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(patch(base + "/quizzes/" + quizId).header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Quiz 1 Edited\"}"))
                .andExpect(status().isOk());
        mvc.perform(delete(base + "/quizzes/" + quizId).header("Authorization", instAuth)).andExpect(status().isOk());

        // Question Banks
        QuizDtos.BankResponse bankResp = new QuizDtos.BankResponse(bankId, courseId, "Bank 1", instId, Instant.now());
        when(quizService.listQuestionBanks(instId, courseId, 1, 20)).thenReturn(new QuizDtos.BankPage(List.of(bankResp), pageInfo));
        when(quizService.createQuestionBank(eq(instId), eq(courseId), any())).thenReturn(bankResp);
        when(quizService.getQuestionBank(instId, courseId, bankId)).thenReturn(bankResp);
        when(quizService.updateQuestionBank(eq(instId), eq(courseId), eq(bankId), any())).thenReturn(bankResp);
        when(quizService.deleteQuestionBank(instId, courseId, bankId)).thenReturn(new QuizDtos.DeleteResponse(true, bankId));

        mvc.perform(get(base + "/question-banks").header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(post(base + "/question-banks").header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Bank 1\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get(base + "/question-banks/" + bankId).header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(patch(base + "/question-banks/" + bankId).header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Bank 1 Renamed\"}"))
                .andExpect(status().isOk());
        mvc.perform(delete(base + "/question-banks/" + bankId).header("Authorization", instAuth)).andExpect(status().isOk());

        // Questions & Reorder
        QuizDtos.QuestionResponse qResp = new QuizDtos.QuestionResponse(
                questionId, bankId, QuestionType.TRUE_FALSE, "Is Java typed?", null, BigDecimal.ONE, 0,
                List.of(new QuizDtos.OptionResponse(UUID.randomUUID(), "True", true, 0),
                        new QuizDtos.OptionResponse(UUID.randomUUID(), "False", false, 1)),
                instId, Instant.now(), Instant.now());
        when(quizService.listQuestions(instId, courseId, quizId, 1, 20)).thenReturn(new QuizDtos.QuestionPage(List.of(qResp), pageInfo));
        when(quizService.createQuestion(eq(instId), eq(courseId), eq(quizId), any())).thenReturn(qResp);
        when(quizService.getQuestion(instId, courseId, quizId, questionId)).thenReturn(qResp);
        when(quizService.updateQuestion(eq(instId), eq(courseId), eq(quizId), eq(questionId), any())).thenReturn(qResp);
        when(quizService.deleteQuestion(instId, courseId, quizId, questionId)).thenReturn(new QuizDtos.DeleteResponse(true, questionId));
        when(quizService.reorderQuestions(eq(instId), eq(courseId), eq(quizId), any()))
                .thenReturn(new QuizDtos.ReorderResponse(true, 1, List.of(questionId)));

        String qBase = base + "/quizzes/" + quizId + "/questions";
        mvc.perform(get(qBase).header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(post(qBase).header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question_type\":\"TRUE_FALSE\",\"question_text\":\"Is Java typed?\",\"options\":[{\"option_text\":\"True\",\"is_correct\":true},{\"option_text\":\"False\",\"is_correct\":false}]}"))
                .andExpect(status().isCreated());
        mvc.perform(get(qBase + "/" + questionId).header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(patch(qBase + "/" + questionId).header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"question_text\":\"Edited?\"}"))
                .andExpect(status().isOk());
        mvc.perform(post(qBase + "/reorder").header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"ordered_ids\":[\"" + questionId + "\"]}"))
                .andExpect(status().isOk());
        mvc.perform(delete(qBase + "/" + questionId).header("Authorization", instAuth)).andExpect(status().isOk());

        // Results & Adjust score
        QuizDtos.QuizResultResponse resResp = new QuizDtos.QuizResultResponse(
                resultId, UUID.randomUUID(), BigDecimal.valueOf(8), BigDecimal.valueOf(9), instId, "Good", Instant.now(), Instant.now());
        when(quizService.listResults(instId, courseId, quizId, 1, 20)).thenReturn(new QuizDtos.ResultPage(List.of(resResp), pageInfo));
        when(quizService.adjustScore(eq(instId), eq(courseId), eq(quizId), eq(resultId), any())).thenReturn(resResp);

        mvc.perform(get(base + "/quizzes/" + quizId + "/results").header("Authorization", instAuth)).andExpect(status().isOk());
        mvc.perform(post(base + "/quizzes/" + quizId + "/results/" + resultId + "/adjust-score")
                        .header("Authorization", instAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"final_score\":9,\"adjustment_reason\":\"Good\"}"))
                .andExpect(status().isOk());
    }
}
