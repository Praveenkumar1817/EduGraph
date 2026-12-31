package com.project.knowledgegraph.interview.domain;

import com.project.knowledgegraph.interview.domain.RoleProfile.DomainWeight;
import com.project.knowledgegraph.interview.domain.RoleProfile.Priority;
import org.springframework.stereotype.Component;

import java.util.*;

import static com.project.knowledgegraph.interview.domain.RoleProfile.Priority.*;

/** The roles that students can prepare for. To add one, add it to {@link #ROLES}; everything else follows from it. */
@Component
public class RoleProfileRegistry {

    private static final double MUST_HAVE_FLOOR = 0.60;

    // The graph calls these OS, DBMS, Networks, OOP and DSA; material of the student can bring other names.
    private static final Subject DBMS = new Subject("DBMS",
            "DBMS", "Databases", "Database Systems", "Database Management", "SQL", "RDBMS");
    private static final Subject DSA = new Subject("DSA",
            "DSA", "Algorithms", "Data Structures", "Data Structures and Algorithms");
    private static final Subject OS = new Subject("Operating Systems", "OS", "Operating Systems");
    private static final Subject NETWORKS = new Subject("Computer Networks",
            "Networks", "Networking", "CN", "Computer Networks", "Computer Networking");
    private static final Subject OOPS = new Subject("OOPS", "OOP", "OOPS", "Object Oriented");
    private static final Subject SOFTWARE_ENGINEERING = new Subject("Software Engineering",
            "Software Engineering", "Software Design", "Design Patterns", "SDLC");
    private static final Subject AI_ML = new Subject("AI / ML",
            "AI", "ML", "Machine Learning", "Deep Learning", "NLP", "Data Science", "Statistics");
    private static final Subject OOPS_AND_SOFTWARE_ENGINEERING = new Subject("OOPS / Software Engineering",
            OOPS, SOFTWARE_ENGINEERING);

    private static final List<RoleProfile> ROLES = List.of(
            new RoleProfile("backend-developer", "Backend Developer",
                    "Builds and runs the services and data stores behind an application.",
                    List.of("Online coding assessment", "DSA and problem solving", "DBMS, OS and networks fundamentals", "Project and design discussion"),
                    List.of(DBMS.at(0.25, MUST_HAVE), DSA.at(0.25, MUST_HAVE), OS.at(0.20, HIGH), NETWORKS.at(0.20, HIGH),
                            OOPS_AND_SOFTWARE_ENGINEERING.at(0.10, MEDIUM))),
            new RoleProfile("dsa-sde1", "DSA-Focused SDE-1",
                    "Entry-level software engineer at a company that selects by problem solving.",
                    List.of("Online coding assessment", "Two DSA rounds", "Computer science fundamentals"),
                    List.of(DSA.at(0.45, MUST_HAVE), OOPS.at(0.15, HIGH), DBMS.at(0.15, HIGH), OS.at(0.15, MEDIUM), NETWORKS.at(0.10, MEDIUM))),
            new RoleProfile("devops-engineer", "DevOps / Systems Engineer",
                    "Keeps systems running, automates their operation and finds faults in them.",
                    List.of("Linux and operating systems", "Networking and troubleshooting", "Automation and incident scenarios"),
                    List.of(OS.at(0.35, MUST_HAVE), NETWORKS.at(0.35, MUST_HAVE), DBMS.at(0.15, MEDIUM), SOFTWARE_ENGINEERING.at(0.15, MEDIUM))),
            new RoleProfile("data-engineer", "Data Engineer",
                    "Designs data stores and the pipelines that fill them.",
                    List.of("SQL and data modelling", "DSA and coding", "Pipeline design discussion"),
                    List.of(DBMS.at(0.40, MUST_HAVE), DSA.at(0.25, HIGH), OS.at(0.15, MEDIUM), NETWORKS.at(0.10, MEDIUM), SOFTWARE_ENGINEERING.at(0.10, MEDIUM))),
            new RoleProfile("fullstack-engineer", "Frontend / Full-Stack Engineer",
                    "Builds user interfaces and the services they talk to.",
                    List.of("Online coding assessment", "Web and networking fundamentals", "Object-oriented design", "Project discussion"),
                    List.of(DSA.at(0.30, MUST_HAVE), NETWORKS.at(0.25, HIGH), DBMS.at(0.20, HIGH), OOPS_AND_SOFTWARE_ENGINEERING.at(0.25, HIGH))),
            new RoleProfile("ai-ml-engineer", "AI / ML Engineer",
                    "Builds, evaluates, and deploys machine learning and NLP pipelines.",
                    List.of("Python & DSA coding", "ML theory, loss functions & evaluation", "NLP / embeddings & RAG system design", "Project deep-dive"),
                    List.of(AI_ML.at(0.40, MUST_HAVE), DSA.at(0.25, MUST_HAVE), DBMS.at(0.15, MEDIUM), OS.at(0.10, MEDIUM), SOFTWARE_ENGINEERING.at(0.10, MEDIUM))));

    public List<RoleProfile> all() {
        return ROLES;
    }

    /** @throws IllegalArgumentException if there is no such role */
    public RoleProfile get(String roleId) {
        return ROLES.stream().filter(r -> r.roleId().equals(roleId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown role. Use one of: "
                        + String.join(", ", ROLES.stream().map(RoleProfile::roleId).toList())));
    }

    private record Subject(String name, List<String> aliases) {
        Subject(String name, String... aliases) {
            this(name, List.of(aliases));
        }

        Subject(String name, Subject first, Subject second) {
            this(name, java.util.stream.Stream.of(first, second).flatMap(s -> s.aliases().stream()).toList());
        }

        DomainWeight at(double weight, Priority priority) {
            return new DomainWeight(name, aliases, weight, priority, priority == MUST_HAVE ? MUST_HAVE_FLOOR : 0);
        }
    }
}
