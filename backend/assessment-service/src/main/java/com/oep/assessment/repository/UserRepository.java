package com.oep.assessment.repository;

import com.oep.coremodel.entity.identity.User;
import com.oep.coremodel.enums.UserRole;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {
    List<User> findByRole(UserRole role);
}
