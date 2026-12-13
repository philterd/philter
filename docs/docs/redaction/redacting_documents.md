# Redacting Documents and Text

Document redaction is the core capability of Philter. It identifies, classifies, and removes or masks sensitive information (Personally Identifiable Information and Protected Health Information) in the content you submit.

Every redaction is governed by a user-defined [redaction policy](policies.md) and can be organized within a [context](contexts.md). Detection is probabilistic, so validate Philter's output against your own data before relying on it.

**Please try to not include any sensitive information in the file names of uploaded documents.**

## Supported File Formats

Philter redacts the following content types, selected by the request's `Content-Type`:

*   **Plain Text (`text/plain`)**: Identified information is replaced according to the [filter strategy](../policies/filter_strategies.md) in your policy, for example redaction, masking, or encryption.
*   **PDF (`application/pdf`)**: The engine detects supported page text and obscures matched regions in the output. PDF redaction is [asynchronous by default](../api_and_sdks/api/documents_api.md). Sensitive content in FreeText annotations can survive processing; a successful response does not certify that every PDF surface has been redacted. Review both rendered output and extractable text, including annotations. Philter does not implement OCR or redact image-only PDFs. The `Accept` header selects the output: `application/pdf` returns the redacted PDF, and `application/zip` returns a ZIP archive containing it as a single `redacted.pdf` entry.

*   **Word (`application/vnd.openxmlformats-officedocument.wordprocessingml.document`)** and **Excel (`application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`)**: Identified information is replaced in the document according to the filter strategy, as for text, and the response is an editable document of the same format. Redaction is asynchronous by default, as for PDF. See [Word and Excel documents](#word-and-excel-documents).

*   **RTF (`application/rtf`, also accepted as `text/rtf`)**: Identified information is replaced in the document according to the filter strategy, as for text, and the response is an RTF document, `application/rtf`. Redaction is asynchronous by default, as for PDF. See [RTF documents](#rtf-documents).

*   **CSV (`text/csv`)**: Each field is redacted on its own according to the filter strategy, and the response is a CSV document, `text/csv`, with every row and column kept. Redaction is asynchronous by default, as for PDF. See [CSV documents](#csv-documents).

*   **Email (`message/rfc822`, `.eml`)** and **Outlook (`application/vnd.ms-outlook`, `.msg`)**: Headers and text bodies are redacted according to the filter strategy, as for text, and the response is a MIME message, `message/rfc822`, whatever the input. Redaction is asynchronous by default, as for PDF. See [Email messages](#email-messages).

Any of these document types can instead be returned as its redacted text, as JSON, by sending `Accept: application/json`. See [Text output](#text-output).

Philter does not redact other Office formats (`.doc`, `.xls`, PowerPoint, templates, and macro-enabled files), OpenDocument files, or images.

## Word and Excel Documents

Office documents keep copies of text outside the visible body, so Philter redacts these as well:

*   **Word:** body paragraphs and tables, headers and footers, footnotes, endnotes, comments, text in shapes, text boxes, and SmartArt, chart text and cached chart values, hyperlink targets, field instructions, tracked changes, hidden text, and embedded Word and Excel documents.
*   **Excel:** text and number cells, the shared strings redacted cells leave behind, print headers and footers, comments, text in shapes and text boxes, chart text and cached chart values, cached formula results, pivot caches, and embedded Word and Excel documents.

A replacement is written in place of the redacted text and takes its formatting. Parts of the document that redaction does not change are returned unchanged.

A policy's [column rules](#column-rules) can replace, keep, or narrow the scan of each column of an Excel worksheet.

### Word and Excel settings in the policy

The policy's `config.word` and `config.excel` decide how the parts beyond the body are handled, so two policies can handle the same document differently. A queued document is redacted with the settings of the policy version in force when it was accepted. The defaults are:

```json
{
   "config": {
      "word": {
         "headersFooters": "redact",
         "comments": "remove",
         "trackedChanges": "accept",
         "hiddenText": "remove",
         "charts": "redact",
         "uninspectableObjects": "remove",
         "removeDocumentProperties": true,
         "highlight": false
      },
      "excel": {
         "printHeadersFooters": "redact",
         "charts": "redact",
         "formulaCaches": "redact",
         "pivotCaches": "redact",
         "uninspectableObjects": "remove",
         "removeDocumentProperties": true
      }
   }
}
```

**`config.word`**

| Setting | Default | Effect |
|---|---|---|
| `headersFooters` | `redact` | `redact` redacts headers and footers. `keep` leaves them **unscanned**. |
| `comments` | `remove` | `remove` deletes every comment, with its author and its place in the text. `redact` keeps comments and redacts their text. |
| `trackedChanges` | `accept` | `accept` accepts every insertion and deletion and removes the revision history, so deleted text is gone and inserted text is redacted as body text. `redact` keeps the revisions and redacts their text, deleted text included. |
| `hiddenText` | `remove` | `remove` deletes text formatted hidden. `redact` keeps it and redacts it like visible text. |
| `charts` | `redact` | `redact` redacts chart titles and labels, cached chart values, and each chart's embedded workbook. `keep` leaves charts **unscanned**. |
| `uninspectableObjects` | `remove` | `remove` deletes embedded objects that cannot be inspected: anything other than an embedded Word or Excel document, and one that cannot be read. `keep` leaves them **unredacted**. |
| `removeDocumentProperties` | `true` | `true` clears the title, subject, keywords, category, and comments document properties, and every custom property. `false` keeps them, **unredacted**. |
| `highlight` | `false` | `true` highlights each replacement in yellow. |

**`config.excel`**

| Setting | Default | Effect |
|---|---|---|
| `printHeadersFooters` | `redact` | `redact` redacts print headers and footers. `keep` leaves them **unscanned**. |
| `charts` | `redact` | As for Word. |
| `formulaCaches` | `redact` | `redact` scans formula cells' cached results, and when any cell is redacted, clears the cached results and sets the workbook to recalculate when it is opened. `keep` leaves formula cells as they are, so a cached copy of a redacted value can remain. |
| `pivotCaches` | `redact` | `redact` redacts pivot caches and sets a redacted cache to refresh when it is opened. `keep` leaves them **unscanned**. |
| `uninspectableObjects` | `remove` | As for Word. |
| `removeDocumentProperties` | `true` | As for Word. |

Under the defaults, comments, tracked deletions, hidden text, and uninspectable objects are removed rather than redacted, and the document properties above are cleared rather than redacted. Excel cell text and comments are always redacted. A Word or Excel document embedded in another follows the same settings. A setting with an unknown key or value is refused with `400 Bad Request` when the policy is created or updated.

Who wrote and edited a document is cleared under every setting, `removeDocumentProperties: false` included, in embedded Word and Excel documents too, and is not run through detection. Word comment and tracked-change authors and Excel comment authors become `Redacted`, Word comment initials and `word/people.xml` are removed, Excel threaded-comment people lose their identifiers, and the creator, last modified by, company, and manager document properties are emptied.

Limitations:

*   Document properties other than those `removeDocumentProperties` clears and the authorship properties above are kept and are not redacted, such as the template name, the hyperlink base, the sheet names and headings listed in `docProps/app.xml`, and the created and modified dates.
*   A value that spans formatting runs in Word is written in the formatting of the run that holds its first character.
*   A redacted Excel cell is written as text, and a redacted formula cell loses its formula.
*   Excel cells are scanned by their stored value, not as Excel displays them. Excel stores most dates as serial numbers, so a date displayed as `3/14/1985` is scanned as `31120` and is not found by the date filter.
*   `hiddenText: remove` removes text formatted hidden directly. Text hidden by a character or paragraph style is kept and redacted like visible text.
*   Only the Transitional Office Open XML format, which Word and Excel save by default, is supported. Password-protected documents and documents saved as Strict Open XML are refused.

A body declared as Word or Excel must be a document of that type: an Excel workbook sent as Word, or any other ZIP file, is refused with `415 Unsupported Media Type`. A document that decompresses to more than [`OFFICE_MAX_UNCOMPRESSED_BYTES`](../settings.md#redaction-engine), has more than `OFFICE_MAX_ENTRIES` entries, or has an entry larger than 100 KB that expands to more than 100 times its compressed size is refused with `413 Payload Too Large`.

In the [redaction ledger](ledgers.md), the start position of a redaction in a Word or Excel document is its offset within the paragraph, cell, or other piece of text it was found in, not within the whole document. Content a setting removes, such as a removed comment, an accepted deletion, removed hidden text, or a removed embedded object, is removed before detection, so values in it are not detections and are not recorded. A part a setting leaves unscanned is not recorded either. The policy version recorded with each entry shows which settings applied.

## RTF Documents

Philter redacts RTF documents sent as `application/rtf` or `text/rtf` and returns them as `application/rtf`. Request the result with `Accept: application/rtf` or `Accept: */*`; any other `Accept` is refused with `406 Not Acceptable`.

Text is read from the body and tables, footnotes and endnotes, headers and footers, comments, field instructions (such as a `HYPERLINK` target), and shape text, each paragraph or table cell on its own. A value is found when it is split across formatting runs or written with RTF escapes (`\'hh` or `\uN`). Parts of the document that redaction does not change are returned unchanged.

The policy's `config.word` settings apply where RTF has the part, so two policies can handle the same document differently. A queued document is redacted with the settings of the policy version in force when it was accepted.

| Setting | Default | In RTF |
|---|---|---|
| `headersFooters` | `redact` | `\header` and `\footer` groups. `keep` leaves them unscanned. |
| `comments` | `remove` | Comments (`\annotation` groups). `remove` deletes them; `redact` keeps them and redacts their text. |
| `trackedChanges` | `accept` | Tracked insertions and deletions. `accept` removes deleted text and the revision marks; `redact` keeps them and redacts their text, deleted text included. |
| `hiddenText` | `remove` | Text formatted hidden (`\v`). `remove` deletes it; `redact` keeps it and redacts it like visible text. |
| `uninspectableObjects` | `remove` | Embedded objects (`\object` groups). `remove` deletes them; `keep` leaves them. |
| `removeDocumentProperties` | `true` | The title, subject, keywords, comments, and category document properties, and custom properties. |

`charts` and `highlight` have no RTF counterpart and are ignored. Who wrote and edited a document is cleared whatever the policy: the author, operator, company, and manager document properties are emptied, and a kept comment's author and each author of a kept tracked change become `Redacted`.

Limitations:

*   `hiddenText: remove` removes text formatted hidden directly. Text hidden by a character or paragraph style is kept and redacted like visible text.
*   Accepting tracked changes does not remove a deleted table row; its text is removed.
*   An embedded object is removed or kept whole; a document embedded in it is not redacted.
*   A replacement is written in the formatting of the first character it replaces. In a multi-byte code page, a run of `\'hh` escapes that holds a redacted value is removed whole, with any other characters in the run.

A body declared as RTF must start with `{\rtf`, and an RTF document must be sent as RTF: one sent as `text/plain`, PDF, or any other type is refused with `415 Unsupported Media Type`, since as text its escaped values would not be found. A document larger than [`RTF_MAX_BYTES`](../settings.md#redaction-engine), or with groups nested more than `RTF_MAX_NESTING_DEPTH` deep, is refused with `413 Payload Too Large`. A document that cannot be read, such as one whose groups are not closed or that has a malformed escape, is refused with `400 Bad Request`. All of these are checked when the document is submitted, queued or not.

In the [redaction ledger](ledgers.md), the start position of a redaction in an RTF document is its offset within the paragraph, table cell, or other piece of text it was found in, not within the whole document.

## Column Rules

A policy's top-level `tabular` section sets rules per column, for Excel workbooks and for [CSV documents](#csv-documents) sent as `text/csv`. A rule can replace every value in a column, leave a column unchanged, or scan a column with only some of the policy's filters. Two policies can therefore redact the same workbook differently, and a queued document is redacted with the column rules of the policy version in force when it was accepted.

```json
{
   "identifiers": { "emailAddress": {}, "ssn": {} },
   "tabular": {
      "sheets": [
         {
            "worksheet": "Patients",
            "columns": [
               { "header": "SSN", "action": "redact", "strategies": [ { "strategy": "MASK" } ] },
               { "header": "Account ID", "action": "ignore" },
               { "header": "Notes", "action": "filter", "filters": [ "emailAddress" ] }
            ]
         }
      ]
   }
}
```

With this policy, a `Patients` worksheet like this:

| Name | SSN | Account ID | Notes |
|---|---|---|---|
| Jane | 123-45-6789 | 4417 | Email jane.doe@example.com, SSN 123-45-6789 |
| John | 123-45 | 4418 | none |

is redacted to:

| Name | SSN | Account ID | Notes |
|---|---|---|---|
| Jane | `***********` | 4417 | Email `{{{REDACTED-email-address}}}`, SSN 123-45-6789 |
| John | `******` | 4418 | none |

The partial value `123-45` is replaced because the whole column is. The SSN in `Notes` is kept because that column is scanned only with `emailAddress`. `Name` has no rule, so it is scanned with every filter in `identifiers`.

Each entry in `sheets` applies to the worksheet named by `worksheet`, compared case-insensitively. An entry without `worksheet` applies to every worksheet that has no entry of its own, and to a CSV document. A worksheet with no entry that applies is redacted without column rules. The entry's `headerRows` (default `1`) are never redacted. Columns without a rule follow `unlistedColumns`: `identifiers` (the default) scans them with every filter in `identifiers`, `ignore` leaves them unchanged, and `redact` replaces every value with `unlistedStrategies` (one `REDACT` by default). See [`tabular`](../policies/policy_schema.md#tabular) for every field.

A rule picks its column by `header`, the text of its cell in the last header row, trimmed, or by `index`, counting from 1. Its `action` is one of:

| `action` | Effect |
|---|---|
| `redact` | Every data value is replaced with `strategies`, **with no detection**, whatever it holds. |
| `ignore` | The data values are left **unscanned** and unchanged. |
| `filter` | Each data value is scanned with only the filters in `filters`, named by their key in `identifiers`. |

Detection in `filter` and unlisted columns is probabilistic, as it is elsewhere. A `redact` column does not depend on detection, but whether a column holds what its header says depends on the document. Validate the output against your own data.

A `header` rule that matches no column does nothing, and the column follows `unlistedColumns`, which can leave sensitive values in the output: with `unlistedColumns: ignore`, a `redact` rule for `SSN` on a document whose header reads `Social Security` leaves that column unchanged, and the [leftover check](../policies/filter_policies.md#leftover-check) does not report it. The response reports it: `X-Philter-Warnings` has the number of rules that matched no column, and `X-Philter-Review` includes `warnings`, so the document can be sent to a reviewer. For a queued document both are on its status and download responses. With [text output](#text-output), the JSON also has the count as `warningCount`. The warning is also written to Philter's log. A warning holds only values from the policy, never document content. A policy whose rules are invalid, such as an unknown action or a `redact` rule without `strategies`, is refused with `400 Bad Request` when it is created or updated.

In an Excel workbook, column rules apply to cells. Other content, such as comments, print headers and footers, shapes, charts and their cached values, and pivot caches, is scanned with every filter in `identifiers`. Charts and pivot caches keep copies of the values in the columns they are built from, so a value in a `redact` column that no filter detects, such as a partial SSN, is replaced in its cell but can remain in a chart label or a pivot cache built from that column.

## CSV Documents

Philter redacts CSV documents sent as `text/csv` and returns them as `text/csv`. Request the result with `Accept: text/csv` or `Accept: */*`; any other `Accept` is refused with `406 Not Acceptable`.

Each field is redacted on its own, so a match never joins values from neighboring fields, as it can when a CSV is redacted as plain text. Every row and column is kept, fields with nothing redacted are written back unchanged, including their quoting, and the line endings are kept. A redacted value is quoted when its field was quoted or when it holds the delimiter, the quote, or a line break.

The policy's `config.csv` sets how the document is read and written. The `charset` parameter of the `Content-Type` header is not used.

| Setting | Default | Effect |
|---|---|---|
| `delimiter` | `,` | The field delimiter: one character, not a line break. |
| `quote` | `"` | The quote character: one character, not a line break, different from the delimiter. |
| `encoding` | `UTF-8` | The character encoding, by its IANA name, such as `ISO-8859-1`. The response is written in it. |

The policy's [column rules](#column-rules) apply as to a single worksheet: the `tabular` entry without a `worksheet` applies, and an entry that names a worksheet does not. Without column rules, every field is scanned with every filter in `identifiers`, and the first row is scanned like any other.

**Column rules apply only to CSV sent as `text/csv`.** A CSV document sent as `text/plain` is redacted as text, as before: the policy's `tabular` does not apply, and a match can cross a delimiter.

**Output is not escaped for spreadsheets.** A field that starts with `=`, `+`, `-`, or `@` is kept as it is, so a spreadsheet that opens the output may treat it as a formula. A replacement can also start a field with one of these characters, such as a `STATIC_REPLACE` value or an empty replacement. Philter has no option to escape them.

Limitations:

*   The delimiter, quote, and encoding are not detected from the document; they come from the policy.
*   Malformed quoting is read leniently: text after a closing quote is part of the value, and a quote that is never closed runs to the end of the document.
*   A replacement character the encoding cannot represent, such as a non-Latin character from `RANDOM_REPLACE` in an `ISO-8859-1` document, is written as `?`.

A body declared as `text/csv` that is recognized as another format, such as a PDF, an Office document, or an RTF document, is refused with `415 Unsupported Media Type`. A document with more rows, fields in a row, or characters in a field than [`CSV_MAX_ROWS`, `CSV_MAX_FIELDS_PER_ROW`, or `CSV_MAX_FIELD_CHARACTERS`](../settings.md#redaction-engine) allow is refused with `413 Payload Too Large`, and one that is not valid in the policy's `encoding` with `400 Bad Request`. These are checked as the document is redacted, so a queued document is accepted and then fails, and its status and webhook carry the same message.

In the [redaction ledger](ledgers.md), the start position of a redaction in a CSV document is its offset within its field's value, without quoting.

## Email Messages

Philter redacts MIME messages (`.eml`) and Outlook messages (`.msg`). Both are returned as `.eml` (`message/rfc822`): an Outlook message cannot be written back in its own format, so it is converted. Request it with `Accept: message/rfc822` or `Accept: */*`; any other `Accept` is refused with `406 Not Acceptable`.

The policy's identifiers redact:

*   the `Subject`, `From`, `To`, and `Cc` headers, and
*   every text body part. An HTML body is redacted as markup, so values in attributes such as `mailto:` links are covered, and by its visible text.

A message nested in another, such as a forwarded message, is redacted the same way. From an Outlook message, the subject, sender, recipients, sent date, bodies, and attachments are carried over; its stored transport headers are not.

### Email settings in the policy

The policy's `config.email` decides what happens to other headers, attachments, and inline images, so two policies can handle the same message differently. A queued message is redacted with the settings of the policy version in force when it was accepted. The defaults are:

```json
{
   "config": {
      "email": {
         "headers": {
            "removeTechnical": true,
            "removeIdentity": true,
            "removeDate": false,
            "removeSubject": false
         },
         "attachments": "remove",
         "inlineImages": "remove"
      }
   }
}
```

| Setting | Default | Effect |
|---|---|---|
| `headers.removeTechnical` | `true` | Removes `Received`, `Return-Path`, `Message-ID`, `User-Agent`, `X-Mailer`, `X-MimeOLE`, `DKIM-Signature`, `Authentication-Results`, `Received-SPF`, `Autocrypt`, and every header beginning `X-` or `ARC-`. |
| `headers.removeIdentity` | `true` | Removes `Bcc`, `Reply-To`, `Sender`, and every header beginning `Resent-`. |
| `headers.removeDate` | `false` | Removes the `Date` header. |
| `headers.removeSubject` | `false` | Removes the `Subject` header instead of redacting it. |
| `attachments` | `remove` | `remove` deletes attachments, including their filenames. `keep` leaves them as they are, **not inspected or redacted**. `redact` redacts each PDF, Word (`.docx`), Excel (`.xlsx`), RTF, CSV, and plain-text attachment with the same policy, keeping its filename and media type, and removes any other attachment and any that cannot be redacted. See [Redacted attachments](#redacted-attachments). |
| `inlineImages` | `remove` | `remove` deletes images embedded in the body. `keep` leaves them as they are, not inspected. |

Other headers are kept as they are. Under the default `remove`, attachments and inline images are deleted, so a policy without `config.email` returns neither. Under `keep`, an attachment or inline image can contain sensitive information that is returned unchanged; use `redact` to keep the supported attachment types with their content redacted. Under `attachments: remove`, a forwarded message attached to the message is removed too; under `keep` and `redact`, it is redacted as a nested message.

#### Redacted attachments

Under `attachments: redact`, an attachment is recognized and redacted as follows:

| Type | Recognized by | Redacted |
|---|---|---|
| PDF | `application/pdf` or a `.pdf` filename | As a PDF is, with the policy's `config.pdf`, so a page with a redaction is flattened to an image. |
| Word | The Word media type or a `.docx` filename | As a [Word document](#word-and-excel-documents) is, with `config.word`. |
| Excel | The Excel media type or a `.xlsx` filename | As an [Excel workbook](#word-and-excel-documents) is. |
| RTF | `application/rtf`, `text/rtf`, or a `.rtf` filename | As an [RTF document](#rtf-documents) is, with `config.word`. |
| CSV | `text/csv` or a `.csv` filename | Field by field, with the policy's `config.csv` and column rules. |
| Plain text | `text/plain` | As text. |

An `application/octet-stream` attachment whose filename has no extension, or that has no filename, is recognized by its content as PDF, Word, Excel, or RTF. A plain-text attachment is recognized only by its `text/plain` media type, not by a `.txt` filename. A `text/plain` part is an attachment when it has a filename or an attachment disposition; otherwise it is a body part and is redacted as body text.

A CSV attachment is read and written in the `charset` its part declares, otherwise in `config.csv`'s `encoding`. A plain-text attachment is read and written in its declared `charset`, otherwise UTF-8. An attachment that cannot be read in its charset, a malformed RTF document, or a CSV document over a limit is removed and counted in `removed-attachments`, never returned unredacted.

Limitations:

*   A signed message (S/MIME or PGP) is redacted and its signature is removed, since redacting the message invalidates it.
*   An encrypted message cannot be read, so it is refused with `400 Bad Request` and a message saying so, and nothing is returned. An S/MIME or PGP/MIME encrypted message is refused when it is submitted, queued or not. A message whose body is PGP-encrypted text is found only when it is redacted, so if it was queued, its job fails with that message.
*   The `X-Philter-Email-Report` response header counts the attachments and inline images kept uninspected, the attachments removed (every attachment under `remove`, and those `redact` could not redact), the inline images removed, and the dropped signatures, as `uninspected-attachments=N, uninspected-inline-images=N, removed-attachments=N, removed-inline-images=N, dropped-signatures=N`. It names no files. With the policy's [leftover check](../policies/filter_policies.md#leftover-check), it also counts `unchecked-attachments`, redacted attachments whose output could not be read or whose own check failed.

A body declared as `application/vnd.ms-outlook` must be an Outlook message: a legacy Word or Excel file, which shares its container format, is refused with `415 Unsupported Media Type`. A body declared as `message/rfc822` must parse as a MIME message with a block of message headers, and is refused with `415` otherwise. A message larger than [`EMAIL_MAX_BYTES`](../settings.md#redaction-engine), with an attachment larger than `EMAIL_MAX_ATTACHMENT_BYTES`, with more than `EMAIL_MAX_ATTACHMENTS` attachments, or with messages nested more than `EMAIL_MAX_NESTING_DEPTH` deep is refused with `413 Payload Too Large` before redaction starts.

In the [redaction ledger](ledgers.md), the start position of a redaction in an email message is its offset within the header or body part it was found in. Redactions in attachments under `redact` are recorded as well. Removed headers, attachments, and inline images are not detections and are not recorded.

## Text Output

A PDF, Word, Excel, RTF, CSV, or email request to `POST /api/filter` with `Accept: application/json` returns the document's redacted text in place of the redacted document, for example to prepare documents as plain text for AI training or a search index. The text comes from the same detection the document's redaction uses, so each value has the replacement the document would have. The policy, context, page policies, ledger, review sampling, leftover check, and limits apply as for the document. With any other `Accept`, the response is the redacted document, as before. See [Text output](../api_and_sdks/api/filtering_api.md#text-output) for the request, the response, and an example.

The response holds `segments`, the text in document order, each with a `label`, a `status` (`text`, `noText`, or `notScanned`), and `text`, and holds no spans. `metadata=true` adds a last segment labeled `metadata` with the document's properties, redacted with the policy; with the default `removeDocumentProperties: true` in `config.word` or `config.excel`, which also applies to RTF, the document drops them, so it is `notScanned`. Detection is probabilistic, as it is for the document; validate the text against your own data.

The segments of each type:

| Type | Segments |
|---|---|
| PDF | `page 1`, `page 2`, and so on: each page's lines, joined with line breaks. A page with no extractable text, such as a scanned page, is `noText`; Philter does not perform OCR. A page whose [page policy](#different-policies-for-different-pages-of-a-pdf) has no filters is `notScanned`. Text under a bounding box is left out. The `metadata` segment holds the document information entries, such as `Title` and `Author`. |
| Word | `body`, with tables and text boxes, always present; `headers`, `footers`, `footnotes`, `endnotes`; `comments` when `comments` is `redact`; and `tracked changes` when `trackedChanges` is `redact`. One paragraph per line. A part `config.word` leaves unscanned is `notScanned`. |
| Excel | One segment per worksheet, `sheet: ` and its name (`sheet: People`). Each data row is a set of `header: value` lines, with a blank line between rows; the header is the column's cell in the last header row, or its letter. An `ignore` column under [column rules](#column-rules) is left out. Comments, charts, and other content beyond cells are not included. |
| RTF | `body`, always present; `headers and footers`; `footnotes`; `comments` when `comments` is `redact`; and `tracked changes` when `trackedChanges` is `redact`. |
| CSV | One segment, `rows`. Each data row is a set of `header: value` lines, with a blank line between rows. |
| Email | `headers`, the headers that are kept and redacted, one `Name: value` line each; `body`, the text bodies; `attached message N / headers` and `attached message N / body` for an attached message; and `attachment: <name> / <segment>` for each attachment `attachments: redact` redacts, such as `attachment: report.pdf / page 1`. Attachments that are kept or removed are not included. A message has no `metadata` segment of its own; its attachments do. |

The JSON holds no spans, since a span carries the original value. Use [`/api/explain`](../api_and_sdks/api/filtering_api.md#explain) for spans.

## Different Policies for Different Pages of a PDF

A PDF that bundles different documents, such as a cover letter followed by medical records, can be redacted with a different policy for each set of pages in one request. Add a `page_policy` parameter, `<pages>:<policy>`, for each page set:

```bash
curl -k -X POST "https://localhost:8080/api/filter?p=my-policy&page_policy=2-5,8:records&page_policy=12-:exhibits&async=false" \
  --data-binary @bundle.pdf \
  -H "Content-Type: application/pdf" \
  -H "Accept: application/pdf" \
  -H "Authorization: Bearer $API_KEY" \
  -o redacted.pdf
```

Pages are numbered from 1. A page set is single pages (`3`), ranges (`2-5`), and open-ended ranges (`12-`, page 12 to the end), separated by commas. A request can name up to 50 page sets.

*   **Unassigned pages** are redacted with the policy named by `p`, so every page is redacted under some policy.
*   **Filters and bounding boxes.** Each page's text is redacted with the filters and strategies of its page set's policy. A policy's bounding boxes are drawn only on the pages it is assigned to; those of the `p` policy only on unassigned pages.
*   **Context.** One [context](contexts.md) spans the document, so where two policies both use the `CONTEXT` replacement scope, a value gets the same replacement on pages under either policy.
*   **Rendering.** The `config.pdf` settings of the `p` policy, such as `dpi` and `redactionColor`, render the whole document. A strategy's own `color` still applies.
*   **Evidence.** The `X-Philter-Page-Policies` response header names the policy and version that redacted each page set, and each [ledger](ledgers.md) entry is stamped with the policy of the page it was found on. A queued PDF is redacted with the version of each policy in force when it was accepted.
*   **Validation.** A malformed page set, page sets that overlap, a page set beyond the document's last page, or `page_policy` on a document that is not a PDF is refused with `400 Bad Request`, and a policy that does not exist with `404 Not Found`, before anything is redacted.

## The Comprehensive Redaction Workflow

When you submit a document to Philter for redaction:

1.  **Submission**: The document is sent to `POST /api/filter`. Its `Content-Type` selects the processing engine. Philter checks the leading bytes against the declared type and rejects a body that contradicts it (for example, a PDF sent as `text/plain`) with `415 Unsupported Media Type`; it does not use the bytes to choose a different format.
2.  **Policy-driven identification**: The engine applies the selected [redaction policy](policies.md), which defines what counts as sensitive and how each type is handled.
3.  **Redacted output**: A redacted copy is produced. Text is returned in the response; PDF, Word, Excel, RTF, and email documents are queued and retrieved from the [Documents API](../api_and_sdks/api/documents_api.md) when processing finishes.
4.  **Ledgering**: If the [redaction ledger](ledgers.md) is enabled for the context, each redaction is recorded as a hash-chained entry stamped with the policy version that governed it.

Queued document jobs retain encrypted input while pending or processing and remove it when the job reaches a terminal state. Results and job records have a separate [retention period](../settings.md#asynchronous-documents-and-webhooks); captured execution configurations are retained separately.

Synchronous text redaction does not retain the complete submitted document as a queued job. Depending on the context and configuration, it can persist token-to-replacement mappings, encrypted original and replacement values in the ledger, and audit or usage records. See [Database](../database.md) for what is stored and encrypted.

## How to Redact a Document

Documents are redacted with the [Filtering API](../api_and_sdks/api/filtering_api.md). Name the policy with `p` and, optionally, a context with `c`.

To test a policy on plain text, send it synchronously and read the redacted text from the response:

```bash
curl -k -X POST "https://localhost:8080/api/filter?p=my-policy" \
  --data-binary @sample.txt \
  -H "Content-Type: text/plain" \
  -H "Authorization: Bearer $API_KEY"
```

To redact a PDF and receive the result inline, add `async=false`:

```bash
curl -k -X POST "https://localhost:8080/api/filter?p=my-policy&async=false" \
  --data-binary @sample.pdf \
  -H "Content-Type: application/pdf" \
  -H "Accept: application/pdf" \
  -H "Authorization: Bearer $API_KEY" \
  -o redacted.pdf
```

A Word document or Excel workbook is sent the same way with its own `Content-Type`, and is returned in the same format:

```bash
curl -k -X POST "https://localhost:8080/api/filter?p=my-policy&async=false" \
  --data-binary @sample.docx \
  -H "Content-Type: application/vnd.openxmlformats-officedocument.wordprocessingml.document" \
  -H "Authorization: Bearer $API_KEY" \
  -o redacted.docx
```

An Outlook message is sent as `application/vnd.ms-outlook` and returned as `message/rfc822`:

```bash
curl -k -X POST "https://localhost:8080/api/filter?p=my-policy&async=false" \
  --data-binary @sample.msg \
  -H "Content-Type: application/vnd.ms-outlook" \
  -H "Accept: message/rfc822" \
  -H "Authorization: Bearer $API_KEY" \
  -o redacted.eml
```

Without `async=false`, a PDF, Word, Excel, RTF, or email document is queued and processed asynchronously; poll and download it with the [Documents API](../api_and_sdks/api/documents_api.md), or receive a [webhook](../api_and_sdks/api/webhooks.md) when it completes.

## Immutable Cryptographic Ledgers

Philter can maintain a [cryptographic ledger](ledgers.md) of the redactions made in a context that has the ledger enabled. Each redaction is recorded as an entry in a tamper-evident hash chain, stamped with the name, version, and content hash of the policy that governed it, so the chain can be verified later and shown not to have been altered.

## Related Documentation

*   [Understanding Redaction Policies](policies.md) - Learn how to define what gets redacted.
*   [Managing Contexts](contexts.md) - Organize your redaction workflows effectively.
*   [Utilizing Cryptographic Ledgers](ledgers.md) - Ensure the integrity of your redaction process.
*   [Policy Schema Reference](../policies/policy_schema.md) - A deep dive into the JSON structure of redaction policies.
