Read `docs/SPEC.md` sections 4 and 7 ONLY (do not survey the rest of the repo; at most 5 files may be read). Then implement the vault crypto core.

Files to create (exactly these, nothing else):

1. `app/src/main/kotlin/com/mymd/app/crypto/VaultCrypto.kt` — pure Kotlin/JVM, no android.* imports.
2. `app/src/main/kotlin/com/mymd/app/crypto/VaultReader.kt` — pure Kotlin/JVM.
3. `app/src/test/kotlin/com/mymd/app/crypto/VaultCryptoTest.kt`
4. `app/src/test/kotlin/com/mymd/app/crypto/KeyTextTest.kt`

API contract (later code and the UI are written against it, do not rename):

```kotlin
package com.mymd.app.crypto

data class VaultMeta(val name: String, val mime: String, val addedAt: Long)

class WrongCredentialsException(message: String = "wrong key or password") : Exception(message)
class CorruptVaultException(message: String = "vault blob is corrupt") : Exception(message)

object VaultCrypto {
    const val DEFAULT_CHUNK_SIZE = 1 * 1024 * 1024

    fun newMasterKey(): ByteArray                       // 32 random bytes
    fun encodeKeyText(master: ByteArray): String        // "MYMD-KEY-1:" + Base64 + "\n"
    fun decodeKeyText(text: String): ByteArray?         // null when malformed
    fun deriveKek(master: ByteArray, password: CharArray): ByteArray   // HKDF-SHA256, salt "MyMD|vault|v1", info "wrap|"+password utf8, 32 bytes

    fun seal(input: InputStream, plainSize: Long, target: File, kek: ByteArray,
             meta: VaultMeta, chunkSize: Int = DEFAULT_CHUNK_SIZE)

    // header parsing is public so VaultReader and tests can use it
    fun readHeader(file: File): BlobHeader
    fun unwrapFileKey(header: BlobHeader, kek: ByteArray): ByteArray   // throws WrongCredentialsException
    fun openMeta(header: BlobHeader, fileKey: ByteArray): VaultMeta    // throws CorruptVaultException
    fun decryptChunk(header: BlobHeader, fileKey: ByteArray, index: Int,
                     cipher: ByteArray, len: Int): ByteArray
}

data class BlobHeader(
    val version: Int, val chunkSize: Int, val plainSize: Long, val metaLen: Int,
    val nonceBase: ByteArray, val wrappedKey: ByteArray, val metaCipher: ByteArray,
    val dataOffset: Long,
) { val chunkCount: Int get() = ... }
```

`VaultReader(var file: File, kek: ByteArray) : Closeable` with:
- `val meta: VaultMeta`, `val plainSize: Long`, `val fileKey: ByteArray` (copy)
- `fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int` returns -1 at EOF,
  supports any position, decrypts chunk by chunk, caches up to 4 recent chunks.
- `override fun close()` zeroes key material and the cache.

Hard requirements:
- Blob byte layout exactly as SPEC §4.2 (little-endian numbers, 52-byte fixed prefix + 60-byte wrapped key + 12-byte meta nonce length? — follow the table: meta nonce is 12 bytes derived as nonceBase + 0xFFFFFFFE, NOT stored separately; total fixed prefix is 100 bytes as the table says: 4+1+1+2+8+4+8+60+12 = wait, verify arithmetic yourself and make readHeader agree with seal).
- Nonces: 8-byte nonceBase + 4-byte BE index; 0xFFFFFFFF wraps the file key, 0xFFFFFFFE encrypts the meta, data chunks use index 0,1,2…
- AES-256-GCM, 16-byte tag appended to ciphertext, 128-bit tag.
- AAD for data chunks: "MYMD" + version byte + chunk index (4 bytes BE). AAD for wrapped key: "MYMD"+"KEY". AAD for meta: "MYMD"+"META".
- meta JSON must not appear in the blob in plaintext, and the plaintext filename must not appear anywhere in the blob bytes.
- Wrong password/key → `WrongCredentialsException` from `unwrapFileKey`; any tag mismatch in `openMeta`/`decryptChunk` → `CorruptVaultException`.
- No third-party crypto libraries: `javax.crypto` + `java.security` only. Implement HKDF manually with `Mac`.

Tests (`testDebugUnitTest` must pass):
- 2.5 MiB random roundtrip byte-identical, with chunkSize left at default.
- random-position reads: 0, 1, chunkSize-1, chunkSize, chunkSize+12345, plainSize-1, and a multi-chunk span across a boundary.
- single byte flip inside data area → CorruptVaultException when that chunk is read.
- wrong password → WrongCredentialsException; wrong master key likewise.
- blob bytes contain neither the UTF-8 filename nor the string "name".
- key text roundtrip; malformed strings ("", "MYMD-KEY-1:!!!", truncated base64) → null.

Then run, with these env vars:
```
export JAVA_HOME=$HOME/.local/jdk; export ANDROID_HOME=$HOME/.local/android-sdk; export PATH=$JAVA_HOME/bin:$PATH
./gradlew testDebugUnitTest --console=plain
```
Iterate until it passes. Finally `./gradlew assembleDebug` (must pass), then commit everything with message `feat(crypto): chunked AES-GCM vault container with seekable reader`. Do not touch other files, do not push.
