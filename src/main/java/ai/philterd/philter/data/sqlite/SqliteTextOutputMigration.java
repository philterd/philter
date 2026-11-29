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
package ai.philterd.philter.data.sqlite;

import ai.philterd.philter.data.schema.Migration;

/** Version 4: a queued document requested as text keeps whether its request asked for the metadata segment. */
final class SqliteTextOutputMigration implements Migration {

    private final SqliteDatabase database;

    SqliteTextOutputMigration(final SqliteDatabase database) {
        this.database = database;
    }

    @Override
    public int version() {
        return 4;
    }

    @Override
    public String description() {
        return "Add pending_documents.text_metadata";
    }

    @Override
    public void apply() {
        database.write(connection -> {
            // Checked first, so the migration can run again after stopping before its version was recorded.
            if (Sql.count(connection, "SELECT COUNT(*) AS n FROM pragma_table_info('pending_documents') "
                    + "WHERE name = 'text_metadata'") == 0) {
                Sql.update(connection, "ALTER TABLE pending_documents ADD COLUMN text_metadata INTEGER NOT NULL DEFAULT 0");
            }
            return null;
        });
    }

}
