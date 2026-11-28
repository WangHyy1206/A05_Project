package kvdb.core;

/**
 * Một entry trong index: trỏ tới vị trí record trên đĩa.
 *
 * @param offset vị trí byte đầu record trong file log
 * @param length tổng chiều dài record (CRC + header + key + value)
 */
public record Entry(long offset, int length) {}
