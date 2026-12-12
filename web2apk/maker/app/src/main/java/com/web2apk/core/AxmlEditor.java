package com.web2apk.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 直接改写编译后的二进制 AndroidManifest.xml（AXML）中的字面量字符串，
 * 用于替换 package 与 android:label，无需 aapt2。
 */
public final class AxmlEditor {

    private static final int CHUNK_STRING_POOL = 0x0001;
    private static final int CHUNK_XML_START_ELEMENT = 0x0102;
    private static final int UTF8_FLAG = 0x100;

    /** 模板工程使用的包名，manifest 中由它派生的名称需要一并替换 */
    public static final String TEMPLATE_PACKAGE = "com.web2apk.shell";

    private AxmlEditor() {
    }

    public static byte[] patch(byte[] xml, String appName, String packageName) throws IOException {
        if (xml == null || xml.length < 8) {
            throw new IOException("manifest 数据无效");
        }
        if (readShort(xml, 0) != 0x0003) {
            throw new IOException("不是合法的二进制 AndroidManifest.xml");
        }
        int rootSize = readInt(xml, 4);
        int poolStart = 8;
        if (readShort(xml, poolStart) != CHUNK_STRING_POOL) {
            throw new IOException("未找到字符串池");
        }
        int poolHeaderSize = readShort(xml, poolStart + 2);
        int poolSize = readInt(xml, poolStart + 4);
        int stringCount = readInt(xml, poolStart + 8);
        int styleCount = readInt(xml, poolStart + 12);
        int flags = readInt(xml, poolStart + 16);
        int stringsStart = readInt(xml, poolStart + 20);
        int stylesStart = poolHeaderSize >= 28 ? readInt(xml, poolStart + 24) : 0;
        boolean utf8 = (flags & UTF8_FLAG) != 0;

        List<String> strings = new ArrayList<>(stringCount);
        for (int i = 0; i < stringCount; i++) {
            int offset = readInt(xml, poolStart + poolHeaderSize + i * 4);
            int pos = poolStart + stringsStart + offset;
            strings.add(utf8 ? readUtf8(xml, pos) : readUtf16(xml, pos));
        }

        int packageIndex = -1;
        int labelIndex = -1;
        int pos = poolStart + poolSize;
        while (pos + 8 <= xml.length) {
            int type = readShort(xml, pos);
            int headerSize = readShort(xml, pos + 2);
            int size = readInt(xml, pos + 4);
            if (size <= 0) {
                break;
            }
            if (type == CHUNK_XML_START_ELEMENT) {
                int ext = pos + headerSize;
                int nameIndex = readInt(xml, ext + 4);
                int attributeStart = readShort(xml, ext + 8);
                int attributeSize = readShort(xml, ext + 10);
                int attributeCount = readShort(xml, ext + 12);
                String element = safeGet(strings, nameIndex);
                int attrBase = ext + attributeStart;
                for (int a = 0; a < attributeCount; a++) {
                    int attr = attrBase + a * attributeSize;
                    if (attr + 20 > xml.length) {
                        break;
                    }
                    int attrNameIndex = readInt(xml, attr + 4);
                    int rawValue = readInt(xml, attr + 8);
                    int dataType = xml[attr + 15] & 0xFF;
                    int data = readInt(xml, attr + 16);
                    int valueIndex = rawValue != -1 ? rawValue
                            : (dataType == 0x03 ? data : -1);
                    String attrName = safeGet(strings, attrNameIndex);
                    if ("manifest".equals(element) && "package".equals(attrName)) {
                        packageIndex = valueIndex;
                    } else if ("application".equals(element) && "label".equals(attrName)) {
                        labelIndex = valueIndex;
                    }
                }
            }
            pos += size;
        }

        if (packageIndex < 0 || packageIndex >= strings.size()) {
            throw new IOException("模板 manifest 缺少 package 字面量");
        }
        if (labelIndex < 0 || labelIndex >= strings.size()) {
            throw new IOException("模板 manifest 缺少 android:label 字面量");
        }

        strings.set(packageIndex, packageName);
        strings.set(labelIndex, appName);

        // 由模板包名派生的权限名 / provider authority 需一起替换，
        // 但组件类名（如 com.web2apk.shell.MainActivity）必须保持原样。
        for (int i = 0; i < strings.size(); i++) {
            String value = strings.get(i);
            if (value == null || value.isEmpty() || i == packageIndex || i == labelIndex) {
                continue;
            }
            if (value.startsWith(TEMPLATE_PACKAGE + ".") && !value.endsWith("MainActivity")) {
                strings.set(i, packageName + value.substring(TEMPLATE_PACKAGE.length()));
            } else if (value.equals(TEMPLATE_PACKAGE)) {
                strings.set(i, packageName);
            }
        }

        ByteArrayOutputStream blob = new ByteArrayOutputStream();
        int[] newOffsets = new int[stringCount];
        for (int i = 0; i < stringCount; i++) {
            newOffsets[i] = blob.size();
            byte[] encoded = utf8 ? encodeUtf8(strings.get(i)) : encodeUtf16(strings.get(i));
            blob.write(encoded, 0, encoded.length);
        }
        while (blob.size() % 4 != 0) {
            blob.write(0);
        }

        int newPoolHeaderSize = poolHeaderSize < 28 ? 28 : poolHeaderSize;
        int newStringsStart = newPoolHeaderSize + stringCount * 4;
        int newPoolSize = newStringsStart + blob.size() + (styleCount > 0 ? 0 : 0);

        ByteArrayOutputStream pool = new ByteArrayOutputStream(newPoolSize);
        writeShort(pool, CHUNK_STRING_POOL);
        writeShort(pool, newPoolHeaderSize);
        writeInt(pool, newPoolSize);
        writeInt(pool, stringCount);
        writeInt(pool, styleCount);
        writeInt(pool, flags & ~0x1);
        writeInt(pool, newStringsStart);
        writeInt(pool, 0);
        for (int i = 0; i < stringCount; i++) {
            writeInt(pool, newOffsets[i]);
        }
        byte[] blobBytes = blob.toByteArray();
        pool.write(blobBytes, 0, blobBytes.length);
        byte[] poolBytes = pool.toByteArray();

        int delta = poolBytes.length - poolSize;
        ByteArrayOutputStream out = new ByteArrayOutputStream(xml.length + delta);
        out.write(xml, 0, poolStart);
        out.write(poolBytes, 0, poolBytes.length);
        out.write(xml, poolStart + poolSize, xml.length - (poolStart + poolSize));
        byte[] result = out.toByteArray();
        writeInt(result, 4, rootSize + delta);
        // 清空未被使用的旧 stylesStart 影响（模板无 styles）
        if (stylesStart != 0 && styleCount == 0) {
            // 无样式数据，stylesStart 置 0 已在上方写入
        }
        return result;
    }

    private static String safeGet(List<String> list, int index) {
        return index >= 0 && index < list.size() ? list.get(index) : "";
    }

    private static int readShort(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8);
    }

    private static int readInt(byte[] data, int offset) {
        return (data[offset] & 0xFF)
                | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16)
                | ((data[offset + 3] & 0xFF) << 24);
    }

    private static void writeInt(byte[] data, int offset, int value) {
        data[offset] = (byte) value;
        data[offset + 1] = (byte) (value >>> 8);
        data[offset + 2] = (byte) (value >>> 16);
        data[offset + 3] = (byte) (value >>> 24);
    }

    private static void writeShort(ByteArrayOutputStream out, int value) {
        out.write(value & 0xFF);
        out.write((value >>> 8) & 0xFF);
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        out.write(value & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 24) & 0xFF);
    }

    private static String readUtf8(byte[] data, int pos) {
        int[] cursor = new int[]{pos};
        int utf16Length = readLength8(data, cursor);
        int byteLength = readLength8(data, cursor);
        String value = new String(data, cursor[0], byteLength, StandardCharsets.UTF_8);
        // utf16Length 仅用于校验长度，这里忽略
        return value;
    }

    private static int readLength8(byte[] data, int[] cursor) {
        int first = data[cursor[0]++] & 0xFF;
        if ((first & 0x80) != 0) {
            int second = data[cursor[0]++] & 0xFF;
            return ((first & 0x7F) << 8) | second;
        }
        return first;
    }

    private static String readUtf16(byte[] data, int pos) {
        int length = readShort(data, pos);
        int start = pos + 2;
        if ((length & 0x8000) != 0) {
            length = ((length & 0x7FFF) << 16) | readShort(data, pos + 2);
            start = pos + 4;
        }
        char[] chars = new char[length];
        for (int i = 0; i < length; i++) {
            chars[i] = (char) readShort(data, start + i * 2);
        }
        return new String(chars);
    }

    private static byte[] encodeUtf8(String value) {
        byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(utf8.length + 4);
        writeLength8(out, value.length());
        writeLength8(out, utf8.length);
        out.write(utf8, 0, utf8.length);
        out.write(0);
        return out.toByteArray();
    }

    private static void writeLength8(ByteArrayOutputStream out, int length) {
        if (length > 0x7F) {
            out.write(((length >>> 8) & 0x7F) | 0x80);
            out.write(length & 0xFF);
        } else {
            out.write(length);
        }
    }

    private static byte[] encodeUtf16(String value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(value.length() * 2 + 4);
        int length = value.length();
        if (length > 0x7FFF) {
            writeShort(out, ((length >>> 16) & 0x7FFF) | 0x8000);
            writeShort(out, length & 0xFFFF);
        } else {
            writeShort(out, length);
        }
        for (int i = 0; i < length; i++) {
            writeShort(out, value.charAt(i));
        }
        writeShort(out, 0);
        return out.toByteArray();
    }
}
