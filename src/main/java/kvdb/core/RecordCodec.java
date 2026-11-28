package kvdb.core;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/**
 * Mã hóa và giải mã header file và record nhị phân cho append-only log.
 *
 * <p>Định dạng File Header (8 bytes):
 * <pre>[magic: 4B "KVDB"][version: 4B big-endian int = 1]</pre>
 *
 * <p>Định dạng Record (tối thiểu 13 bytes):
 * <pre>[CRC32: 4B][type: 1B][keyLen: 4B][valLen: 4B][key: keyLen B][value: valLen B]</pre>
 * CRC32 phủ toàn bộ bytes sau trường CRC (từ {@code type} đến hết {@code value}).
 */
public final class RecordCodec {

    public static final byte[] MAGIC = new byte[]{'K', 'V', 'D', 'B'};
    public static final int VERSION = 1;
    public static final int FILE_HEADER_SIZE = 8;

    public static final byte TYPE_PUT = 1;
    public static final byte TYPE_DELETE = 2;

    /** Header của mỗi record: CRC32 (4) + type (1) + keyLen (4) + valLen (4) = 13 bytes. */
    public static final int RECORD_HEADER_SIZE = 13;

    public static final int MAX_KEY_BYTES = 64 * 1024;          // 64 KB
    public static final int MAX_VAL_BYTES = 16 * 1024 * 1024;   // 16 MB

    private RecordCodec() {}

    /**
     * Kết quả giải mã một record từ buffer.
     *
     * @param type    TYPE_PUT (1) hoặc TYPE_DELETE (2)
     * @param key     khóa UTF-8
     * @param value   giá trị UTF-8 (rỗng "" nếu là tombstone hoặc giá trị rỗng)
     * @param crcOk   true nếu CRC32 khớp, false nếu dữ liệu bị hỏng
     * @param length  tổng chiều dài record tính bằng byte
     */
    public record DecodedRecord(byte type, String key, String value, boolean crcOk, int length) {}

    /**
     * Tạo 8 bytes file header: "KVDB" + version (1).
     */
    public static byte[] encodeFileHeader() {
        ByteBuffer buf = ByteBuffer.allocate(FILE_HEADER_SIZE);
        buf.put(MAGIC);
        buf.putInt(VERSION);
        return buf.array();
    }

    /**
     * Kiểm tra 8 bytes file header có hợp lệ không.
     */
    public static boolean isValidFileHeader(byte[] header) {
        if (header == null || header.length < FILE_HEADER_SIZE) {
            return false;
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (header[i] != MAGIC[i]) {
                return false;
            }
        }
        int version = ByteBuffer.wrap(header, 4, 4).getInt();
        return version == VERSION;
    }

    /**
     * Mã hóa một record PUT hoặc DELETE thành mảng byte hoàn chỉnh kèm CRC32.
     */
    public static byte[] encode(byte type, String key, String value) {
        if (type != TYPE_PUT && type != TYPE_DELETE) {
            throw new IllegalArgumentException("Invalid record type: " + type);
        }
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("Key must not be null or empty");
        }
        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length > MAX_KEY_BYTES) {
            throw new IllegalArgumentException("Key exceeds max size of " + MAX_KEY_BYTES + " bytes");
        }

        byte[] valBytes;
        if (type == TYPE_DELETE) {
            valBytes = new byte[0];
        } else {
            if (value == null) {
                throw new IllegalArgumentException("PUT value must not be null (use empty string \"\" instead)");
            }
            valBytes = value.getBytes(StandardCharsets.UTF_8);
            if (valBytes.length > MAX_VAL_BYTES) {
                throw new IllegalArgumentException("Value exceeds max size of " + MAX_VAL_BYTES + " bytes");
            }
        }

        int totalLen = RECORD_HEADER_SIZE + keyBytes.length + valBytes.length;
        ByteBuffer buf = ByteBuffer.allocate(totalLen);

        // Để trống 4 byte đầu cho CRC32
        buf.position(4);
        buf.put(type);
        buf.putInt(keyBytes.length);
        buf.putInt(valBytes.length);
        buf.put(keyBytes);
        buf.put(valBytes);

        byte[] raw = buf.array();
        int crc = computeCrc32(raw, 4, totalLen - 4);
        buf.putInt(0, crc);
        return raw;
    }

    /**
     * Giải mã một record từ mảng byte hoàn chỉnh (đã biết độ dài).
     * Nếu dữ liệu hỏng (CRC sai, type lạ, hoặc chiều dài không khớp), trả về
     * {@code crcOk = false} thay vì ném ngoại lệ OOM/IndexOutOfBounds khi đọc file hỏng.
     */
    public static DecodedRecord decode(byte[] raw) {
        if (raw == null || raw.length < RECORD_HEADER_SIZE) {
            return new DecodedRecord((byte) 0, "", "", false, raw == null ? 0 : raw.length);
        }
        ByteBuffer buf = ByteBuffer.wrap(raw);
        int expectedCrc = buf.getInt();
        byte type = buf.get();
        int keyLen = buf.getInt();
        int valLen = buf.getInt();

        // Kiểm tra ràng buộc kích thước trước khi đọc payload
        if (keyLen <= 0 || keyLen > MAX_KEY_BYTES || valLen < 0 || valLen > MAX_VAL_BYTES) {
            return new DecodedRecord(type, "", "", false, raw.length);
        }
        long expectedTotal = (long) RECORD_HEADER_SIZE + keyLen + valLen;
        if (expectedTotal != raw.length) {
            return new DecodedRecord(type, "", "", false, raw.length);
        }
        if (type != TYPE_PUT && type != TYPE_DELETE) {
            return new DecodedRecord(type, "", "", false, raw.length);
        }
        if (type == TYPE_DELETE && valLen != 0) {
            return new DecodedRecord(type, "", "", false, raw.length);
        }

        int actualCrc = computeCrc32(raw, 4, raw.length - 4);
        boolean crcOk = (expectedCrc == actualCrc);
        if (!crcOk) {
            return new DecodedRecord(type, "", "", false, raw.length);
        }

        String key = new String(raw, RECORD_HEADER_SIZE, keyLen, StandardCharsets.UTF_8);
        String val = valLen == 0
                ? ""
                : new String(raw, RECORD_HEADER_SIZE + keyLen, valLen, StandardCharsets.UTF_8);

        return new DecodedRecord(type, key, val, true, raw.length);
    }

    /**
     * Tính CRC32 cho một đoạn mảng byte, ép về int 32-bit.
     */
    public static int computeCrc32(byte[] data, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(data, offset, length);
        return (int) crc.getValue();
    }
}
