# Changelog

All notable changes to Philter are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

This file is the source of truth for 4.0.0 and later: record every release entry here.
[RELEASE_NOTES.md](RELEASE_NOTES.md) holds the narrative history of 3.x and earlier.

## [Unreleased]

Uses Phileas 4.7.0.

### Added

- **Compose file for the released image:** `docker-compose.release.yml` runs a released Philter from Docker
  Hub with SQLite storage, with no clone or build. The
  [SQLite quick start](docs/docs/quick_starts/quick_start_sqlite.md) uses it, and now saves the generated
  keys before starting Philter.
- **Keyed date shifting:** a date filter's `SHIFT` strategy accepts Phileas's `shiftKey`, which moves every
  date by an offset computed with HMAC-SHA256 from an identifier of the subject, such as an SSN or medical
  record number, under a secret key ([#239](https://github.com/philterd/philter/issues/239)). The key can be
  read from an environment variable listed in `POLICY_ALLOWED_ENV_KEYS`. A synchronous `POST /api/filter`
  can pass the subject's identifier in the `X-Philter-Shift-Key` header, used in place of one found in the
  document. Philter does not write the value to the audit log, the application log, the ledger, or a
  context. The header is refused with `400` on a queued document and for a policy with no `shiftKey`. See
  [Shifting dates by an identifier](docs/docs/policies/filters/common_filters/dates.md#shifting-dates-by-an-identifier).
- **Column rule warnings:** a column rule whose `header` matches no column of an Excel or CSV document
  is reported on the response ([#224](https://github.com/philterd/philter/issues/224)). Such a rule does
  nothing, and with `unlistedColumns: ignore` the column it was meant for is returned unchanged.
  `X-Philter-Warnings` has the number of warnings, and `X-Philter-Review` includes `warnings`, after
  `sampled` and `leftovers` when they apply. A queued document stores the count and reports both on its
  status and download responses. Neither is sent when there are no warnings. Text output
  (`Accept: application/json`) also has the count in its JSON as `warningCount`. Adds a database migration
  (schema version 5). See [Column rules](docs/docs/redaction/redacting_documents.md#column-rules).
- **Text output:** `POST /api/filter` with `Accept: application/json` returns a PDF, Word, Excel, RTF,
  CSV, or email document's redacted text as JSON in place of the redacted document
  ([#228](https://github.com/philterd/philter/issues/228)): segments in document order, each with a
  `label` (such as `page 1`, `body`, or `sheet: People`), a `status` (`text`, `noText`, or `notScanned`),
  and `text`, and the leftover check's result, with each finding's segment, when it runs. `metadata=true`
  adds the document's metadata segment. The policy, context, page policies, ledger, review sampling, and
  limits apply as for the document, and a queued document downloads as the JSON. It holds no spans;
  `/api/explain` returns spans. Any other `Accept` returns the redacted document as before. Adds a
  database migration (schema version 4). See
  [Text output](docs/docs/api_and_sdks/api/filtering_api.md#text-output).
- **CSV redaction:** `POST /api/filter` accepts CSV documents as `text/csv` and returns `text/csv`,
  synchronously or queued, with policies, contexts, and the ledger as for other documents
  ([#223](https://github.com/philterd/philter/issues/223)). Each field is redacted on its own, so a match
  no longer crosses a delimiter, and every row and column is kept. The policy's `config.csv` sets the
  delimiter, quote, and encoding. A body declared as `text/csv` that is another supported format is
  refused with `415`, a document over `CSV_MAX_ROWS`, `CSV_MAX_FIELDS_PER_ROW`, or
  `CSV_MAX_FIELD_CHARACTERS` with `413`, and one not valid in its encoding with `400`; a queued document
  fails with the same message. Output is not escaped for spreadsheets: a field that starts with `=`, `+`,
  `-`, or `@` is kept as it is. A CSV document sent as `text/plain` is still redacted as text.
- **Column rules:** a policy's `tabular` section sets rules per column for Excel workbooks and CSV
  documents sent as `text/csv`: `redact` replaces every value in a column with no detection, `ignore`
  leaves it unchanged, and `filter` scans it with only the named filters. `unlistedColumns` decides the
  columns without a rule. A queued document uses the column rules of the policy version in force when it
  was accepted ([#223](https://github.com/philterd/philter/issues/223)). Detection in scanned columns is
  probabilistic; validate the output against your own data. See
  [Column Rules](docs/docs/redaction/redacting_documents.md#column-rules).
- **Word and Excel redaction:** `POST /api/filter` accepts Word (`.docx`) and Excel (`.xlsx`) documents
  and returns an editable document of the same format, synchronously or queued, with policies,
  contexts, and the ledger as for PDF ([#213](https://github.com/philterd/philter/issues/213)). A body
  declared as Word or Excel must be a document of that type, and `OFFICE_MAX_UNCOMPRESSED_BYTES` and
  `OFFICE_MAX_ENTRIES` limit what one may decompress to. The policy's `config.word` and `config.excel`
  set how headers and footers, comments, tracked changes, hidden text, charts, formula and pivot caches,
  embedded objects, and document properties are handled
  ([#219](https://github.com/philterd/philter/issues/219)). By default comments, tracked deletions, hidden
  text, and uninspectable embedded objects are removed, tracked changes are accepted, the other parts are
  redacted, and the title, subject, keywords, category, comments, and custom properties are cleared. Content
  a setting removes is not recorded in the ledger. Author names and the creator, last modified by,
  company, and manager properties are cleared whatever the policy.
- **Leftover check:** a policy's `config.review.leftoverCheck` runs detection again over the redacted output
  and reports what is still detectable ([#218](https://github.com/philterd/philter/issues/218)). The
  `leftover_check` parameter on `/api/filter` and `/api/explain` requests it under mode `onRequest`, and is
  refused with `400` under mode `off`. `X-Philter-Leftovers` reports the number of findings, or `not-checked`
  when the output has no readable text, and `X-Philter-Review` includes `leftovers` when there are findings,
  as in `sampled, leftovers`. `/api/explain` returns `leftoverCheck`. A queued document's result is on its
  status and download responses. Findings are recorded as the audit event `redaction_leftovers_found` and
  counted by `philter_leftover_checks_total` and `philter_leftover_findings_total`, never with their text.
  Adds a database migration (schema version 3).
- **Email report:** email responses carry `X-Philter-Email-Report`, counting the attachments and inline
  images kept uninspected, attachments and inline images removed, and dropped signatures
  ([#232](https://github.com/philterd/philter/issues/232)).
- **Email redaction:** `POST /api/filter` accepts email messages, `message/rfc822` (`.eml`) and
  `application/vnd.ms-outlook` (`.msg`), and returns `message/rfc822`, synchronously or queued
  ([#220](https://github.com/philterd/philter/issues/220)). Headers and text bodies are redacted with the
  policy, and the policy's `config.email` decides which other headers are removed and whether
  attachments and inline images are removed (the default,
  [#231](https://github.com/philterd/philter/issues/231)), kept uninspected, or (for PDF, Word, Excel, RTF,
  CSV, and plain-text attachments, [#229](https://github.com/philterd/philter/issues/229)) redacted. A
  redacted attachment keeps its filename and media type; one that cannot be read in its charset, or cannot
  be redacted, is removed and counted in `removed-attachments`. See
  [Redacted attachments](docs/docs/redaction/redacting_documents.md#redacted-attachments) and the
  [Phileas release notes](https://github.com/philterd/phileas/blob/main/RELEASE_NOTES.md).
  An Outlook message is converted to `.eml`, a signed message loses its signature, and an encrypted
  message is refused with `400`. `EMAIL_MAX_BYTES`, `EMAIL_MAX_ATTACHMENT_BYTES`,
  `EMAIL_MAX_ATTACHMENTS`, and `EMAIL_MAX_NESTING_DEPTH` limit what a message may hold.
- **RTF redaction:** `POST /api/filter` accepts RTF documents, `application/rtf` or `text/rtf`, and
  returns `application/rtf`, synchronously or queued, with policies, contexts, the ledger, and the
  leftover check as for Word ([#221](https://github.com/philterd/philter/issues/221)). The policy's
  `config.word` settings apply where RTF has the part: headers and footers, comments, tracked changes,
  hidden text, embedded objects, and document properties. Author names and the author, operator,
  company, and manager properties are cleared whatever the policy. A body declared as RTF must start
  with `{\rtf` and be readable, and `RTF_MAX_BYTES` and `RTF_MAX_NESTING_DEPTH` limit its size and how
  deep its groups nest.
- **Review sampling:** a policy's `config.review.samplingRate` selects that share of requests at random
  for human spot review. A selected `/api/filter` or `/api/explain` response has the header
  `X-Philter-Review: sampled`, explain's body has `reviewSampled`, and each selection is recorded as the
  audit event `redaction_review_sampled`. A queued document is selected when it is accepted, so its
  `202 Accepted` response carries the header
  ([#217](https://github.com/philterd/philter/issues/217)).
- **Different policies for different pages of a PDF:** the repeatable `page_policy` parameter,
  `<pages>:<policy>`, redacts a page set with its own policy, with `p` for the pages not assigned and
  one context for the whole document. The `X-Philter-Page-Policies` header and each ledger entry name
  the policy that applied, and a queued PDF pins every policy's version when it is accepted.
- **Who placed a legal hold:** hold responses include `setBy`, the username of the user who placed the
  hold ([#204](https://github.com/philterd/philter/issues/204)).
- **The caller's username in `GET /api/limits`:** `caller.username` names the user the API key or
  session key belongs to, the value an administrator passes as `owner` to reach that user's resources
  ([#207](https://github.com/philterd/philter/issues/207)).
- **Local model identity:** `GET /api/models` and `GET /api/models/{modelName}` report each model's
  `sha256`, the SHA-256 of its `model.onnx`, so evaluation results can record which weights produced
  them ([#100](https://github.com/philterd/philter/issues/100)). `GET /api/models` returns the list as
  `localModels`.
- **`SAFE_HARBOR` zip code strategy:** documented for the zip code filter
  ([#209](https://github.com/philterd/philter/issues/209)). See the
  [Phileas release notes](https://github.com/philterd/phileas/blob/main/RELEASE_NOTES.md).
- **Random date shift per context:** a context's random date shift (see the
  [Phileas release notes](https://github.com/philterd/phileas/blob/main/RELEASE_NOTES.md)) is kept
  with the context, outside its entries, so it is never evicted, listed, or deleted with entries
  ([#211](https://github.com/philterd/philter/issues/211)). Clearing a context's entries keeps it,
  deleting the context removes it, and entry export and import carry it in `values`.

### Changed

- **Database schema version 2:** the first start migrates the database, adding where contexts keep
  their values. Back up first, and replace every 4.0.x instance together: Philter 4.0.x does not start
  on a migrated database. See [Upgrading](docs/docs/upgrading.md#upgrading-within-4x).
- **Detection and output for existing policies:** Phileas 4.6.0 and 4.7.0 change what some filters
  detect and how overlapping spans are replaced. For example, the currency filter now detects amounts
  written with a currency name, such as `100 dollars`, and the street address filter finds an address
  only within one line ([#210](https://github.com/philterd/philter/issues/210)). Each page of a PDF is
  now read once, so the ledger no longer records duplicate entries for pages after the first. Phileas
  4.7.0 detects more: SSNs, ITINs, EINs, and SINs with dots between the groups or spaces around the
  hyphens, IBANs of every country, more card networks and card numbers of 12 to 19 digits, and tracking
  numbers in the groups carriers print. Two or more SSNs written with nothing between them are now
  redacted one span per SSN, so `123-45-6789123-45-6789` becomes `{{{REDACTED-ssn}}}{{{REDACTED-ssn}}}`
  instead of one replacement. A street address no longer includes the period after a full street type,
  so `123 Main Street.` becomes `{{{REDACTED-street-address}}}.`; the period after an abbreviation such
  as `Ave.` is still redacted. See the
  [Phileas release notes](https://github.com/philterd/phileas/blob/main/RELEASE_NOTES.md).
- **Birth and death date conditions only on `date`:** a policy that uses `token is "birthdate"`,
  `"deathdate"`, or `"birthdate or deathdate"`, or the same with `is not`, on any filter other than
  `date` is refused with `400 Bad Request` when it is saved, and a policy already saved with one is
  refused when a request uses it. Before, the condition was accepted on other filters. Move such a
  condition to the `date` filter before upgrading.
- **Output for policies with the default `DOCUMENT` replacement scope:** every occurrence of a value in
  one document now gets the same replacement, where each occurrence got its own
  ([#230](https://github.com/philterd/philter/issues/230)). This applies to `RANDOM_REPLACE`, to a
  `MAP_REPLACE` generator, which is asked once for a repeated value, and to a random date `SHIFT`, which
  moves every date in a document by the same number of days. Each document still gets its own
  replacements, which are not stored in the context. See
  [Consistent Pseudonymization](docs/docs/redaction/replacement_scope.md) and the
  [Phileas release notes](https://github.com/philterd/phileas/blob/main/RELEASE_NOTES.md).
- **`managed_healthcare_phi` uses `zipCodeFilterStrategies`:** the managed policy no longer uses the
  deprecated `zipCodeFilterStrategy` key ([#206](https://github.com/philterd/philter/issues/206)).
  Policies copied from it before this release still work, but should rename the key before the alias
  is removed.

### Deprecated

- **`models` in `GET /api/models`:** holds the same list as the new `localModels`. Use `localModels`.

### Removed

- **The `stateAbbreviation` filter:** Phileas 4.6.0 removes it, and Philter now supports redaction
  policy schema `1.4.0`, which no longer has `identifiers.stateAbbreviation`
  ([#235](https://github.com/philterd/philter/issues/235),
  [philterd/phisql#93](https://github.com/philterd/phisql/issues/93)). The filter matched each two-letter
  code case-insensitively as a whole word, so common words such as "or", "in", and "me" were redacted as
  states. A U.S. state on its own is not an identifier HIPAA Safe Harbor requires removing. A policy that
  still sets `identifiers.stateAbbreviation` is refused with `400` when it is saved, and a stored one is
  refused with `400` when it is used to redact, so a policy that relied on the filter does not silently stop
  redacting state codes. To migrate, remove `identifiers.stateAbbreviation` from the policy. Use the
  `state` filter for full state names, or a custom identifier for two-letter codes, with a pattern suited
  to your documents, such as an uppercase code between a city and a ZIP code.

### Fixed

- **Reasons for policies Phileas cannot read:** creating, updating (with or without `details=true`),
  copying, or rolling back to a policy with a value Phileas refuses as it reads the policy, such as an
  unknown key or value in `config.word`, `config.excel`, `config.email`, `config.csv`, `config.review`, or
  `tabular`, returns `400` with Phileas's reason, which names the setting
  ([#233](https://github.com/philterd/philter/issues/233)). It returned `Policy contains syntax errors.`
  A value of the wrong type gets `The policy cannot be read: it is not valid JSON, or a value has the
  wrong type.`, and JSON that does not parse still gets `Policy contains syntax errors.`
- **Stored policies Phileas cannot read:** a stored policy with a `config.word`, `config.excel`,
  `config.email`, or `config.review` value Phileas refuses, such as one an earlier release saved without
  checking it, is refused with `400` and Phileas's reason by `/api/filter` (every format, synchronous or
  queued, and as a `page_policy`), `/api/explain`, `/api/reidentify`, and `/api/reidentify/text`
  ([#234](https://github.com/philterd/philter/issues/234)). They returned `500`. A queued document is
  refused when it is submitted, and nothing is queued.
- **Encoded email sent as text:** a `text/plain` body that is an email message with
  `Content-Transfer-Encoding: base64` or `quoted-printable`, or `multipart/*` content, is refused with
  `415` on `/api/filter` and `/api/explain` instead of being redacted as text, which returned its encoded
  values unchanged with `200` ([#222](https://github.com/philterd/philter/issues/222)). Callers sending
  such a message as `text/plain` must now decode it first or send it as `message/rfc822`. Email without
  encoded content is still accepted as text.
- **RTF sent as text:** a `text/plain` body that is an RTF document is refused with `415` on
  `/api/filter` and `/api/explain` instead of being redacted as text, which missed values written with
  RTF escapes or split across control words and returned `200` with output that looked redacted
  ([#221](https://github.com/philterd/philter/issues/221)). Send it as `application/rtf` instead.
- **Audit writes that failed the request:** with MongoDB storage, an audit event whose principal or
  associated object was not a record ID could fail the request being audited with `500` instead of being
  recorded. The value is now stored as text, and a failure to store any audit event is logged rather
  than returned to the caller.
- **Managed policies in `/api/filter`:** `p=managed_common_pii`, `managed_healthcare_phi`, or
  `managed_financial_pii` redacts with the managed policy instead of returning `404`, for text,
  queued PDF, Word, and Excel documents, `page_policy`, and `/api/explain`
  ([#205](https://github.com/philterd/philter/issues/205)). Re-identify accepts a managed policy name too.
- **Managed policy versions:** a managed policy's revision no longer increases at every start, so
  `X-Philter-Policy-Version` and the ledger report a new version only when an upgrade changes the
  policy or its description.

### Security

- **MongoDB Java driver:** updated to 5.17.0 for CVE-2026-129931, which could write credentials from
  `MONGODB_CONNECTION_STRING` in clear text to generated and error output, and CVE-2026-129933, which
  affects only SASL PLAIN authentication.

## [4.0.2] - 2026-11-17

Dependency update. No behavior changes; still Java 25 and Phileas 4.5.0.

### Changed

- **Dependencies:** Jackson 3.1.8 and 2.21.8, Tomcat 11.0.29, Bouncy Castle 1.87, Apache HttpCore 5.4.4,
  the MongoDB Java driver 5.14.0, and SQLite JDBC 3.54.1.0.

## [4.0.1] - 2026-11-02

Security update. No behavior changes; still Java 25 and Phileas 4.5.0.

### Security

- **Docker image:** rebuilt on current Ubuntu 24.04 packages, which updates `libbrotli1` to
  `1.1.0-2ubuntu0.1` for CVE-2026-111497.
- **Jackson:** Spring Boot 4.1.2 updates Jackson to 2.21.7 and 3.1.7 for CVE-2026-89407, CVE-2026-89425,
  CVE-2026-68497, CVE-2026-91776, and CVE-2026-91777, denial-of-service issues in JSON parsing.

## [4.0.0] - 2026-10-23

Major release, the first since 3.4.0. Philter is now API-only and runs on Java 25, Spring Boot 4, and
Phileas 4.5. See [Upgrading](docs/docs/upgrading.md) for migration steps.

### Added

- **Evidence trail:** a tamper-evident redaction ledger with legal holds, policy versions stamped on
  each redaction, opt-in output signing, and an exportable audit log.
- **Administration over the API,** with scoped API keys and a bootstrap key
  (`PHILTER_BOOTSTRAP_API_KEY`) for the first administrator.
- **Sign-in for a separate user interface:** passwords, expiring session keys, TOTP MFA, and lockout,
  off unless `PASSWORD_SIGN_IN_ENABLED=true`. See [Sign-in Security](docs/docs/sign_in_security.md).
- **SQLite storage, the default:** a single Philter instance keeps all its data in one file
  (`SQLITE_PATH`) with no database server. Set `STORAGE_TYPE=mongodb` for MongoDB, which several
  instances can share. With SQLite, a lock left held by a Philter that stopped part way through an
  operation is cleared at the next start and recorded as `storage_guard_recovered`. See
  [Database](docs/docs/database.md#sqlite) and the
  [SQLite quick start](docs/docs/quick_starts/quick_start_sqlite.md).
- **Moving from SQLite to MongoDB:** `java -jar philter.jar migrate-storage --to mongodb`, run with
  Philter stopped, copies a SQLite database to an empty MongoDB as stored (ids, ledger signatures,
  and encrypted fields unchanged), verifies the copy, and records it as `storage_migrated`. See
  [Moving from SQLite to MongoDB](docs/docs/database.md#moving-from-sqlite-to-mongodb).
- **PII counts can be sorted:** `GET /api/pii-counts` takes `sort` (`day`, `context`, or `documents`) and `order`, as the
  other listings do. See [PII Counts API](docs/docs/api_and_sdks/api/pii_counts_api.md).
- **Limits API:** `GET /api/limits` returns the limits and rules Philter enforces and what the caller
  may do, and `GET /api/sign-in` gives a sign-in page the password rules.
- **Per-list redact list endpoints:** `GET` and `PUT /api/redact-lists/{list}` read and replace the
  always-redact or never-redact list on its own, with `If-Match` on the list's revision so concurrent
  edits are refused rather than lost.
- **Policy templates:** `GET /api/policies/templates/{templateName}` returns a starting point for a new
  policy; `default` is the template new users' default policy is created from. `templates` is now a
  reserved policy name.
- **Webhook test and delivery history:** `POST /api/webhook/test` sends a signed test event and reports
  the outcome, `GET /api/webhook/deliveries` lists deliveries with their status and last error, and
  `PUT /api/webhook` keeps the existing secret when none is sent.
- **Deleted policies and version authors:** `GET /api/policies?deleted=true` lists deleted policies
  whose history is kept, with when and by whom each was deleted, and each policy version names the
  user who made it.
- **Audit actors and user ids:** each event from `GET /api/audit` names its actor's `username`, and
  user responses include the user's `id`.
- **Change a user's email:** `PUT /api/users/{username}/email` lets an administrator set, change, or
  remove a user's email address. Email addresses are now checked for a basic format, including when a
  user is created.
- **Schema versions and automatic migrations:** Philter records the version of its data layout and
  migrates the data at startup when a release needs it, one instance at a time; it refuses to start on
  data written by a newer release. Back up the database before upgrading. See
  [Upgrading](docs/docs/upgrading.md#upgrading-within-4x).
- **Storage selection:** `STORAGE_TYPE` selects where Philter stores its data: `sqlite`, the default,
  or `mongodb`. Philter reaches its data only through storage interfaces, so other storage can be
  added later. Philter refuses to start when `MONGODB_CONNECTION_STRING` is set without
  `STORAGE_TYPE`, rather than guess which storage you meant.
- **Policy diffs show both sides:** each `replace` and `remove` from `GET /api/policies/{name}/diff`
  carries `oldValue`, the value before the change.
- **Filters for ITINs, EINs, and Canadian SINs:** `itin`, `ein`, and `canadaSin` report US Individual
  Taxpayer Identification Numbers, Employer Identification Numbers, and Canadian Social Insurance
  Numbers as their own types. The `ssn` filter reports neither ITINs nor values in the EIN form
  `NN-NNNNNNN`, so a policy, including the managed policies, must enable `ein` to detect EINs. See
  [Filters](docs/docs/policies/filters.md).
- **Asynchronous PDF redaction** with signed webhooks.
- **Client certificates (mutual TLS):** when Philter serves HTTPS itself, `SSL_CLIENT_AUTH=need` with
  `SSL_TRUSTSTORE` requires every client to present a certificate issued by one in the trust store,
  in addition to its API key. See [Client certificates](docs/docs/settings.md#client-certificates-mutual-tls).
- **Fairness keys on queued documents:** an asynchronous PDF request can pass `fairness_key`, and
  documents one account queues with different keys take turns, as different accounts do. See
  [Fairness keys](docs/docs/api_and_sdks/api/filtering_api.md#fairness-keys).
- **The policy behind a queued document:** document status and listing responses include `policyName`,
  `policyVersion`, and `policyContentHash`, and that revision can be read through the policy versions API. See
  [Which policy redacted a document](docs/docs/api_and_sdks/api/documents_api.md#which-policy-redacted-a-document).
- **Local PhEye models:** a ph-eye filter with `modelPath` runs a GLiNER model in-process through
  ONNX Runtime, with no PhEye service. `modelPath` names a model in `PHEYE_MODELS_DIRECTORY`, which
  `GET /api/models` lists, or is a path in `PHEYE_ALLOWED_MODEL_PATHS`, and
  `PHEYE_ONNX_THREADS` sets its thread count; Philter does not start if that is not a positive whole number.
  `PHEYE_ONNX_DEVICE` can run it on a GPU, with ONNX Runtime's GPU package in place of the CPU package Philter
  includes.
- **Search queued documents:** `GET /api/documents` takes `q`, matching document IDs and file names by part,
  ignoring case, as the ledger listing does, so a document can be found by the file name it was submitted with. See
  [List Documents](docs/docs/api_and_sdks/api/documents_api.md#list-documents).
- **A processing document is not deleted:** `DELETE /api/documents/{documentId}` returns `409 Conflict` with
  `Retry-After: 5` while the document is `PROCESSING`, so a delete cannot remove a job out from under the worker
  redacting it. A `PENDING` document, which no worker has started, can be deleted. See
  [Delete](docs/docs/api_and_sdks/api/documents_api.md#delete).
- **Phield and Diffuse integrations,** off by default.
- **Operations:** Prometheus metrics, HTTPS by default, an optional shared Valkey/Redis cache, and
  trusted-proxy handling.
- **Re-identifying a text:** `POST /api/reidentify/text` restores the `CRYPTO_REPLACE` values in a text,
  such as an LLM's response to a redacted prompt, under the `reidentify` scope. Tokens that do not
  decrypt are left as they are and counted. See
  [Re-identification](docs/docs/redaction/re-identification.md#re-identifying-a-text).

### Changed

- **Detection and redaction changes from Phileas 4.5.0,** including how dates, cities, and driver's license
  numbers are detected and how the date strategies transform dates. See the
  [Phileas release notes](https://github.com/philterd/phileas/blob/main/RELEASE_NOTES.md).
- **`config.pdf.scale` is deprecated and ignored.** A redacted PDF page now keeps the input page's size, where the
  default scale of `0.25` returned it at a quarter of its width and height. A policy that sets it still loads.
- **A PhEye service that cannot be reached is reported as `503`** with a message saying how to fix the policy
  or the deployment, and an asynchronous document fails with the same message. Previously the request failed
  with `500` and `An unknown error has occurred.`
- **The managed policies `managed_common_pii` and `managed_healthcare_phi` detect names with
  `ph-eye-pii-en-small`,** as the default policy does.
- **The default policy detects names with a model inside Philter.** Its person-name filter names
  `ph-eye-pii-en-small` (label `name`, threshold 0.9), which the Docker image includes in
  `PHEYE_MODELS_DIRECTORY` at a pinned revision, so names are redacted with no PhEye service. This applies
  to the `default` template and to users created from now on; an existing user's `default` policy is
  unchanged. The model is CC-BY-4.0 (trained on NVIDIA Nemotron-PII), and its model card, with the attribution
  that license requires, ships beside it. The image is about 620 MB larger. Outside the image, a model by that name must be in
  `PHEYE_MODELS_DIRECTORY`, or redaction with the default policy is refused.
- **PhEye filters examine all of a long text.** A PhEye model reads at most its `max_len` words (512 for the
  `ph-eye-pii-en-*` models) in one call, and a name after that point in a request was not detected, whether the
  model ran in-process or in the PhEye service. The filter now detects in overlapping windows that fit the model.
  See [Long Text](docs/docs/policies/filters/persons_names/persons-names-ner.md#long-text).
- **The OpenAPI specification matches the responses.** The `/api/explain` explanation and its spans, and the signing
  key's `jwk`, have schemas; the audit export is described as CSV text; and responses that have no body, or a
  `{message}` body, are described as such. The policy diff's `oldValue`, the hold listing's `owner`, and the headers
  Philter sends (`X-Request-Id` on every response, `X-Philter-Signature`, `X-Document-Id` on `/api/explain`, `ETag`,
  the audit export headers, and `Retry-After` on throttled sign-ins and password checks and on refused administrator
  changes) are declared. The policy listing's and sign-in's alternative responses are told apart by their required
  fields, and the hold and ledger listings each describe one item schema with an optional `owner`.
- **Java 25 is required.**
- **No built-in UI.** [Philter UI](https://github.com/philterd/philter-ui), in development, is separate.
- **PDF redaction is asynchronous by default.** Append `?async=false` for the previous behavior.
- **Policies Phileas cannot load are refused with 400.** A policy is checked by building its filters through
  Phileas when it is created, replaced, copied, or rolled back to, and before a redaction or asynchronous
  submission uses it. A strategy condition that cannot be parsed or that no filter evaluates, a regular
  expression that does not compile or fails its check, or an invalid value such as an unknown `sensitivity`
  returns `400 Bad Request` with Phileas's reason, which never repeats a condition's text. Previously such a
  policy was saved and every redaction with it failed with `500`. See
  [Filter Strategy Conditions](docs/docs/policies/filter_strategies.md#filter-strategy-conditions).
- **A context that does not exist is refused with `400`** (`Context does not exist.`) by synchronous `/api/filter`
  and `/api/explain`, as asynchronous submission already refused it. Previously they returned `500`.
- **A policy cannot direct Philter's requests or credentials.** A policy that names a ph-eye `endpoint` other than
  `PHEYE_ENDPOINT` or one in `PHEYE_ALLOWED_ENDPOINTS`, sets a ph-eye `bearerToken`, names a `modelPath` that is not
  a model in `PHEYE_MODELS_DIRECTORY` or in `PHEYE_ALLOWED_MODEL_PATHS`, or names a generator `endpoint` not in `GENERATOR_ALLOWED_ENDPOINTS` is refused
  with `400`. Previously any user's policy could send the text being redacted, and the deployment's
  `PHEYE_BEARER_TOKEN`, to a server of its choosing. Requests to these services no longer follow redirects, and
  connecting is bounded at 10 seconds. See [Redaction services](docs/docs/settings.md#redaction-services).
- **A policy can name only files an administrator allows.** A custom dictionary's `files`, a filter's
  `ignoredFiles`, the top-level `ignored` `files`, and a `MAP_REPLACE` strategy's `mappingFiles` must be regular
  files inside `POLICY_FILES_DIRECTORIES` and no larger than `POLICY_FILES_MAX_BYTES` (default 10 MB). Unset, a
  policy may name no file. A policy naming any other file is refused with `400`. Previously any user's policy could
  read any file the server could read, and a device such as `/dev/zero` could exhaust its memory. See
  [Policy files](docs/docs/settings.md#policy-files).
- **A policy can name only environment variables an administrator allows.** A `crypto` or `fpe` key or tweak given
  as `env:NAME` must name a variable in `POLICY_ALLOWED_ENV_KEYS`; unset, a policy may name no variable, and Philter's
  own secrets can never be listed. A policy naming any other variable is refused with `400`, including by
  `/api/reidentify`. Previously any user's policy could use any variable in Philter's environment as its key,
  including a key meant for other policies or one of Philter's own secrets. See
  [Environment variables in a policy](docs/docs/settings.md#environment-variables-in-a-policy).
- **`token !=` conditions apply.** A strategy with a condition such as `token != "127.0.0.1"` was
  never applied before; it now applies to every value other than the one named, ignoring case. Review
  policies that use `token !=`. See [Filter Strategy Conditions](docs/docs/policies/filter_strategies.md#filter-strategy-conditions).
- **Outbound HTTPS verifies certificates.** `TLS_TRUST_ALL_ENABLED=true` restores the previous behavior.
- **`POST /api/policies` only creates.** A name in use returns `409`; replace a policy with
  `PUT /api/policies/{name}`.
- **Errors are JSON** with a `message` and a `reason` code, and a `field` when an invalid parameter is
  known, from every refusal, including authentication, scope checks, and the audit export. A `404`
  that would otherwise reveal whether an account exists says only `not_found`, the same as any other.
- **Users are deactivated rather than deleted,** keeping their data and ledger evidence.
- **Listings return an object with `total`,** and accept `sort`, `order`, and, where it applies, a `q`
  search. `GET /api/policies`, `/versions`, `/api/holds`, and `/api/lists` returned bare arrays;
  `GET /api/lists` is now paged. `GET /api/users` filters by `role` and `active`, `GET /api/documents`
  by `status`, and the ledger's `all_users` listing accepts `q`.
- **Custom lists are written as a JSON object.** `POST` and `PUT /api/lists/{name}` take
  `{"items": [...], "description": "..."}` rather than a bare array with `description` in the query string, which is
  now refused with `400`. A description can have up to 200 characters, reported as
  `customLists.descriptionMaxLength` by `GET /api/limits`. `GET /api/lists/{name}` returns the items in `items`, as
  they are sent, rather than in `lists`.
- **Creates return `201` and deletes `204`.** `POST /api/contexts` returns `201 Created`. Deleting a context, its
  entries, one entry, a document, a ledger chain, a policy, or releasing a legal hold returns `204 No Content` with no
  body, as deleting a custom list, API key, or webhook already did. The ledger purge and session key revocations still
  return `200` with what they removed.
- **A document's ledger chain is read a page at a time.** `GET /api/ledger/{documentId}` takes `offset` and `limit`
  (25 by default, at most 100) and returns `total`, how many entries the chain has; `valid` still covers the whole
  chain. Export the chain to read every entry at once.
- **Listing totals are 64-bit.** `total` from `GET /api/ledger` and `GET /api/contexts/{name}/entries` is an `int64`
  in the OpenAPI specification, as every other listing's is.
- **A context is created with a JSON body.** `POST /api/contexts` takes `{"name", "entityTypeDisambiguation",
  "disambiguationScope", "ledger"}`, the names `GET` and `PATCH /api/contexts/{name}` use, rather than query
  parameters; a name or setting sent as a query parameter is refused with `400`.
- **A context's settings are changed with `PATCH /api/contexts/{name}` and a JSON body.** `PUT` with the settings in
  the query string is removed. The body takes `entityTypeDisambiguation`, `disambiguationScope`, and `ledger`, the names
  `GET /api/contexts/{name}` returns, and a setting sent as a query parameter is refused with `400`. The `context_updated`
  audit event names the changed settings the same way, such as `entityTypeDisambiguation: true`.
- **Documents are listed in `documents`, each with a `type`.** `GET /api/documents` returns its items in `documents`
  rather than `pendingRedactedDocuments`, since the listing includes finished and failed documents too. Each item, and
  the response from `GET /api/documents/{documentId}/status`, has a `type`; `redaction` is the only type. So does each
  document webhook's payload. A webhook receiver should ignore events it does not recognize, since later releases
  may add some.
- **Policies and contexts are listed as objects.** Each item from `GET /api/policies` has the policy's `name`,
  `description`, `revision`, `createdAt`, and `updatedAt`, and each from `GET /api/contexts` the context's `name` and
  `createdAt`, rather than a bare name; with `all_users`, each also has its `owner`. Read the name from `name`.
- **Lists, contexts, and holds are deleted by path only.** `DELETE /api/lists?name=`,
  `DELETE /api/contexts?name=`, and `DELETE /api/holds?reference=` are removed: names are checked when
  they are created, so `DELETE /api/lists/{name}`, `/api/contexts/{name}`, and `/api/holds/{reference}`
  always reach them.
- **Request ids:** every `/api` response returns `X-Request-Id`, and the audit events the request causes
  record the same id, so an error a client sees can be found in the audit log. Redaction events keep
  using the document id, so a queued redaction's start and completion share one id.
- **Manage your own sessions:** session key listings show each session's client address and user agent
  (kept only while the session lasts) and mark the current one, and `DELETE /api/users/me/session-keys`
  signs out every other session.
- **Stable audit log export paging:** `GET /api/audit/export` returns `X-Philter-Export-Next-Cursor`
  and accepts `cursor`, which continues after the last event of the page before. Paging by cursor
  returns each event once even while events are being written, including each page's own
  `audit_log_exported` event. `offset` still works but can repeat events on a range that includes the
  current day.
- **No lost updates on policy edits:** policy reads return an `ETag` covering the policy and its
  description and notes. Send it in `If-Match` on `PUT /api/policies/{name}`,
  `PUT /api/policies/{name}/details`, or `POST /api/policies/{name}/rollback`, and the write is refused
  with `409` and reason `policy_changed` if the policy changed since. Requests without `If-Match` work
  as before. With `details=true`, `POST` and `PUT /api/policies` take the description and notes in the
  same body as the policy, written together.

### Removed

- `GET /api/status` (use `GET /api/health`, which reports `"status": "UP"`) and OpenSearch.

### Security

- **The compose files no longer publish PhEye or MongoDB.** PhEye has no authentication, and the bundled MongoDB's
  root password is in the file; Philter reaches both on the compose network. Only Philter's port 8080 is published.
- **The compose files require `PHILTER_ENCRYPTION_KEY`.** They fell back to a key published in the repository,
  which unwraps every encrypted record. `./compose.sh` generates one in `.env`; without it, `docker compose` stops
  with a message saying so.
- **The compose files require `PHILTER_BOOTSTRAP_API_KEY`.** They fell back to an administrator key with every scope
  published in the repository. `./compose.sh` generates one in `.env`.
- **The generated TLS keystore is readable only by Philter's user.** The Docker image wrote it world-readable, and its
  default password is public, so anyone who could read the volume had the private key.
- **`PHILTER_ENCRYPTION_KEY` is required.** Back it up: data cannot be recovered without it.
- **Policies are encrypted at rest.** A policy's content, every revision of it, and its description and notes are
  encrypted under `PHILTER_ENCRYPTION_KEY`, as list items and ledger tokens are, since a policy can hold the terms it
  redacts, condition values, and keys. Names and content hashes stay readable. See
  [What is encrypted at rest](docs/docs/database.md#what-is-encrypted-at-rest).
- **Only loopback is a trusted proxy by default.** `TRUSTED_PROXIES` defaulted to every private and link-local range,
  so any client on an internal network could set `X-Forwarded-For` and choose the address recorded in the audit log
  and counted by the sign-in rate limit. The default is now `127.0.0.0/8, ::1`. **Behind a load balancer on another
  host, set `TRUSTED_PROXIES` to its addresses**; Philter logs once when it ignores the header. See
  [API Access](docs/docs/settings.md#api-access).
- **PII counts are kept per user.** Counts were bucketed by context name alone, so two users' contexts of one name
  were counted together, and the PII Counts API showed every user's context names to any administrator. Counts are
  now recorded per user's context and day; each entry has a stable `id`, and another user's context name and username
  are returned only with `ADMIN_CROSS_USER_ACCESS_ENABLED`, while their counts still are. An `owner` filter was
  added. See [PII Counts API](docs/docs/api_and_sdks/api/pii_counts_api.md).
- **Failure messages no longer reveal internal details.** A failed document's `error` and its
  `DOCUMENT_REDACTION_FAILED` webhook carried the raw exception message, which could name the model service's host and
  port or a policy snapshot hash; webhook test results and delivery errors carried the HTTP client's message, with the
  addresses a host resolved to. A failure the caller can act on keeps its message, and any other is now reported
  generically or by its kind, with the full error in Philter's log. See
  [Documents API](docs/docs/api_and_sdks/api/documents_api.md) and
  [Delivery errors](docs/docs/api_and_sdks/api/webhooks.md#delivery-errors).
- **Context names are no longer written to the application log.** Creating a context's stored service, deleting a
  context, and evicting an entry to honor `MAX_CONTEXT_SIZE` logged the context's name, which is the user's own label
  and can describe whose data it holds. These messages now name only the owner's user ID, and a request refused for a
  missing scope is logged by its route (such as `/api/contexts/{name}`) rather than its path. The audit log still
  records context names. See [Redaction Contexts](docs/docs/redaction/contexts.md#managing-contexts).
- **Built filters are cached by a SHA-256 hash of the policy.** Every user's redactions share Phileas's filter
  cache, which was keyed by a 64-bit FNV-1a hash of the policy. That hash is not designed to resist deliberately made
  collisions, so a policy could in principle be written to take another user's key and be filtered with that user's
  dictionaries and keys. Phileas 4.5 keys the cache with SHA-256.
- **What Philter stores in Valkey is encrypted and authenticated.** Cached API key records were readable JSON under
  names derived from the key, and Philter trusted them without checking the database, so anything that could write to
  the cache could copy a record to the hash of a key of its choosing and use that key as the record's user, an
  administrator included. Values are now encrypted with AES-256-GCM under a key derived from
  `PHILTER_ENCRYPTION_KEY` and bound to their names, and names are keyed hashes; a value that does not open, or was
  written back after it expired, reads as absent and Philter uses the database. Philter also warns at startup when a
  cache on another host is used without `CACHE_PASSWORD` or `CACHE_SSL`. Existing cache entries are ignored after
  upgrading. See [Protecting the cache](docs/docs/caching.md#protecting-the-cache).
- **A wrong current password counts toward sign-in lockout.** `PUT /api/users/me/password` checked the current
  password without any limit, so a key holding `users:write`, such as a stolen session key, could be used to guess its
  user's password. A wrong current password now counts as a failed sign-in, a locked user cannot change their password
  either (`429`, `reason: locked`), and the lock's audit event names the key that made the guesses. See
  [Users API](docs/docs/api_and_sdks/api/users_api.md#change-your-own-password). The API documentation now also
  says which limits Philter enforces and recommends per-key limits at a proxy for re-identification and ledger
  export. See [Rate limiting](docs/docs/api_and_sdks/api.md#rate-limiting).
- **What an asynchronous redaction keeps is documented and tested.** The Documents API documentation now says what
  Philter keeps for a queued document and for how long, and storage tests on MongoDB and SQLite confirm that the
  submitted and redacted documents are encrypted at rest, that deleting a document removes its record, and that a
  failed job, including one abandoned after its final recovery, keeps no copy of the submitted document. See
  [Documents API](docs/docs/api_and_sdks/api/documents_api.md#what-philter-keeps-and-for-how-long).
- **Filling the cache can no longer lock everyone out of sign-in.** Sign-in counts shared the in-memory cache with
  cached data, and when it was full every username was treated as locked, so one user redacting a document with many
  distinct values could lock all sign-ins. An account's failures and lock are now stored with the user, where no other
  traffic can push them out; usernames with no account and the per-address rate limit use a store of
  their own; IPv6 clients are rate limited per /64; and a full in-memory store drops its entries nearest to expiring
  instead of refusing. See [Lockout and rate limiting](docs/docs/sign_in_security.md#lockout-and-rate-limiting).
- **Tomcat no longer reads `X-Forwarded-For` on Kubernetes.** On a detected cloud platform, Spring Boot trusted the
  header from any private address before `TRUSTED_PROXIES` was consulted. Only `TRUSTED_PROXIES` now decides.
- **Only the user who set a legal hold, or an administrator, can release it.** A user could release a hold an
  administrator placed on their evidence; that is now refused with `403` (`admin_required`). See
  [Legal Holds API](docs/docs/api_and_sdks/api/legal_holds_api.md#release-a-hold).
- **PDFs are bounded before rendering.** A small PDF with a huge page, or a policy with a high `dpi`, could exhaust
  memory. A PDF over `PDF_MAX_PAGES` (default 2000) or with a page over `PDF_MAX_PIXELS_PER_PAGE` (default 50 million
  pixels) is refused with `413`, as is one using an image over that size or a compressed stream that decompresses past
  `PDF_MAX_STREAM_BYTES` (default 256 MB). At most `PDF_MAX_CONCURRENT` PDFs (default 2) are redacted at once per
  instance; a synchronous PDF over that is refused with `503`. The Docker image gives the JVM 75% of the container's
  memory. See [Redaction Engine](docs/docs/settings.md#redaction-engine) and
  [Memory](docs/docs/system_requirements.md#memory).
- **Caller-supplied values cannot forge audit fields.** Names, references, document IDs, usernames, and the
  re-identification reason were written into an event's `details` as is, so a value such as `x, owner: admin` read as
  extra fields. A value that could be misread is now written as a quoted, escaped string. See
  [Auditing](docs/docs/auditing.md#where-audit-events-are-stored).
- **Administrators can clear a sign-in lock.** `POST /api/users/{username}/sign-in/unlock` clears a user's lock
  and failure count before `SIGN_IN_LOCKOUT_MINUTES` ends, audited as `sign_in_unlocked`. Lockout is per username, so
  anyone who can reach sign-in can lock out a known username; [Network placement](docs/docs/sign_in_security.md#network-placement)
  describes restricting who can.
- **Starting MFA enrollment takes the current password.** A stolen session key could enroll an authenticator of its
  own, and the person could then not sign in until an administrator removed it. `POST /api/users/me/mfa` now takes
  `password`, and a wrong one counts toward the sign-in lockout. A user without a password cannot enroll. See
  [Start enrollment](docs/docs/api_and_sdks/api/users_api.md#start-enrollment).
- **Every request body is size-limited.** Only `POST` and `PUT` were, so a `PATCH` body had no limit.
  `MAX_FILE_SIZE_BYTES_OTHER` now applies to every request except a document sent to `/api/filter` or `/api/explain`.
  An oversized JSON body sent to an endpoint that reads it into an object, such as `POST /api/reidentify`, is now a
  `413` rather than a `400`.
- **Webhooks refuse every special-purpose address.** Without an allowlist, a webhook could reach shared address
  space (100.64/10, which holds Alibaba Cloud's metadata service at 100.100.100.200), reserved and benchmarking
  ranges, and private IPv4 addresses through NAT64, 6to4, or IPv4-compatible IPv6 forms. These are now refused
  unless an administrator lists them; NAT64 and 6to4 are judged by the IPv4 address they lead to, so public endpoints
  still work. See [Where a webhook may point](docs/docs/api_and_sdks/api/webhooks.md#where-a-webhook-may-point).
- **Policy and redact list changes apply to the next redaction.** A change to the always/never redact lists used
  to take up to `REDACTION_CACHE_TTL_SECONDS` (60 seconds) to apply, so a term added to always-redact, or removed
  from never-redact, kept being let through; a policy edit did the same on instances other than the one that made
  it. Redaction now uses its cached copy only while the stored revisions match, on every instance. See
  [Caching](docs/docs/caching.md).
- **Context token hashes are keyed per user.** Each user's context tokens are hashed under a key derived from
  `PHILTER_ENCRYPTION_KEY` and their username, so one user cannot match another's exported hashes by redacting
  guesses in a context of their own, or import another's export to learn what its replacements stand for. An export
  now matches only in contexts of the same username under the same key: within a deployment, or carried to another
  with the same key and username, such as from staging to production. See
  [Exporting and Importing Mappings](docs/docs/redaction/contexts.md#exporting-and-importing-mappings).
- **A queued document's captured configuration is kept only with the job.** It holds the resolved policy,
  list contents, and keys, is encrypted, and is removed when the job expires or is deleted; no other copy is kept.
- **Cross-user access is opt-in** through `ADMIN_CROSS_USER_ACCESS_ENABLED`. While it is off, an administrator can
  create an API key for another user only as that user's first key, so the setting cannot be bypassed by creating
  a key for a user who already holds data and acting as them. With it on, such a key and every read of another
  user's policies, custom lists, documents, and ledger through `owner` are recorded as `admin_cross_user_access`;
  before, only changes and some reads were.
- **Ledger exports contain original values** and must be treated as sensitive.
- **Access is decided by the path a request is routed by.** Authentication, scope checks, request size limits,
  and content verification all use the decoded path, so a percent-encoded path such as `/%61pi/documents` is
  treated exactly as `/api/documents`. Before this, such a path reached the endpoint without the scope check or
  the live checks on the key, so a key could use endpoints outside its scopes and a deactivated user's key or a
  restricted session key kept working.

[4.0.2]: https://github.com/philterd/philter/releases/tag/4.0.2
[4.0.1]: https://github.com/philterd/philter/releases/tag/4.0.1
[4.0.0]: https://github.com/philterd/philter/releases/tag/4.0.0
