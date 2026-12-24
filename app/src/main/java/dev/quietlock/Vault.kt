package dev.quietlock

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

class Vault(context: Context) {
 val prefs = context.getSharedPreferences("quietlock", Context.MODE_PRIVATE)
 var locked: Set<String>
  get() = prefs.getStringSet("locked", emptySet())!!.toSet()
  set(value) { prefs.edit().putStringSet("locked", value.toSet()).apply() }
 val pinLength get() = prefs.getInt("pinLength",0)
 val configured get() = prefs.contains("pin")
 private val cachedKey: SecretKey by lazy { loadKey() }
 private fun key() = cachedKey
 fun prepareVerification() {key();PinKdf.prepare()}
 private fun loadKey(): SecretKey {
  val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
  (store.getKey("quietlock", null) as? SecretKey)?.let { return it }
  return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
   init(KeyGenParameterSpec.Builder("quietlock", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
  }.generateKey()
 }
 private fun encode(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
 private fun decode(s: String) = Base64.decode(s, Base64.NO_WRAP)
 private fun hash(pin: String, salt: ByteArray) = PinKdf.derive(pin,salt)
 fun setPin(pin: String) {
  require(pin.matches(Regex("[0-9]{4,6}")))
  val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
  val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
  val encrypted = cipher.doFinal(hash(pin,salt))
  check(prefs.edit().putString("salt",encode(salt)).putString("iv",encode(cipher.iv)).putString("pin",encode(encrypted)).putInt("pinLength",pin.length).putInt("failures",0).putLong("until",0).commit())
 }
 fun remainingSeconds(): Long = ((prefs.getLong("until",0) - System.currentTimeMillis()).coerceAtLeast(0) + 999) / 1000
 @Synchronized fun verify(pin: String): Boolean {
  if (!configured || remainingSeconds() > 0) return false
  val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,decode(prefs.getString("iv", "")!!))) }
  val good = MessageDigest.isEqual(cipher.doFinal(decode(prefs.getString("pin", "")!!)),hash(pin,decode(prefs.getString("salt", "")!!)))
  if(good && pinLength==0) prefs.edit().putInt("pinLength",pin.length).apply()
  val failures = if (good) 0 else prefs.getInt("failures",0)+1
  if(!good || prefs.getInt("failures",0)!=0 || prefs.getLong("until",0)!=0L) prefs.edit().putInt("failures",failures).putLong("until",if(failures >= 5) System.currentTimeMillis()+30000L*(failures-4).coerceAtMost(20) else 0).commit()
  return good
 }
}
