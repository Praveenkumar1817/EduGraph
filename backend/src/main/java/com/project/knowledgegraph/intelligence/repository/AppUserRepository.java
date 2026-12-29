package com.project.knowledgegraph.intelligence.repository;

import com.project.knowledgegraph.intelligence.domain.AppUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

public interface AppUserRepository extends JpaRepository<AppUser, String> {
    Optional<AppUser> findByUsername(String username);

    /** Atomic, so the parallel first requests of a new user cannot collide on the primary key. */
    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO app_users (id, username, display_name, role, daily_study_minutes, created_at, updated_at)
            VALUES (:id, :id, :displayName, 'STUDENT', 60, now(), now())
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    void insertStudentIfAbsent(String id, String displayName);
}
