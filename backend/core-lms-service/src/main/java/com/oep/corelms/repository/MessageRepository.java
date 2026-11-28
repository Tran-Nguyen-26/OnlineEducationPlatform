package com.oep.corelms.repository;

import com.oep.coremodel.entity.social.Message;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MessageRepository extends JpaRepository<Message, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Message m where m.id = :id")
    Optional<Message> findByIdForUpdate(@Param("id") UUID id);

    List<Message> findByChannel_IdOrderByCreatedAtAsc(UUID channelId);
    List<Message> findByChannel_IdAndLessonIsNullOrderByCreatedAtAsc(UUID channelId);
    List<Message> findByChannel_IdAndLesson_IdOrderByCreatedAtAsc(UUID channelId, UUID lessonId);
}
