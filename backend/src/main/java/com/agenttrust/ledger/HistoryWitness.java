package com.agenttrust.ledger;

import com.agenttrust.evidence.HistoryAnchors;
import java.util.*;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
class HistoryWitness implements SmartInitializingSingleton {
    private final EvidenceJournal journal;

    HistoryWitness(EvidenceJournal journal) {
        this.journal = journal;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public void afterSingletonsInstantiated() {
        inspect(false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<UUID, HistoryAnchors.Pin> inspect(boolean enroll) {
        var ids = new LinkedHashSet<>(journal.anchors().tasks());
        if (enroll) ids.addAll(journal.tasks().allIds());
        var result = new HashMap<UUID, HistoryAnchors.Pin>();
        var ordered = List.copyOf(ids);
        for (int start = 0; start < ordered.size(); start += 16) {
            var batch = ordered.subList(start, Math.min(ordered.size(), start + 16));
            for (var h : journal.inspect(batch))
                result.put(h.task, new HistoryAnchors.Pin(h.task, h.all.size(), h.head()));
        }
        return Map.copyOf(result);
    }
}
