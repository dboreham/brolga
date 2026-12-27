# FileSystem

This library has common file operations but lacks parts of the file system API, such as `RandomAccessFile.getFD`.

`Files` reads and writes a file by its `Path`. Code that requires the missing member needs a JVM.
