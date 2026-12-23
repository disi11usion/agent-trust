package com.agenttrust.evidence;

/** A typed reference to an already verified upstream event. */
public final class EvidenceRecorder {
    private EvidenceRecorder() {}

    public record Ref(Evidence.Relation kind, Evidence from) {}
}
