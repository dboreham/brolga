# SocketsUnsupported

The program uses a socket, and the build is for a system on which sockets do not work yet. They work on Linux; a build for macOS refuses them.

Build for Linux, or run on a JVM.

A check without `--main` does not name it, because nothing says there that the program opens a socket.
