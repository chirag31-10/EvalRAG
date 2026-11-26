# OWASP backend corpus v1

The 38 Markdown files in `cheatsheets/` are unmodified working sources from the OWASP Cheat Sheet Series. The source revision, byte-for-byte SHA-256 checksums, and published URLs are in `manifest.json`.

**Attribution:** OWASP Cheat Sheet Series contributors. The upstream materials are distributed under the Creative Commons Attribution-ShareAlike 4.0 International license. See the included `LICENSE.md` and the [OWASP Cheat Sheet Series](https://cheatsheetseries.owasp.org/).

From the project root, run `./scripts/Verify-OwaspCorpus.ps1` in PowerShell. Add `-RestoreMissing` to download missing files from the pinned revision and verify them before saving.

## Offline chunking dry run

From the project root in PowerShell, build the classpath and run the current chunker. Maven may download dependencies on first use. The dry run itself reads local files and does not start Spring Boot, call Gemini, or access Neon.

```powershell
.\mvnw.cmd -q compile dependency:build-classpath "-Dmdep.outputFile=target/owasp-corpus-classpath.txt"
$dependencies = (Get-Content 'target/owasp-corpus-classpath.txt' -Raw).Trim()
java --class-path "target/classes;$dependencies" scripts/OwaspChunkDryRun.java src/main/resources/corpus/owasp-backend-v1/cheatsheets
```

The dry run uses a 400-token estimate and about 50 tokens of prose overlap. Size estimates use the chunker's character-based heuristic. Fence statistics check whether a complete, contiguous fenced block appears in any generated chunk.

## Paced import

Start EvalRAG with a Gemini free-tier project and Neon. From the project root, submit a two-document pilot, then run the full importer once the pilot succeeds.

```powershell
.\scripts\Import-OwaspCorpus.ps1 -Limit 2
.\scripts\Import-OwaspCorpus.ps1
```

Pass `-BaseUrl` if EvalRAG is listening on a different port. The importer validates every file, submits one document at a time, checks the returned SHA-256, and waits for `READY`. Run the same command to resume after an error. Identical `READY` documents are reused.

Configure the per-instance embedding limits with `evalrag.embedding.batch-size` (20), `evalrag.embedding.inputs-per-minute` (75), and `evalrag.embedding.estimated-tokens-per-minute` (24,000). Use the project's active model quota to tune these values. A long throttle or an exhausted daily quota stops import at the affected document, so it can resume when the provider is ready.

## Golden retrieval labels

The fixture at [golden_dataset.json](../../../../test/resources/eval/golden_dataset.json) contains 54 development and 18 held-out cases for this revision. The held-out evidence sources cover Docker, Kubernetes, infrastructure as code, CI/CD, cloud architecture, and software supply chain security. None of those source keys label a development case. The refusal cases use empty evidence arrays.

An evidence item identifies a source key, a full heading path, and an exact text anchor. Adjacent chunks that contain the same anchor through overlap are equivalent for that evidence item. An item's optional `equivalent_passages` can list other sections that independently support the same fact. Retrieving any one of those chunks satisfies the item once. The SHA-256 in the fixture covers the compact UTF-8 JSON array of held-out cases in fixture order. Retain the held-out cases and fingerprint when changing development labels.

After building the classpath as shown above, validate the local labels and fingerprint from the project root:

```powershell
java --class-path "target/classes;$dependencies" scripts/VerifyOwaspGoldenDataset.java
```

The verifier can also accept the application's configured data source to compare every stored chunk, in order, to the pinned local snapshot before resolving labels. Neither validation path performs retrieval or calls an AI model.
