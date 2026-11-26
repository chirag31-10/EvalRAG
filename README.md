# EvalRAG

EvalRAG is a hybrid retrieval and grounded question-answering engine with an automated evaluation harness. It compares vector search, PostgreSQL full-text search, and reciprocal rank fusion (RRF) against labeled evidence, then shows saved results and individual queries in a browser dashboard.

## How it works

- **Ingest.** Upload Markdown or plain text. The API hashes the content with SHA-256, reuses identical documents, and hands new work to an asynchronous Java 21 virtual thread. Heading-aware chunking preserves section paths and keeps fenced code blocks together where possible. The worker batches and paces embeddings, then commits replacement chunks and `READY` status atomically.
- **Retrieve.** PostgreSQL supports cosine search with pgvector HNSW and English full-text search with a GIN index over `tsvector`. The current hybrid runs both branches in parallel and fuses their ranks with equal weights. At topK 5 it requests up to 20 candidates from each branch and uses an RRF constant of 60.
- **Answer.** Spring AI calls Gemini via vendor-agnostic model interfaces. The API returns `answer`, validated `citations`, and an `unanswerable` flag when the indexed evidence is insufficient.
- **Evaluate.** The `eval` profile compares the three retrieval strategies and persists per-query ranks, Recall@K, MRR, and p50/p95 latency. A saved comparison can drive a regression gate. Optional generation sampling records refusals and LLM judge verdicts. Unjudged answers have a null judge verdict.

**Stack** · Java 21, Spring Boot, Maven, Spring AI, Neon PostgreSQL with pgvector, Liquibase, JUnit 5, and a static HTML/CSS/JavaScript dashboard.

## Run locally

Use Java 21, a Neon PostgreSQL database with pgvector support, and a Gemini API key. The project is designed for free-tier development and runs without a local model or Docker.

1. Copy `.env.example` to `.env` and fill in `NEON_DB_URL`, `NEON_DB_USER`, `NEON_DB_PASS`, and `GOOGLE_AI_API_KEY`. Load them into PowerShell using the snippet in the template or add them to the IntelliJ run configuration.
2. Start the application and open the dashboard at [localhost:8080](http://localhost:8080/).

```powershell
$env:SPRING_PROFILES_ACTIVE = "eval"
.\mvnw.cmd spring-boot:run
```

`GET /actuator/health` shows database health. Liquibase applies the schema on startup. To verify and import the pinned files into your own database, follow the [OWASP corpus instructions](src/main/resources/corpus/owasp-backend-v1/README.md). Saved comparison IDs are specific to the database that ran them. Run a comparison from the dashboard to populate reports on a fresh database.

## Password-protected demo

The Docker image defaults to the `demo` profile, which enables evaluation reports and requires sign-in for the dashboard and API. The health check is public and returns status only. Demo sessions expire after 30 minutes of inactivity. Use `/logout` to sign out.

For a local Docker check, set the database and Gemini settings from `.env.example` in `.env`. Add `DEMO_PASSWORD` with a generated password of at least 16 characters and at most 72 UTF-8 bytes. The default username is `demo`. Set `DEMO_USERNAME` to use another username.

```powershell
docker build -t evalrag:demo .
docker run --rm --memory 512m --publish 127.0.0.1:8080:8080 --env-file .env --env DEMO_SECURE_COOKIES=false evalrag:demo
```

Open [localhost:8080](http://localhost:8080/) and sign in. The HTTP cookie override is for local loopback testing. On Render, create a Blueprint from this repository. [render.yaml](render.yaml) configures a Free Docker web service, a status-only health check, and a generated demo password. Enter the Neon and Gemini settings during Blueprint setup. Use a demo database that contains only shareable material. Retrieve the generated `DEMO_PASSWORD` from the service environment and sign in as `demo`. The app reads Render's `PORT` and uses secure cookies by default.

## OWASP retrieval benchmark at topK 5

The benchmark uses **38 pinned OWASP Markdown files**, **1,313 indexed chunks**, and **72 labeled queries**. The golden fixture assigns 54 queries to development and 18 to held-out. Recall@5 measures the fraction of labeled evidence groups recovered in the first five results. MRR averages the reciprocal rank of the first relevant chunk. Out-of-scope cases are excluded from both metrics and can be used to measure refusal quality when generation scoring is enabled. [Golden fixture](src/test/resources/eval/golden_dataset.json) · [Corpus manifest](src/main/resources/corpus/owasp-backend-v1/manifest.json)

### Development · 47 answerable of 54

| Strategy | Recall@5 | MRR |
| --- | ---: | ---: |
| Saved lexical-only, re-scored | 0.0638 | 0.0638 |
| Saved vector-only, re-scored | 0.9043 | 0.7514 |
| Current hybrid, re-scored | 0.9043 | 0.7621 |
| Experimental identifier-first lexical with heading boosts + RRF at lexical weight 0.25 | 0.9043 | 0.7709 |
| Same experiment with a top-five vector rank guard | 0.9043 | 0.7709 |

Two development questions gained verified equivalent evidence passages. The saved rankings for comparison `77b13e24-9073-4756-88cf-565a2b7913bb` were re-scored locally against those labels. The original records remain in Neon and the dashboard displays those saved records. The rank guard restricts lexical boosts to the vector top five, so its Recall@5 equals the vector branch's Recall@5 by design.

### Held-out · 15 answerable of 18

| Strategy | Recall@5 | MRR |
| --- | ---: | ---: |
| Saved lexical-only | 0.0667 | 0.0333 |
| Vector-only | 0.9667 | 0.7633 |
| Saved current hybrid | 0.9667 | 0.7633 |
| Experimental identifier-first lexical with heading boosts + RRF at lexical weight 0.25 | 0.8667 | 0.6733 |

The 0.25 weight was fixed before validation. It lost **10.0 percentage points of Recall@5** and **0.0900 MRR** versus the saved hybrid. The per-query trace showed that several chunks appearing in both branches displaced labeled vector hits. EvalRAG kept the current equal-weight hybrid. The rank guard was designed after inspecting those failures and was evaluated on development only. The held-out labels and fingerprint stayed frozen. [Ranking experiment and trace](scripts/OwaspRrfExperiment.java)

## Three-minute demo

1. **Documents.** Drop in a short Markdown file and watch it reach `READY`. Submit the same content again and show that the document ID is reused.
2. **Ask.** With the OWASP corpus indexed, ask “What should X-Content-Type-Options be set to to prevent browser MIME sniffing?” Click the citation marker and inspect the source quote. Then ask “Who won the 2018 FIFA World Cup?” and show the refusal. If Gemini is unavailable, use a saved generation-scored report to show a saved answer, its judge verdict, and the refusal outcome.
3. **Overview.** Open a saved OWASP comparison at topK 5. Switch between Development and Held out under **Results by category**, then inspect an individual query. Use the tables above to explain why the candidate weight stayed experimental.

## Interview talking points

- **Why one database?** PostgreSQL supports both retrieval branches and keeps chunk replacement transactional. A separate search service can be evaluated when scale or ranking requirements justify the extra synchronization and operating cost.
- **Why RRF?** Cosine similarity and full-text ranks have different score scales. RRF combines ranks directly. The held-out trace shows its trade-off: a chunk present in both branches can outrank stronger evidence favored by one branch.
- **How did you measure quality?** Pin the corpus, label evidence by source and heading, keep tuning and validation separate, and inspect per-query ranks when an aggregate changes. The development improvement and held-out regression explain the decision to keep the current hybrid configuration.
