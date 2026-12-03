package com.flipyear.album;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class EncryptedArchiveTest {
    private static final char[] PASSWORD = "强密码sample-314159".toCharArray();

    private static void check(boolean result, String message) { if (!result) throw new AssertionError(message); }
    private static byte[] encrypt(byte[] plain) throws Exception {
        ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
        try (OutputStream output = EncryptedArchive.encrypt(encrypted, PASSWORD)) { output.write(plain); }
        return encrypted.toByteArray();
    }
    private static void reject(byte[] bytes, char[] password, String message) throws Exception {
        boolean rejected = false;
        try (InputStream input = EncryptedArchive.decrypt(new ByteArrayInputStream(bytes), password)) {
            // Consumers may only read the first authenticated frame before closing.
            input.read();
        } catch (IOException expected) { rejected = true; }
        check(rejected, message);
    }
    public static void main(String[] args) throws Exception {
        byte[] data = new byte[600_000];
        new Random(7134).nextBytes(data);
        byte[] encrypted = encrypt(data);
        check(!Arrays.equals(encrypted, encrypt(data)), "Independent encryption uses a different salt and nonce");
        try (InputStream decrypted = EncryptedArchive.decrypt(new ByteArrayInputStream(encrypted), PASSWORD)) {
            ByteArrayOutputStream roundtrip = new ByteArrayOutputStream();
            AlbumArchive.copy(decrypted, roundtrip, data.length);
            check(Arrays.equals(data, roundtrip.toByteArray()), "All frames round-trip exactly");
        }
        reject(encrypted, "wrong password 123".toCharArray(), "Wrong password detected");
        byte[] tampered = encrypted.clone(); tampered[300_000] ^= 1;
        reject(tampered, PASSWORD, "Modified second frame detected on close");
        reject(Arrays.copyOf(encrypted, encrypted.length - 20), PASSWORD, "Missing end frame detected");
        reject(Arrays.copyOf(encrypted, encrypted.length + 1), PASSWORD, "Trailing bytes detected");
        Path stage = Files.createTempDirectory("flipyear-encrypted-stage");
        try {
            byte[] manifest = "{\"format\":\"flipyear\",\"version\":3}".getBytes("UTF-8");
            ByteArrayOutputStream archive = new ByteArrayOutputStream();
            AlbumArchive.write(EncryptedArchive.encrypt(archive, PASSWORD), manifest, Collections.emptyMap());
            InputStream input = EncryptedArchive.decrypt(new ByteArrayInputStream(archive.toByteArray()), PASSWORD);
            check(Arrays.equals(manifest, AlbumArchive.read(input, stage.toFile(), ignored -> Collections.emptySet()).manifest), "Encrypted archive interoperates with existing ZIP parser");
            byte[] incomplete = Arrays.copyOf(archive.toByteArray(), archive.size() - 1);
            try {
                AlbumArchive.read(EncryptedArchive.decrypt(new ByteArrayInputStream(incomplete), PASSWORD), stage.toFile(), ignored -> Collections.emptySet());
                throw new AssertionError("ZIP parser returned before full authentication");
            } catch (IOException expected) { }
        } finally { Files.delete(stage); }
        System.out.println("PASS EncryptedArchive: Unicode password, randomization, frame integrity and authenticated ZIP recovery.");
    }
}
