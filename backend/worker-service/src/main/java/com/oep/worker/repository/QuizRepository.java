package com.oep.worker.repository;

import com.oep.coremodel.entity.quiz.Quiz;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface QuizRepository extends JpaRepository<Quiz, UUID> {
}
