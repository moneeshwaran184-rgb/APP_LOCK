package dev.quietlock
import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
class QuietLockTest {
 @Before fun requireEmulator(){Assume.assumeTrue("Use a dedicated emulator",android.os.Build.HARDWARE in setOf("ranchu","goldfish"))}
 @get:Rule val compose=createComposeRule()
 @Test fun darkKeypadPreview(){
  compose.setContent { QuietTheme("Dark") { androidx.compose.material3.Surface(modifier=androidx.compose.ui.Modifier.fillMaxSize()) { PinPanel("App locked",onSubmit={},busy=false,message="",autoSubmitLength=6) } } }
  val context=InstrumentationRegistry.getInstrumentation().targetContext
  val bitmap=compose.onRoot().captureToImage().asAndroidBitmap()
  java.io.File(context.filesDir,"keypad-preview.png").outputStream().use {bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
 }
 @Test fun lockWindowStartsDarkAndDoesNotRequestKeyboard(){
  val context=android.view.ContextThemeWrapper(InstrumentationRegistry.getInstrumentation().targetContext,R.style.LockTheme)
  val attrs=context.obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground,android.R.attr.windowSoftInputMode))
  try {
   assertEquals(android.graphics.Color.rgb(17,19,24),(attrs.getDrawable(0) as android.graphics.drawable.ColorDrawable).color)
   assertEquals(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN,attrs.getInt(1,0) and android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE)
  } finally {attrs.recycle()}
 }
 @Test fun pinEntryRequiresMatchingConfirmation(){
  compose.setContent{QuietTheme{PinPanel("Create PIN",true,{},false,"")}}
  compose.onNodeWithText("Save PIN").assertIsNotEnabled()
  "1234".forEach{compose.onNodeWithContentDescription("Digit $it").performClick()}
  compose.onNodeWithText("Confirm PIN").performClick()
  "1235".forEach{compose.onNodeWithContentDescription("Digit $it").performClick()}
  compose.onNodeWithText("Save PIN").assertIsNotEnabled()
  compose.onNodeWithContentDescription("Clear").performClick()
  "1234".forEach{compose.onNodeWithContentDescription("Digit $it").performClick()}
  compose.onNodeWithText("Save PIN").assertIsEnabled()
 }
 @Test fun lastPinDigitSubmitsWithoutAnExtraTap(){
  var received=""
  compose.setContent{QuietTheme{PinPanel("App locked",onSubmit={received=it},busy=false,message="",autoSubmitLength=4)}}
  "527".forEach{compose.onNodeWithContentDescription("Digit $it").performClick()}
  compose.runOnIdle{assertEquals("",received)}
  compose.onNodeWithContentDescription("Digit 1").performClick()
  compose.runOnIdle{assertEquals("5271",received)}
 }
 @Test fun keypadIsImmediatelyAvailableAndDeleteWorks(){
  var received=""
  compose.setContent{QuietTheme("Dark"){PinPanel("App locked",onSubmit={received=it},busy=false,message="",autoSubmitLength=4)}}
  compose.onNodeWithContentDescription("Digit 1").assertIsDisplayed()
  "123".forEach{compose.onNodeWithContentDescription("Digit $it").performClick()}
  compose.onNodeWithContentDescription("Delete").performClick()
  "45".forEach{compose.onNodeWithContentDescription("Digit $it").performClick()}
  compose.runOnIdle{assertEquals("1245",received)}
  compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
 }
 @Test fun fingerprintButtonIsOptional(){
  compose.setContent{QuietTheme{PinPanel("App locked",onSubmit={},busy=false,message="")}}
  compose.onNodeWithText("Use fingerprint").assertDoesNotExist()
 }
 @Test fun fingerprintButtonAppearsWhenEnabled(){
  compose.setContent{QuietTheme{PinPanel("App locked",onSubmit={},busy=false,message="",onBiometric={})}}
  compose.onNodeWithText("Use fingerprint").assertIsDisplayed()
 }
 @Test fun compatibleVerificationImplementationTiming(){
  assertTrue("Native verification library must load",PinKdf.prepare())
  val salt=ByteArray(16){it.toByte()}
  for(pin in listOf("0000","12345","527193")) {
   val reference=javax.crypto.spec.PBEKeySpec(pin.toCharArray(),salt,210000,256)
   try {assertArrayEquals(javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(reference).encoded,PinKdf.derive(pin,salt))} finally {reference.clearPassword()}
  }
  val spec=javax.crypto.spec.PBEKeySpec("527193".toCharArray(),salt,210000,256)
  val expected=javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
  spec.clearPassword()
  repeat(3){
   val start=android.os.SystemClock.elapsedRealtime()
   val actual=PinKdf.derive("527193",salt)
   android.util.Log.i("QuietLockTest","Compatible verification ms="+(android.os.SystemClock.elapsedRealtime()-start))
   assertArrayEquals(expected,actual)
  }
 }
 @Test fun pinVerificationPersistenceAndRateLimit(){
  val context=InstrumentationRegistry.getInstrumentation().targetContext
  val vault=Vault(context);vault.prefs.edit().clear().commit()
  try {
   vault.setPin("527193");assertEquals(6,vault.pinLength)
   java.security.Security.getProviders().forEach {provider->provider.services.filter{it.type=="SecretKeyFactory" && it.algorithm.contains("PBKDF2",true)}.forEach{android.util.Log.i("QuietLockTest","KDF provider="+provider.name+" algorithm="+it.algorithm)}}
   val start=android.os.SystemClock.elapsedRealtime()
   assertTrue(vault.verify("527193"))
   android.util.Log.i("QuietLockTest","PIN verification ms="+(android.os.SystemClock.elapsedRealtime()-start))
   assertFalse(vault.verify("1234"))
   vault.locked=setOf("example.app");assertEquals(setOf("example.app"),Vault(context).locked)
   repeat(4){assertFalse(vault.verify("0000"))};assertTrue(vault.remainingSeconds()>0)
   assertFalse(vault.verify("527193"))
   assertFalse(vault.prefs.getString("pin","")!!.contains("527193"))
  } finally {vault.prefs.edit().clear().commit()}
 }
}

