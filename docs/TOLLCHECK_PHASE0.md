# Toll check, phase 0 (detector only)

Status: prototype, not wired into the app. No manifest, UI, permission or network change. Draft PR only.

Package `com.inboxiq.app.tollcheck` (pure Kotlin, in `main`, so both flavors compile it; nothing in it touches Android or the network).

Principles (from the owner-approved plan, reports `inboxiq-agent-1211/risk-and-architecture.md` section 1.3):

1. A link in a text is only ever read as a string. It is never opened, fetched or resolved.
2. "Official" means "on our signed list of operator domains", nothing else. Look-alike characters are folded only to detect imitation, never into an official match.
3. No model call, no network. The most positive verdict is `OFFICIAL_DOMAIN_BUT_VERIFY` ("official domain, still open the site yourself"). No value or reason says a payment is safe.
4. Any site offered to the user comes from the list (`TollCheckResult.officialSiteToOpen`), never from the message.

Verdicts: `LOOKS_LIKE_SCAM`, `OFFICIAL_DOMAIN_BUT_VERIFY`, `UNVERIFIED`, `NOT_TOLL_RELATED`.

## Signed list

`src/test/resources/tollcheck/toll_operators.json` (schema version 1): per operator the official domains (each with the URL and date it was checked), payment paths, official Android packages, sender short codes (with a `confirmedByOperator` flag) and what the operator says about payment requests by text. The `signature` block is a placeholder: `SignedList.isSigned` is false and a real signing key and verification must exist before any list ships in the app. The list is test data in phase 0 and is not packaged.

## Evaluation

`TollLabelledSetTest` runs `labelled_set.tsv` (generated from templates) plus `challenge_set.tsv` (hand-written, free-form wording, some out-of-scope forms and hard legitimate notices; frozen before its first run). Rows carry provenance, `public` or `reconstructed`, and enforces the gate: at least 95 percent scam recall (`LOOKS_LIKE_SCAM` or `UNVERIFIED`), no scam ever `OFFICIAL_DOMAIN_BUT_VERIFY`, at most 2 percent of legitimate notices `LOOKS_LIKE_SCAM`. It writes `app/build/reports/tollcheck/report.md`. `ExistingClassifierComparisonTest` runs the existing rule layer on the same rows for comparison.

Neither file is real-world data: both were written for this phase and the measured numbers are optimistic until real texts are added. The set is lures for evaluation only. Look-alike domains in it were DNS-checked as unregistered when generated; phone numbers are reserved fictional ranges; shortener rows use invented paths. Do not use the set to build or send messages.
