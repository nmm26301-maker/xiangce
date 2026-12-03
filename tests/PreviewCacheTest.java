package com.flipyear.album;

import java.io.*;
import java.nio.file.*;
import java.util.Comparator;
import java.util.concurrent.*;

public final class PreviewCacheTest {
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        Path workspace = Files.createTempDirectory("flipyear-cache");
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            File root = Files.createDirectory(workspace.resolve("cache")).toFile();
            Path originals = Files.createDirectory(workspace.resolve("files"));
            Path original = Files.write(originals.resolve("local-photo.bin"), new byte[]{42});
            Path legacy = Files.createDirectory(root.toPath().resolve("photo-previews"));
            Files.write(legacy.resolve("preview-abandoned.jpg"), new byte[]{1});
            PreviewCache cache = new PreviewCache(root, 10, 2);
            cache.maintain();
            check(!Files.exists(legacy.resolve("preview-abandoned.jpg")), "Stale intermediate file cleaned");
            try (InputStream first = cache.open(false, "1.jpg", out -> out.write(new byte[]{1,2,3,4}))) {
                check(first.read() == 1, "New system preview readable");
            }
            try (InputStream next = cache.open(true, "2.jpg", out -> out.write(new byte[]{5,6,7,8}))) {
                check(next.read() == 5, "New imported preview readable");
            }
            try (InputStream first = cache.open(false, "1.jpg", out -> { throw new AssertionError("Should hit cache"); })) {
                check(first.read() == 1, "Recently opened preview becomes newest");
            }
            try (InputStream third = cache.open(false, "3.jpg", out -> out.write(new byte[]{9,8,7,6}))) {
                check(third.read() == 9, "Preview remains readable after eviction");
            }
            check(!new File(root, "album-previews/2.jpg").exists(), "Preview tiers share one byte and file budget");
            CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
            Future<Integer> read = worker.submit(() -> {
                try (InputStream in = cache.open(false, "4.jpg", out -> {
                    started.countDown();
                    if (!release.await(3, TimeUnit.SECONDS)) throw new IOException("fixture timeout");
                    out.write(11);
                })) { return in.read(); }
            });
            check(started.await(3, TimeUnit.SECONDS), "Concurrent decode reached output");
            try (InputStream open = cache.open(false, "1.jpg", out -> { throw new AssertionError("cache miss"); })) {
                long[] cleared = cache.clear();
                check(cleared[0] == 8 && cleared[1] == 0, "Clear reports actual removed bytes");
                check(open.read() == 1, "Already open file remains readable after unlink");
            }
            release.countDown();
            check(read.get(3, TimeUnit.SECONDS) == 11, "Decode in progress still finished for its reader");
            check(!Files.exists(legacy.resolve("4.jpg")), "Old generation did not repopulate cleared files");
            check(Files.readAllBytes(original)[0] == 42, "Private original was untouched");
            System.out.println("PASS PreviewCache: shared limits, LRU, stale files, in-flight cleanup, original preservation.");
        } finally {
            worker.shutdownNow();
            try (java.util.stream.Stream<Path> all = Files.walk(workspace)) {
                all.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }
}
