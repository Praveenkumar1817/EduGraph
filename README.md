# EduGraph ??

EduGraph is an AI-powered Knowledge Graph application that maps computer science concepts (like OS, DBMS, Networks, OOP, and DSA) to learning resources (PDFs, Videos, and Books). 

It features an interactive React Flow visualization dashboard, a modern glassmorphic UI, and an automated PDF chunking engine that parses uploaded documents and maps their contents directly into a Neo4j graph database.

---

## ??? Tech Stack
* **Frontend:** React 19, TypeScript, Vite, Tailwind CSS v4, Lucide Icons, React Flow (XYFlow)
* **Backend:** Java 17, Spring Boot 3, Spring Data Neo4j, Apache PDFBox
* **Databases:** PostgreSQL (Relational Data), Neo4j (Graph Data)
* **Infrastructure:** Docker & Docker Compose

---

## ?? Getting Started for Collaborators

Follow these steps to get the project running seamlessly on your local machine.

### 1. Prerequisites
You must have the following installed on your system:
* [Git](https://git-scm.com/)
* [Docker Desktop](https://www.docker.com/products/docker-desktop/) (Must be running in the background)
* [Java 17](https://adoptium.net/temurin/releases/)
* [Maven](https://maven.apache.org/)
* [Node.js (v18+)](https://nodejs.org/)

### 2. Clone the Repository
```bash
git clone https://github.com/Praveenkumar1817/EduGraph.git
cd EduGraph
```

### 3. Start the Databases (Docker)
The project relies on Neo4j and PostgreSQL. We use Docker Compose to spin them up instantly.
```bash
# Run this from the root of the project
docker-compose up -d
```
*Wait about 15-20 seconds for Neo4j to become fully healthy before starting the backend.*

### 4. Start the Backend (Spring Boot)
The backend handles the REST APIs and PDF extraction.
```bash
cd backend
mvn spring-boot:run
```
*The backend runs on `http://localhost:8081`.*

### 5. Start the Frontend (Vite + React)
Open a **new terminal window** and run:
```bash
cd frontend
npm install
npm run dev
```
*The frontend runs on `http://localhost:5173`.*

### 6. Authentication (optional)
By default the app runs in **demo mode**: no login, and requests act as `default-user` with both student and faculty access. An `X-User-Id` header (or, on `/api/learning/**`, a `userId` parameter) selects another student. Demo mode separates users but does not authenticate them.

To require signed tokens on `/api/intelligence/**`, `/api/interview/**` and `/api/placement/**` (role `STUDENT`), `/api/governance/**` (role `FACULTY`) and `/api/learning/**` (any role), start the backend with:

| Variable | Purpose |
|---|---|
| `EDUGRAPH_AUTH_DEMO_MODE=false` | Reject requests without a valid token |
| `EDUGRAPH_AUTH_TOKEN_SECRET` | Signing secret, at least 32 bytes (required) |
| `EDUGRAPH_AUTH_ISSUER_KEY` | Enables `POST /api/auth/token` for callers sending it as `X-Issuer-Key` |

Request a token with `{"userId": "alice", "role": "STUDENT"}` and send it as `Authorization: Bearer <token>`. The frontend sends the token stored in `localStorage["edugraph.token"]`.

The token decides whose data is used: a different `X-User-Id` or `userId` is answered with 403. Faculty see and manage only the courses they created; courses from before ownership was recorded belong to `default-user`.

### 7. Tests
```bash
cd backend
./mvnw test                                  # unit tests, no services needed
./mvnw test -Dtest=GraphQueryScopingIT       # needs Neo4j only; rolls back everything it writes
./mvnw test -Dtest=DbmsExamWorkflowE2EIT     # needs Docker, the AI service (8000) and the backend (8081) running
./mvnw test -Dtest=FeynmanTeachBackE2EIT     # needs the same; removes the data it creates
./mvnw test -Dtest=PlacementE2EIT            # needs the same, and the code sandbox image

cd ../ai-service
python -m pytest                             # loads the real models

cd ../frontend
npm test                                     # needs Node.js 22.6 or later
```

---

## ?? Features
- **Knowledge Graph Visualization:** Explore prerequisite dependencies between core technical concepts.
- **Resource Management:** Upload PDFs and view learning resources mapped directly to the graph.
- **PDF Chunking Engine:** Uploaded PDFs are automatically parsed by Apache PDFBox, chunked into overlapping segments, and securely saved into the Neo4j graph structure (Resource -> Section -> Chunk).
- **Teach-Back:** Explain a concept in your own words. Each sentence is compared with your uploaded material, with quotes, and mistakes are kept as misconceptions to revisit.
- **Forecast and What-If:** On the graph page, move up to 14 days ahead to see what you will forget, or assume a concept is mastered to see what it unlocks. Neither changes your progress.

- **Interview Prep:** Type any role, or paste a job description. See what it asks for, get texts to study, see what you have shown so far, follow a day-by-day plan, and practise in interviews that react to your answers. Code is really executed.
- **Role Drills:** See how ready you are for a role, close the gaps in prerequisite order, and answer mock interview questions made from your own notes.

How Teach-Back and the forecast work, their API and settings: [Feynman Teach-Back and Graph Simulator](docs/architecture/teach-back-and-simulator.md).

### Prepare for a role or a job

Open **Interview Prep** in the sidebar (`/interview`).

1. **Choose a role or add a job.** For a role, its name is enough, and there is no fixed list to choose from: current postings are read to find out what it needs, and texts are looked up for skills that the library has nothing about. For one job, paste the description or give its URL, with the interview date if you know it. The analysis lists the requirements with the sentence each one comes from, and says what is required, preferred or only hinted at.
2. **Follow the plan.** Every activity says why it is there and what it will show. The plan changes after each interview.
3. **Start an interview:** fundamentals, coding, debugging, system design, project or behavioural. The next question depends on your last answer. Unclear and missing points are followed up, strong answers lead to harder questions.
4. **Read the report.** It shows what you demonstrated, with your own words as evidence, and what to work on. The next step also appears on the Student Hub.

EduGraph never states a chance of success. A competency is *not enough evidence*, *developing*, *demonstrated* or *consistently demonstrated*, and every state lists the answers behind it.

**Running code needs Docker** and an image that you build once (about 900 MB):

```bash
docker build -t edugraph-sandbox:1 ai-service/sandbox
```

Programs run in a container without network access and with tight limits. Without the image, coding interviews still work, but the report says that the program was not executed.

| Endpoint, under `/api/placement` | Purpose |
|---|---|
| `POST`, `GET /opportunities`; `GET`, `PUT`, `DELETE /opportunities/{id}` | Roles (`forRole: true`, only a title) and jobs. Deleting one also deletes its interviews and their evidence |
| `POST /opportunities/{id}/analyse` | Analyse the description; `?force=true` repeats it |
| `GET`, `POST /opportunities/{id}/material` | The study texts that were found; look for what is missing |
| `GET /opportunities/{id}/requirements`, `/competencies`, `/readiness`, `/analytics` | What the job needs, and what you have shown |
| `GET /opportunities/{id}/plan`, `POST .../plan/generate`, `POST .../plan/study-goal` | The plan; renew it; turn it into a study goal |
| `POST /activities/{id}/complete` | Mark an activity as done |
| `POST`, `GET /opportunities/{id}/interviews` | Start an interview; past interviews |
| `GET /interviews/{id}`, `POST .../answer`, `.../continue`, `.../run`, `.../complete`, `GET .../evaluation` | Take an interview, try a program on the examples, read the report |
| `GET /competencies/{id}/evidence`, `GET /analytics` | The evidence behind an estimate; progress over all jobs |
| `POST`, `GET /projects`; `PUT`, `DELETE /projects/{id}`; `POST /projects/{id}/document` | Projects for the project interview |

| Setting | Default | Where |
|---|---|---|
| `EDUGRAPH_PLACEMENT_AI_URL` | `http://localhost:8000/api/placement` | Backend |
| `EDUGRAPH_PLACEMENT_AI_TIMEOUT` | `90s` | Backend |
| `CODE_SANDBOX_ENABLED`, `CODE_SANDBOX_IMAGE` | `true`, `edugraph-sandbox:1` | AI service |
| `CODE_SANDBOX_MEMORY_MB`, `CODE_SANDBOX_PARALLEL` | `320`, `2` | AI service |
| `JD_SEMANTIC_MIN`, `CONCEPT_MAPPING_MIN` | `0.70`, `0.80` | AI service |
| `RUBRIC_MET_MIN`, `RUBRIC_PARTIAL_MIN`, `RUBRIC_IMPLIED_MIN` | `0.76`, `0.70`, `0.90` | AI service |
| `PLACEMENT_LLM_TIMEOUT` | `20` (seconds) | AI service |
| `OPEN_SOURCES_ENABLED` | `true`. With `false`, roles cannot be researched and no texts are looked up | AI service |
| `OPEN_SOURCES_TIMEOUT` | `12` (seconds) | AI service |
| `OPEN_SOURCES_TTL` | `86400` (seconds that an answer is kept in memory) | AI service |
| `HIMALAYAS_API_KEY` | empty; the public search works without one | AI service |
| `ROLE_SKILL_MARGIN_MIN` | `0.04` | AI service |
| `STUDY_PAGE_MAX_WORDS` | `2500` | AI service |

Researching a role needs internet access. Postings come from [Himalayas](https://himalayas.app), texts from [Wikipedia](https://en.wikipedia.org) (CC BY-SA 4.0). Only the names of the role and its skills are sent there, nothing about the student.

[V4__placement_intelligence.sql](backend/src/main/resources/db/migration/V4__placement_intelligence.sql) documents the tables, which Hibernate creates when the backend starts. How it works and where its limits are: [Placement Intelligence](docs/architecture/placement-intelligence.md).

### Role drills

Open **Interview Prep** in the sidebar and choose **Role drills**.

1. **Pick a role** (Backend Developer, DSA-Focused SDE-1, DevOps / Systems Engineer, Data Engineer, Frontend / Full-Stack Engineer) and, if you like, a target company.
2. **Analyze Readiness.** Each tested concept counts `0.70 x mastery + 0.30 x recall`. A must-have domain below its floor is flagged as a knockout. Domains without uploaded material are left out of the score instead of counting as 0%, and the share of the role that your notes cover is shown separately.
3. **Close the gaps in order.** Prerequisites come before what builds on them. *Convert Top Gaps to Study Goal* makes a day-by-day plan, which you approve on the Intelligence & Goals page.
4. **Start Mock Drill.** Every sentence of your answer is compared with your material. The scorecard shows the key points you made or missed, and quotes the page that contradicts a wrong statement.

What an answer changes:
- The first genuine answer to a question updates mastery and the review schedule through `CognitiveStateService.updateFromObservation(...)`. Retries, copied passages and repeated submissions are graded, but do not count.
- Wrong statements are stored as misconceptions, which also raise the concept in the recommendations. A strong later answer resolves them.
- A concept with an open misconception, or with mastery no better than the starting assumption, gets no credit for recall, so a wrong first answer does not raise the readiness.

**Ollama is optional.** When it runs, it words the questions and adds a coaching tip. Without it, questions come from templates filled from your notes. The score never depends on it.

| Endpoint | Purpose |
|---|---|
| `GET /api/interview/roles` | Roles with their domains, weights and floors |
| `GET /api/interview/readiness?roleId=&targetCompany=` | Readiness, knockouts and ordered gaps |
| `POST /api/interview/sessions` | Start a drill: `roleId`, optional `targetCompany`, `focusConceptIds` (up to 5), `questionCount` (1-9, default 5) |
| `GET /api/interview/sessions`, `GET /api/interview/sessions/{id}` | Past drills; one drill with its questions and answers |
| `POST /api/interview/sessions/{id}/generate-questions` | Next questions: optional `conceptId`, `difficulties` (`BASIC`, `INTERMEDIATE`, `PRACTICAL`), `count` |
| `POST /api/interview/sessions/{id}/questions/{questionId}/evaluate` | Grade an `answer` (up to 4000 characters). Sending the same answer again returns the stored result |
| `POST /api/interview/sessions/{id}/convert-to-goal` | Make a study goal: optional `deadlineDays`, `dailyMinutes`, `conceptIds` |

The user always comes from the token or, in demo mode, from `X-User-Id`; another student's session is answered with 403.

| Setting | Default | Where |
|---|---|---|
| `EDUGRAPH_INTERVIEW_AI_URL` | `http://localhost:8000/api/interview` | Backend |
| `EDUGRAPH_INTERVIEW_AI_TIMEOUT` | `60s` | Backend |
| `INTERVIEW_POINT_SIMILARITY_MIN` | `0.88` | AI service |
| `INTERVIEW_QUESTIONS_TIMEOUT` | `20` (seconds) | AI service |
| `INTERVIEW_COACHING_TIMEOUT` | `8` (seconds) | AI service |

The three tables (`interview_sessions`, `interview_questions`, `interview_attempts`) are created by Hibernate when the backend starts; [V3__interview_prep_mode.sql](backend/src/main/resources/db/migration/V3__interview_prep_mode.sql) documents them.

## ?? Contribution Guidelines
1. Always create a new branch for your feature: `git checkout -b feature-name`
2. Test your code locally to ensure both backend and frontend servers compile without errors.
3. Push your branch and submit a **Pull Request (PR)** to the `main` branch for review. Do not commit directly to `main`.
