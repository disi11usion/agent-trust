package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.*;
import org.springframework.jdbc.core.simple.JdbcClient;

record Grants60(JdbcClient db) {
    UUID task(UUID event) {
        return db.sql("select task_id from execution_events where id=:id")
                .param("id", event)
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> new Denied(404, "EVENT"));
    }

    void save(History60 h, Map<String, String> catalog, Scope scope, UUID auth, long expires) {
        int revision = Math.toIntExact(num(h.declaration.body(), "version"));
        db.sql("""
 insert into user_intents(task_id,version,intent_type,domain_id,limits)
 values(:t,:v,'DECLARED',:p,jsonb_build_object('digest',cast(:digest as text)))
 """)
                .param("t", h.task)
                .param("v", revision)
                .param("p", PROFILE)
                .param("digest", sha256(h.declaration.raw()))
                .update();
        db.sql("""
 insert into authorizations(id,task_id,user_id,version,intent_version,allowed_actions,expires_at,domain_id,limits)
 values(:a,:t,:o,:v,:r,string_to_array(:actions,','),to_timestamp(:e/1000.0),:p,jsonb_build_object('grant',cast(:grant as text)))
 """)
                .param("a", auth)
                .param("t", h.task)
                .param("o", h.owner)
                .param("v", h.version)
                .param("r", revision)
                .param("actions", String.join(",", scope.actions()))
                .param("e", expires)
                .param("p", PROFILE)
                .param("grant", canonical(h.declaration.body().get("requestedGrant")))
                .update();
        catalog.forEach((agent, d) -> db.sql("insert into task_contracts values(:t,:v,:a,:d)")
                .param("t", h.task)
                .param("v", h.version)
                .param("a", agent)
                .param("d", d)
                .update());
        db.sql("update tasks set status='AUTHORIZED' where id=:id")
                .param("id", h.task)
                .update();
    }
}
