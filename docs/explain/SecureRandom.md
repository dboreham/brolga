# SecureRandom

This library has `SecureRandom`, without the security provider framework and without parameters.

Ask for the algorithm by name and fill an array. Every byte comes from the kernel, so no seed and no parameters are needed. In place of `getProvider()` and `getParameters()`, `getAlgorithm()` names what was asked for. `SHA1PRNG` is refused: a program that needs one stream from one seed needs a JVM, and a program that needs random bytes can use `new SecureRandom()`.

```java
static void exampleSecureRandom() throws Exception {
    byte[] key = new byte[16];
    SecureRandom random = SecureRandom.getInstance("NativePRNG");
    random.nextBytes(key);
    System.out.println(key.length + " " + random.getAlgorithm());
}
```
