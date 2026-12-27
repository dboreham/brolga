/*
 *  Copyright 2017 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TFile to java.io.File,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */

package java.io;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import brolga.internal.FileUris;
import brolga.internal.NativeFiles;
import brolga.internal.RealPaths;
import brolga.internal.StartDirectory;
import brolga.internal.StartupProperties;

public class File implements Serializable, Comparable<File> {
    private String path;

    public static final char separatorChar = '/';
    public static final String separator = "/";
    public static final char pathSeparatorChar = ':';
    public static final String pathSeparator = ":";

    public File(File dir, String name) {
        Objects.requireNonNull(name);
        path = dir == null ? fixSlashes(name) : calculatePath(dir.getPath(), name);
    }

    public File(String path) {
        Objects.requireNonNull(path);
        this.path = fixSlashes(path);
    }

    public File(String dir, String name) {
        Objects.requireNonNull(name);
        path = dir == null ? fixSlashes(name) : calculatePath(dir, name);
    }

    public File(URI uri) {
        if (!uri.isAbsolute()) {
            throw new IllegalArgumentException("URI is not absolute");
        }
        if (uri.isOpaque()) {
            throw new IllegalArgumentException("URI is not hierarchical");
        }
        if (!uri.getScheme().equalsIgnoreCase("file")) {
            throw new IllegalArgumentException("URI scheme is not \"file\"");
        }
        path = fixSlashes(FileUris.path(uri));
    }

    /** A path holding NUL names no file; the JVM fails every operation on it. */
    final boolean isInvalid() {
        return path.indexOf('\0') >= 0;
    }

    /** The bytes queries use. The empty path names the working directory for them. */
    private byte[] queryPath() {
        return NativeFiles.path(path.isEmpty() ? "." : path);
    }

    private long[] stat() {
        if (isInvalid()) {
            return null;
        }
        long[] out = new long[3];
        return NativeFiles.stat(queryPath(), 1, out) == 0 ? out : null;
    }

    private boolean access(int mode) {
        return !isInvalid() && NativeFiles.access(queryPath(), mode) == 0;
    }

    public boolean canRead() {
        return access(NativeFiles.ACCESS_READ);
    }

    public boolean canWrite() {
        return access(NativeFiles.ACCESS_WRITE);
    }

    public boolean canExecute() {
        return access(NativeFiles.ACCESS_EXECUTE);
    }

    @Override
    public int compareTo(File o) {
        return path.compareTo(o.path);
    }

    public String getPath() {
        return path;
    }

    public String getName() {
        int separatorIndex = path.lastIndexOf(separator);
        return separatorIndex < 0 ? path : path.substring(separatorIndex + 1, path.length());
    }

    public String getAbsolutePath() {
        if (isAbsolute()) {
            return path;
        }
        // brolgac: the folder the program started in, whatever user.dir says now.
        String userdir = StartDirectory.path();
        if (path.isEmpty()) {
            return userdir;
        }
        return userdir.endsWith(separator) ? userdir + path : userdir + separator + path;
    }

    public File getAbsoluteFile() {
        return new File(getAbsolutePath());
    }

    // brolgac: canonical paths and renameTo, which TeaVM's File lacks.

    /** The absolute path with links resolved where the path exists; see {@link RealPaths#canonical}. */
    public String getCanonicalPath() throws IOException {
        if (isInvalid()) {
            throw new IOException("Invalid file path");
        }
        return NativeFiles.composed(RealPaths.canonical(getAbsolutePath()));
    }

    public File getCanonicalFile() throws IOException {
        return new File(getCanonicalPath());
    }

    public boolean renameTo(File dest) {
        Objects.requireNonNull(dest);
        return !isInvalid() && !dest.isInvalid()
                && NativeFiles.rename(queryPath(), dest.queryPath(), 1) == 0;
    }

    public boolean isAbsolute() {
        return !path.isEmpty() && path.charAt(0) == separatorChar;
    }

    public boolean isDirectory() {
        long[] st = stat();
        return st != null && st[NativeFiles.STAT_KIND] == NativeFiles.KIND_DIRECTORY;
    }

    public boolean isHidden() {
        return getName().startsWith(".");
    }

    public boolean isFile() {
        long[] st = stat();
        return st != null && st[NativeFiles.STAT_KIND] == NativeFiles.KIND_FILE;
    }

    public String getParent() {
        int length = path.length();
        int index = path.lastIndexOf(separatorChar);
        if (index == -1 || path.charAt(length - 1) == separatorChar) {
            return null;
        }
        if (path.indexOf(separatorChar) == index && (isAbsolute() || index == 0)) {
            return path.substring(0, index + 1);
        }
        return path.substring(0, index);
    }

    public File getParentFile() {
        String path = getParent();
        return path != null ? new File(getParent()) : null;
    }

    public static File[] listRoots() {
        return new File[] { new File("/") };
    }

    public String[] list() {
        if (isInvalid()) {
            return null;
        }
        return NativeFiles.composed(path, NativeFiles.list(queryPath(), new int[1]));
    }

    public String[] list(FilenameFilter filter) {
        String[] result = list();
        if (result == null) {
            return null;
        }
        int j = 0;
        for (String name : result) {
            if (filter == null || filter.accept(this, name)) {
                result[j++] = name;
            }
        }
        if (j < result.length) {
            result = Arrays.copyOf(result, j);
        }
        return result;
    }

    public File[] listFiles() {
        String[] entries = list();
        if (entries == null) {
            return null;
        }
        File[] files = new File[entries.length];
        for (int i = 0; i < entries.length; ++i) {
            files[i] = new File(this, entries[i]);
        }

        return files;
    }

    public File[] listFiles(FileFilter filter) {
        File[] result = listFiles();
        if (result == null) {
            return null;
        }
        int j = 0;
        for (File file : result) {
            if (filter == null || filter.accept(file)) {
                result[j++] = file;
            }
        }
        if (j < result.length) {
            result = Arrays.copyOf(result, j);
        }
        return result;
    }

    public File[] listFiles(FilenameFilter filter) {
        File[] result = listFiles();
        if (result == null) {
            return null;
        }
        int j = 0;
        for (File file : result) {
            if (filter == null || filter.accept(this, file.getName())) {
                result[j++] = file;
            }
        }
        if (j < result.length) {
            result = Arrays.copyOf(result, j);
        }
        return result;
    }

    public boolean exists() {
        return stat() != null;
    }

    public long lastModified() {
        long[] st = stat();
        return st != null ? st[NativeFiles.STAT_MODIFIED] : 0;
    }

    public boolean setLastModified(long time) {
        if (time < 0) {
            throw new IllegalArgumentException("Negative time");
        }
        if (isInvalid()) {
            return false;
        }
        long[] times = {time / 1000, time % 1000 * 1_000_000, 0, 0};
        return NativeFiles.setTimes(queryPath(), NativeFiles.TIMES_MODIFIED, times) == 0;
    }

    private boolean setPermission(int bits, boolean enable, boolean ownerOnly) {
        if (isInvalid()) {
            return false;
        }
        long[] attributes = new long[NativeFiles.ATTR_SLOTS];
        if (NativeFiles.attributes(queryPath(), 1, attributes) < 0) {
            return false;
        }
        int mask = ownerOnly ? bits & 0700 : bits;
        int mode = (int) attributes[NativeFiles.ATTR_MODE];
        mode = enable ? mode | mask : mode & ~mask;
        return NativeFiles.chmod(queryPath(), mode, 0) == 0;
    }

    public boolean setReadOnly() {
        return setPermission(0222, false, false);
    }

    public boolean setWritable(boolean writable, boolean ownerOnly) {
        return setPermission(0222, writable, ownerOnly);
    }

    public boolean setWritable(boolean writable) {
        return setWritable(writable, true);
    }

    public boolean setReadable(boolean readable, boolean ownerOnly) {
        return setPermission(0444, readable, ownerOnly);
    }

    public boolean setReadable(boolean readable) {
        return setReadable(readable, true);
    }

    public boolean setExecutable(boolean executable, boolean ownerOnly) {
        return setPermission(0111, executable, ownerOnly);
    }

    public boolean setExecutable(boolean executable) {
        return setExecutable(executable, true);
    }

    public static File createTempFile(String prefix, String suffix) throws IOException {
        return createTempFile(prefix, suffix, null);
    }

    public static File createTempFile(String prefix, String suffix, File directory) throws IOException {
        if (prefix.length() < 3) {
            throw new IllegalArgumentException("Prefix string \"" + prefix
                    + "\" too short: length must be at least 3");
        }
        Path dir = directory == null ? Path.of(StartupProperties.temporaryDirectory()) : directory.toPath();
        return Files.createTempFile(dir, prefix, suffix == null ? ".tmp" : suffix).toFile();
    }

    public void deleteOnExit() {
        if (!isInvalid()) {
            brolga.internal.DeleteOnExit.add(path);
        }
    }

    public long length() {
        long[] st = stat();
        return st != null ? st[NativeFiles.STAT_SIZE] : 0;
    }

    public boolean createNewFile() throws IOException {
        if (isInvalid()) {
            throw new IOException("Invalid file path");
        }
        int fd = NativeFiles.open(NativeFiles.path(path),
                NativeFiles.READ | NativeFiles.WRITE | NativeFiles.CREATE_NEW);
        if (fd == -NativeFiles.EEXIST) {
            return false;
        }
        if (fd < 0) {
            throw new IOException(NativeFiles.message(-fd));
        }
        NativeFiles.close(fd);
        return true;
    }

    public boolean mkdir() {
        return !isInvalid() && NativeFiles.mkdir(queryPath()) == 0;
    }

    public boolean mkdirs() {
        if (exists()) {
            return false;
        }
        String target;
        try {
            target = getCanonicalPath();
        } catch (IOException e) {
            return false;
        }
        // From the root down, try every ancestor. One that exists refuses, which is no failure.
        for (int slash = target.indexOf(separatorChar, 1); slash > 0;
                slash = target.indexOf(separatorChar, slash + 1)) {
            new File(target.substring(0, slash)).mkdir();
        }
        return new File(target).mkdir();
    }

    public boolean delete() {
        if (isInvalid()) {
            return false;
        }
        byte[] bytes = queryPath();
        int rc = NativeFiles.remove(bytes, 0);
        if (rc == -NativeFiles.EISDIR) {
            rc = NativeFiles.remove(bytes, 1);
        }
        return rc == 0;
    }

    /** The {@code file:} URI of the absolute path, ending in {@code /} when it names a directory. */
    public URI toURI() {
        File absolute = getAbsoluteFile();
        String name = absolute.path;
        if (absolute.isDirectory() && !name.endsWith(separator)) {
            name += separator;
        }
        try {
            return new URI("file", null, name, null);
        } catch (URISyntaxException e) {
            throw new AssertionError(e);
        }
    }

    /** Nothing is escaped, as the documentation of this deprecated method warns. */
    @Deprecated
    public URL toURL() throws MalformedURLException {
        File absolute = getAbsoluteFile();
        String name = absolute.path;
        if (absolute.isDirectory() && !name.endsWith(separator)) {
            name += separator;
        }
        return new URL("file", "", name);
    }

    public Path toPath() {
        return Path.of(path);
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof File other && path.equals(other.path);
    }

    @Override
    public int hashCode() {
        return path.hashCode() ^ 1234321;
    }

    @Override
    public String toString() {
        return path;
    }

    private static String fixSlashes(String origPath) {
        int length = origPath.length();
        int newLength = 0;

        boolean foundSlash = false;
        char[] newPath = origPath.toCharArray();
        for (int i = 0; i < length; i++) {
            char pathChar = newPath[i];
            if (pathChar == '/' || pathChar == separatorChar) {
                if (!foundSlash || i == 0) {
                    newPath[newLength++] = separatorChar;
                    foundSlash = true;
                }
            } else {
                newPath[newLength++] = pathChar;
                foundSlash = false;
            }
        }
        if (foundSlash && (newLength > 1 || newPath[0] != '/')) {
            newLength--;
        }

        return new String(newPath, 0, newLength);
    }

    private static String calculatePath(String dirPath, String name) {
        dirPath = fixSlashes(dirPath);
        if (!name.isEmpty() || dirPath.isEmpty()) {
            name = fixSlashes(name);

            int separatorIndex = 0;
            while (separatorIndex < name.length() && name.charAt(separatorIndex) == separatorChar) {
                separatorIndex++;
            }
            if (separatorIndex > 0) {
                name = name.substring(separatorIndex);
            }

            if (!dirPath.isEmpty() && dirPath.charAt(dirPath.length() - 1) == separatorChar) {
                return dirPath + name;
            }
            return dirPath + separatorChar + name;
        }

        return dirPath;
    }
}
