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
package ai.philterd.philter.data.mongodb;

import ai.philterd.philter.data.schema.Migration;

/**
 * Version 4: a queued document's job holds {@code text_metadata}. A job without it did not ask for text output, so
 * nothing is changed; the version keeps MongoDB storage at the same schema version as SQLite storage.
 */
final class MongoTextOutputMigration implements Migration {

    @Override
    public int version() {
        return 4;
    }

    @Override
    public String description() {
        return "Pending documents hold text_metadata";
    }

    @Override
    public void apply() {
    }

}
