package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ExternalBoundsTest {
    @ParameterizedTest
    @CsvSource({"'A,B',229,true", "'A,B',230,false", "'A,B,C',224,true", "'A,B,C',225,false", "'A,B,C',253,false"})
    void replacementMustFitFreshEvidenceAndBothRevocations(String required, int size, boolean allowed) {
        assertThat(ExternalBounds.canReplace(size, required))
                .as("required=%s, size=%s", required, size)
                .isEqualTo(allowed);
    }
}
