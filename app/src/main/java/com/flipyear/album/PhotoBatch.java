package com.flipyear.album;

import java.io.*;
import java.util.*;

/** Only committed originals occupy a page or count against the batch byte budget. */
final class PhotoBatch {
    private final Map<String, File> previous = new HashMap<>();
    private final Set<String> imported = new HashSet<>();
    private final boolean skipDuplicates;
    private long remaining;

    PhotoBatch(boolean skipDuplicates, long budget) {
        this.skipDuplicates = skipDuplicates;
        remaining = budget;
    }

    void remember(String checksum, File file) {
        previous.put(checksum, file);
    }

    long limit() {
        return Math.min(remaining, AlbumArchive.MAX_VIDEO);
    }

    OriginalBytes.Identity copy(InputStream source, File dest, long declaredSize) throws IOException {
        if (limit() <= 0 || declaredSize > limit()) throw new OriginalBytes.SizeLimitException();
        OriginalBytes.Identity identity;
        try (FileOutputStream output = new FileOutputStream(dest)) {
            identity = OriginalBytes.transfer(source, output, limit());
            if (declaredSize > 0 && identity.size != declaredSize) throw new IOException("原片长度不匹配");
            output.getFD().sync();
        }
        OriginalBytes.verify(dest, identity.size, identity.checksum);
        return identity;
    }

    boolean duplicate(OriginalBytes.Identity identity) {
        if (!skipDuplicates) return false;
        if (imported.contains(identity.checksum)) return true;
        File prior = previous.get(identity.checksum);
        if (prior == null) return false;
        try {
            OriginalBytes.verify(prior, identity.size, identity.checksum);
            imported.add(identity.checksum);
            return true;
        } catch (IOException missingOrDamaged) {
            // An unavailable old copy must not prevent re-importing a good original.
            return false;
        }
    }

    void accept(OriginalBytes.Identity identity) {
        remaining -= identity.size;
        imported.add(identity.checksum);
    }
}
