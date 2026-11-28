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

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CsvLimitsConfigTest {

    @Test
    void acceptsUnsetAndWholeNumbers() {
        assertDoesNotThrow(() -> CsvLimitsConfig.validate(Map.<String, String>of()::get));
        assertDoesNotThrow(() -> CsvLimitsConfig.validate(Map.of("CSV_MAX_ROWS", " 500 ",
                "CSV_MAX_FIELDS_PER_ROW", "0", "CSV_MAX_FIELD_CHARACTERS", "-1")::get));
    }

    @Test
    void refusesAValueThatIsNotAWholeNumber() {
        for (final String name : new String[]{"CSV_MAX_ROWS", "CSV_MAX_FIELDS_PER_ROW", "CSV_MAX_FIELD_CHARACTERS"}) {
            assertThrows(IllegalStateException.class, () -> CsvLimitsConfig.validate(Map.of(name, "10k")::get), name);
            assertThrows(IllegalStateException.class, () -> CsvLimitsConfig.validate(Map.of(name, "3000000000")::get), name);
        }
    }

}
