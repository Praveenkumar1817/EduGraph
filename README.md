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

To require signed tokens on `/api/intelligence/**` (role `STUDENT`), `/api/governance/**` (role `FACULTY`) and `/api/learning/**` (any role), start the backend with:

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

How the last two work, their API and settings: [Feynman Teach-Back and Graph Simulator](docs/architecture/teach-back-and-simulator.md).

## ?? Contribution Guidelines
1. Always create a new branch for your feature: `git checkout -b feature-name`
2. Test your code locally to ensure both backend and frontend servers compile without errors.
3. Push your branch and submit a **Pull Request (PR)** to the `main` branch for review. Do not commit directly to `main`.
