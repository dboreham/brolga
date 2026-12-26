# 0168: A move on macOS keeps the source when its resource fork does not arrive

- Status: adopted
- Date: 2026-12-22

## Decision

On macOS, a `Files.move` to another volume that can't bring the whole resource fork across fails with an `IOException`. The source stays as it was, and the copy at the target is removed. The JVM's move returns normally there and deletes the source.

Everything else a move or a copy keeps or drops follows the JVM:

- Between volumes the file flags and the access control list are dropped, and the creation time isn't copied. Within a volume a move keeps all three.
- Extended attributes that can't be copied are dropped without an exception. The quarantine attribute is kept.
- `Files.copy` with `COPY_ATTRIBUTES` can lose a resource fork without an exception, because its source is still there.

## Context

A resource fork is a second stream of data that a file on macOS can have. Some old files hold their only content in it. The system shows it as the extended attribute `com.apple.ResourceFork`, so code that copies attributes as well as it can treats it as something it may lose. Issue 549 brings file copies to macOS.

The documentation allows both behaviours. It says that an implementation may attempt to copy other file attributes "but is not required to fail if the file attributes cannot be copied" (`java.nio.file.Files.move`).

## Evidence

Issue 549 has the programs and their output, from one Mac with OpenJDK 25.0.5.1, macOS 27.2 and an M5 Ultra. Nothing ran on macOS 15.

- A file with a resource fork of 8 MB was moved to an HFS+ volume of 4 MB. `Files.move` returned normally, the source was gone, and the fork hadn't arrived. This happened in two runs of two.
- A fork of 3,000 bytes arrived in every move, and in every copy with `COPY_ATTRIBUTES`, to APFS and to FAT.
- `fcopyfile` with `COPYFILE_XATTR` carries the fork.
- On a full HFS+ volume `fsetxattr` returns 0 for a part that it didn't store, and so does `fsync` afterwards. A later part that fits leaves a hole and the right size. On a full APFS volume, a part that arrived can't always be removed. So the runtime copies the fork in one call and reads the size back.
- One call reads or writes at most 2,147,483,647 bytes and doesn't say that it left out the rest. So a move of a larger fork fails and keeps its source.
- macOS refuses a fork of 5 bytes on ExFAT and FAT with `EINVAL` and takes one of 286. Such a move fails and keeps its source, where the JVM loses the fork without an exception.
- `rmdir` on macOS removes a folder that holds only names that start with `._`, together with those files, and reports no error. The five volumes tried all did so.

## What is given up

A program that moves such a file between volumes gets an exception where the JVM reports success. The check costs at least one more call for each file moved between volumes.

ExFAT and FAT can't refuse to replace a file in a rename, so the last step of a move there is a plain rename. A file that another process creates between the check and the rename is replaced. The same holds on Linux file systems without that flag (decision 0146).

## What would reopen it

A JVM that reports the loss, whose exception we'd then match, or a file system on which the fork can't be read back after it was written.
