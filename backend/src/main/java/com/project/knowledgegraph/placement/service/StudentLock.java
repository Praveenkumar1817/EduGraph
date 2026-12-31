package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.interview.repository.InterviewAttemptRepository;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lets one transaction per student write at a time, together with the role drills. A request keeps the rows that it has
 * read, also from before it had to wait, so they are forgotten: what is read under the lock is what is stored now.
 */
@Component
public class StudentLock {

    private final InterviewAttemptRepository locks;
    private final EntityManager entityManager;

    public StudentLock(InterviewAttemptRepository locks, EntityManager entityManager) {
        this.locks = locks;
        this.entityManager = entityManager;
    }

    /** Has to be the first thing in a transaction, whose end releases the lock */
    @Transactional(propagation = Propagation.MANDATORY)
    public void acquire(String userId) {
        locks.lockStudent(userId);
        entityManager.flush();
        entityManager.clear();
    }
}
