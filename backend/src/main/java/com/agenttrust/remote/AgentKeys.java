package com.agenttrust.remote;

import com.agenttrust.evidence.*;
import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Only local SPKI pins can assign a key to a search role. No platform key is accepted. */
@Component
public class AgentKeys {
    public static final List<String> ROLES = List.of("SearchAgent-A", "SearchAgent-B", "SearchAgent-C");
    public static final List<String> WORKERS = List.of(
            "ComparisonAgent",
            "PlannerAgent",
            "OrderAgent",
            "PaymentAgent",
            "SchedulerAgent",
            "BookingAgent",
            "CalendarAgent");

    static String identity(String agent) {
        return agent.matches("CalendarAgent-[a-z]{1,16}") ? "CalendarAgent" : agent;
    }

    static int offset(String role) {
        int index = WORKERS.indexOf(identity(role));
        return index < 0 ? ROLES.indexOf(role) : 5 + index;
    }

    private final Map<String, Map<String, PublicKey>> pins = new HashMap<>();
    public static final String MERCHANT = "Merchant";

    @Value("${agenttrust.container.network:false}")
    private boolean containerNetwork;

    String host(String role) {
        if (MERCHANT.equals(role)) return containerNetwork ? "merchant" : "127.0.0.1";
        if (offset(role) < 0) throw new IllegalArgumentException("Unknown role destination");
        return containerNetwork ? identity(role).toLowerCase(Locale.ROOT) : "127.0.0.1";
    }

    public final boolean remote;
    public final int basePort;

    public AgentKeys(
            PlatformKeys platform,
            @Value("${agenttrust.search.mode:local}") String mode,
            @Value("${agenttrust.search.keys:../.local/search-public}") String directory,
            @Value("${agenttrust.search.base-port:19081}") int port)
            throws Exception {
        if (!Set.of("local", "remote").contains(mode) || port < 1024 || port > 65531 - WORKERS.size())
            throw new IllegalArgumentException("Search configuration");
        remote = mode.equals("remote");
        basePort = port;
        var seen = new HashSet<String>();
        var factory = KeyFactory.getInstance("Ed25519");
        var identities = new ArrayList<>(ROLES);
        identities.add(MERCHANT);
        identities.add("Orchestrator");
        identities.addAll(WORKERS);
        for (String role : identities) {
            var path = Path.of(directory, role);
            var keys = new HashMap<String, PublicKey>();
            if (Files.exists(path))
                try (var files = Files.newDirectoryStream(path)) {
                    for (var file : files) {
                        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                            throw new InvalidKeyException("Expected a pin");
                        var key = factory.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(file)));
                        String id = Canonical.sha256(key.getEncoded());
                        if (!seen.add(id)
                                || platform.trusts(id)
                                || !file.getFileName().toString().equals(id + ".pub"))
                            throw new InvalidKeyException("Invalid or overlapping agent pin");
                        keys.put(id, key);
                    }
                }
            if (remote && !role.equals("Orchestrator") && keys.isEmpty())
                throw new InvalidKeyException("Missing pin for " + role);
            pins.put(role, Map.copyOf(keys));
        }
    }

    String signer(String id) {
        for (var entry : pins.entrySet()) if (entry.getValue().containsKey(id)) return entry.getKey();
        throw new IllegalArgumentException("Unknown signer");
    }

    PublicKey get(String role, String id) {
        return pins.get(identity(role)).get(id);
    }
}
