# FileSystem

This library has common file operations but lacks `File.toURL`, which returns a `java.net.URL`.

For a file’s address, `File.toURI` or `Path.toUri` gives it as a `URI`. Code that requires a `URL` needs a JVM.
