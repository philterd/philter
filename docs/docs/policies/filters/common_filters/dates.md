# Dates

## Filter

This filter identifies dates such as `May 22, 2014` in text. The supported date formats are:

| Format        | Example                   |
| ------------- | ------------------------- |
| yyyy-MM-d     | 2020-05-10                |
| MM-dd-yyyy    | 05-10-2020                |
| M-d-y         | 5-10-2020                 |
| MMM dd        | May 5 or May 05           |
| MMMM dd, yyyy | May 5, 2020 or May 5 2020 |

### Required Parameters

This filter has no required parameters.

### Optional Parameters

| Parameter              | Description                                                    | Default Value |
| ---------------------- | -------------------------------------------------------------- | ------------- |
| `dateFilterStrategies` | A list of filter strategies.                                   | None          |
| `enabled`              | When set to false, the filter will be disabled and not applied | `true`        |
| `ignored`              | A list of terms to be ignored by the filter.                   | None          |
| `onlyValidDates`       | When set to true, only valid dates will be filtered.           | `false`       |

### Filter Strategies

The filter may have zero or more filter strategies. When no filter strategy is given the default strategy of `REDACT` is used. When multiple filter strategies are given, they are evaluated in the order listed and only the first one whose condition is satisfied, or that has no condition, is applied. See [Filter Strategies](../../filter_strategies.md) for details.

| Strategy              | Description                                                   |
| --------------------- | ------------------------------------------------------------- |
| `REDACT`              | Replace the sensitive text with a placeholder.                |
| `RANDOM_REPLACE`      | Replace the sensitive text with a similar, random value.      |
| `STATIC_REPLACE`      | Replace the sensitive text with a given value.                |
| `CRYPTO_REPLACE`      | Replace the sensitive text with its encrypted value.          |
| `HASH_SHA256_REPLACE` | Replace the sensitive text with its SHA256 hash value.        |
| `MASK`                | Replace the sensitive text with a repeated mask character.    |
| `TRUNCATE`            | Keep some characters of the sensitive text and mask the rest. |
| `TRUNCATE_TO_YEAR`    | Replace the date with its year.                               |
| `SHIFT`               | Shift the date by a number of months, days, and/or years, or by a random amount with `shiftRandom`. |
| `RELATIVE`            | Replace the date by a words relative to the date.             |

`TRUNCATE_TO_YEAR`, `SHIFT`, and `RELATIVE` transform numeric dates (`03/27/1965`, `1965-03-27`, `25/12/1980`, `3/27/65`) and dates with a month name, a day, and a year in either order (`March 27, 1965`, `Mar. 5th 2020`, `27-Mar-1965`, `March 27th, 65`). A numeric date is read month first when that is a real date and day first otherwise, so `05/12/1980` is May 12 and `25/12/1980` is December 25. A two-digit year is the most recent year ending in those digits that is not after the current year, so in 2026 `65` is 1965 and `27` is 1927. `SHIFT` writes a month-name date in the original's form, so `March 27th, 1965` shifted by 10 days and 1 year becomes `April 6th, 1966`. A month and year with no day (`March 1965`, `3/65`) is transformed by `TRUNCATE_TO_YEAR` and `RELATIVE` and redacted by `SHIFT`. Any other date, such as a month name and one number (`March 27`) or an invalid date (`February 30, 2020`), falls back to `REDACT`.

### Filter Strategy Options

The following filter strategy options are available for the `RELATIVE` filter strategy.

|               | Description                                                                                        | Default Value |
| ------------- | -------------------------------------------------------------------------------------------------- | ------------- |
| `futureDates` | When `true`, future dates are replaced by relative words. When `false`, future dates are redacted. | `false`       |

The following filter strategy options are available for the `SHIFT` filter strategy.

| Option         | Description                                                                                                       | Default Value |
| -------------- | ----------------------------------------------------------------------------------------------------------------- | ------------- |
| `shiftDays`    | The number of days to shift the date. Can be a negative or positive integer. Defaults to `0` if not specified.    | `0`           |
| `shiftMonths`  | The number of months to shift the date. Can be a negative or positive integer. Defaults to `0` if not specified.  | `0`           |
| `shiftYears`   | The number of years to shift the date. Can be a negative or positive integer. Defaults to `0` if not specified.   | `0`           |
| `shiftRandom`  | When `true`, shift the date by a random number of days, months, and years instead of `shiftDays`, `shiftMonths`, and `shiftYears`. | `false`       |
| `shiftKey`     | Shift each date by an offset computed from an identifier of the document's subject, such as an SSN or medical record number, under a secret key. See [Shifting dates by an identifier](#shifting-dates-by-an-identifier). Cannot be combined with `shiftDays`, `shiftMonths`, `shiftYears`, or `shiftRandom`. | None |

With `shiftRandom` and the default `replacementScope` of `DOCUMENT`, one random shift is drawn for each document and every date in it is moved by the same number of days, so dates keep their order and the days between them within the document. Each document gets its own shift. With a `replacementScope` of `CONTEXT`, one random shift is drawn for the context and every date redacted in it is moved by the same number of days, so dates keep their order and the days between them across documents. Philter keeps a `CONTEXT`-scoped shift with the context: clearing the context's mappings keeps it, and deleting the context removes it. See [Random date shifts](../../../redaction/replacement_scope.md#random-date-shifts).

#### Shifting dates by an identifier

With `shiftKey`, every date is moved by an offset computed with HMAC-SHA256 from an identifier of the document's subject under a secret key. The same identifier and key give the same offset in every document, on every request, and on every Philter instance with the same key, so a patient's dates stay consistent across documents redacted at different times while different patients' dates move by different amounts.

| Option          | Description | Default Value |
|-----------------|-------------|---------------|
| `filter`        | The filter whose values identify the subject: `ssn`, `itin`, `canadaSin`, `medicalRecordNumber`, `healthPlanMemberId`, `mbi`, `driversLicense`, or `passportNumber`. It must be configured in the policy's `identifiers`. | None |
| `classification`| In place of `filter`, the `classification` of a custom identifier in the policy's `identifiers`. | None |
| `key`           | The secret key, or `env:NAME` to read it from an environment variable. | None (required) |
| `minDays`       | The fewest days a date is moved, at least 1. | None (required) |
| `maxDays`       | The most days a date is moved, at least `minDays`. | None (required) |
| `whenMissing`   | What to do with a date when no identifier is found with it. `REDACT` is the only value. | `REDACT` |
| `whenAmbiguous` | What to do with a date when two or more different identifiers are found with it: `REDACT`, or `FIRST` to use the first one found. | `REDACT` |

A policy that breaks these rules, or whose `key` names an environment variable that is not allowed or not set, is refused with `400 Bad Request` when it is saved. Detection is probabilistic: if the identifier is not found, or a second value is found, the dates are redacted under the default `whenMissing` and `whenAmbiguous` rather than shifted by the wrong offset. An identifier counts for the dates in its part of the document: the whole document, including an email's attachments, except that each row of a CSV document or an Excel worksheet is a part of its own. The offset depends only on the normalized identifier, the key, `minDays`, and `maxDays`, so a job outside Philter with the key can shift structured data to match; Phileas's date filter documentation gives the steps.

**The key.** Keep the key out of the policy: name it as `env:NAME` and list `NAME` in [`POLICY_ALLOWED_ENV_KEYS`](../../../settings.md#environment-variables-in-a-policy). Every Philter instance that redacts one data set needs the same key, or a subject's dates move by different amounts on different instances. With Docker Compose, set both in the `philter` service's `environment`, with the key itself in `.env`, which Docker Compose reads:

```yaml
services:
  philter:
    environment:
      POLICY_ALLOWED_ENV_KEYS: DATE_SHIFT_KEY
      DATE_SHIFT_KEY: ${DATE_SHIFT_KEY:?Set DATE_SHIFT_KEY in .env}
```

**The subject's identifier from the caller.** When the identifier is not in the text, as for a notes column whose rows carry a person ID in another column, send it with the request in the `X-Philter-Shift-Key` header of [`POST /api/filter`](../../../api_and_sdks/api/filtering_api.md#headers). It is used in place of any identifier found in the document, with surrounding whitespace removed and no other normalization.

An identifier found in the text is normalized before its offset is computed, but the header's value is not, so the same subject gets the same offset both ways only when the header carries the normalized form. Normalize it as Philter does: convert it with Unicode NFKC; then for an SSN, ITIN, or Canadian SIN keep only the digits `0` to `9`; for a medical record number, health plan member ID, MBI, driver's license number, or passport number upper-case it and remove spaces and hyphens; and for a custom identifier remove surrounding whitespace, and lowercase it when every custom identifier with the `classification` has `caseSensitive` set to `false`. For example, send `123456789`, not `123-45-6789`, when other documents for the same subject are shifted by an SSN found in their text. A value that never comes from the text, such as a database person ID, needs no normalization, as long as it is always sent the same way.

The header gives one value for the whole request, and it is used for every date in the document. A CSV document or an Excel worksheet otherwise takes each row's identifier from that row, but with the header every row is shifted by the same offset. Send one subject's text per request, such as one row's notes, when using the header.

`X-Philter-Shift-Key` is a header, not a query parameter, so it is not written to access logs, and Philter does not write it to the audit log, the application log, the ledger, or a context. A reverse proxy or load balancer in front of Philter may still log request headers, so check that it does not log this one. It is refused with `400 Bad Request` on a queued document, since the value would be stored with the document until it is redacted (send `async=false`), and for a policy with no `shiftKey`, since it would not be used.

**What the shift reveals.** Anyone who knows one of a subject's original dates, such as a date of birth, can work out that subject's offset and restore all of their dates, though not anyone else's. Anyone with the key and a subject's identifier can compute the offset, and the same key links a subject's records across every data set shifted with it. Use a different key for data sets that must not be linked, and when that matters more than keeping the intervals between dates, use `REDACT` or `TRUNCATE`.

The following policy redacts SSNs and shifts every date by 30 to 365 days, forward or back, by an offset computed from the SSN in the same document, with the key read from `DATE_SHIFT_KEY`:

```
{
   "identifiers": {
      "ssn": {
         "ssnFilterStrategies": [
            {
               "strategy": "REDACT"
            }
         ]
      },
      "date": {
         "dateFilterStrategies": [
            {
               "strategy": "SHIFT",
               "shiftKey": {
                  "filter": "ssn",
                  "key": "env:DATE_SHIFT_KEY",
                  "minDays": 30,
                  "maxDays": 365
               }
            }
         ]
      }
   }
}
```

To shift a row's dates by a person ID held in another column:

```
curl -k -X POST "https://localhost:8080/api/filter?p=keyed-dates" \
  -H "Authorization: Bearer <token>" \
  -H "Content-Type: text/plain" \
  -H "X-Philter-Shift-Key: P-1001" \
  --data "Seen on 03/15/2020, follow-up on 04/02/2020."
```

### Conditions

Each filter strategy may have one condition. See [Conditions](../../filter_strategies.md#filter-strategy-conditions) for details.

| Conditional  | Description                                                              | Operators                          |
| ------------ | ------------------------------------------------------------------------ | ---------------------------------- |
| `TOKEN`      | Compares the value of the sensitive text.                                | `==`, `!=`, `startswith`           |
| `TOKEN`      | Whether the date is a birth date or a death date. See below.             | `is`, `is not`                     |
| `CONTEXT`    | Compares the filtering context.                                          | `==` , `!=`                        |
| `CONFIDENCE` | Compares the confidence in the sensitive text against a threshold value. | `<` , `<=`, `>` , `>=`, `==`, `!=` |

#### Differentiating Between Dates and Birth Dates

In some cases it may be necessary to redact birth dates and other dates differently. The condition `token is "birthdate"` is satisfied when the words near the identified date (within the filter's `windowSize`) suggest a birth date, such as `born`, `birth`, `birthday`, or `dob`. `token is "deathdate"` does the same for a death date, with words such as `died`, `death`, or `passed away`, and `token is "birthdate or deathdate"` is satisfied by either. `is not` is satisfied when the date is not one of these. The value must be in double quotes.

The nearby text is checked for these letters anywhere, ignoring case, so a word that contains one of them, such as `stubborn`, also counts. Validate the results against your own documents.

The following policy shifts birth dates and redacts every other date:

```
{
   "identifiers": {
      "date": {
         "dateFilterStrategies": [
            {
               "condition": "token is \"birthdate\"",
               "strategy": "SHIFT",
               "shiftYears": 1
            },
            {
               "strategy": "REDACT"
            }
         ]
      }
   }
}
```

## Example Policy to Redact Dates

The following policy redacts dates.

```
{
   "identifiers": {
      "date": {
         "onlyValidDates": false,
         "dateFilterStrategies": [
            {
               "strategy": "REDACT",
               "redactionFormat": "{{{REDACTED-%t}}}"
            }
         ]
      }
   }
}
```

## Example Policy to Shift Dates

The following policy to shift dates forward by 2 days and 4 months.

```
{
   "identifiers": {
      "date": {
         "onlyValidDates": false,
         "dateFilterStrategies": [
            {
               "strategy": "SHIFT",
               "shiftDays": 2,
               "shiftMonths": 4,
               "shiftYears": 0
            }
         ]
      }
   }
}
```
