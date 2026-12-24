package dev.quietlock

import android.content.Intent
import android.app.KeyguardManager
import android.os.PowerManager
import androidx.lifecycle.Lifecycle
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.OnBackPressedCallback
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.*

fun FragmentActivity.canAcceptAuthentication(): Boolean =
 lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
 getSystemService(PowerManager::class.java).isInteractive &&
 !getSystemService(KeyguardManager::class.java).isDeviceLocked

fun FragmentActivity.biometric(done: () -> Unit, error: (String) -> Unit = {}) {
 if (BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) != BiometricManager.BIOMETRIC_SUCCESS) { error("No supported fingerprint or strong biometric is enrolled."); return }
 BiometricPrompt(this,androidx.core.content.ContextCompat.getMainExecutor(this),object: BiometricPrompt.AuthenticationCallback() {
  override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { done() }
  override fun onAuthenticationError(code: Int, message: CharSequence) { error(message.toString()) }
 }).authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Unlock QuietLock").setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).setNegativeButtonText("Use PIN").build())
}


data class AppEntry(val pkg: String,val name: String,val icon: android.graphics.Bitmap)

class MainActivity: FragmentActivity() {
 private var authGeneration = 0
 private var authenticated by mutableStateOf(false)
 private var active by mutableStateOf(false)
 private lateinit var vault: Vault
 override fun onResume() { super.onResume(); active=LockService.connected }
 override fun onPause() { authGeneration++; authenticated=false; super.onPause() }
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState); vault=Vault(this)
  lifecycleScope.launch(Dispatchers.IO){runCatching{vault.prepareVerification()}}
  window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  setContent {
   var mode by remember { mutableStateOf(vault.prefs.getString("theme","System")!!) }
   QuietTheme(mode) { Surface(Modifier.fillMaxSize()) {
    val scope=rememberCoroutineScope()
    var configured by remember { mutableStateOf(vault.configured) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    if(!configured || !authenticated) {
     Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState())) {
      PinPanel(if(configured) "Welcome back" else "Welcome to QuietLock",!configured,{ pin ->
       val generation=authGeneration;busy=true;scope.launch {
        val result=withContext(Dispatchers.IO) { runCatching { if(!configured) {vault.setPin(pin);true} else vault.verify(pin) } }
        busy=false
        if(result.getOrDefault(false) && generation==authGeneration && canAcceptAuthentication()) { configured=true;authenticated=true;message="" } else message=if(vault.remainingSeconds()>0) "Try again in ${vault.remainingSeconds()} seconds" else "PIN could not be verified. Try again."
       }
      },busy,message,if(configured && vault.prefs.getBoolean("bio",false)) {{ val generation=authGeneration;biometric({if(generation==authGeneration && canAcceptAuthentication())authenticated=true},{message=it}) }} else null,autoSubmitLength=if(configured)vault.pinLength else 0)
      Text("Forgot your PIN? If fingerprint unlock is enabled, use an enrolled fingerprint. If unavailable, Android settings lets you clear QuietLock storage. This removes its PIN and all app protection.",Modifier.padding(24.dp),style=MaterialTheme.typography.bodySmall)
     }
    } else {
     var tab by rememberSaveable { mutableIntStateOf(0) }
     var selected by remember { mutableStateOf(vault.locked) }
     var query by rememberSaveable { mutableStateOf("") }
     var lockedFirst by rememberSaveable { mutableStateOf(false) }
     var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
     var loading by remember { mutableStateOf(true) }
     var disclosure by remember { mutableStateOf(false) }
     var changePin by remember { mutableStateOf(false) }
     var changeAuthorized by remember { mutableStateOf(false) }
     LaunchedEffect(Unit) {
      apps=withContext(Dispatchers.IO) {
       val excluded=mutableSetOf(packageName,"com.android.settings","com.android.systemui")
       val home=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
       packageManager.queryIntentActivities(home,0).forEach{excluded.add(it.activityInfo.packageName)}
       val telecom=getSystemService(android.telecom.TelecomManager::class.java)
       telecom.defaultDialerPackage?.let{excluded.add(it)}
       packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
        .distinctBy{it.activityInfo.packageName}.filter{it.activityInfo.packageName !in excluded}.mapNotNull {
         runCatching { AppEntry(it.activityInfo.packageName,it.loadLabel(packageManager).toString(),it.loadIcon(packageManager).toBitmap(48,48)) }.getOrNull()
        }.sortedBy{it.name.lowercase()}
      };loading=false
     }
     Column(Modifier.safeDrawingPadding().fillMaxSize().padding(horizontal=20.dp)) {
      Spacer(Modifier.height(20.dp))
      Row(verticalAlignment=Alignment.CenterVertically) { Image(painterResource(R.drawable.shield),null,Modifier.size(40.dp)); Spacer(Modifier.width(12.dp)); Column {Text("QuietLock",style=MaterialTheme.typography.headlineLarge);Text("App protection",style=MaterialTheme.typography.bodyMedium)} }
      Spacer(Modifier.height(20.dp))
      Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(20.dp)) {
       Text(if(active) "Monitoring connected" else "Protection needs setup",style=MaterialTheme.typography.titleLarge)
       Text("${selected.size} apps selected · ${if(active) "Keep Android screen lock enabled" else "Enable app monitoring to begin"}")
       TextButton(onClick={disclosure=true}) {Text(if(active) "Manage permission" else "Set up protection")}
      } }
      Row { TextButton(onClick={tab=0}){Text("Apps")};TextButton(onClick={tab=1}){Text("Settings")} }
      if(tab==0) {
       OutlinedTextField(query,{query=it},label={Text("Search apps")},singleLine=true,modifier=Modifier.fillMaxWidth())
       Row(verticalAlignment=Alignment.CenterVertically) { Checkbox(lockedFirst,{lockedFirst=it});Text("Locked apps first");Spacer(Modifier.weight(1f));TextButton(onClick={selected=apps.filter{it.name.contains(query,true)}.map{it.pkg}.toSet()+selected;vault.locked=selected;LockService.policy.clear()}){Text("Lock shown")} }
       val visible=apps.filter{it.name.contains(query,true)}.let{list->if(lockedFirst) list.sortedByDescending{it.pkg in selected} else list}
       if(loading) LinearProgressIndicator(Modifier.fillMaxWidth())
       LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp),contentPadding=PaddingValues(bottom=20.dp)) {
        items(visible,key={it.pkg}) { app ->
         Card(Modifier.fillMaxWidth()) { Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
          Image(app.icon.asImageBitmap(),null,Modifier.size(40.dp));Spacer(Modifier.width(12.dp));Text(app.name,Modifier.weight(1f))
          Switch(app.pkg in selected,{check->selected=if(check)selected+app.pkg else selected-app.pkg;vault.locked=selected;LockService.policy.clear()})
         } }
        }
        if(!loading && visible.isEmpty()) item{Text("No matching apps",Modifier.padding(20.dp))}
       }
      } else {
       LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        item { Text("Appearance",style=MaterialTheme.typography.titleMedium);Row { listOf("System","Light","Dark").forEach { value -> FilterChip(mode==value,{mode=value;vault.prefs.edit().putString("theme",value).apply()},label={Text(value)}) } } }
        item { var delay by remember {mutableLongStateOf(vault.prefs.getLong("delay",0))};Text("Relock after leaving an app");Row { listOf(0L to "Immediately",30000L to "30 sec",60000L to "1 min").forEach{(v,label)->FilterChip(delay==v,{delay=v;vault.prefs.edit().putLong("delay",v).apply();LockService.policy.clear()},label={Text(label)})} };Text("Turning off the screen always relocks apps.",style=MaterialTheme.typography.bodySmall) }
        item { var bio by remember{mutableStateOf(vault.prefs.getBoolean("bio",false))};Row(verticalAlignment=Alignment.CenterVertically){Text("Fingerprint unlock",Modifier.weight(1f));Switch(bio,{bio=it;vault.prefs.edit().putBoolean("bio",it).apply()})} }
        item { OutlinedButton(onClick={changePin=true;changeAuthorized=false;message=""}){Text("Change PIN")} }
        item { Text("Private by design",style=MaterialTheme.typography.titleMedium);Text("Works offline. No ads, analytics, internet access or screen-content collection. Monitoring responds to app changes without continuous polling.") }
        item { Text("Protection limits",style=MaterialTheme.typography.titleMedium);Text("Android can stop this service. Force stop, safe mode, uninstalling or clearing storage disables protection. Notifications, recent-app previews, split screen and brief app flashes may expose content. QuietLock complements your phone screen lock. Some manufacturers restrict background app launches.") }
       }
      }
     }
     if(disclosure) AlertDialog(onDismissRequest={disclosure=false},title={Text("Allow app monitoring")},text={Text("QuietLock uses Accessibility to observe app window changes and open its unlock screen for apps you select. It does not read screen contents or send data anywhere. You can disable access anytime in Android settings. Protection may stop if Android disables the service.")},confirmButton={TextButton(onClick={disclosure=false;startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))}){Text("Agree and open settings")}},dismissButton={TextButton(onClick={disclosure=false}){Text("Cancel")}})
     if(changePin) AlertDialog(onDismissRequest={if(!busy)changePin=false},text={PinPanel(if(changeAuthorized) "Choose new PIN" else "Verify current PIN",changeAuthorized,{pin->busy=true;scope.launch {val result=withContext(Dispatchers.IO){runCatching{if(changeAuthorized){vault.setPin(pin);true}else vault.verify(pin)}};busy=false;if(result.getOrDefault(false)){if(changeAuthorized){changePin=false;LockService.policy.clear()}else changeAuthorized=true;message=""}else message="Could not verify. Retry after ${vault.remainingSeconds()} seconds."}},busy,message)},confirmButton={},dismissButton={TextButton(onClick={changePin=false},enabled=!busy){Text("Cancel")}})
    }
   } }
  }
 }
}

class UnlockActivity: FragmentActivity() {
 private lateinit var vault: Vault
 private var generation = 0
 private var target by mutableStateOf("")
 override fun onNewIntent(intent: Intent) {super.onNewIntent(intent);generation++;setIntent(intent);target=intent.getStringExtra("package") ?: ""}
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState);vault=Vault(this)
  lifecycleScope.launch(Dispatchers.IO){runCatching{vault.prepareVerification()}}
  target=intent.getStringExtra("package") ?: ""
  window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  onBackPressedDispatcher.addCallback(this,object: OnBackPressedCallback(true){override fun handleOnBackPressed(){leave()}})
  setContent { QuietTheme("Dark") { Surface(Modifier.fillMaxSize()) {
   var busy by remember{mutableStateOf(false)};var message by remember{mutableStateOf("")};val scope=rememberCoroutineScope()
   Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
    PinPanel("App locked",onSubmit={pin->busy=true;val requested=target;val attempt=generation;scope.launch{val good=withContext(Dispatchers.IO){runCatching{vault.verify(pin)}.getOrDefault(false)};busy=false;if(good && requested==target && attempt==generation && canAcceptAuthentication())unlock()else message=if(vault.remainingSeconds()>0)"Try again in ${vault.remainingSeconds()} seconds" else "Incorrect PIN"}},busy=busy,message=message,onBiometric=if(vault.prefs.getBoolean("bio",false)){{val requested=target;val attempt=generation;biometric({if(requested==target && attempt==generation && canAcceptAuthentication() && vault.prefs.getBoolean("bio",false))unlock()},{message=it})}}else null,autoSubmitLength=vault.pinLength)
    TextButton(onClick={leave()},modifier=Modifier.align(Alignment.CenterHorizontally)){Text("Return home")}
   }
  } } }
 }
 override fun onUserLeaveHint(){LockService.instance?.userLeavingLockScreen();super.onUserLeaveHint()}
 override fun onResume(){super.onResume();LockService.visibleTarget=target;LockService.pending=target}
 override fun onPause(){generation++;if(LockService.visibleTarget==target)LockService.visibleTarget=null;LockService.instance?.recheckAfterTransition();super.onPause()}
 override fun onStop(){super.onStop();LockService.pending=null}
 private fun unlock(){if(!canAcceptAuthentication())return;if(target.isNotEmpty())LockService.policy.unlock(target);LockService.pending=null;finish();overridePendingTransition(0,0)}
 private fun leave(){LockService.pending=null;startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));finish()}
}

