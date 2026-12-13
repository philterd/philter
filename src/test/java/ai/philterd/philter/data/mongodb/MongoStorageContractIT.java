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

import ai.philterd.philter.data.contract.AdminSettingsDataServiceContract;
import ai.philterd.philter.data.contract.ApiKeyDataServiceContract;
import ai.philterd.philter.data.contract.AuditLogServiceContract;
import ai.philterd.philter.data.contract.ContextDataServiceContract;
import ai.philterd.philter.data.contract.ContextEntryDataServiceContract;
import ai.philterd.philter.data.contract.ContextValueContract;
import ai.philterd.philter.data.contract.CustomListDataServiceContract;
import ai.philterd.philter.data.contract.LedgerDataServiceContract;
import ai.philterd.philter.data.contract.LegalHoldDataServiceContract;
import ai.philterd.philter.data.contract.PendingDocumentDataServiceContract;
import ai.philterd.philter.data.contract.PiiCountAggregatePublisherContract;
import ai.philterd.philter.data.contract.PiiCountDataServiceContract;
import ai.philterd.philter.data.contract.PolicyDataServiceContract;
import ai.philterd.philter.data.contract.PolicyVersionDataServiceContract;
import ai.philterd.philter.data.contract.RedactListsDataServiceContract;
import ai.philterd.philter.data.contract.SignInChallengeDataServiceContract;
import ai.philterd.philter.data.contract.SigningKeyDataServiceContract;
import ai.philterd.philter.data.contract.UserServiceContract;
import ai.philterd.philter.data.contract.WebhookDeliveryDataServiceContract;
import ai.philterd.philter.data.contract.StorageEncryptionAndRecoveryContract;
import ai.philterd.philter.data.contract.StorageUnderTest;
import ai.philterd.philter.testutil.AbstractMongoIT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/** Runs every storage contract against the MongoDB implementation, on a fresh in-memory MongoDB for each test. */
class MongoStorageContractIT extends AbstractMongoIT implements
        AdminSettingsDataServiceContract,
        ApiKeyDataServiceContract,
        AuditLogServiceContract,
        ContextDataServiceContract,
        ContextEntryDataServiceContract,
        ContextValueContract,
        CustomListDataServiceContract,
        LedgerDataServiceContract,
        LegalHoldDataServiceContract,
        PendingDocumentDataServiceContract,
        PiiCountAggregatePublisherContract,
        PiiCountDataServiceContract,
        PolicyDataServiceContract,
        PolicyVersionDataServiceContract,
        RedactListsDataServiceContract,
        SignInChallengeDataServiceContract,
        SigningKeyDataServiceContract,
        StorageEncryptionAndRecoveryContract,
        UserServiceContract,
        WebhookDeliveryDataServiceContract {

    private StorageUnderTest storage;

    @BeforeEach
    void createStorage() {
        storage = new MongoStorageUnderTest(mongoClient);
    }

    @Override
    public StorageUnderTest storage() {
        return storage;
    }

    /**
     * Not run here (#197). MongoDB applies each attempt's {@code $inc} and returns the document as of that update,
     * which {@code MongoUserService.beginSignInAttempt} relies on. The in-memory MongoDB these tests use applies the
     * updates one at a time but returns its stored document, not a copy, and encodes it after releasing its lock, so
     * a later attempt's update can show in an earlier attempt's result and two attempts report the same count. The
     * contract still runs against SQLite, and the sequential sign-in counting contracts still run here.
     */
    @Test
    @Disabled("#197: the in-memory MongoDB cannot return each parallel findOneAndUpdate's own result")
    @Override
    public void userParallelSignInAttemptsAreAllCounted() {
    }

}
