package java.io;

import brolga.internal.StandardDescriptors;

/** A shared operating-system file descriptor. */
public final class FileDescriptor {
    public static final FileDescriptor in = new FileDescriptor(0);
    public static final FileDescriptor out = new FileDescriptor(1);
    public static final FileDescriptor err = new FileDescriptor(2);

    private int number;

    public FileDescriptor() {
        this(-1);
    }

    FileDescriptor(int number) {
        this.number = number;
    }

    int number() {
        return number;
    }

    /** Takes the number for closing: -1 when there is nothing left to close. */
    int take() {
        int value = valid() ? number : -1;
        number = -1;
        if (value >= 0) {
            StandardDescriptors.markClosed(value);
        }
        return value;
    }

    public boolean valid() {
        return number >= 0 && !StandardDescriptors.isClosed(number);
    }
}
