# Disambiguation

When Philter processes text, multiple filters might identify overlapping or conflicting spans of text as sensitive information. Disambiguation is the process of resolving these overlaps to ensure only the most accurate and relevant redactions are applied.

Philterd uses several strategies to disambiguate overlapping spans.

## Disambiguation at the Document or Context Level

During redaction, disambiguation can be performed at the document or context level. When done on the document level, Philter will use other information from only the document being redacted to disambiguate overlapping types of PII and PHI. When done at the context level, Philter will use information from all documents in the same redaction context to disambiguate overlapping types of PII and PHI.

### Entity Type Disambiguation

> **Known limitation:** entity type disambiguation does not yet improve results reliably, and the `context` scope has no effect on the type chosen. See [Span Disambiguation](../other_features/span_disambiguation.md).

Entity type disambiguation is a specific form of disambiguation that uses contextual information to determine the correct entity type when multiple types are possible. This feature can be enabled or disabled at the [context level](contexts.md).

When enabled for a context, Philter will utilize the context's accumulated knowledge to improve the accuracy of entity type identification across all documents processed within that context.

The option between disambiguation at the document level and the context level is called **disambiguation scope** and is configured on the [context](contexts.md), not in the policy, with its `disambiguationScope` setting: `document` (the default) or `context`. See the [Contexts API](../api_and_sdks/api/contexts_api.md#create-a-context). See [Span Disambiguation](../other_features/span_disambiguation.md).

When disambiguation is performed on the context level, Philter is intended to improve over time. It learns from unambiguous spans (text that only one filter claimed) by recording the surrounding words as an example of that type, then compares future competing spans against this accumulated knowledge. As more documents are processed under a context, the engine has more examples to draw on, which is intended to give more accurate types. A brand-new context has no examples yet, so its first decisions fall back to a deterministic default and improve as examples accumulate.

Disambiguation at the document level is generally more efficient and can be used in cases where you have a small number of documents to redact.

## Longest Span Wins

The primary rule for resolving overlapping spans is automatically selecting the longest span. If one identified span is entirely contained within another, Philter will choose to redact the longer span.

For example, in the phrase "Washington State University", a filter might identify "Washington" as a name, while another identifies "Washington State University" as an organization. 

Philterd will apply the redaction for "Washington State University" because it is the longer, more specific span.

## Contextual Disambiguation (Entity Type Disambiguation)

When two filters claim the **same** text (identical start and end positions) but assign different types, Philter uses contextual disambiguation to choose between them. It compares the words surrounding the span against the context it has learned for each candidate type and selects the most likely one. This is the vector-based feature described in detail in [Span Disambiguation](../other_features/span_disambiguation.md).

For example, if the word "Washington" in "I am visiting Washington next week." is claimed both as a person name and as a location, the surrounding words ("visiting", "next week") favor the location interpretation.

This applies only to spans covering identical text. Spans that merely overlap (one longer than the other) are resolved by the longest-span and confidence rules described above, not by contextual disambiguation.

## Confidence Thresholds

Every identified span is assigned a confidence score. There is no policy-wide threshold; you can act on confidence in two ways in your [redaction policy](../policies/policy_schema.md):

*   On PhEye filters (`pheyes`), `thresholds` sets a per-label confidence floor. Spans below it are discarded. (For instance, `"thresholds": { "PER": 0.5 }` discards `PER` spans with a confidence score less than 0.5.)
*   On any filter strategy, a `condition` such as `confidence > 0.9` applies that strategy only to spans that meet it. See [Conditions](../policies/policy_schema.md#conditions).
*   If multiple filters identify overlapping spans with different types, Philter uses the confidence scores (adjusted by context) to help decide which span to redact.

## Partial Overlaps

In cases where spans partially overlap but neither entirely contains the other, Philter typically favors the span with the higher confidence score. If confidence scores are equal, the first identified span is generally preferred, but the system aims to minimize data loss by ensuring sensitive information is covered.

## How it Works Together

1.  Identification: All filters in the chosen redaction policy are used to scan the text and identify potential sensitive spans.
2.  Scoring: Each span is assigned a confidence score.
3.  Contextual Adjustment: Philter adjusts these scores based on the text surrounding each span.
4.  Filtering: PhEye spans below a configured per-label threshold are removed.
5.  Resolution: The span with the longest length and confidence-based resolution rules are applied to the remaining spans to produce the final set of redacted spans.
