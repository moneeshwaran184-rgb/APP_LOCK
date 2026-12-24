package dev.quietlock

internal object PinKdf {
 private val nativeAvailable = runCatching { System.loadLibrary("quietlock_pin") }.isSuccess
 fun prepare() = nativeAvailable
 private external fun deriveNative(password: ByteArray, salt: ByteArray): ByteArray
 fun derive(pin: String, salt: ByteArray): ByteArray {
  if(nativeAvailable) {
   val bytes=pin.toByteArray(Charsets.UTF_8)
   return try { deriveNative(bytes,salt) } finally { bytes.fill(0) }
  }
  val spec=javax.crypto.spec.PBEKeySpec(pin.toCharArray(),salt,210000,256)
  return try {javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded} finally {spec.clearPassword()}
 }
}
