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
package ai.philterd.philter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The quick start is what most people run first, and for some it is what they keep. It shipped with
 * admin cross-user access on — the one setting the application prints a warning banner about at
 * startup — so the bundled deployment was the state the code warns against.
 *
 * <p>These are the switches whose safe value is off. A line that turns one on has to be commented
 * out, which is a deliberate act rather than a default nobody chose.
 */
class ShippedComposeDefaultsTest {


    private static final List<String> MUST_NOT_BE_ENABLED = List.of(
            "ADMIN_CROSS_USER_ACCESS_ENABLED",
            "TLS_TRUST_ALL_ENABLED",
            "LEDGER_DELETION_ENABLED");

    @ParameterizedTest
    @ValueSource(strings = {"docker-compose.yml", "docker-compose.mongodb.yml", "docker-compose.release.yml"})
    @DisplayName("The bundled compose files turn on nothing the application warns about")
    void theQuickStartShipsWithTheSecureDefaults(final String file) throws IOException {

        final Path compose = Path.of(file);

        final List<String> enabled = new ArrayList<>();
        int checked = 0;

        for (final String line : Files.readAllLines(compose)) {

            final String trimmed = line.trim();
            if (trimmed.startsWith("#")) {
                continue;
            }

            for (final String setting : MUST_NOT_BE_ENABLED) {
                if (trimmed.startsWith(setting + ":")) {
                    checked++;
                    if (trimmed.toLowerCase().endsWith("true")) {
                        enabled.add(trimmed);
                    }
                }
            }

        }

        assertEquals(List.of(), enabled,
                file + " enables a setting the application warns about at startup");

        // The file must still be the one being read, or this passes by looking at nothing.
        assertTrue(Files.readString(compose).contains("ADMIN_CROSS_USER_ACCESS_ENABLED"),
                "the compose file no longer mentions the setting; this check has stopped checking");
        assertEquals(0, checked, "these settings are expected to be commented out, not set to false");

    }

    @Test
    @DisplayName("The documentation names the same released image as the Compose file")
    void theDocumentationNamesTheReleasedVersion() throws IOException {

        final Matcher pinned = Pattern.compile("image: philterd/philter:\\$\\{PHILTER_VERSION:-([0-9.]+)}")
                .matcher(Files.readString(Path.of("docker-compose.release.yml")));
        assertTrue(pinned.find(), "docker-compose.release.yml no longer names a default version");

        for (final String file : List.of("README.md", "docs/docs/quick_starts/quick_start_sqlite.md")) {
            final List<String> versions = Pattern.compile("philterd/philter:([0-9]+\\.[0-9]+\\.[0-9]+)")
                    .matcher(Files.readString(Path.of(file))).results().map(match -> match.group(1)).distinct().toList();
            assertEquals(List.of(pinned.group(1)), versions,
                    file + " names a different released version than docker-compose.release.yml");
        }

        // Each version's documentation has to download that version's file, not whatever main has now.
        final List<String> downloads = Pattern.compile("philterd/philter/([^/\\s]+)/docker-compose\\.release\\.yml")
                .matcher(Files.readString(Path.of("docs/docs/quick_starts/quick_start_sqlite.md")))
                .results().map(match -> match.group(1)).toList();
        assertEquals(List.of(pinned.group(1)), downloads,
                "the SQLite quick start downloads docker-compose.release.yml from a different version");

    }

}
