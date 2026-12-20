package enyo.linux;

/**
 * Control flags for {@code Descriptor#lseek(long,Whence)}.
 */
public enum Whence {
    /**
     * Seek relative to the start of the file (absolute positioning).
     */
    SEEK_SET,
    /**
     * Seek relative to the current position.
     */
    SEEK_CUR,
    /**
     * Seek relative to the end of the file.
     */
    SEEK_END,
    /**
     * Seek to the start the next data extent after the specified file offset.
     */
    SEEK_DATA,
    /**
     * Seek to the start the next non-data extent (hole) after the
     * specified file offset.
     */
    SEEK_HOLE,
}
