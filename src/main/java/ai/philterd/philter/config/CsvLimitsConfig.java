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
package ai.philterd.philter.config;

import org.springframework.context.annotation.Configuration;

import java.util.function.Function;

/** Refuses to start when a CSV limit is not a whole number. Phileas applies them (see PhileasConfigurationCache). */
@Configuration
public class CsvLimitsConfig {

    public CsvLimitsConfig() {
        validate(System::getenv);
    }

    static void validate(final Function<String, String> environment) {
        PdfLimitsConfig.check(environment, "CSV_MAX_ROWS", Integer::parseInt);
        PdfLimitsConfig.check(environment, "CSV_MAX_FIELDS_PER_ROW", Integer::parseInt);
        PdfLimitsConfig.check(environment, "CSV_MAX_FIELD_CHARACTERS", Integer::parseInt);
    }

}
