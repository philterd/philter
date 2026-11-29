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
package ai.philterd.philter.api.routing;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.condition.RequestCondition;

import java.util.Enumeration;

/** Matches a request whose Accept header names the media type, with a quality above 0. See {@link ExplicitAccept}. */
final class ExplicitAcceptCondition implements RequestCondition<ExplicitAcceptCondition> {

    private final MediaType mediaType;

    ExplicitAcceptCondition(final MediaType mediaType) {
        this.mediaType = mediaType;
    }

    @Override
    public ExplicitAcceptCondition combine(final ExplicitAcceptCondition other) {
        return other;
    }

    @Override
    public ExplicitAcceptCondition getMatchingCondition(final HttpServletRequest request) {
        final Enumeration<String> headers = request.getHeaders(HttpHeaders.ACCEPT);
        while (headers != null && headers.hasMoreElements()) {
            try {
                for (final MediaType accepted : MediaType.parseMediaTypes(headers.nextElement())) {
                    if (accepted.equalsTypeAndSubtype(mediaType) && accepted.getQualityValue() > 0) {
                        return this;
                    }
                }
            } catch (final InvalidMediaTypeException e) {
                // Left to the other handlers, which refuse it as they did.
                return null;
            }
        }
        return null;
    }

    @Override
    public int compareTo(final ExplicitAcceptCondition other, final HttpServletRequest request) {
        return 0;
    }

}
