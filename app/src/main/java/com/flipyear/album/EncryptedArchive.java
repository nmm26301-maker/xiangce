package com.flipyear.album;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Objects;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** FYA1: bounded, independently authenticated frames with a mandatory authenticated end. */
final class EncryptedArchive {
    private static final byte[] MAGIC = "FLIPFYA1".getBytes(StandardCharsets.US_ASCII);
    private static final int SALT = 16, NONCE_PREFIX = 8, TAG = 16, FRAME = 256 * 1024;
    private static final int HEADER_SIZE = MAGIC.length + SALT + NONCE_PREFIX;
    private static final long MAX_BYTES = AlbumArchive.MAX_TOTAL + 1024 * 1024;

    private EncryptedArchive() {}

    static void requirePassword(char[] password) throws IOException {
        if (password == null || password.length < 12 || password.length > 128) throw new IOException("备份密码需要 12 至 128 个字符");
    }

    static OutputStream encrypt(OutputStream output, char[] password) throws IOException {
        requirePassword(password);
        byte[] header = new byte[HEADER_SIZE];
        new SecureRandom().nextBytes(header);
        System.arraycopy(MAGIC, 0, header, 0, MAGIC.length);
        FrameCipher cipher = new FrameCipher(header, password);
        DataOutputStream stream = new DataOutputStream(new BufferedOutputStream(output));
        stream.write(header);
        return new OutputStream() {
            final byte[] buffer = new byte[FRAME];
            int count;
            boolean closed;
            @Override public void write(int b) throws IOException {
                ensureOpen();
                buffer[count++] = (byte)b;
                if (count == buffer.length) frame();
            }
            @Override public void write(byte[] bytes, int offset, int size) throws IOException {
                ensureOpen();
                checkRange(bytes, offset, size);
                while (size > 0) {
                    int length = Math.min(size, FRAME - count);
                    System.arraycopy(bytes, offset, buffer, count, length);
                    offset += length;
                    size -= length;
                    count += length;
                    if (count == FRAME) frame();
                }
            }
            private void ensureOpen() throws IOException { if (closed) throw new IOException("加密流已关闭"); }
            private void frame() throws IOException {
                byte[] sealed = cipher.apply(Cipher.ENCRYPT_MODE, buffer, count, count);
                stream.writeInt(count);
                stream.write(sealed);
                count = 0;
            }
            @Override public void close() throws IOException {
                if (closed) return;
                closed = true;
                try (DataOutputStream ignored = stream) {
                    if (count > 0) frame();
                    frame();
                } finally { Arrays.fill(buffer, (byte)0); }
            }
        };
    }

    static InputStream decrypt(InputStream input, char[] password) throws IOException {
        requirePassword(password);
        DataInputStream stream = new DataInputStream(new BufferedInputStream(input));
        byte[] header = new byte[HEADER_SIZE];
        stream.readFully(header);
        if (!Arrays.equals(Arrays.copyOf(header, MAGIC.length), MAGIC)) throw new IOException("请选择有效的 FlipYear 加密备份");
        FrameCipher cipher = new FrameCipher(header, password);
        return new InputStream() {
            byte[] buffer = new byte[0];
            int position;
            boolean ended, closed;
            IOException failure;

            private boolean next() throws IOException {
                if (ended) return false;
                if (failure != null) throw failure;
                try {
                    int length = stream.readInt();
                    if (length < 0 || length > FRAME) throw new IOException("加密备份数据长度无效");
                    byte[] body = new byte[length + TAG];
                    stream.readFully(body);
                    Arrays.fill(buffer, (byte)0);
                    buffer = cipher.apply(Cipher.DECRYPT_MODE, body, body.length, length);
                    position = 0;
                    if (length == 0) {
                        if (stream.read() != -1) throw new IOException("加密备份末尾包含额外数据");
                        ended = true;
                    }
                    return !ended;
                } catch (IOException error) {
                    failure = error;
                    throw error;
                }
            }

            @Override public int read() throws IOException {
                if (position == buffer.length && !next()) return -1;
                return buffer[position++] & 255;
            }
            @Override public int read(byte[] dest, int offset, int count) throws IOException {
                checkRange(dest, offset, count);
                if (count == 0) return 0;
                if (position == buffer.length && !next()) return -1;
                int length = Math.min(count, buffer.length - position);
                System.arraycopy(buffer, position, dest, offset, length);
                position += length;
                return length;
            }

            @Override public void close() throws IOException {
                if (closed) return;
                closed = true;
                try (DataInputStream ignored = stream) {
                    // ZIP readers stop at the central directory. Authentication must reach the end frame.
                    if (failure == null) while (next()) { }
                } finally { Arrays.fill(buffer, (byte)0); }
            }
        };
    }

    private static void checkRange(byte[] bytes, int offset, int size) {
        Objects.requireNonNull(bytes);
        if ((offset | size) < 0 || offset > bytes.length - size) throw new IndexOutOfBoundsException();
    }

    private static final class FrameCipher {
        final byte[] header;
        final SecretKeySpec key;
        final Cipher cipher;
        int index;
        long total;

        FrameCipher(byte[] header, char[] password) throws IOException {
            this.header = header;
            PBEKeySpec spec = new PBEKeySpec(password, Arrays.copyOfRange(header, MAGIC.length, MAGIC.length + SALT), 600_000, 256);
            try {
                byte[] material = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
                try { key = new SecretKeySpec(material, "AES"); }
                finally { Arrays.fill(material, (byte)0); }
                cipher = Cipher.getInstance("AES/GCM/NoPadding");
            } catch (GeneralSecurityException error) { throw new IOException("此设备无法处理加密备份", error); }
            finally { spec.clearPassword(); }
        }

        byte[] apply(int mode, byte[] input, int inputSize, int plaintextSize) throws IOException {
            total += plaintextSize;
            if (total > MAX_BYTES || index > MAX_BYTES / FRAME + 2) throw new IOException("加密备份超过大小限制");
            byte[] nonce = ByteBuffer.allocate(12).put(header, MAGIC.length + SALT, NONCE_PREFIX).putInt(index).array();
            try {
                cipher.init(mode, key, new GCMParameterSpec(TAG * 8, nonce));
                cipher.updateAAD(header);
                cipher.updateAAD(ByteBuffer.allocate(8).putInt(index++).putInt(plaintextSize).array());
                return cipher.doFinal(input, 0, inputSize);
            } catch (GeneralSecurityException error) { throw new IOException("备份密码错误或文件已损坏", error); }
        }
    }
}
