package com.project.knowledgegraph.common;

import jakarta.persistence.EntityManagerFactory;
import org.neo4j.driver.Driver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.neo4j.core.DatabaseSelectionProvider;
import org.springframework.data.neo4j.core.transaction.Neo4jTransactionManager;
import org.springframework.orm.jpa.JpaTransactionManager;

/**
 * Transaction managers for the two stores.
 *
 * <p>Spring Boot only auto-configures the JPA {@code transactionManager} when no other
 * TransactionManager bean exists, so declaring the Neo4j one means declaring both.
 * JPA is primary: an unqualified {@code @Transactional} covers PostgreSQL only, and Neo4j
 * writes made inside it commit independently.
 */
@Configuration
public class Neo4jConfig {

    @Primary
    @Bean(name = "transactionManager")
    public JpaTransactionManager transactionManager(EntityManagerFactory entityManagerFactory) {
        return new JpaTransactionManager(entityManagerFactory);
    }

    @Bean(name = "neo4jTransactionManager")
    public Neo4jTransactionManager neo4jTransactionManager(Driver driver, DatabaseSelectionProvider databaseNameProvider) {
        return new Neo4jTransactionManager(driver, databaseNameProvider);
    }
}
