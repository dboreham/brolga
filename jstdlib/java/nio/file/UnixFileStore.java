package java.nio.file;

import java.io.IOException;
import brolga.internal.NativeFiles;

final class UnixFileStore extends FileStore {
    private final String mount;
    private final String name;
    private final String type;
    private final boolean readOnly;
    private final long device;

    /** {@code device} is the device number of a file in the store. */
    UnixFileStore(String mount, String name, String type, boolean readOnly, long device) {
        this.mount = mount;
        this.name = name;
        this.type = type;
        this.readOnly = readOnly;
        this.device = device;
    }

    /** The mount point, then the device in brackets, as the JVM prints a store. */
    @Override
    public String toString() {
        return mount + " (" + name + ")";
    }

    /**
     * Two stores are equal with one mount point and one device number. A device can be mounted at two
     * places, and two devices of the same name at one place, one over the other.
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof UnixFileStore store && mount.equals(store.mount) && device == store.device;
    }

    @Override
    public int hashCode() {
        return 31 * mount.hashCode() + Long.hashCode(device);
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String type() {
        return type;
    }

    @Override
    public boolean isReadOnly() {
        return readOnly;
    }

    @Override
    public long getUsableSpace() throws IOException {
        long bytes = NativeFiles.usableSpace(NativeFiles.path(mount));
        if (bytes < 0) {
            throw NativeFiles.nioException((int) -bytes, mount, null);
        }
        return bytes;
    }
}
