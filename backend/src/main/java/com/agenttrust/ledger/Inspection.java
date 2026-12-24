package com.agenttrust.ledger;

import com.agenttrust.contract.*;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.List;

public record Inspection(Stored call, Contract.Action action, List<Review.Finding> findings, String witnessAgent) {}
