# 0105: The file tree walker is written here, not imported from TeaVM

- Status: adopted (an exception to "start from TeaVM")
- Date: 2026-12-12

## Decision

`Files.walkFileTree` and `Files.find` run on a walker written for this project (`TreeWalk`). The visitor and result types (`FileVisitor`, `FileVisitResult`, `SimpleFileVisitor`, `BasicFileAttributes`) are imported from TeaVM and edited visibly.

## Context

Issue 179 adds tree walks, attribute views, POSIX permissions, owners and links. The pinned TeaVM checkout has a `walkFileTree` and no `find`.

## Evidence

- TeaVM's walker takes the `FileVisitOption` set and ignores it, so it always follows symbolic links. It has no loop detection, so a link to an ancestor recurses until the stack is exhausted, and it is recursive. A visitor that deletes turns the first into deleted files outside the tree. It also reads attributes through a provider layer this library does not have.
- Each behaviour of the walker here was settled from the API documentation, probes on JDK 25.0.5.1 and `strace` of the JVM, recorded in the issue's report. No OpenJDK source was read.
- One adversarial review traced the link, loop and `FileVisitResult` decisions and the system calls for chmod, chown and times against JVM probes. It found no way for a program that is correct on the JVM to delete, chmod or chown outside its tree. Its one defect, a link whose target cannot be read being reported as a failure, is fixed with a fixture.
- Four differential fixtures cover a FIFO, links, loops, unreadable directories, odd names, and a deleting visitor with and without `FOLLOW_LINKS`.

## What is given up

- A directory is read whole before any entry is visited. When a read fails part way, `postVisitDirectory` receives the error, as on the JVM, but no entry of that directory is visited. The JVM visits those it read before the failure. This is on the status row.
- Not verified: behaviour as root, user and group ids with no name, special file systems.
- A directory swapped for a link between the attribute read and the listing is followed, as on the JVM.

## What would reopen it

TeaVM gaining a walker that honours the options and detects loops, or a program that needs the entries read before a listing error.
