package kvdb.core;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit test cho RecordCodec: encode/decode, CRC bit-flip, UTF-8 tiếng Việt,
 * giá trị rỗng, tombstone, file header và các ràng buộc kích thước.
 */
class RecordCodecTest {

    @Test
    void fileHeaderRoundTripAndValidation() {
        byte[] header = RecordCodec.encodeFileHeader();
        assertEquals(RecordCodec.FILE_HEADER_SIZE, header.length);
        assertTrue(RecordCodec.isValidFileHeader(header));

        // Hỏng magic byte
        byte[] badMagic = header.clone();
        badMagic[0] = 'X';
        assertFalse(RecordCodec.isValidFileHeader(badMagic));

        // Sai version
        byte[] badVer = header.clone();
        badVer[7] = 2;
        assertFalse(RecordCodec.isValidFileHeader(badVer));

        // Quá ngắn hoặc null
        assertFalse(RecordCodec.isValidFileHeader(new byte[4]));
        assertFalse(RecordCodec.isValidFileHeader(null));
    }

    @Test
    void encodeDecodePutAndDelete() {
        byte[] putRaw = RecordCodec.encode(RecordCodec.TYPE_PUT, "item:01", "123");
        RecordCodec.DecodedRecord putRec = RecordCodec.decode(putRaw);
        assertTrue(putRec.crcOk());
        assertEquals(RecordCodec.TYPE_PUT, putRec.type());
        assertEquals("item:01", putRec.key());
        assertEquals("123", putRec.value());
        assertEquals(putRaw.length, putRec.length());

        byte[] delRaw = RecordCodec.encode(RecordCodec.TYPE_DELETE, "item:01", null);
        RecordCodec.DecodedRecord delRec = RecordCodec.decode(delRaw);
        assertTrue(delRec.crcOk());
        assertEquals(RecordCodec.TYPE_DELETE, delRec.type());
        assertEquals("item:01", delRec.key());
        assertEquals("", delRec.value());
        assertEquals(delRaw.length, delRec.length());
    }

    @Test
    void emptyValueAllowedForPut() {
        byte[] raw = RecordCodec.encode(RecordCodec.TYPE_PUT, "flag", "");
        RecordCodec.DecodedRecord rec = RecordCodec.decode(raw);
        assertTrue(rec.crcOk());
        assertEquals(RecordCodec.TYPE_PUT, rec.type());
        assertEquals("flag", rec.key());
        assertEquals("", rec.value());
    }

    @Test
    void utf8VietnameseCharacters() {
        String key = "sản_phẩm:01_đặc_biệt";
        String val = "Cà phê sữa đá — 25.000đ (mới)";
        byte[] raw = RecordCodec.encode(RecordCodec.TYPE_PUT, key, val);

        // Chiều dài phải tính theo byte UTF-8 chứ không phải String.length()
        int expectedBytes = RecordCodec.RECORD_HEADER_SIZE
                + key.getBytes(StandardCharsets.UTF_8).length
                + val.getBytes(StandardCharsets.UTF_8).length;
        assertEquals(expectedBytes, raw.length);

        RecordCodec.DecodedRecord rec = RecordCodec.decode(raw);
        assertTrue(rec.crcOk());
        assertEquals(key, rec.key());
        assertEquals(val, rec.value());
    }

    @Test
    void bitFlipAtAnyPositionFailsCrc() {
        byte[] raw = RecordCodec.encode(RecordCodec.TYPE_PUT, "alpha", "hello-world");

        // Lật 1 bit ở mọi vị trí byte (từ CRC, type, keyLen, valLen, key đến value)
        for (int i = 0; i < raw.length; i++) {
            byte[] corrupted = raw.clone();
            corrupted[i] ^= 0x01;
            RecordCodec.DecodedRecord rec = RecordCodec.decode(corrupted);
            assertFalse(rec.crcOk(), "Bit flip at byte " + i + " must fail CRC or validation");
        }
    }

    @Test
    void truncatedBufferFailsDecodeGracefully() {
        byte[] raw = RecordCodec.encode(RecordCodec.TYPE_PUT, "key", "value");
        byte[] truncated = new byte[raw.length - 1];
        System.arraycopy(raw, 0, truncated, 0, truncated.length);

        RecordCodec.DecodedRecord rec = RecordCodec.decode(truncated);
        assertFalse(rec.crcOk());

        assertFalse(RecordCodec.decode(new byte[5]).crcOk());
        assertFalse(RecordCodec.decode(null).crcOk());
    }

    @Test
    void validationRejectsInvalidInputs() {
        assertThrows(IllegalArgumentException.class,
                () -> RecordCodec.encode(RecordCodec.TYPE_PUT, "", "v"));
        assertThrows(IllegalArgumentException.class,
                () -> RecordCodec.encode(RecordCodec.TYPE_PUT, null, "v"));
        assertThrows(IllegalArgumentException.class,
                () -> RecordCodec.encode(RecordCodec.TYPE_PUT, "k", null));
        assertThrows(IllegalArgumentException.class,
                () -> RecordCodec.encode((byte) 99, "k", "v"));

        // Key vượt quá 64 KB
        String hugeKey = "a".repeat(RecordCodec.MAX_KEY_BYTES + 1);
        assertThrows(IllegalArgumentException.class,
                () -> RecordCodec.encode(RecordCodec.TYPE_PUT, hugeKey, "v"));

        // Value vượt quá 16 MB
        String hugeVal = "b".repeat(RecordCodec.MAX_VAL_BYTES + 1);
        assertThrows(IllegalArgumentException.class,
                () -> RecordCodec.encode(RecordCodec.TYPE_PUT, "k", hugeVal));
    }
}
