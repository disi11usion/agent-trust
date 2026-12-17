package com.agenttrust.domain;

import com.agenttrust.evidence.EvidenceProfile;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Exposes the active domain's evidence profile to the evidence layer, which does not depend on domains. */
@Configuration(proxyBeanMethods = false)
class DomainConfiguration {
    @Bean
    EvidenceProfile evidenceProfile(ActionDomain domain) {
        return domain.evidenceProfile();
    }
}
