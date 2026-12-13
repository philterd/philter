# Redaction API

Philter’s Redaction API provides access to Philter’s ability to redact sensitive information from text and to retrieve the health status of Philter. The endpoint path is `/api/filter` (Philter is named for the filter engine that powers redaction).

> Philter serves HTTPS on port 8080 with a generated self-signed certificate by default, so the `curl` examples on this page pass `-k`. See the [TLS](../../settings.md#tls) settings to supply your own certificate.

Each filter request can optionally have a `context`. The context is optional: when it is omitted (or sent as an empty value) the request uses no context features. Token replacements are not persisted or shared across requests, and any entity-type disambiguation is limited to the single document being filtered. Contexts provide a means for logically grouping your documents during filtering. For example, documents pertaining to one health care provider may be submitted under the context `hospital1`, and documents pertaining to another health care provider may be submitted under the context `hospital2`.

The context for each filter request impacts how sensitive information is replaced when found in the text. [Referential integrity](../../other_features/referential_integrity.md) can be enabled at either the context or document level. When enabled at the context level, all instances of a given piece of sensitive information will be replaced consistently by the same value. This allows for maintaining meaning across all documents in the context.

Each filter request submitted to Philter is automatically assigned a document identifier. The document identifier is an alphanumeric value unique to that request. No two documents should be assigned the same document identifier. The document identifier is returned in the `X-Document-Id` header of each synchronous `filter` or `explain` response. An asynchronous document request's `202 Accepted` response returns it in the JSON body as `documentId`.

## Filter

The `filter` endpoint receives plain text, a PDF, a Word document, an Excel workbook, an RTF document, a CSV document, or an email message and returns it redacted, in the same format. A PDF can instead be returned in a ZIP archive, and an Outlook message is returned as a MIME message.

The types of sensitive information found and how each type is redacted is determined by the chosen policy.

| Method | Endpoint      | Description            |
|--------|---------------|------------------------| 
| `POST` | `/api/filter` | Filter the given text. |

### Query Parameters

* `p` - The name of the policy to use for filtering: one of yours, or a [managed policy](../../policies/sample_policies.md#managed-policies) such as `managed_common_pii`. Defaults to `default` if not provided.
* `c` - The filtering context. Optional; when omitted or empty, no context is used (see above).
* `async` - **PDF, Word, Excel, RTF, CSV, and email only.** Whether to process the request asynchronously. Defaults to `true`. The text endpoint is always synchronous and ignores this parameter.
* `filename` - Optional. A filename to record with this request in the [redaction ledger](../../redaction/ledgers.md). When omitted, the ledger records `none-provided`. Where it is kept, with the ledger or an asynchronous job, it is stored unencrypted so it can be searched and sorted, so do not put sensitive values in it; see [What is encrypted at rest](../../database.md#what-is-encrypted-at-rest).
* `page_policy` - **PDF only.** Optional and repeatable. `<pages>:<policy>` redacts those pages with the named policy instead of `p`, such as `page_policy=2-5,8:records&page_policy=12-:exhibits`. Unassigned pages use `p`, whose `config.pdf` settings render the whole document. See [Different policies for different pages of a PDF](../../redaction/redacting_documents.md#different-policies-for-different-pages-of-a-pdf).
* `fairness_key` - **Asynchronous PDF, Word, Excel, RTF, CSV, and email only.** Optional. Documents your account queues with different fairness keys take turns in the queue. See [Fairness keys](#fairness-keys).
* `leftover_check` - Optional, defaults to `false`. `leftover_check=true` requests the policy's [leftover check](../../policies/filter_policies.md#leftover-check) when its mode is `onRequest`. With mode `always` every request is checked and `leftover_check=false` does not change that; with mode `off` the request is refused with `400 Bad Request`.
* `metadata` - **Text output only.** Optional, defaults to `false`. `metadata=true` adds the document's metadata segment to [text output](#text-output). It is refused with `400 Bad Request` on a request for the redacted document.
* `sign` - Optional, defaults to `false`. `sign=true` requests an [output signature](../../output_signing.md) on a plain-text response when the deployment has not enabled signing. When signing is enabled in settings, every text response is signed and `sign=false` does not change that. PDF, ZIP, Word, Excel, RTF, CSV, and email requests with `sign=true` are refused with `400 Bad Request`, because those responses are not signed.

### Headers

* `Authorization` - The value should be set to `Bearer <token>` where `<token>` is your API key.
* `Content-Type` - `text/plain`, `application/pdf`, `application/vnd.openxmlformats-officedocument.wordprocessingml.document` (Word), `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet` (Excel), `application/rtf` or `text/rtf` (RTF), `text/csv` (CSV), `message/rfc822` (`.eml`), or `application/vnd.ms-outlook` (`.msg`).
* `Accept` - For an email message, `.eml` or `.msg`, `message/rfc822` or `*/*`; for an RTF document, `application/rtf` or `*/*`; for a CSV document, `text/csv` or `*/*`. For a PDF, Word, Excel, RTF, CSV, or email document, `application/json` returns its redacted text instead of the document; see [Text output](#text-output). Any other value is refused with `406 Not Acceptable`.
* `X-Philter-Shift-Key` - **Synchronous requests only.** Optional. The value a date filter's [`shiftKey`](../../policies/filters/common_filters/dates.md#shifting-dates-by-an-identifier) computes its offset from, such as a subject's ID from a database row, in place of an identifier found in the document. Surrounding whitespace is removed, and a blank value is ignored. The value is not otherwise normalized, unlike an identifier found in the text, and it applies to every date in the document, including every row of a CSV document or Excel worksheet, so send one subject per request; see [shifting dates by an identifier](../../policies/filters/common_filters/dates.md#shifting-dates-by-an-identifier). It is refused with `400 Bad Request` on a queued document, since the value would be stored with it (send `async=false`), and for a policy with no `shiftKey`, since it would not be used. Philter does not write the value to the audit log, the application log, the ledger, or a context, but a reverse proxy or load balancer in front of Philter may log request headers.

### Request Size

The request body may be up to `MAX_FILE_SIZE_BYTES` (10 MB by default; see [Settings](../../settings.md#redaction-engine)). A larger body is rejected with `413 Payload Too Large` and a message stating the limit.

Resolved execution configuration is limited to 1 MiB of UTF-8 JSON, independently of the uploaded policy size. Custom-list expansion is bounded across all dictionaries and ignored terms; captured async configuration also includes account defaults and context settings. Exceeding this limit returns `413 Payload Too Large`. Async jobs whose complete encrypted record exceeds the storage limit (16 MiB minus a 16 KiB metadata reserve) also return 413 before queue admission. These rejections do not block subsequent submissions.

### Content Type Verification

The body is checked against the declared `Content-Type` before redaction begins. A body that
contradicts it is rejected with `415 Unsupported Media Type`, naming both what was declared and what
was found.

This exists because the alternative fails silently. A PDF submitted as `text/plain` would otherwise
run through the text pipeline, match almost nothing in the compressed bytes, and return `200` with
output that looks redacted. Refusing the request is safer than returning a document Philter never
parsed.

Philter accepts `text/plain`, `application/pdf`, and the Word, Excel, RTF, CSV, and email types above. A body recognized
as any other format, such as a `.docx` or an RTF document sent as text, a legacy Office file, or an image, is rejected
rather than treated as text.

A ZIP cannot be told apart from a Word or Excel document by its first bytes, so a body declared as Word
or Excel is read in full and must be a document of the declared type. An Excel workbook sent as Word,
or any other ZIP file, is refused. A password-protected Office document is not a ZIP and is refused as
well. A Word or Excel document over the [Office limits](../../settings.md#redaction-engine) is refused
with `413 Payload Too Large`.

An Outlook message is a compound file, as a legacy Word or Excel file is, so a body declared as
`application/vnd.ms-outlook` is read in full and must be an Outlook message. A MIME message has no
signature, so a body declared as `message/rfc822` must parse as a message with a block of message
headers. Either is otherwise refused with `415`. An email message over the
[email limits](../../settings.md#redaction-engine) is refused with `413 Payload Too Large`.

An RTF document starts with `{\rtf`, so a body declared as `application/rtf` or `text/rtf` must start with it, and
an RTF document declared as anything else is refused. As text, its escaped values would not be matched. A body
declared as RTF is also read in full: one over the [RTF limits](../../settings.md#redaction-engine) is refused with
`413 Payload Too Large`, and one that cannot be read, such as one whose groups are not closed, with
`400 Bad Request`.

CSV has no signature, so a body declared as `text/csv` that is recognized as another format, such as a PDF, an
Office document, or an RTF document, is refused with `415`. A CSV document over the
[CSV limits](../../settings.md#redaction-engine) is refused with `413 Payload Too Large`, and one that is not valid in
its policy's `config.csv` `encoding` with `400 Bad Request`. These are checked as the document is redacted, so a
queued document is accepted and then fails with the same message. A CSV document sent as `text/plain` is redacted as
text, without the policy's [column rules](../../redaction/redacting_documents.md#column-rules).

An email message sent as `text/plain` is checked too, since it has no signature. If the body begins
with a block of email headers (each line `Name: value` or a folded continuation, up to the first blank
line, after an mbox `From ` separator line if there is one) that declares `Content-Transfer-Encoding: base64` or `quoted-printable`, or a `multipart/*`
`Content-Type`, it is refused with `415`: encoded content is not text a filter can match, so it would
be returned unredacted. Send such a message as `message/rfc822`, or decode it and send the text. An
email whose body is not encoded, and text that merely starts with a line such as `From: ...`, is
accepted and redacted as text. Only the first 256 KB of a text body is read for this check, and a
header block that does not end within it is not checked.

### Response Headers

Every `filter` response reports which policy version governed the request, so the applied policy is recorded without a second call:

* `X-Philter-Policy-Name` - The name of the policy that was applied.
* `X-Philter-Policy-Version` - The revision (version) of that policy that was applied. For an asynchronous PDF request the version is pinned when the request is accepted, and the `202 Accepted` response carries these headers; the deferred redaction is then governed by that pinned version.
* `X-Philter-Page-Policies` - Present only on a PDF request with `page_policy`. The policy and version that redacted each page set, as `pages=policy@version` separated by `; `, for example `2-5,8=records@3; 12-=exhibits@1`. The other headers name the `p` policy, which redacted the unassigned pages.
* `X-Philter-Review` - The reasons the request is flagged for human review, separated by `, `: `sampled` when the policy's [review sampling rate](../../policies/filter_policies.md#sampling-requests-for-review) selected it, `leftovers` when its [leftover check](../../policies/filter_policies.md#leftover-check) found something, and `warnings` when the redaction reported warnings about the policy (see `X-Philter-Warnings`), for example `sampled, leftovers`. Absent when none applies. An asynchronous document is selected when it is accepted, so the `202 Accepted` response carries `sampled`; `leftovers` and `warnings` are on its status and download responses. A response without it has not been checked by anyone: detection is probabilistic, so validate results against your own data whether or not the header is present. The selection is recorded in the [audit log](../../auditing.md) as `redaction_review_sampled`.
* `X-Philter-Leftovers` - Present when the policy's [leftover check](../../policies/filter_policies.md#leftover-check) was called for: the number of values still detectable in the redacted output, including `0`, or `not-checked` when nothing was checked: the output has no readable text, such as a PDF whose redacted pages were flattened to images, or the check failed. The redacted output is returned either way. `0` does not mean the output is free of sensitive information. For an asynchronous document it is on the status and download responses.
* `X-Philter-Email-Report` - Email messages only. Counts of what the redaction left uninspected or took out: `uninspected-attachments=N, uninspected-inline-images=N, removed-attachments=N, removed-inline-images=N, dropped-signatures=N`, followed by `unchecked-attachments=N` when the leftover check ran, counting redacted attachments whose output could not be read or whose own check failed. No filenames. See [Email messages](../../redaction/redacting_documents.md#email-messages).
* `X-Philter-Warnings` - The number of warnings the redaction reported about the policy, such as a [column rule](../../redaction/redacting_documents.md#column-rules) whose `header` matches no column of an Excel or CSV document, of a workbook embedded in a document, or of an Excel or CSV attachment of an email message. Absent when there are none. A warning holds only values from the policy, never document content. For an asynchronous document it is on the status and download responses.

Every successful plain-text `filter` response (200 OK) also includes:

* `X-Document-Id` - The ID this redaction was recorded under. When the request's [context](../../redaction/contexts.md) has the [redaction ledger](../../redaction/ledgers.md) enabled, it is the ID of the ledger chain written for the document, so `GET /api/ledger/{documentId}` retrieves that chain. It is also bound into the `X-Philter-Signature` JWT payload as `documentId` when output signing is enabled. For an asynchronous PDF redaction, this is the same `documentId` returned in the `202 Accepted` body, so one ID identifies the job, the downloaded result, and the ledger chain.

When [output signing](../../output_signing.md) is enabled with the [Settings API](settings_api.md), or the request passes `sign=true`, successful plain-text `filter` responses additionally include:

* `X-Philter-Signature` - A compact ES256 JWT that cryptographically attests the response body. The JWT payload contains:
  * `bodyHash`: SHA-256 (lowercase hex) of the response body.
  * `policyName`: name of the applied policy.
  * `policyVersion`: revision of the applied policy.
  * `documentId`: the value from the `X-Document-Id` response header.
  * `iat`: Unix epoch (seconds) when the JWT was issued.

  Verify the signature using the public key from `GET /api/signing-key`. See [Output Signing](../../output_signing.md) for full documentation and code examples. PDF responses are not signed; if signing is enabled and the signing operation fails, the request returns HTTP 500.

### Plain text

Plain text redaction is always synchronous. The response body is the redacted text.

```
curl -k -X POST "https://localhost:8080/api/filter" -d @file.txt -H "Content-Type: text/plain" -H "Authorization: Bearer <token>"
```

### PDF, Word, Excel, RTF, CSV, and email documents

PDF redaction is **asynchronous by default** in Philter 4.0. The server enqueues the request and returns `202 Accepted` with a JSON body containing the assigned `documentId` and a `Location: /api/documents/{documentId}` header. A request naming a policy that does not exist is refused with `404 Not Found` before it is enqueued, so a mistyped policy name surfaces immediately rather than as a failed job. The synchronous text endpoint answers the same way. The redacted bytes can then be downloaded from the [Documents API](documents_api.md) once the job's status is `COMPLETE`.

```
curl -k -X POST "https://localhost:8080/api/filter" \
  -d @file.pdf \
  -H "Content-Type: application/pdf" \
  -H "Authorization: Bearer <token>" \
  -i
```

Example response (async, default):

```
HTTP/1.1 202 Accepted
Location: /api/documents/c0c2c5a8-3a78-4e56-bf2a-44ad8b3a8e9f
Content-Type: application/json

{"documentId":"c0c2c5a8-3a78-4e56-bf2a-44ad8b3a8e9f"}
```

To receive the redacted PDF inline (3.x behavior), append `?async=false`:

```
curl -k -X POST "https://localhost:8080/api/filter?async=false" \
  -d @file.pdf \
  -H "Content-Type: application/pdf" \
  -H "Authorization: Bearer <token>" \
  -o redacted.pdf
```

Word documents and Excel workbooks work the same way, with their own `Content-Type`, and are returned in the same format. See [Word and Excel documents](../../redaction/redacting_documents.md#word-and-excel-documents) for what is redacted.

```
curl -k -X POST "https://localhost:8080/api/filter?async=false" \
  --data-binary @file.xlsx \
  -H "Content-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" \
  -H "Authorization: Bearer <token>" \
  -o redacted.xlsx
```

An email message, `.eml` (`message/rfc822`) or `.msg` (`application/vnd.ms-outlook`), is returned as `message/rfc822`. An encrypted message is refused with `400 Bad Request`. See [Email messages](../../redaction/redacting_documents.md#email-messages) for what is redacted and the policy's `config.email` settings.

```
curl -k -X POST "https://localhost:8080/api/filter?async=false" \
  --data-binary @file.msg \
  -H "Content-Type: application/vnd.ms-outlook" \
  -H "Accept: message/rfc822" \
  -H "Authorization: Bearer <token>" \
  -o redacted.eml
```

> **Migration from 3.x.** Clients that previously consumed the redacted bytes directly from `POST /api/filter` should either (a) add `?async=false` to keep the synchronous behavior, or (b) switch to the async flow (poll `GET /api/documents/{id}/status`, then download from `GET /api/documents/{id}`). Async deliveries can additionally trigger a signed [webhook](webhooks.md) when they complete.

#### Fairness keys

Queued documents from different accounts take turns, so one account's large batch does not hold up every other account's documents. A client that submits on behalf of many people under one account, such as a review application, can pass `fairness_key` to get the same turn-taking among its own documents: documents with different keys take turns. A key's first document waits for one document from each key already in the queue, not for all of them.

```
curl -k -X POST "https://localhost:8080/api/filter?fairness_key=reviewer-42" \
  -d @file.pdf \
  -H "Content-Type: application/pdf" \
  -H "Authorization: Bearer <token>"
```

* The key is opaque to Philter. Use an internal identifier such as a user or group ID. **Do not put personal data in a fairness key**: it is stored unencrypted with the queued document so that the queue can be ordered.
* A key is 1 to 64 characters of letters, digits, `.`, `_`, `:` and `-`. Any other value is refused with `400 Bad Request`, as is a key on a request with `async=false`.
* Fairness keys are designed to change only the order of your own account's documents, not your account's share of the queue relative to other accounts. With MongoDB storage, a document claimed at the moment another is being queued can occasionally give an account one extra turn.
* Documents queued without a key take turns together, as if they shared one key. An account that never passes a key has its documents claimed in submission order, as before.

### Text output

A PDF, Word, Excel, RTF, CSV, or email request with `Accept: application/json` returns the document's redacted text as JSON in place of the redacted document. The redaction is the same: the policy, the context, page policies, the ledger, review sampling, and the limits apply as for the document, and the same headers are returned. With any other `Accept`, including `*/*` or none, the response is the redacted document.

```
curl -X POST "https://localhost:8080/api/filter?p=ssn-and-email&async=false" \
  --data-binary @patient.pdf \
  -H "Content-Type: application/pdf" \
  -H "Accept: application/json" \
  -H "Authorization: Bearer <token>"
```

```json
{"segments":[{"label":"page 1","text":"Patient SSN {{{REDACTED-ssn}}}, email {{{REDACTED-email-address}}}","status":"text"}]}
```

The same request with a CSV document (`Content-Type: text/csv`) returns one segment:

```json
{"segments":[{"label":"rows","text":"Name: Avery Quill\nSSN: {{{REDACTED-ssn}}}\nNotes: Email {{{REDACTED-email-address}}}","status":"text"}]}
```

`segments` holds the document's text in document order. Each segment has a `label` naming the part it comes from, such as `page 1`, `body`, `sheet: People`, `rows`, or `attachment: report.pdf / page 1`, a `status`, and `text`:

| `status` | Meaning |
|---|---|
| `text` | `text` is the part's redacted text. |
| `noText` | The part has no extractable text, such as a scanned PDF page. Philter does not perform OCR. |
| `notScanned` | A policy setting leaves the part unscanned, such as `headersFooters: keep`. |

`text` is empty unless `status` is `text`. Each document type's segments are listed under [Text output](../../redaction/redacting_documents.md#text-output). `metadata=true` adds a last segment labeled `metadata` with the document's properties, redacted with the policy.

When the policy's [leftover check](../../policies/filter_policies.md#leftover-check) runs, it scans the returned text, `X-Philter-Leftovers` reports its result, and the JSON has `leftoverCheck`, as `/api/explain` returns it. Each finding's `segment` is the label of the segment it is in, and its `characterStart` and `characterEnd` are offsets into that segment's text. No finding carries its text.

When the redaction reports warnings about the policy, such as a [column rule](../../redaction/redacting_documents.md#column-rules) whose `header` matches no column, the JSON has `warningCount`, the same number as `X-Philter-Warnings`. It is absent when there are none.

The JSON holds no spans, since a span carries the original value; use [`/api/explain`](#explain) for spans. Text output is asynchronous by default, as for the document: the `202 Accepted` response is the same, and the [download](documents_api.md#download) returns the JSON. `sign=true` is refused with `400 Bad Request`, as for the document.

## Explain

The `explain` endpoint behaves much like the `filter` endpoint in that receives plain text and returns the redacted plain text. However, the `explain` endpoint provides a detailed explanation describing how the text was redacted. Also, the `explain` endpoint does not support PDF, Word, Excel, RTF, or email documents.

The types of sensitive information found and how each type is redacted is determined by the chosen policy.

| Method | Endpoint       | Description                                               |
|--------|----------------|-----------------------------------------------------------| 
| `POST` | `/api/explain` | Filter the given text and provide a detailed explanation. |

### Query Parameters

* `p` - The name of the policy to use for filtering: one of yours, or a [managed policy](../../policies/sample_policies.md#managed-policies) such as `managed_common_pii`. Defaults to `default` if not provided.
* `c` - The filtering context. Optional; when omitted or empty, no context is used (see above).
* `filename` - Optional. A filename to record with this request in the [redaction ledger](../../redaction/ledgers.md). When omitted, the ledger records `none-provided`. Where it is kept, with the ledger or an asynchronous job, it is stored unencrypted so it can be searched and sorted, so do not put sensitive values in it; see [What is encrypted at rest](../../database.md#what-is-encrypted-at-rest).
* `leftover_check` - Optional, defaults to `false`. `leftover_check=true` requests the policy's [leftover check](../../policies/filter_policies.md#leftover-check) when its mode is `onRequest`. With mode `always` every request is checked and `leftover_check=false` does not change that; with mode `off` the request is refused with `400 Bad Request`.
* `sign` - Optional, defaults to `false`. `sign=true` requests an [output signature](../../output_signing.md) in the `X-Philter-Signature` header when the deployment has not enabled signing. The signature covers the JSON response body.

### Headers

* `Authorization` - The value should be set to `Bearer <token>` where `<token>` is your API key.
* `Content-Type` - The value should be set to `text/plain`.

Example explain request:

```
curl -k -X POST "https://localhost:8080/api/explain" -d @file.txt -H "Content-Type: text/plain" -H "Authorization: Bearer <token>"
```

Example explain response:

The response body carries the applied policy's `policyName`, `policyVersion`, and `policyContentHash`; the explain response does not set the `X-Philter-Policy-*` headers. The document ID is in the `X-Document-Id` response header. `reviewSampled` is `true` when the policy's [review sampling rate](../../policies/filter_policies.md#sampling-requests-for-review) selected the request, which also sets `sampled` in the `X-Philter-Review` header. `leftoverCheck` is present when the policy's [leftover check](../../policies/filter_policies.md#leftover-check) ran, with each finding's `filterType`, its `characterStart` and `characterEnd` in `filteredText`, and its `confidence`, never its text; the response also carries `X-Philter-Leftovers`. `identifiedSpans` lists every span the filters found; `appliedSpans` lists the spans that were redacted.

```json
{
  "filteredText": "{{{REDACTED-person}}} was a patient.",
  "piece": 0,
  "context": "",
  "explanation": {
    "appliedSpans": [
      {
        "characterStart": 0,
        "characterEnd": 17,
        "filterType": "PERSON",
        "context": "",
        "confidence": 0.92,
        "text": "George Washington",
        "replacement": "{{{REDACTED-person}}}",
        "ignored": false,
        "applied": true,
        "priority": 0,
        "lineNumber": 0,
        "pageNumber": 0,
        "paragraphNumber": 0,
        "lowerLeftX": 0.0,
        "lowerLeftY": 0.0,
        "upperRightX": 0.0,
        "upperRightY": 0.0
      }
    ],
    "identifiedSpans": [
      {
        "characterStart": 0,
        "characterEnd": 17,
        "filterType": "PERSON",
        "context": "",
        "confidence": 0.92,
        "text": "George Washington",
        "replacement": "{{{REDACTED-person}}}",
        "ignored": false,
        "applied": true,
        "priority": 0,
        "lineNumber": 0,
        "pageNumber": 0,
        "paragraphNumber": 0,
        "lowerLeftX": 0.0,
        "lowerLeftY": 0.0,
        "upperRightX": 0.0,
        "upperRightY": 0.0
      }
    ]
  },
  "tokens": 5,
  "reviewSampled": false,
  "policyName": "default",
  "policyVersion": 3,
  "policyContentHash": "9f2c4e1a7b3d5f60812a4c6e8b0d2f4a6c8e0b2d4f6a8c0e2b4d6f8a0c2e4b6d"
}
```

## Health

The health endpoint is useful in determining the current state of Philter. It can be used by monitoring software to assess Philter's availability or by your cloud provider for purposes of determining Philter's health when deployed behind a load balancer.

The endpoint is unauthenticated.

| Method | Endpoint      | Description                 |
|--------|---------------|-----------------------------| 
| `GET`  | `/api/health` | Gets the health of Philter. |

Example request:

```
curl -k -X GET "https://localhost:8080/api/health"
```

Example response:

```json
{
  "status": "UP",
  "applicationVersion": "4.0.0",
  "redactionPolicySchemaVersion": "1.0.0",
  "gitCommit": "a1b2c3d"
}
```

`status` is `UP` when Philter is healthy, and the response code is `200`. Treat any other status
value, or any non-`200` response, as unhealthy. This is the health response shape shared across
Philterd products.

## Response formats and evidence identifiers

Text requests use `Content-Type: text/plain` and `Accept: text/plain`. PDF requests use `Content-Type: application/pdf` and select `Accept: application/pdf` or `Accept: application/zip`. Word and Excel requests use the same type for `Content-Type` and `Accept`. A ZIP contains one entry named `redacted.pdf`. Both synchronous responses and completed asynchronous downloads contain actual ZIP bytes when ZIP is selected. PDF async acceptance returns JSON regardless of the selected download format. Set `async=false` for an inline PDF or ZIP.

Synchronous text, PDF, and ZIP responses expose `X-Document-Id`, allowing lookup of the corresponding ledger when the context records one. `/api/filter` responses, including async acceptance, report raw policy identity through `X-Philter-Policy-Name`, `X-Philter-Policy-Version`, and `X-Philter-Policy-Hash`; `/api/explain` reports it in the response body instead. Async acceptance additionally reports `X-Effective-Configuration-SHA256`; see [captured configuration](documents_api.md#configuration-captured-at-submission) and [which policy redacted a document](documents_api.md#which-policy-redacted-a-document).

### Errors

Account async capacity returns 429; global capacity, admission contention, or required recovery returns 503, with `Retry-After: 5`. An incompatible `Accept` returns 406 and an unsupported `Content-Type` returns 415. A policy whose PhEye filter calls a PhEye service that cannot be reached, or that answers with an error, returns 503 with a message saying how to fix the policy or the deployment; an asynchronous document fails with the same message. `/api/explain` returns a JSON object containing `filteredText`, `explanation`, and governing-policy metadata; it does not return plain text.

A request whose policy Phileas refuses to load, such as one saved before Philter checked policies when they are saved, returns `400 Bad Request` with Phileas's reason. So does a stored policy Phileas cannot read, such as one an earlier release saved with a `config.word`, `config.excel`, `config.email`, or `config.review` value Phileas now refuses; the message names the setting, for example `The word comments "keep" is not valid. Valid values are remove and redact.` Correct the policy with [Save a Policy](policies_api.md#save-a-policy). An asynchronous request is refused this way when it is submitted, before it is queued. A policy named with `page_policy` is refused the same way, with a message that begins `The policy 'name': `. See [Filter Strategy Conditions](../../policies/filter_strategies.md#filter-strategy-conditions).

A request whose context `c` does not exist returns `400 Bad Request` with `Context does not exist.`, for text, PDF, and ZIP output, synchronous or asynchronous, and from `/api/explain`. A queued document uses the context as it was when the document was accepted, and a context with queued documents cannot be deleted; see [Deleting a Context With Pending Work](../../redaction/contexts.md#deleting-a-context-with-pending-work).

A Word or Excel body that is not a readable ZIP returns `400 Bad Request`. Malformed, unparseable, and password-protected PDFs return `400 Bad Request`. This applies to PDF and ZIP output, including asynchronous submissions, which are validated before queue admission. A PDF must contain at least one page. Storage, signing, and other infrastructure failures remain server errors. PDF validation does not perform OCR; image-only PDFs are outside the supported redaction scope.

Async PDF admission (including ZIP output) retries acknowledged guard contention for up to 500 ms, with randomized 5–25 ms pauses. This bounds contention waiting, not database/network operation timeouts. Once the guard is acquired, account and global capacity checks still apply. An exhausted wait returns 503; account capacity returns 429. Both responses include `Retry-After: 5`. Database exceptions do not trigger application-level acquisition retries, guard release, or job-insert replay. Plain text and `async=false` requests bypass queue admission. A PDF sent with `async=false` while the instance is already redacting [`PDF_MAX_CONCURRENT`](../../settings.md#redaction-engine) PDFs is refused with `503` and `Retry-After: 5`.
