package com.flipyear.album;

import java.io.*;
import java.util.*;
import java.util.concurrent.Semaphore;

/** Bounded, regenerable previews shared by system and imported media. */
final class PreviewCache {
    interface Encoder { void write(OutputStream output) throws Exception; }
    private static final String[] DIRECTORIES = {"photo-previews", "album-previews"};
    private static final Map<File, PreviewCache> INSTANCES = new HashMap<>();
    private final File root;
    private final long budget;
    private final int fileLimit;
    private final Object[] locks = new Object[32];
    private final Semaphore decoding = new Semaphore(2);
    private final LinkedHashMap<File, Long> entries = new LinkedHashMap<>(16, .75f, true);
    private long bytes;
    private long generation;
    private boolean initialized;

    static synchronized PreviewCache forRoot(File root) {
        return INSTANCES.computeIfAbsent(root, file -> new PreviewCache(file, 128L << 20, 4096));
    }

    PreviewCache(File root, long budget, int fileLimit) {
        this.root = root;
        this.budget = budget;
        this.fileLimit = fileLimit;
        Arrays.setAll(locks, index -> new Object());
    }

    InputStream open(boolean imported, String name, Encoder encoder) throws Exception {
        if (!name.matches("[a-z0-9-]+\\.jpg")) throw new IOException("预览文件名无效");
        File directory = new File(root, DIRECTORIES[imported ? 1 : 0]);
        File target = new File(directory, name);
        synchronized (locks[(target.hashCode() & Integer.MAX_VALUE) % locks.length]) {
            final long started;
            synchronized (this) {
                initialize();
                try {
                    FileInputStream input = new FileInputStream(target);
                    if (target.length() > 0) {
                        record(target);
                        return input;
                    }
                    input.close();
                } catch (FileNotFoundException ignored) { }
                forget(target);
                if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建预览缓存");
                started = generation;
            }
            decoding.acquire();
            File temporary = null;
            try {
                temporary = File.createTempFile("preview-", ".tmp", directory);
                try (OutputStream output = new FileOutputStream(temporary)) { encoder.write(output); }
                if (temporary.length() == 0) throw new IOException("生成的预览为空");
                synchronized (this) {
                    if (started == generation && temporary.length() <= budget && temporary.renameTo(target)) {
                        FileInputStream input = new FileInputStream(target);
                        record(target);
                        trim();
                        return input;
                    }
                    // An in-flight decode may finish for its viewer after a clear without repopulating the cache.
                    return new FileInputStream(temporary);
                }
            } finally {
                if (temporary != null) temporary.delete();
                decoding.release();
            }
        }
    }

    synchronized void maintain() {
        initialize();
        trim();
    }

    synchronized long[] clear() {
        initialize();
        generation++;
        long removed = 0, failed = 0;
        for (File file : new ArrayList<>(entries.keySet())) {
            long size = file.length();
            if (file.delete() || !file.exists()) { removed += size; forget(file); }
            else failed++;
        }
        return new long[]{removed, failed};
    }

    private void initialize() {
        if (initialized) return;
        List<File> found = new ArrayList<>();
        for (String directory : DIRECTORIES) {
            File[] files = new File(root, directory).listFiles();
            if (files == null) continue;
            for (File file : files) {
                String name = file.getName();
                if (!file.isFile()) continue;
                if (name.endsWith(".tmp") || name.startsWith("preview-") || name.startsWith("album-poster-")) file.delete();
                else if (name.matches("[a-z0-9-]+\\.jpg")) {
                    if (file.length() <= 0) file.delete();
                    else found.add(file);
                }
            }
        }
        found.sort(Comparator.comparingLong(File::lastModified));
        for (File file : found) {
            long size = file.length();
            entries.put(file, size);
            bytes += size;
        }
        initialized = true;
    }

    private void record(File file) {
        long size = file.length();
        Long previous = entries.put(file, size);
        bytes += size - (previous == null ? 0 : previous);
        long now = System.currentTimeMillis();
        if (now - file.lastModified() > 60_000) file.setLastModified(now);
    }

    private void forget(File file) {
        Long size = entries.remove(file);
        if (size != null) bytes -= size;
    }

    private void trim() {
        Iterator<Map.Entry<File, Long>> oldest = entries.entrySet().iterator();
        while ((bytes > budget || entries.size() > fileLimit) && oldest.hasNext()) {
            Map.Entry<File, Long> item = oldest.next();
            if (item.getKey().delete() || !item.getKey().exists()) {
                bytes -= item.getValue();
                oldest.remove();
            }
        }
    }
}
