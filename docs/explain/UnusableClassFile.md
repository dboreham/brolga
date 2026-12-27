# UnusableClassFile

The program needs a class, and the class path file that should hold it cannot supply it: it isn't a readable class file, it cannot be read, or it declares another class than its path names. A class is loaded from the path its name maps to, with the same case, so `pkg.Name` comes from `pkg/Name.class`. Fix or replace the file, or move it to that path below a class path entry. A file like this that the program doesn't need is ignored.
