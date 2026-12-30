package com.thinklab.infrastructure.adapter.out.persistence.repository;

import com.mongodb.client.model.IndexModel;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import com.thinklab.kit.data.DeclaredIndexes;
import jakarta.inject.Singleton;

import java.util.List;

/**
 * The indexes of the collection, which the kit creates at startup (kit ADR-012). The unique one is what makes a fork of an organisation's
 * chain impossible (ADR-030), and the other finds everything that happened to a resource.
 */
@Singleton
public class LedgerEntryIndexes implements DeclaredIndexes {

    static final String CHAIN = "organisationId_1_sequence_1";

    @Override
    public String collection() {
        return LedgerEntryMongoRepositoryAdapter.COLLECTION_NAME;
    }

    @Override
    public List<IndexModel> indexes() {
        return List.of(
                new IndexModel(Indexes.ascending("organisationId", "sequence"), new IndexOptions().name(CHAIN).unique(true)),
                new IndexModel(Indexes.ascending("organisationId", "resourceType", "resourceId"),
                        new IndexOptions().name("organisationId_1_resourceType_1_resourceId_1")));
    }
}
