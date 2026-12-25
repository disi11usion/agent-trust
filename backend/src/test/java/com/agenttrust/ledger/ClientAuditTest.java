package com.agenttrust.ledger;

import static com.agenttrust.protocol.Wire.*;
import static org.junit.jupiter.api.Assertions.*;

import com.agenttrust.protocol.ClientKeys.Message;
import com.agenttrust.protocol.EvidenceEvent;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A valid platform signature cannot authorize a downgrade after a signed action. */
class ClientAuditTest {
    @Test
    void unsignedHistoryIsOnlyAllowedAsAPrefix() {
        var h = HistoryFixture.create();
        var data =
                obj(kv("taskId", h.task), kv("subject", h.owner), kv("messageId", UUID.randomUUID()), kv("version", 1));
        var signed = new Message("grant-revocation", new byte[] {1, 2}, data);
        append(h, null);
        append(h, signed);
        assertDoesNotThrow(() -> ClientAudit.verify(h));
        append(h, null);
        assertThrows(IllegalArgumentException.class, () -> ClientAudit.verify(h));
    }

    private static void append(TaskHistory h, Message client) {
        var event = new EvidenceEvent(
                UUID.randomUUID(),
                h.task,
                h.all.size() + 1,
                null,
                UUID.randomUUID(),
                1,
                "USER",
                "REVOKE",
                "REVOKE",
                "SIGNED",
                obj(),
                obj(),
                0);
        h.command = client;
        ClientAudit.bind(h, event);
        h.add(new Stored(event, "", "", null, null, null, null, client));
    }
}
