package com.agenttrust.evidence;

import com.agenttrust.protocol.Envelope;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public final class PlatformKeys {
    private final PrivateKey privateKey;
    private final Map<String, PublicKey> trusted;
    private final VerifiedHeads heads = new VerifiedHeads(16384);
    public final String keyId;

    public PlatformKeys(
            @Value("${agenttrust.keys:../.local/evidence-keys}") String directory,
            @Value("${agenttrust.verify-only:false}") boolean verifyOnly)
            throws GeneralSecurityException, IOException {
        PublicKey publicKey;
        if (directory.equals("ephemeral-test")) {
            var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            privateKey = verifyOnly ? null : pair.getPrivate();
            publicKey = pair.getPublic();
        } else {
            var path = Path.of(directory);
            var factory = KeyFactory.getInstance("Ed25519");
            privateKey = verifyOnly
                    ? null
                    : factory.generatePrivate(
                            new PKCS8EncodedKeySpec(Files.readAllBytes(path.resolve("platform.pk8"))));
            publicKey =
                    factory.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(path.resolve("platform.pub"))));
        }
        keyId = Canonical.sha256(publicKey.getEncoded());
        var registry = new HashMap<String, PublicKey>();
        registry.put(keyId, publicKey);
        if (!directory.equals("ephemeral-test")) {
            var archive = Path.of(directory, "trusted");
            if (Files.exists(archive)) {
                var factory = KeyFactory.getInstance("Ed25519");
                try (var files = Files.newDirectoryStream(archive)) {
                    for (var file : files) {
                        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                            throw new InvalidKeyException("Invalid archive entry");
                        var old = factory.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(file)));
                        var id = Canonical.sha256(old.getEncoded());
                        if (!file.getFileName().toString().equals(id + ".pub") || registry.put(id, old) != null)
                            throw new InvalidKeyException("Unpinned or duplicate verification key");
                    }
                }
            }
        }
        trusted = Map.copyOf(registry);
        if (privateKey != null && !verify(keyId, "startup", sign("startup")))
            throw new InvalidKeyException("Key pair mismatch");
    }

    public void requireSigner() {
        if (privateKey == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Verification only");
    }

    public boolean trusts(String id) {
        return trusted.containsKey(id);
    }

    public String sign(String digest) {
        return sign(digest.getBytes(StandardCharsets.US_ASCII));
    }

    public String signEnvelope(String kind, byte[] payload) {
        return sign(Envelope.message(kind, payload));
    }

    public boolean verifyEnvelope(String kind, String id, byte[] payload, String signature) {
        return verifyBytes(id, Envelope.message(kind, payload), signature);
    }

    private String sign(byte[] data) {
        requireSigner();
        try {
            var signer = Signature.getInstance("Ed25519");
            signer.initSign(privateKey);
            signer.update(data);
            return Base64.getEncoder().encodeToString(signer.sign());
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Evidence signing failed", failure);
        }
    }

    public boolean verify(String id, String digest, String signature) {
        return verifyBytes(id, digest.getBytes(StandardCharsets.US_ASCII), signature);
    }

    /** For heads recomputed from stored evidence. Trusted keys are fixed for the lifetime of this instance. */
    public boolean verifyHead(String id, String head, String signature) {
        return heads.check(id, head, signature, () -> verify(id, head, signature));
    }

    private boolean verifyBytes(String id, byte[] bytes, String signature) {
        if (id == null || signature == null || !trusted.containsKey(id)) return false;
        try {
            var verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(trusted.get(id));
            verifier.update(bytes);
            return verifier.verify(Base64.getDecoder().decode(signature));
        } catch (GeneralSecurityException | IllegalArgumentException invalid) {
            return false;
        }
    }
}
