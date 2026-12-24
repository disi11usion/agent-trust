package com.agenttrust.persistence;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ManifestRepository {
    private final JdbcClient db;

    ManifestRepository(JdbcClient db) {
        this.db = db;
    }

    public record Previous(byte[] rawBody, long issued) {}

    public record Entry(String agentId, String digest, byte[] rawBody, byte[] contract, byte[] firstBody) {}

    public record SignedBody(String agentId, byte[] rawBody) {}

    public List<Entry> entries() {
        return db.sql(Sql.load("manifest/list")).query(Entry.class).list();
    }

    public List<SignedBody> participants(Collection<String> agents) {
        return db.sql("SELECT agent_id, raw_body FROM agent_manifests WHERE agent_id IN (:agents)")
                .param("agents", agents)
                .query(SignedBody.class)
                .list();
    }

    public Optional<Previous> lockAndRead(String agent) {
        db.sql("SELECT pg_advisory_xact_lock(hashtextextended(:agent,60))")
                .param("agent", agent)
                .query((rs, i) -> true)
                .single();
        return db.sql(Sql.load("manifest/previous"))
                .param("agent", agent)
                .query(Previous.class)
                .optional();
    }

    public Optional<byte[]> proof(String digest) {
        return db.sql("SELECT first_body FROM agent_contracts WHERE digest=:digest")
                .param("digest", digest)
                .query(byte[].class)
                .optional();
    }

    public void replaceProof(String digest, byte[] raw) {
        db.sql("UPDATE agent_contracts SET first_body=:raw WHERE digest=:digest")
                .param("raw", raw)
                .param("digest", digest)
                .update();
    }

    public void save(String agent, String digest, String contract, byte[] raw, long issued, long expires) {
        db.sql(Sql.load("manifest/contract"))
                .param("digest", digest)
                .param("agent", agent)
                .param("contract", contract)
                .param("raw", raw)
                .update();
        db.sql(Sql.load("manifest/upsert"))
                .param("agent", agent)
                .param("digest", digest)
                .param("raw", raw)
                .param("issued", issued)
                .param("expires", expires)
                .update();
    }
}
