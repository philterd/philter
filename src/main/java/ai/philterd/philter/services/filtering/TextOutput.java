/*
 *     Copyright 2026 Philterd, LLC @ https://www.philterd.ai
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *          http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ai.philterd.philter.services.filtering;

import ai.philterd.phileas.model.filtering.BinaryDocumentFilterResult;
import ai.philterd.phileas.services.filters.filtering.FilterOptions;
import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;

/**
 * A document's redacted text in place of the redacted document: the JSON a request with {@code Accept:
 * application/json} gets, synchronously or as a queued document's download. It holds Phileas's segments, the leftover
 * check's result when it ran, and the number of warnings about the policy when there are any. It never holds spans,
 * which carry the original values.
 */
public final class TextOutput {

    /** The media type of text output, and the output type a queued document requested as text records. */
    public static final String MEDIA_TYPE = "application/json";

    private TextOutput() {
    }

    /** Whether a queued document's recorded output type is text output. */
    public static boolean isRequested(final String outputMimeType) {
        return MEDIA_TYPE.equals(outputMimeType);
    }

    /** The options for text output, with the document's metadata segment when {@code metadata} is true. */
    public static FilterOptions options(final FilterOptions options, final boolean metadata) {
        return options.withOutput(FilterOptions.Output.TEXT).withTextMetadata(metadata);
    }

    /** The JSON of a text output result, as UTF-8. */
    public static byte[] json(final Gson gson, final BinaryDocumentFilterResult result) {
        if (result.getText() == null) {
            throw new IllegalStateException("The redaction returned no text.");
        }
        final JsonObject json = new JsonObject();
        json.add("segments", gson.toJsonTree(result.getText().getSegments()));
        if (ResultHeaders.leftovers(result) != null) {
            json.add("leftoverCheck", gson.toJsonTree(result.getLeftoverCheck()));
        }
        if (!result.getWarnings().isEmpty()) {
            json.addProperty("warningCount", result.getWarnings().size());
        }
        return gson.toJson(json).getBytes(StandardCharsets.UTF_8);
    }

}
