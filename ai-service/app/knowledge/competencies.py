"""The vocabulary of competencies: what they are called, which abilities they need, and what hints at them.

This is a dictionary, not a profile of any job. It holds no weights: which competencies matter, and how much, follows
from the text of each job description.
"""
import re
from dataclasses import dataclass, field
from typing import Dict, List, Sequence, Tuple

# --- dimensions: the abilities that an interview can show -----------------------------------------
CONCEPT = "CONCEPTUAL_UNDERSTANDING"
EXPLAIN = "TECHNICAL_EXPLANATION"
APPLY = "PRACTICAL_APPLICATION"
SOLVE = "PROBLEM_SOLVING"
DEBUG = "DEBUGGING"
COMPLEXITY = "COMPLEXITY_ANALYSIS"
TRADE_OFF = "TRADE_OFF_REASONING"
COMMUNICATE = "COMMUNICATION"
TIMED = "TIME_CONSTRAINED_PERFORMANCE"
DIMENSIONS = (CONCEPT, EXPLAIN, APPLY, SOLVE, DEBUG, COMPLEXITY, TRADE_OFF, COMMUNICATE, TIMED)

FOUNDATIONAL, INTERMEDIATE, ADVANCED, EXPERT = LEVELS = ("FOUNDATIONAL", "INTERMEDIATE", "ADVANCED", "EXPERT")

FUNDAMENTALS, DSA, DEBUGGING, SYSTEM_DESIGN, PROJECT, BEHAVIOURAL = MODES = (
    "FUNDAMENTALS", "DSA", "DEBUGGING", "SYSTEM_DESIGN", "PROJECT", "BEHAVIOURAL")


@dataclass(frozen=True)
class Competency:
    """
    aliases:    names that state the competency; one that starts with "=" has to match in upper and lower case
    concepts:   names that its concepts have in a knowledge graph
    builds_on:  other competencies that it needs
    implied_by: (pattern, whether the hint is strong): wording that suggests it without naming it
    titles:     pattern of job titles that suggest it without naming it
    """
    id: str
    name: str
    area: str
    description: str
    aliases: Tuple[str, ...]
    dimensions: Tuple[str, ...]
    modes: Tuple[str, ...] = (FUNDAMENTALS,)
    concepts: Tuple[str, ...] = ()
    builds_on: Tuple[str, ...] = ()
    implied_by: Tuple[Tuple[str, bool], ...] = ()
    titles: str = ""
    patterns: Tuple[re.Pattern, ...] = field(default=(), compare=False)


def alias_pattern(alias: str) -> re.Pattern:
    exact = alias.startswith("=")
    words = r"[\s\-/]+".join(re.escape(w) for w in alias.lstrip("=").split())
    # "C" is neither part of "C++" nor of "C#", and ".NET" starts with a dot
    return re.compile(rf"(?<![\w+#]){words}(?![\w+#])(?!\.(?:js|io)\b)", 0 if exact else re.IGNORECASE)


_KNOWLEDGE = (CONCEPT, EXPLAIN, APPLY, TRADE_OFF)
_CODE = (CONCEPT, EXPLAIN, APPLY, DEBUG)
_ENGINEER = r"\b(?:software|application|platform|backend|back[- ]end|full[- ]?stack|sde|sdet|swe)\b|\bdeveloper\b|\bprogrammer\b"


def _c(id, name, area, description, aliases, dimensions=_KNOWLEDGE, **more) -> Competency:
    return Competency(id, name, area, description, tuple(aliases), tuple(dimensions),
                      patterns=tuple(alias_pattern(a) for a in aliases), **more)


COMPETENCIES: Tuple[Competency, ...] = (
    _c("dsa", "Data Structures and Algorithms", "DSA",
       "Choosing data structures and algorithms, solving coding problems and analysing their complexity",
       ["data structures and algorithms", "data structures", "algorithms", "algorithm design", "=DSA", "competitive programming",
        "coding problems", "leetcode"],
       (SOLVE, COMPLEXITY, EXPLAIN, TIMED), modes=(DSA,),
       concepts=("Array", "Linked List", "Stack", "Queue", "Hash Table", "Sorting", "Searching", "Binary Search", "Merge Sort",
                 "Quick Sort", "Tree", "Binary Tree", "BST", "Heap", "Graph", "Dynamic Programming"),
       implied_by=((r"\bproblem[- ]solving\b", True), (r"\bcomputer science fundamentals\b", True), (r"\bcoding (?:test|round|assessment)\b", True)),
       titles=_ENGINEER),
    _c("java", "Java", "PROGRAMMING", "The Java language, its collections, memory model and concurrency",
       ["java", "java 8", "java 11", "java 17", "j2ee", "jvm", "core java"], _CODE, modes=(FUNDAMENTALS, DEBUGGING),
       concepts=("Class", "Object", "Interface", "Programming Basics"), builds_on=("oop",),
       implied_by=((r"\bspring(?: boot| framework| mvc)?\b|\bhibernate\b", True),)),
    _c("python", "Python", "PROGRAMMING", "The Python language, its data model, collections and concurrency",
       ["python", "python 3", "python3"], _CODE, modes=(FUNDAMENTALS, DEBUGGING), concepts=("Programming Basics",),
       implied_by=((r"\bdjango\b|\bflask\b|\bfastapi\b|\bpandas\b|\bnumpy\b", True),)),
    _c("cpp", "C++", "PROGRAMMING", "The C++ language, object lifetime, memory management and the standard library",
       ["c++", "c/c++", "cpp", "modern c++"], _CODE, modes=(FUNDAMENTALS, DEBUGGING), concepts=("Programming Basics", "Class", "Object")),
    _c("javascript", "JavaScript / TypeScript", "PROGRAMMING", "JavaScript and TypeScript, asynchronous code and the event loop",
       ["javascript", "typescript", "=JS", "es6", "node.js", "nodejs", "=Node"], _CODE, modes=(FUNDAMENTALS, DEBUGGING), concepts=("Programming Basics",),
       implied_by=((r"\breact(?:\.?js)?\b|\bangular\b|\bvue(?:\.?js)?\b|\bnext\.?js\b", True),)),
    _c("oop", "Object-Oriented Programming", "PROGRAMMING", "Encapsulation, inheritance, polymorphism and object-oriented design",
       ["object-oriented programming", "object oriented programming", "object-oriented design", "object oriented", "=OOP", "=OOPS", "=OOPs", "ooad",
        "solid principles"], (CONCEPT, EXPLAIN, APPLY, TRADE_OFF),
       concepts=("Class", "Object", "Encapsulation", "Inheritance", "Polymorphism", "Abstraction", "Interface", "SOLID Principles", "Design Patterns")),
    _c("concurrency", "Concurrency", "PROGRAMMING", "Threads, synchronization, race conditions and parallel execution",
       ["concurrency", "multithreading", "multi-threading", "multithreaded", "parallel programming", "thread safety", "asynchronous programming"],
       (CONCEPT, EXPLAIN, DEBUG, TRADE_OFF), modes=(FUNDAMENTALS, DEBUGGING), concepts=("Thread", "Synchronization", "Mutex", "Semaphore", "Deadlock"),
       builds_on=("os",)),
    _c("dbms", "Databases and SQL", "CORE_CS", "Relational databases, SQL, transactions, indexing and query optimisation",
       ["dbms", "rdbms", "sql", "mysql", "postgresql", "postgres", "oracle database", "sql server", "relational databases", "relational database",
        "databases", "database systems", "query optimization", "query optimisation", "database"],
       (CONCEPT, EXPLAIN, APPLY, TRADE_OFF),
       concepts=("Database", "Relational Model", "SQL", "JOIN", "Aggregation", "Normalization", "Transactions", "ACID Properties", "Index")),
    _c("database-design", "Database Design", "CORE_CS", "Data modelling, schema design and choosing how data is stored",
       ["database design", "schema design", "data modeling", "data modelling", "database schemas"], (CONCEPT, APPLY, TRADE_OFF),
       modes=(FUNDAMENTALS, SYSTEM_DESIGN), concepts=("Relational Model", "Normalization", "NoSQL", "Index"), builds_on=("dbms",)),
    _c("nosql", "NoSQL Databases", "BACKEND", "Document, key-value and wide-column stores and when to use them",
       ["nosql", "mongodb", "cassandra", "dynamodb", "couchbase", "neo4j", "document database"], (CONCEPT, APPLY, TRADE_OFF),
       concepts=("NoSQL",), builds_on=("dbms",)),
    _c("os", "Operating Systems", "CORE_CS", "Processes, threads, memory management, scheduling and synchronization",
       ["operating systems", "operating system", "operating system concepts", "=OS concepts", "=OS", "os internals"], (CONCEPT, EXPLAIN, APPLY),
       concepts=("Operating System", "Process", "Thread", "Synchronization", "Mutex", "Semaphore", "Deadlock", "Deadlock Prevention",
                 "Deadlock Avoidance", "Deadlock Detection", "Paging", "Virtual Memory", "Scheduling"),
       implied_by=((r"\bcomputer science fundamentals\b|\bcs fundamentals\b", True),)),
    _c("networks", "Computer Networks", "CORE_CS", "The layers of the internet: IP, TCP, UDP, DNS and HTTP",
       ["computer networks", "computer networking", "networking", "tcp/ip", "=TCP", "network protocols", "=DNS", "http protocol"], (CONCEPT, EXPLAIN, APPLY),
       concepts=("Network Basics", "OSI Model", "TCP-IP Model", "IP", "Router", "TCP", "UDP", "HTTP", "DNS", "Socket"),
       implied_by=((r"\bcomputer science fundamentals\b|\bcs fundamentals\b", True),)),
    _c("backend", "Backend Development", "BACKEND", "Building server applications that expose services and work with databases",
       ["backend development", "back-end development", "backend services", "backend systems", "backend", "back-end", "server-side", "spring boot", "spring",
        "django", "flask", "fastapi", "express", ".net core", "hibernate"], (CONCEPT, EXPLAIN, APPLY, TRADE_OFF),
       builds_on=("rest-api", "dbms"), implied_by=((r"\bservices? (?:that|which|used)\b", False),)),
    _c("rest-api", "REST API Design", "BACKEND", "Designing HTTP APIs: resources, methods, status codes, versioning and idempotency",
       ["rest apis", "rest api", "restful", "restful apis", "restful services", "=REST", "api design", "api development", "apis", "graphql", "grpc", "web services"],
       (CONCEPT, APPLY, TRADE_OFF), concepts=("HTTP",), builds_on=("networks",)),
    _c("security", "Authentication and Security", "BACKEND", "Authentication, authorisation, tokens, sessions and common web vulnerabilities",
       ["authentication", "authorization", "authorisation", "oauth", "oauth2", "=JWT", "application security", "secure coding", "security best practices", "owasp"],
       (CONCEPT, EXPLAIN, APPLY, TRADE_OFF), builds_on=("rest-api",)),
    _c("caching", "Caching", "BACKEND", "Caching strategies, invalidation and in-memory stores",
       ["caching", "redis", "memcached", "=CDN", "cache"], (CONCEPT, APPLY, TRADE_OFF),
       implied_by=((r"\blow[- ]latency\b", False),)),
    _c("messaging", "Messaging and Event Streaming", "BACKEND", "Message queues, event streams and asynchronous processing",
       ["kafka", "apache kafka", "rabbitmq", "message queues", "message queue", "message brokers", "event-driven", "event driven", "=SQS", "pub/sub", "event streaming"],
       (CONCEPT, APPLY, TRADE_OFF), builds_on=("distributed-systems",)),
    _c("distributed-systems", "Distributed Systems", "SYSTEM_DESIGN", "Partitioning, replication, consistency and failure in systems of many machines",
       ["distributed systems", "distributed system", "distributed computing", "microservices", "microservice", "microservices architecture", "service-oriented architecture"],
       (CONCEPT, EXPLAIN, APPLY, TRADE_OFF), modes=(FUNDAMENTALS, SYSTEM_DESIGN), builds_on=("networks", "dbms"),
       implied_by=((r"\bscal(?:able|ability|e|ing)\b", False), (r"\bhigh(?:ly)?[- ]availab\w+", True), (r"\bfault[- ]toleran\w+", True),
                   (r"\bhigh[- ]throughput\b", True), (r"\bmillions of (?:users|requests|transactions)\b", False))),
    _c("system-design", "System Design", "SYSTEM_DESIGN", "Designing the architecture of a system from requirements to components and trade-offs",
       ["system design", "systems design", "software architecture", "high-level design", "low-level design", "=HLD", "=LLD", "architecture design",
        "designing scalable", "design scalable"],
       (SOLVE, APPLY, TRADE_OFF, COMMUNICATE), modes=(SYSTEM_DESIGN,), builds_on=("distributed-systems", "database-design"),
       implied_by=((r"\bscalable (?:applications?|systems?|services?|software|platforms?|solutions?|backend)\b", True),
                   (r"\bdesign(?:ing)? (?:and (?:build|develop|implement)\w*|new) \w+", False), (r"\barchitect(?:ure|ural)?\b", True))),
    _c("debugging", "Debugging", "DEBUGGING", "Finding the root cause of faults in code and in running systems",
       ["debugging", "debug", "troubleshooting", "troubleshoot", "root cause analysis", "root-cause analysis"],
       (DEBUG, EXPLAIN, APPLY), modes=(DEBUGGING,),
       implied_by=((r"\bproduction (?:issues?|incidents?|problems?)\b|\bon[- ]call\b", True), (r"\b(?:fix|resolve|resolving|fixing)\w* (?:bugs|issues|defects)\b", True))),
    _c("performance", "Performance Engineering", "DEBUGGING", "Finding bottlenecks and reasoning about latency, throughput and resources",
       ["performance optimization", "performance optimisation", "performance tuning", "performance trade-offs", "profiling"], (DEBUG, APPLY, TRADE_OFF),
       modes=(DEBUGGING, FUNDAMENTALS), implied_by=((r"\bperforman(?:ce|t)\b|\blow[- ]latency\b", False),)),
    _c("software-engineering", "Software Engineering Practice", "SOFTWARE_ENGINEERING", "Maintainable code, design patterns, reviews and version control",
       ["software engineering", "clean code", "maintainable code", "design patterns", "code reviews", "code review", "git", "version control", "agile", "scrum",
        "software development life cycle", "sdlc"], (CONCEPT, APPLY, TRADE_OFF), concepts=("Design Patterns", "SOLID Principles"), builds_on=("oop",),
       implied_by=((r"\bmaintainab\w+|\bwell[- ]designed\b|\bcode quality\b|\bbest practices\b", True),)),
    _c("testing", "Testing", "SOFTWARE_ENGINEERING", "Unit, integration and end-to-end tests and what each is good for",
       ["unit testing", "unit tests", "automated testing", "test automation", "integration testing", "integration tests", "=TDD", "junit", "pytest", "selenium", "testing"],
       (CONCEPT, APPLY, TRADE_OFF)),
    _c("docker", "Docker and Containers", "INFRASTRUCTURE", "Container images, isolation and running applications in containers",
       ["docker", "containers", "containerization", "containerisation", "containerized"], (CONCEPT, APPLY, TRADE_OFF), builds_on=("linux",)),
    _c("kubernetes", "Kubernetes", "INFRASTRUCTURE", "Orchestrating containers: pods, deployments, services and health checks",
       ["kubernetes", "=K8s", "=k8s", "helm", "container orchestration"], (CONCEPT, APPLY, DEBUG), builds_on=("docker",)),
    _c("cloud", "Cloud Infrastructure", "INFRASTRUCTURE", "Running systems on cloud platforms: compute, storage, networks and cost",
       ["=AWS", "amazon web services", "azure", "=GCP", "google cloud", "cloud platforms", "cloud infrastructure", "cloud computing", "cloud services", "cloud", "terraform"],
       (CONCEPT, APPLY, TRADE_OFF)),
    _c("ci-cd", "CI/CD", "INFRASTRUCTURE", "Automated builds, tests and deployments",
       ["ci/cd", "continuous integration", "continuous delivery", "continuous deployment", "jenkins", "github actions", "gitlab ci", "devops"], (CONCEPT, APPLY, TRADE_OFF),
       builds_on=("testing",)),
    _c("linux", "Linux", "INFRASTRUCTURE", "Working with Linux: processes, files, permissions and the shell",
       ["linux", "unix", "shell scripting", "bash", "shell scripts"], (CONCEPT, APPLY, DEBUG), concepts=("Operating System", "Process"), builds_on=("os",)),
    _c("observability", "Monitoring and Observability", "INFRASTRUCTURE", "Metrics, logs, traces and alerting",
       ["observability", "monitoring", "prometheus", "grafana", "logging", "distributed tracing", "elk", "datadog"], (CONCEPT, APPLY, DEBUG)),
    _c("frontend", "Frontend Development", "FRONTEND", "Building user interfaces, state management and rendering in the browser",
       ["frontend development", "front-end development", "frontend", "front-end", "react", "react.js", "reactjs", "angular", "vue", "vue.js", "html", "css", "next.js"],
       (CONCEPT, EXPLAIN, APPLY, TRADE_OFF), builds_on=("javascript",)),
    _c("machine-learning", "Machine Learning", "AI_ML", "Training, evaluating and deploying models that generalise",
       ["machine learning", "=ML", "=ML models", "ml models", "scikit-learn", "sklearn", "data science", "statistical modeling", "predictive models", "xgboost"],
       (CONCEPT, EXPLAIN, APPLY, TRADE_OFF), concepts=("Machine Learning", "Neural Network")),
    _c("deep-learning", "Deep Learning and NLP", "AI_ML", "Neural networks, transformers, embeddings and language models",
       ["deep learning", "neural networks", "pytorch", "tensorflow", "natural language processing", "=NLP", "=LLM", "=LLMs", "large language models", "transformers",
        "computer vision", "generative ai", "=RAG"], (CONCEPT, EXPLAIN, APPLY, TRADE_OFF), concepts=("Neural Network", "Deep Learning"), builds_on=("machine-learning",)),
    _c("data-engineering", "Data Engineering", "AI_ML", "Pipelines, warehouses and processing of large data sets",
       ["data engineering", "data pipelines", "data pipeline", "=ETL", "=ELT", "spark", "apache spark", "airflow", "hadoop", "data warehouse", "data warehousing", "snowflake", "big data"],
       (CONCEPT, APPLY, TRADE_OFF), builds_on=("dbms",)),
    _c("communication", "Communication", "COMMUNICATION", "Explaining technical matters clearly to engineers and others",
       ["communication skills", "communication", "written and verbal", "verbal and written", "presentation skills", "interpersonal skills"], (COMMUNICATE,),
       modes=(BEHAVIOURAL, PROJECT), implied_by=((r"\bstakeholders?\b|\barticulate\b", True),)),
    _c("collaboration", "Ownership and Teamwork", "BEHAVIOURAL", "Taking responsibility, working with others and learning from failure",
       ["teamwork", "team player", "collaboration", "collaborate", "collaborating", "collaborative", "ownership", "leadership", "mentoring", "cross-functional"],
       (COMMUNICATE, SOLVE), modes=(BEHAVIOURAL,), implied_by=((r"\bself[- ]starter\b|\bproactive\b|\bfast[- ]paced\b", False),)),
    _c("project-depth", "Project Depth", "PROJECTS", "Explaining and defending the decisions made in one's own projects",
       ["hands-on experience", "project experience", "personal projects", "academic projects", "portfolio", "internship experience"],
       (EXPLAIN, TRADE_OFF, SOLVE, COMMUNICATE), modes=(PROJECT,)),
)

BY_ID: Dict[str, Competency] = {c.id: c for c in COMPETENCIES}

# Rounds that most interview processes have, whether or not the job description mentions them
STANDING = ("project-depth", "collaboration")


def for_mode(mode: str) -> List[Competency]:
    return [c for c in COMPETENCIES if mode in c.modes]


def as_dict(c: Competency) -> dict:
    return {"id": c.id, "name": c.name, "area": c.area, "description": c.description, "dimensions": list(c.dimensions),
            "modes": list(c.modes), "buildsOn": list(c.builds_on)}


def known(ids: Sequence[str]) -> List[str]:
    return [i for i in ids if i in BY_ID]
