# Feynman Teach-Back and Graph Simulator

Two features on top of the [learning intelligence system](autonomous-learning-intelligence.md):

- **Teach-back** changes the learning state. A student explains a concept, every sentence is compared with their own material, and the result is one observation for BKT and FSRS.
- **The simulator** changes nothing. It shows in the browser what will be forgotten in the next 14 days, and what mastering a concept would unlock.

---

## 1. Teach-back

```text
Student ──► FeynmanController ──► FeynmanTeachBackService ──► ai-service /api/nlp/feynman-evaluate
                                   │  checks owner, session, text      (bge-small + DeBERTa NLI)
                                   │  loads the passages from Neo4j
                                   ▼
                                  FeynmanRecorder (one transaction)
                                   ├─ PostgreSQL: feynman_evaluations, student_learning_memory
                                   └─ Neo4j: CognitiveStateService.updateFromObservation
```

### Verdicts

| Verdict | Condition | Effect on mastery |
|---|---|---|
| `ENTAILED` | A source sentence about the same subject implies the student's sentence | Correct |
| `CONTRADICTED` | A source sentence about the same subject and the student's sentence exclude each other, in both directions | Wrong, stored as a misconception |
| `UNSUPPORTED` | Anything else | None: it is never counted as wrong |

- **Evidence is quoted, not generated.** Quotes are exact substrings of stored passages. The backend checks every quote and passage id against the passages it sent, and rejects the whole answer (502) if one does not match.
- **Passages come from Neo4j only:** the eight `:Chunk`s with the strongest `MENTIONS` to the concept. The client cannot supply any.
- **Subject check.** The NLI model accepts "An operating system manages the computer" as proof of "A process is software". A source sentence therefore only counts if it names what the student's sentence is about. Source sentences that begin with a pronoun are read together with the last sentence that names a subject.
- **Coverage** is the share of up to six key points that the explanation restates. Key points are source sentences that name the concept or, if fewer than two do, the ones closest to it.

### What counts as learning evidence

The first explanation in a session is **one** observation, `updateFromObservation(user, concept, "FEYNMAN_TEACH_BACK", score)`:

```text
score = correct / (correct + wrong) × (0.65 + 0.35 × coverage / 100)
```

BKT and FSRS take it from there, exactly as for a quiz answer. There is no other write to `pMastery` or `stability`.

These cases give feedback but no observation:

| Case | Reason |
|---|---|
| Later explanations in the same session | The feedback has just shown the answers |
| Sentences of seven or more words copied from the material | Copying is not recall |
| The same text as in an earlier session | It already counted |
| No sentence could be checked | There is no evidence either way |

Sending the same text twice in one session returns the stored result with `"replayed": true`.

### Counting exactly once

- **Parallel submissions** of one student are stored one after another (`lockStudent`), whatever session they belong to.
- **PostgreSQL and Neo4j share no transaction.** The rows are written first, then Neo4j commits the new mastery, then PostgreSQL commits. If Neo4j fails, nothing is stored.
- **If PostgreSQL fails to commit after that**, the mastery is already updated but has no record. The same Neo4j transaction therefore leaves a receipt, `ConceptState.appliedEvaluations`. A retry finds it, restores the record and does not count again; its `updatedState` is `null`.
- The receipt has to be read inside that Neo4j transaction. Any Neo4j query made directly in a `@Transactional` JPA method ties all further Neo4j work to the PostgreSQL transaction.

### Misconceptions

A contradicted sentence is stored in `student_learning_memory` with its claim, the source quote and the passage id. The same mistake in other words updates the existing entry. It is resolved when a counted explanation gets that point right, and reopened when the student makes the mistake again.

### API

`POST /api/learning/sessions/{sessionId}/feynman`

```json
{ "explanation": "TCP opens a connection with a three-way handshake. TCP is a connectionless protocol. TCP was standardised in 1981." }
```

`student_explanation` is accepted as an alias. `conceptId` is optional, and must be the concept of the session.

Response, shortened:

```json
{
  "evaluationId": "5ce602e1-…", "sessionId": "cd898f92-…", "conceptId": "…", "conceptName": "TCP",
  "evaluation": {
    "coverageScore": 33,
    "sentenceEvaluations": [
      {
        "originalSentence": "TCP is a connectionless protocol.",
        "classification": "CONTRADICTED",
        "confidence": 0.999,
        "counterEvidence": [{ "chunkId": "…", "pageNumber": 4, "sentenceIndex": 0,
          "quote": "TCP is a connection-oriented protocol that provides reliable, ordered delivery." }],
        "suggestedCorrection": "Restate this so that it agrees with the source: …"
      }
    ],
    "coveredKeyPoints": [], "missingKeyPoints": [], "overallFeedback": "…", "correctedMisconceptionIds": []
  },
  "learningEvidence": { "counted": true, "score": 0.38, "reason": "…" },
  "updatedState": { },
  "recordedMisconceptions": [], "resolvedMisconceptions": [],
  "replayed": false
}
```

| Status | Meaning |
|---|---|
| 400 | Text missing, longer than 2000 characters or not 3 to 5 different sentences, or another concept than the session's |
| 401, 403 | Not signed in, or acting for another student |
| 404 | No such session for this student |
| 409 | Session completed or expired, workflow not active, or no material for the concept |
| 502, 503, 504 | The AI service answered inconsistently, a service is unavailable, or the evaluation took too long. Sending it again is safe. |

`GET /api/concepts` additionally returns `pMastery`, `stability`, `lastReviewedAt` and `learningState` for the caller. `learningState` is `REVIEWED`, `UNREVIEWED` (only initial assumptions are stored) or `UNKNOWN`.

> The field `prerequisites` of `GET /api/concepts` lists the concepts that **depend on** the concept. It is kept for compatibility. In the frontend, use `prerequisiteEdges()`.

### Schema

New table `feynman_evaluations`, and five nullable columns on `student_learning_memory`: `claim`, `evidence_quote`, `source_chunk_id`, `resolution_status`, `resolved_at`. Hibernate creates them on startup (`ddl-auto: update`). `V2__feynman_teach_back.sql` is the reference DDL. In Neo4j, `:ConceptState` gets the list property `appliedEvaluations`.

### Configuration

| Variable | Default | Service |
|---|---|---|
| `EDUGRAPH_FEYNMAN_AI_URL` | `http://localhost:8000/api/nlp/feynman-evaluate` | Backend |
| `EDUGRAPH_FEYNMAN_AI_TIMEOUT` | `30s` | Backend |
| `EDUGRAPH_FEYNMAN_SESSION_TTL` | `24h` | Backend |
| `FEYNMAN_ENTAILMENT_MIN` | `0.80` | AI service |
| `FEYNMAN_CONTRADICTION_MIN` | `0.90` | AI service |
| `FEYNMAN_CONTRADICTION_MARGIN` | `0.04` | AI service |
| `FEYNMAN_RELEVANCE_MIN` | `0.65` | AI service |
| `FEYNMAN_CONTRADICTION_RELEVANCE_MIN` | `0.70` | AI service |
| `FEYNMAN_COVERAGE_SIMILARITY_MIN` | `0.75` | AI service |
| `FEYNMAN_KEY_POINT_MARGIN` | `0.05` | AI service |

Lower thresholds check more sentences and make more mistakes. A wrong `ENTAILED` raises mastery; a wrong `UNSUPPORTED` does not lower it.

---

## 2. Graph simulator

Everything is computed in `frontend/src/learning` from one `GET /api/concepts`. No request is sent while simulating.

### Forecast

The curve is the one the backend schedules with (`CognitiveStateService.computeRetrievability`):

```text
R(t, S) = (1 + t / (9 S))^-1      t = days since the last review + slider (0 to 14), S = stability, at least 0.2
```

| Risk | Recall |
|---|---|
| Healthy | 85 % or more |
| Fading | 70 % to 85 % |
| High risk | Below 70 % |

Recall and mastery are shown separately. A concept that was never reviewed has no forecast, and the node says so.

### What-If

- A concept can be started when **every direct** prerequisite has `pMastery ≥ 0.75` or is assumed to be mastered.
- It is **newly unlocked** if that holds only because of the assumption, and **still blocked** if it lies downstream of an assumed concept but other prerequisites are missing. The missing ones are listed.
- Assuming a concept does not assume the concepts behind it.
- Several concepts can be assumed at once. The traversal handles cycles.

The Study Hub answers its questions (mastered, weak, fading within 7 days, ready to start, best next unlock) with the same functions.

---

## 3. Known limits

- The material decides what can be checked. Slides with code listings or mixed languages yield mostly `UNSUPPORTED`.
- The subject check compares words. A correct sentence that uses a synonym the material does not contain is `UNSUPPORTED`.
- If PostgreSQL loses a commit and the student never tries again, the mastery update stays without its record.
- A teach-back and the quiz of the same session are two observations. The outcome of the session compares the mastery before and after both, so a good explanation followed by a failed quiz can end as `PARTIALLY_SUCCESSFUL`.
- Quiz answers and "mark mastered" clicks that arrive in the same instant can still overwrite each other. They run outside a common transaction, and did so before.
