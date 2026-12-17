package com.agenttrust.evidence;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;

public final class Canonical {
    private Canonical() {}

    public static String hash(String domain, Object... fields) {
        try {
            var buffer = new ByteArrayOutputStream();
            var out = new DataOutputStream(buffer);
            write(out, "AgentTrust/1/" + domain);
            write(out, Arrays.asList(fields));
            return sha256(buffer.toByteArray());
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void write(DataOutputStream out, Object field) throws IOException {
        switch (field) {
            case null -> out.writeByte(0);
            case String value -> {
                if (!StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
                    throw new IllegalArgumentException("Invalid UTF-8 input");
                }
                byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                out.writeByte(1);
                out.writeInt(bytes.length);
                out.write(bytes);
            }
            case UUID id -> {
                out.writeByte(2);
                out.writeLong(id.getMostSignificantBits());
                out.writeLong(id.getLeastSignificantBits());
            }
            case Long number -> {
                out.writeByte(3);
                out.writeLong(number);
            }
            case Integer number -> {
                out.writeByte(4);
                out.writeInt(number);
            }
            case Instant time -> {
                if (time.getNano() % 1000 != 0) throw new IllegalArgumentException("Microseconds required");
                out.writeByte(5);
                out.writeLong(time.getEpochSecond());
                out.writeInt(time.getNano() / 1000);
            }
            case Enum<?> value -> {
                out.writeByte(6);
                write(out, value.name());
            }
            case Map<?, ?> map -> {
                out.writeByte(7);
                out.writeInt(map.size());
                for (Object key : new TreeSet<>(map.keySet())) {
                    write(out, (String) key);
                    write(out, map.get(key));
                }
            }
            case List<?> list -> {
                out.writeByte(8);
                out.writeInt(list.size());
                for (Object value : list) write(out, value);
            }
            default -> throw new IllegalArgumentException("Unsupported canonical type");
        }
    }
}
