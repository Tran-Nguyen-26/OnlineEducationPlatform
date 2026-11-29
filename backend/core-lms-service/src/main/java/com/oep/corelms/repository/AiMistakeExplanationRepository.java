package com.oep.corelms.repository;

import com.oep.coremodel.entity.quiz.AiMistakeExplanation;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AiMistakeExplanationRepository extends JpaRepository<AiMistakeExplanation, UUID> {

    Optional<AiMistakeExplanation> findByQuestion_IdAndSelectedOption_IdAndPromptVersion(
            UUID questionId, UUID selectedOptionId, String promptVersion);

    @EntityGraph(attributePaths = {"question", "selectedOption"})
    List<AiMistakeExplanation> findByCourse_IdOrderByUpdatedAtDesc(UUID courseId);

    @Modifying
    @Query("update AiMistakeExplanation m set m.hitCount = m.hitCount + 1 where m.id = :id")
    void incrementHitCount(@Param("id") UUID id);

    @Modifying
    @Query("update AiMistakeExplanation m set m.hitCount = m.hitCount + 1 "
            + "where m.question.id = :questionId and m.selectedOption.id = :optionId "
            + "and m.promptVersion = :promptVersion")
    void incrementHitCountByKey(@Param("questionId") UUID questionId,
                                @Param("optionId") UUID optionId,
                                @Param("promptVersion") String promptVersion);
}
