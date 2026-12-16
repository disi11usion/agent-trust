package com.agenttrust.trace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
final class PlatformKeys {
    private final PrivateKey privateKey;
    private final Map<String, PublicKey> trusted;
    final String keyId;

    PlatformKeys(@Value("${agenttrust.keys:../.local/evidence-keys}") String directory)
            throws GeneralSecurityException, IOException {
        PublicKey publicKey;
        if (directory.equals("ephemeral-test")) {
            var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            privateKey = pair.getPrivate();
            publicKey = pair.getPublic();
        } else {
            var path = Path.of(directory);
            var factory = KeyFactory.getInstance("Ed25519");
            privateKey = factory.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(path.resolve("platform.pk8"))));
            publicKey = factory.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(path.resolve("platform.pub"))));
        }
        keyId = Canonical.sha256(publicKey.getEncoded());
        trusted = Map.of(keyId, publicKey);
        if (!verify(keyId, "startup", sign("startup"))) throw new InvalidKeyException("Key pair mismatch");
    }

    String sign(String digest) {
        try {
            var signer = Signature.getInstance("Ed25519");
            signer.initSign(privateKey);
            signer.update(digest.getBytes(StandardCharsets.US_ASCII));
            return java.util.Base64.getEncoder().encodeToString(signer.sign());
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Evidence signing failed", failure);
        }
    }

    boolean verify(String id, String digest, String signature) {
        if (id == null || signature == null || !trusted.containsKey(id)) return false;
        try {
            var verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(trusted.get(id));
            verifier.update(digest.getBytes(StandardCharsets.US_ASCII));
            return verifier.verify(java.util.Base64.getDecoder().decode(signature));
        } catch (GeneralSecurityException | IllegalArgumentException invalid) {
            return false;
        }
    }
}
