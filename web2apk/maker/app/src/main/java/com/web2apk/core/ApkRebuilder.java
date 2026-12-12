package com.web2apk.core;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 手工重写 ZIP（不经过 ZipOutputStream），从而保证：
 * 1) resources.arsc 以 STORED 方式存储在 4 字节对齐位置（Android 11+ 安装要求）；
 * 2) 条目顺序与压缩方式可控，签名的 APK 可正常安装。
 */
public final class ApkRebuilder {

    private static final int LOCAL_HEADER_SIGNATURE = 0x04034b50;
    private static final int CENTRAL_HEADER_SIGNATURE = 0x02014b50;
    private static final int EOCD_SIGNATURE = 0x06054b50;
    private static final int DOS_TIME = 0x0820;   // 01:01:00
    private static final int DOS_DATE = 0x0021;   // 1981-01-01

    private ApkRebuilder() {
    }

    public static void rebuild(File template, File out, Map<String, byte[]> overrides) throws IOException {
        List<Entry> entries = readEntries(template, overrides);
        List<CentralRecord> central = new ArrayList<>(entries.size());

        OutputStream os = new BufferedOutputStream(new FileOutputStream(out), 64 * 1024);
        long offset = 0;
        try {
            for (Entry entry : entries) {
                byte[] compressed = entry.stored ? entry.data : rawDeflate(entry.data);
                byte[] extra = null;
                if (entry.stored) {
                    int need = (int) ((4 - ((offset + 30 + entry.nameBytes.length) % 4)) % 4);
                    if (need > 0) {
                        int extraLength = need < 4 ? need + 4 : need;
                        extra = new byte[extraLength];
                        extra[0] = 0x35;
                        extra[1] = (byte) 0xD9;
                        extra[2] = (byte) ((extraLength - 4) & 0xFF);
                        extra[3] = (byte) (((extraLength - 4) >> 8) & 0xFF);
                    }
                }
                int extraLength = extra == null ? 0 : extra.length;
                long crc = crc32(entry.data);

                // 本地文件头
                writeInt(os, LOCAL_HEADER_SIGNATURE);
                writeShort(os, 20);
                writeShort(os, 0);
                writeShort(os, entry.stored ? 0 : 8);
                writeShort(os, DOS_TIME);
                writeShort(os, DOS_DATE);
                writeInt(os, (int) crc);
                writeInt(os, compressed.length);
                writeInt(os, entry.data.length);
                writeShort(os, entry.nameBytes.length);
                writeShort(os, extraLength);
                os.write(entry.nameBytes);
                if (extra != null) {
                    os.write(extra);
                }
                os.write(compressed);

                central.add(new CentralRecord(entry.nameBytes, entry.stored, crc,
                        compressed.length, entry.data.length, offset, extraLength));
                offset += 30L + entry.nameBytes.length + extraLength + compressed.length;
            }

            long centralStart = offset;
            long centralSize = 0;
            for (CentralRecord record : central) {
                writeInt(os, CENTRAL_HEADER_SIGNATURE);
                writeShort(os, 20);
                writeShort(os, 20);
                writeShort(os, 0);
                writeShort(os, record.stored ? 0 : 8);
                writeShort(os, DOS_TIME);
                writeShort(os, DOS_DATE);
                writeInt(os, (int) record.crc);
                writeInt(os, (int) record.compressedSize);
                writeInt(os, (int) record.size);
                writeShort(os, record.nameBytes.length);
                writeShort(os, 0);
                writeShort(os, 0);
                writeShort(os, 0);
                writeShort(os, 0);
                writeInt(os, 0);
                writeInt(os, (int) record.localHeaderOffset);
                os.write(record.nameBytes);
                centralSize += 46L + record.nameBytes.length;
            }

            writeInt(os, EOCD_SIGNATURE);
            writeShort(os, 0);
            writeShort(os, 0);
            writeShort(os, central.size());
            writeShort(os, central.size());
            writeInt(os, (int) centralSize);
            writeInt(os, (int) centralStart);
            writeShort(os, 0);
            os.flush();
        } finally {
            os.close();
        }
    }

    private static List<Entry> readEntries(File template, Map<String, byte[]> overrides) throws IOException {
        List<Entry> result = new ArrayList<>();
        ZipFile zip = new ZipFile(template);
        try {
            Enumeration<? extends ZipEntry> enumeration = zip.entries();
            while (enumeration.hasMoreElements()) {
                ZipEntry entry = enumeration.nextElement();
                String name = entry.getName();
                if (isSignatureFile(name)) {
                    continue;
                }
                boolean overridden = overrides.containsKey(name);
                byte[] data = overridden ? overrides.get(name) : readEntry(zip, entry);
                if (data == null) {
                    continue;
                }
                boolean stored = "resources.arsc".equals(name)
                        || (!overridden && entry.getMethod() == ZipEntry.STORED);
                result.add(new Entry(name.getBytes(StandardCharsets.UTF_8), data, stored));
            }
        } finally {
            zip.close();
        }
        return result;
    }

    private static boolean isSignatureFile(String name) {
        if (!name.startsWith("META-INF/")) {
            return false;
        }
        String upper = name.toUpperCase(Locale.US);
        return upper.endsWith(".SF") || upper.endsWith(".RSA") || upper.endsWith(".DSA")
                || upper.endsWith(".EC") || upper.endsWith("MANIFEST.MF");
    }

    private static byte[] readEntry(ZipFile zip, ZipEntry entry) throws IOException {
        try (InputStream in = zip.getInputStream(entry)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream(
                    entry.getSize() > 0 ? (int) entry.getSize() : 8192);
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
            return buffer.toByteArray();
        }
    }

    private static byte[] rawDeflate(byte[] data) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(Math.max(64, data.length / 2));
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        try {
            deflater.setInput(data);
            deflater.finish();
            byte[] chunk = new byte[8192];
            while (!deflater.finished()) {
                int written = deflater.deflate(chunk);
                buffer.write(chunk, 0, written);
            }
        } finally {
            deflater.end();
        }
        return buffer.toByteArray();
    }

    private static long crc32(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return crc.getValue();
    }

    private static void writeShort(OutputStream os, int value) throws IOException {
        os.write(value & 0xFF);
        os.write((value >>> 8) & 0xFF);
    }

    private static void writeInt(OutputStream os, int value) throws IOException {
        os.write(value & 0xFF);
        os.write((value >>> 8) & 0xFF);
        os.write((value >>> 16) & 0xFF);
        os.write((value >>> 24) & 0xFF);
    }

    private static final class Entry {
        final byte[] nameBytes;
        final byte[] data;
        final boolean stored;

        Entry(byte[] nameBytes, byte[] data, boolean stored) {
            this.nameBytes = nameBytes;
            this.data = data;
            this.stored = stored;
        }
    }

    private static final class CentralRecord {
        final byte[] nameBytes;
        final boolean stored;
        final long crc;
        final long compressedSize;
        final long size;
        final long localHeaderOffset;
        final int extraLength;

        CentralRecord(byte[] nameBytes, boolean stored, long crc, long compressedSize,
                      long size, long localHeaderOffset, int extraLength) {
            this.nameBytes = nameBytes;
            this.stored = stored;
            this.crc = crc;
            this.compressedSize = compressedSize;
            this.size = size;
            this.localHeaderOffset = localHeaderOffset;
            this.extraLength = extraLength;
        }
    }
}
